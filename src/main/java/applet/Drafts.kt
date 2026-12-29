package applet

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The comments and replies one account is writing, each for its own video. They outlive the sheet they are written in. */
class Drafts(private val prefs: Prefs, private val scope: CoroutineScope) {
    private val open = HashMap<String, Draft>()
    private var over = false
    fun of(video: String, parent: String): Draft = draftKey(video, parent).let { key -> open.getOrPut(key) { Draft(key) } }

    /** A draft that belongs to no video. Its name can't be that of a comment, which starts with a video of eleven letters. */
    fun own(name: String): Draft = "comment ${digest(name)}".let { key -> open.getOrPut(key) { Draft(key) } }

    /** Whatever the disk has not taken yet is tried once more. */
    fun flush() { for (draft in open.values) draft.save() }
    /** The account was removed from this phone. Nothing of it is written any more. */
    fun end() { over = true; open.clear() }

    @Stable
    inner class Draft internal constructor(private val key: String) {
        /** What the disk has, as far as is known. Null when a draft is there that does not open. */
        private var kept by mutableStateOf(prefs.draft(key))
        val shut get() = kept == null
        var text by mutableStateOf(kept.orEmpty())
            private set
        /** The disk did not take the last change. The text stays here until it does, or until the person discards it. */
        var failed by mutableStateOf(false)
            private set
        val unkept get() = text != kept.orEmpty()
        private val writing = Mutex()
        private var waiting: Job? = null

        fun again() { if (shut) { kept = prefs.draft(key); text = kept.orEmpty(); failed = false } }
        fun write(next: String) {
            if (shut) return
            text = next
            waiting?.cancel()
            waiting = scope.launch { delay(350); scope.launch { store() } }
        }
        fun save() { if (unkept && !shut) scope.launch { store() } }

        /** True once the disk has everything that is written. */
        suspend fun store(): Boolean = writing.withLock {
            while (text != kept && !shut) {
                val next = text
                if (over || !prefs.saveDraft(key, next)) { failed = true; return@withLock false }
                kept = next
            }
            failed = shut
            !shut
        }

        /** The person gives it up. False when the phone could not delete it, and then the text stays in sight. */
        suspend fun discard(): Boolean {
            waiting?.cancel()
            return writing.withLock {
                val given = text
                (!over && prefs.saveDraft(key, "")).also { if (it) { kept = ""; if (text == given) text = "" }; failed = !it }
            }
        }
    }
}
