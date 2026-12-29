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
 */
internal object Stores {
    /** What was read well since the applet started. From then on Android keeps it in memory. */
    private val sound = HashSet<String>()

    /** [Unreadable] when something was there before that can't be read now. */
    @Synchronized fun open(context: Context, name: String): SharedPreferences {
        if (name in sound) return context.getSharedPreferences(name, Context.MODE_PRIVATE)
        return try { read(context, name) } catch (_: Exception) { null }?.also { sound += name } ?: Unreadable
    }

    /** Only for a removal that the person asked for. A change that is still on its way would put the file back, so it goes first. */
    fun erase(context: Context, name: String): Boolean {
        if (synchronized(this) { sound.remove(name) }) runCatching { context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().commit() }
        return context.deleteSharedPreferences(name)
    }

    private fun read(context: Context, name: String): SharedPreferences? {
        val file = File(File(context.dataDir, "shared_prefs"), "$name.xml")
        val spare = File("${file.path}.bak")
        val fresh = Files.notExists(file.toPath()) && Files.notExists(spare.toPath())
        // Left by a write that was cut short. Android puts it in the place of the file as it opens, so it has to be sound before that.
        if (!Files.notExists(spare.toPath()) && entries(spare) == null) return null
        // The second time Android reads the file again, in case it could not a moment ago.
        @Suppress("DEPRECATION") for (mode in listOf(Context.MODE_PRIVATE, Context.MODE_MULTI_PROCESS)) {
            val store = context.getSharedPreferences(name, mode)
            val kept = try { store.all } catch (_: Exception) { continue }
            if (fresh || kept.isNotEmpty() || entries(file) == 0) return store
        }
        return null
    }

    /** How many things the file holds, read the way Android does. Null when it does not end as it should. */
    private fun entries(file: File): Int? = try {
        file.inputStream().buffered().use { from ->
            val text = Xml.newPullParser().apply { setInput(from, "utf-8") }
            while (text.next() != XmlPullParser.START_TAG) check(text.eventType != XmlPullParser.END_DOCUMENT)
            check(text.name == "map")
            var found = 0
            while (!(text.next() == XmlPullParser.END_TAG && text.depth == 1)) {
                check(text.eventType != XmlPullParser.END_DOCUMENT)
                if (text.eventType == XmlPullParser.START_TAG && text.depth == 2) found++
            }
            found
        }
    } catch (_: Exception) { null }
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
