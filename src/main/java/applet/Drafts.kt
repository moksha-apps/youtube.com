package applet

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import androidx.compose.runtime.*
import java.io.StringWriter
import java.math.BigDecimal
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The comments and replies one account is writing, each for its own video. They outlive the sheet they are written in. */
class Drafts(private val prefs: Prefs, private val file: String, private val scope: CoroutineScope) {
    internal companion object {
        /** What is written here is saved even while the applet's window is going away. */
        private val saving = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        /** One at a time, so that a window opened anew reads what the last one was still saving. */
        private val writing = Mutex()
        /** The first change is saved at once. Those that follow wait this long for each other. */
        private const val TOGETHER = 300L
        /** For each account's file, the changes the disk has not confirmed. They outlive the window, so one opened anew shows them instead of the older words. */
        private val owed = HashMap<String, HashMap<String, String>>()
        /** What an account wrote goes with the account. */
        fun forget(file: String) { owed.remove(file) }
    }
    private val open = mutableStateMapOf<String, Draft>()
    private var over = false
    /** They were in a file that could not be read, or not written. Once it can be, others take their place. */
    val lost get() = prefs.lost || prefs.fixed
    fun of(video: String, parent: String): Draft = draftKey(video, parent).let { key -> open.getOrPut(key) { Draft(key) } }

    /** A draft that belongs to no video. Its name can't be that of a comment, which starts with a video of eleven letters. */
    fun own(name: String): Draft = "comment ${digest(name)}".let { key -> open.getOrPut(key) { Draft(key) } }

    /** Something was written there that the disk did not take. Only memory has it. */
    fun unsaved(video: String, parent: String): Boolean = commentPath(video, parent) != null && open[draftKey(video, parent)]?.let { it.failed && it.unkept } == true

    // What an earlier window could not save is tried again and shown, before anybody opens it.
    init { owed[file]?.keys?.toList()?.forEach { key -> open[key] = Draft(key) } }

    /** Whatever the disk has not taken yet is tried once more. */
    fun flush() { for (draft in open.values) draft.save() }
    /** The account goes from this phone. Nothing of it is written from here on. */
    fun stop() { over = true }
    /** Returns once no write is under way any more, so what is erased after this stays erased. */
    suspend fun end() { stop(); writing.withLock { open.clear(); forget(file) } }

    @Stable
    inner class Draft internal constructor(private val key: String) {
        /** What the disk has, as far as is known. Null when a draft is there that does not open. */
        private var kept by mutableStateOf<String?>("")
        /** The phone's key store has opened it, which takes a moment. Until then nothing is known and nothing can be written. */
        var ready by mutableStateOf(false)
            private set
        val shut get() = kept == null
        var text by mutableStateOf("")
            private set
        /** The person gives it up at this moment, so nothing more is written in it. */
        var going by mutableStateOf(false)
            private set
        /** The disk did not take the last change. The text stays here until it does, or until the person discards it. */
        var failed by mutableStateOf(false)
            private set
        /** Counts the changes. Only a commit of the newest one makes the draft saved. */
        private var revision = 0
        /** The disk has not confirmed the newest change. A failed commit may still have reached the disk, so going back to the words from before is a change too. */
        var unkept by mutableStateOf(false)
            private set
        /** The text as named fields. Null when it is not wholly that, see [fieldsOf]. */
        internal val fields by derivedStateOf { fieldsOf(text) }
        private var busy: Job? = null

        init { scope.launch { read() } }

        private fun owe(next: String) { if (!over) owed.getOrPut(file) { HashMap() }[key] = next }

        /** Reads what is on the disk, and leaves it as it is. A change that is not saved yet stays, also one from an earlier window. */
        suspend fun read() {
            writing.withLock {
                if (over || ready && !shut && unkept) return
                kept = withContext(Dispatchers.IO) { prefs.draft(key) }
                val due = owed[file]?.get(key).takeIf { !shut }
                text = due ?: kept.orEmpty()
                unkept = due != null
                failed = due != null
                ready = true
            }
            save()
        }
        fun write(next: String) {
            if (!ready || shut || going) return
            if (next == text) return
            text = next
            revision++
            unkept = true
            owe(next)
            if (busy?.isActive != true) busy = saving.launch { while (unkept && !going && store()) delay(TOGETHER) }
        }
        fun save() { if (unkept && !shut) saving.launch { store() } }

        /** True once the disk has everything that is written. Whoever asks may go away meanwhile, and it is saved all the same. */
        suspend fun store(): Boolean = saving.async { writing.withLock {
            while (unkept && !shut) {
                val next = text
                val mine = revision
                if (over || !prefs.saveDraft(key, next)) { failed = true; return@withLock false }
                kept = next
                if (revision == mine) { unkept = false; owed[file]?.remove(key, next) }
            }
            failed = shut
            !shut
        } }.await()

        /** The person gives it up. False when the phone could not delete it, and then the text stays in sight. */
        suspend fun discard(): Boolean {
            if (going) return false
            going = true
            return try {
                writing.withLock { (!over && prefs.saveDraft(key, "")).also {
                    if (it) { kept = ""; text = ""; revision++; owed[file]?.remove(key) } else if (!shut) owe(text)
                    // The disk may have lost it all the same. What is in sight is written again.
                    unkept = !it && !shut
                    failed = !it
                } }
            } finally { going = false }
        }
    }
}

/**
 * Reads a draft that has fields. Null when any of it is not understood: something after its end, a name used twice, or a
 * field of ours ([FIELDS]) that is no text. Such a draft must not be edited, because saving it would drop that part.
 */
internal fun fieldsOf(text: String): Map<String, Any?>? {
    if (text.isEmpty()) return emptyMap()
    return runCatching { JsonReader(text.reader()).use { from ->
        @Suppress("UNCHECKED_CAST") val all = part(from, 0) as? Map<String, Any?>
        all?.takeIf { from.peek() == JsonToken.END_DOCUMENT && FIELDS.none { name -> name in it && it[name] !is String } }
    } }.getOrNull()
}

/** Numbers keep every digit, since a field this version does not know is written back as it was. */
private fun part(from: JsonReader, depth: Int): Any? {
    require(depth < 20)
    return when (from.peek()) {
        JsonToken.BEGIN_OBJECT -> LinkedHashMap<String, Any?>().also {
            from.beginObject()
            while (from.hasNext()) { val name = from.nextName(); require(name !in it); it[name] = part(from, depth + 1) }
            from.endObject()
        }
        JsonToken.BEGIN_ARRAY -> ArrayList<Any?>().also { from.beginArray(); while (from.hasNext()) it += part(from, depth + 1); from.endArray() }
        JsonToken.STRING -> from.nextString()
        JsonToken.NUMBER -> BigDecimal(from.nextString())
        JsonToken.BOOLEAN -> from.nextBoolean()
        JsonToken.NULL -> { from.nextNull(); null }
        else -> error("no value")
    }
}

internal fun textOf(fields: Map<String, Any?>): String = if (fields.isEmpty()) "" else StringWriter().also { out -> JsonWriter(out).use { put(it, fields) } }.toString()

private fun put(to: JsonWriter, value: Any?) {
    when (value) {
        is Map<*, *> -> { to.beginObject(); for ((name, one) in value) { to.name(name as String); put(to, one) }; to.endObject() }
        is List<*> -> { to.beginArray(); for (one in value) put(to, one); to.endArray() }
        is Number -> to.value(value)
        is Boolean -> to.value(value)
        is String -> to.value(value)
        else -> to.nullValue()
    }
}

/** Every field [Making] writes. All of them are text. */
private val FIELDS = listOf("title", "words", "children", "adults", "altered", "comments", "remix", "related", "playlist", "location", "tags", "language", "licence", "kind", "right", "choices", "seen", "day") + (1..5).map { "choice$it" }
