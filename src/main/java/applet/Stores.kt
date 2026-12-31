package applet

import android.content.Context
import android.content.SharedPreferences
import android.util.Xml
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import org.xmlpull.v1.XmlPullParser

/**
 * Opens what is written down on this phone. Android shows a damaged file as an empty one, and the next write would then
 * replace it. So an empty one is believed only when no file was there, or when the file itself says that it is empty.
 *
 * A write that was cut short leaves a spare copy. Android deletes the file and puts the spare in its place before it has
 * read any of it. So every value of the spare is read here first. While there still is a file, this phone's own reader
 * also gets a copy of the spare under another name, because it alone decides what is lost. When there is damage in
 * either of the two, Android never gets to open them, and what the sound one says is shown without a way to write. Only
 * a file without a single byte has nothing to lose, so Android may put a sound spare in its place.
 */
internal object Stores {
    /** What was read well since the applet started. From then on Android keeps it in memory. */
    private val sound = HashSet<String>()
    /**
     * What the list of accounts said before a change that the phone did not take. Android shows that change from then on
     * all the same, for as long as this process runs, also to a window that opens later. So the list opens as this, and
     * only to be read, until a new process reads the disk.
     */
    private var before by mutableStateOf<Map<String, Any?>?>(null)
    /** Whether a change to the list of accounts got lost since the process started. */
    val lost get() = before != null
    /** [values] is what the list said when it could still be trusted. */
    fun lose(values: Map<String, Any?>) { if (before == null) before = values }
    /** Files whose last change the phone did not take. Android's memory shows it as written, so it counts for nothing until one gets through. That one takes everything along. */
    private val owing = HashSet<String>()
    fun owes(name: String) = name in owing
    /** Every change to a file that later decisions rely on goes through here. */
    fun commit(name: String, edit: SharedPreferences.Editor): Boolean = edit.commit().also { if (it) owing -= name else owing += name }
    /** Where Android reads the copy of a spare. It is gone again when the answer is there. */
    private const val TRIAL = "trial"
    /** Whether that copy is known to be gone. An applet that was stopped in the middle can have left one. */
    private var clear = false
    private fun clear(context: Context) = context.deleteSharedPreferences(TRIAL).also { clear = it }

    /** [Unreadable] when something was there before that can't be read now, and [Fixed] when it can only be read. */
    @Synchronized fun open(context: Context, name: String): SharedPreferences {
        if (name == PEOPLE) before?.let { return Fixed(it, back = false) }
        if (!clear) clear(context)
        if (name in sound) return context.getSharedPreferences(name, Context.MODE_PRIVATE)
        return try { read(context, name) } catch (_: Exception) { null }?.also { if (it !is Fixed) sound += name } ?: Unreadable
    }

    /** The file that says which accounts there are and who was picked last. */
    const val PEOPLE = "people"
    /**
     * Stands on the disk from before Android gets an older list of the accounts until somebody has picked. The account that
     * such a list names may be one that the person has left since. It is a file of its own, so damage to the others does not
     * reach it. When the phone can't tell whether it is there, it counts as there.
     */
    private fun pick(context: Context) = File(context.noBackupFilesDir, "pick").toPath()
    fun asks(context: Context): Boolean = !Files.notExists(pick(context))
    /** False when it is not on the disk. The older list may not take the place of the newer one then. */
    private fun ask(context: Context): Boolean = try {
        FileOutputStream(pick(context).toFile()).use { it.fd.sync() }
        settle(context.noBackupFilesDir)
        asks(context)
    } catch (_: Exception) { false }
    /** Only after a pick is on the disk. False when the next start still asks. */
    fun picked(context: Context): Boolean = try { Files.deleteIfExists(pick(context)); !asks(context) } catch (_: Exception) { false }
    /** The names in a folder are on the disk too then, where the phone allows to ask for that. */
    private fun settle(folder: File) { runCatching { FileChannel.open(folder.toPath(), StandardOpenOption.READ).use { it.force(true) } } }

    /** How many damaged versions of one file stay on the phone. None of them is deleted for a newer one. */
    const val KEPT = 3
    /** What came of a wish to go back: it is done, only a new look can tell, too many versions are kept already, or it failed. After the last two nothing has changed. */
    enum class Back { DONE, REREAD, FULL, FAILED }

    /**
     * Goes back to the sound spares of those [names] whose own file is damaged, because the person asked for it. Every
     * damaged file is kept byte for byte before Android gets to open the first one. Until then an applet that is stopped
     * finds everything as it was. After that the files go back one after another. If the applet is stopped in between,
     * those it did not get to are still damaged and keep their spare, and it takes another press to bring them back.
     */
    @Synchronized fun back(context: Context, names: List<String>): Back {
        try {
            if (!clear && !clear(context)) return Back.FAILED
            val lost = names.filter { it !in sound && returns(context, it) }
            if (lost.isEmpty()) return Back.REREAD
            for (name in lost) {
                val spare = File("${file(context, name)}.bak")
                if (!taken(context, spare, values(spare)!!)) return Back.FAILED
                if (!keep(context, name)) return Back.FULL
            }
            if (PEOPLE in names && !ask(context)) return Back.FAILED
            val whole = lost.map { name -> try { read(context, name, back = true).let { it != null && it !is Fixed } } catch (_: Exception) { false }.also { if (it) sound += name } }
            return if (whole.all { it }) Back.DONE else Back.REREAD
        } catch (_: Exception) { return Back.FAILED }
    }

    /** Whether the file is damaged and its spare is sound. */
    private fun returns(context: Context, name: String) = file(context, name).let { !Files.notExists(it.toPath()) && values(it) == null && values(File("$it.bak")) != null }
    private fun file(context: Context, name: String) = File(File(context.dataDir, "shared_prefs"), "$name.xml")
    private fun folder(context: Context) = File(context.noBackupFilesDir, "kept")
    private fun places(context: Context, name: String) = List(KEPT) { File(folder(context), "$name.${it + 1}") }
    /** A copy that is not whole yet. It gets its real name when all of it is on the disk. */
    private fun part(context: Context, name: String) = File(folder(context), "$name.part")

    /** Puts a copy of the damaged file beside the earlier ones. False when there is no room for another. A version that is there already is not kept twice. */
    private fun keep(context: Context, name: String): Boolean {
        val bytes = file(context, name).readBytes()
        val places = places(context, name)
        if (places.any { it.isFile && it.readBytes().contentEquals(bytes) }) return true
        val place = places.firstOrNull { Files.notExists(it.toPath()) } ?: return false
        val part = part(context, name)
        folder(context).mkdirs()
        try {
            FileOutputStream(part).use { it.write(bytes); it.fd.sync() }
            check(part.readBytes().contentEquals(bytes))
            Files.move(part.toPath(), place.toPath())
        } finally { part.delete() }
        settle(folder(context))
        check(place.readBytes().contentEquals(bytes))
        return true
    }

    /** Deletes the kept versions of a file. False when one is left. */
    @Synchronized fun forget(context: Context, name: String): Boolean =
        (places(context, name) + part(context, name)).map { it.delete(); Files.notExists(it.toPath()) }.all { it }

    /** Only for a removal that the person asked for. A change that is still on its way would put the file back, so it goes first. */
    fun erase(context: Context, name: String): Boolean {
        if (synchronized(this) { sound.remove(name) }) runCatching { context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().commit() }
        val clean = synchronized(this) { clear || clear(context) }
        val forgotten = forget(context, name)
        return context.deleteSharedPreferences(name) && forgotten && clean
    }

    /** With [back] the person has given up the damaged file, and a copy of it is kept. */
    private fun read(context: Context, name: String, back: Boolean = false): SharedPreferences? {
        val file = file(context, name)
        val spare = File("${file.path}.bak")
        val gone = Files.notExists(file.toPath())
        val fresh = gone && Files.notExists(spare.toPath())
        if (!Files.notExists(spare.toPath())) {
            // There is nothing that Android could take away then.
            val free = back || gone || Files.isRegularFile(file.toPath()) && Files.size(file.toPath()) == 0L
            val readable = if (free) null else values(file)
            val held = values(spare)
            // Both stay as they are then, also at the next start.
            if (held == null || !free && (readable == null || !taken(context, spare, held))) return (readable ?: held)?.let { Fixed(it, back = readable == null) }
            // Android puts the older list in the place of what the newest change was written to.
            if (name == PEOPLE && (readable == null || readable["current"] != held["current"]) && !ask(context)) return Fixed(readable ?: held, back = false)
        }
        // The second time Android reads the file again, in case it could not a moment ago.
        @Suppress("DEPRECATION") for (mode in listOf(Context.MODE_PRIVATE, Context.MODE_MULTI_PROCESS)) {
            val store = context.getSharedPreferences(name, mode)
            val kept = try { store.all } catch (_: Exception) { continue }
            if (fresh || kept.isNotEmpty() || values(file)?.isEmpty() == true) return store
        }
        return null
    }

    /** Whether Android itself reads all of [held] in a copy of the [spare]. The two real files are not touched for that. */
    private fun taken(context: Context, spare: File, held: Map<String, Any?>): Boolean = clear && try {
        clear = false
        spare.copyTo(File(spare.parentFile, "$TRIAL.xml"))
        context.getSharedPreferences(TRIAL, Context.MODE_PRIVATE).all == held
    } catch (_: Exception) { false } finally { clear(context) }

    /**
     * Everything in the file. Null when any of it is not what Android writes there: another kind of value, a name used
     * twice, words between the values, or something missing or left over at the end.
     */
    private fun values(file: File): Map<String, Any?>? = try {
        file.inputStream().buffered().use { from ->
            val text = Xml.newPullParser().apply { setInput(from, "utf-8") }
            check(text.step() == XmlPullParser.START_TAG && text.name == "map")
            val all = HashMap<String, Any?>()
            while (text.step() == XmlPullParser.START_TAG) {
                val name = checkNotNull(text.getAttributeValue(null, "name"))
                check(name !in all)
                all[name] = value(text)
            }
            check(text.eventType == XmlPullParser.END_TAG && text.step() == XmlPullParser.END_DOCUMENT)
            all
        }
    } catch (_: Exception) { null }

    /** The one value that begins here, read to its own end. */
    private fun value(text: XmlPullParser): Any? {
        fun word() = checkNotNull(text.getAttributeValue(null, "value"))
        val value: Any? = when (text.name) {
            "string" -> return text.nextText()
            "set" -> return HashSet<String>().also {
                while (text.step() == XmlPullParser.START_TAG) { check(text.name == "string"); it += text.nextText() }
                check(text.eventType == XmlPullParser.END_TAG)
            }
            "int" -> word().toInt()
            "long" -> word().toLong()
            "float" -> word().toFloat()
            "boolean" -> word().toBooleanStrict()
            "null" -> null
            else -> error("unknown value")
        }
        // Not even a blank may stand in one of these. Android would refuse the whole file for it.
        check(text.next() == XmlPullParser.END_TAG)
        return value
    }

    /** The next tag or the end. Only blank space may stand before it. */
    private fun XmlPullParser.step(): Int {
        while (next() == XmlPullParser.TEXT) check(isWhitespace)
        return eventType
    }
}

/** What a file or its spare copy says while the other one is damaged. It can be read, and no change is taken. [back] when it is the spare, which the person can go back to. */
internal class Fixed(private val values: Map<String, Any?>, val back: Boolean) : SharedPreferences {
    override fun getAll() = HashMap(values)
    override fun getString(name: String?, start: String?) = values[name]?.let { it as String } ?: start
    @Suppress("UNCHECKED_CAST") override fun getStringSet(name: String?, start: MutableSet<String>?) = values[name]?.let { HashSet(it as Set<String>) } ?: start
    override fun getInt(name: String?, start: Int) = values[name]?.let { it as Int } ?: start
    override fun getLong(name: String?, start: Long) = values[name]?.let { it as Long } ?: start
    override fun getFloat(name: String?, start: Float) = values[name]?.let { it as Float } ?: start
    override fun getBoolean(name: String?, start: Boolean) = values[name]?.let { it as Boolean } ?: start
    override fun contains(name: String?) = name in values
    override fun edit(): SharedPreferences.Editor = Unreadable
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

/** Stands for a file that can't be read. Every question about it fails, and nothing is written over it. */
private object Unreadable : SharedPreferences, SharedPreferences.Editor {
    private fun no(): Nothing = throw IllegalStateException("not readable")
    override fun getAll() = no()
    override fun getString(name: String?, start: String?) = no()
    override fun getStringSet(name: String?, start: MutableSet<String>?) = no()
    override fun getInt(name: String?, start: Int) = no()
    override fun getLong(name: String?, start: Long) = no()
    override fun getFloat(name: String?, start: Float) = no()
    override fun getBoolean(name: String?, start: Boolean) = no()
    override fun contains(name: String?) = no()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit() = this
    override fun putString(name: String?, value: String?) = this
    override fun putStringSet(name: String?, value: MutableSet<String>?) = this
    override fun putInt(name: String?, value: Int) = this
    override fun putLong(name: String?, value: Long) = this
    override fun putFloat(name: String?, value: Float) = this
    override fun putBoolean(name: String?, value: Boolean) = this
    override fun remove(name: String?) = this
    override fun clear() = this
    override fun commit() = false
    override fun apply() = Unit
}
