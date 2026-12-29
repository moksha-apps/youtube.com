package applet

import android.content.Context
import android.content.SharedPreferences
import android.util.Xml
import java.io.File
import java.nio.file.Files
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
    /** Where Android reads the copy of a spare. It is gone again when the answer is there. */
    private const val TRIAL = "trial"
    /** Whether that copy is known to be gone. An applet that was stopped in the middle can have left one. */
    private var clear = false
    private fun clear(context: Context) = context.deleteSharedPreferences(TRIAL).also { clear = it }

    /** [Unreadable] when something was there before that can't be read now, and [Fixed] when it can only be read. */
    @Synchronized fun open(context: Context, name: String): SharedPreferences {
        if (!clear) clear(context)
        if (name in sound) return context.getSharedPreferences(name, Context.MODE_PRIVATE)
        return try { read(context, name) } catch (_: Exception) { null }?.also { if (it !is Fixed) sound += name } ?: Unreadable
    }

    /** Only for a removal that the person asked for. A change that is still on its way would put the file back, so it goes first. */
    fun erase(context: Context, name: String): Boolean {
        if (synchronized(this) { sound.remove(name) }) runCatching { context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().commit() }
        val clean = synchronized(this) { clear || clear(context) }
        return context.deleteSharedPreferences(name) && clean
    }

    private fun read(context: Context, name: String): SharedPreferences? {
        val file = File(File(context.dataDir, "shared_prefs"), "$name.xml")
        val spare = File("${file.path}.bak")
        val gone = Files.notExists(file.toPath())
        val fresh = gone && Files.notExists(spare.toPath())
        if (!Files.notExists(spare.toPath())) {
            // There is nothing that Android could take away then.
            val free = gone || Files.isRegularFile(file.toPath()) && Files.size(file.toPath()) == 0L
            val readable = if (free) null else values(file)
            val held = values(spare)
            // Both stay as they are then, also at the next start.
            if (held == null || !free && (readable == null || !taken(context, spare, held))) return (readable ?: held)?.let(::Fixed)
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

/** What a file or its spare copy says while the other one is damaged. It can be read, and no change is taken. */
internal class Fixed(private val values: Map<String, Any?>) : SharedPreferences {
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
