package applet

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONObject

/**
 * A Google account that signed in on this phone, or a guest. [handle] names the browser profile that holds its
 * session. It is random, so it says nothing about the person, and it is never used for anybody else. One account can
 * have several channels, so [owner] says whose name and picture these are, by the opaque name the host proved.
 */
@Immutable data class Person(val handle: String, val name: String = "", val detail: String = "", val avatar: String = "", val privateViewing: Boolean = false, val owner: String = "") {
    /** What a list calls it, also before YouTube has said its name. */
    val title get() = name.ifEmpty { "New account" }
    val guest get() = handle.isEmpty() || privateViewing
    companion object { val GUEST = Person("", "Guest") }
}

/** The accounts on this phone and which one is in use. Signing in stays with Google: no password or token comes here. */
class People(context: Context) {
    private val store = context.getSharedPreferences("people", Context.MODE_PRIVATE)
    private val vault = Vault.notes(context)
    /** Something is there but could not be read. Writing now would lose it, so it stays as it is and nobody can be added. */
    var unread = false
        private set
    /** The first builds wrote the list down as it is. */
    private var plain = false
    /**
     * What was marked before this start as removed, as Incognito, or in a way that nobody can tell apart from those. It
     * never opens again and is not shown as anybody's. Its data and its marks stay as they are.
     */
    private val shut = SHUT.flatMap(::handles).toSet()
    private val rows = read()
    /** In the list and marked as well, so nobody can say what it is. It does not open, and it stays in what is written. */
    private val clashing = rows.filter { it.handle in shut }
    var all by mutableStateOf(rows - clashing.toSet())
        private set
    init { if (plain && !unread) write(all) }

    /** Who was chosen, also a guest. Null when nobody was, or when that can't be read or is not in the list: then the person is asked. */
    val chosen: Person? get() {
        val handle = if (unread) null else word("current")
        return if (handle == null || handle.isEmpty()) handle?.let { Person.GUEST } else all.find { it.handle == handle }
    }
    fun choose(person: Person) { if (!unread) store.edit().putString("current", person.handle).apply() }

    /** The one sign-in that Google's page was opened for and that did not end. With more than one, or with another mark on it, nobody can say whose it is. */
    var unfinished by mutableStateOf(begun())
        private set
    private fun begun(): Person? = handles(UNFINISHED).singleOrNull()?.takeIf { it.matches(HANDLE) && !closed(it) && it !in handles(UNSHOWN) && all.none { one -> one.handle == it } }?.let { Person(it, "Unfinished sign-in") }

    /** Whether there is saved data that belongs to none of the accounts here, as far as anybody can tell. */
    val leftover get() = shut.isNotEmpty() || handles(OLD_UNSHOWN).isNotEmpty() || unfinished == null && handles(UNFINISHED).isNotEmpty()

    /** Whether a mark keeps this profile from ever opening again. */
    fun closed(handle: String) = handle in shut || handle in handles(REMOVED)

    /** A profile that was made for a sign-in, but Google's page never opened in it. It serves the next one. */
    fun spare(): Person? = handles(UNSHOWN).firstOrNull { handle -> handle.matches(HANDLE) && !closed(handle) && handle !in handles(UNFINISHED) && all.none { it.handle == handle } }?.let(::Person)

    /** A value of another kind than expected is not read as nothing. */
    private fun handles(name: String): Set<String> = try { store.getStringSet(name, null).orEmpty() } catch (_: ClassCastException) { unread = true; emptySet() }
    private fun word(name: String): String? = try { store.getString(name, null) } catch (_: ClassCastException) { null }

    fun fresh(): Person = Person(ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) })

    fun privateGuest() = fresh().copy(name = "Incognito", privateViewing = true)

    /**
     * The browser profile that public chats are read in. Google's sign-in never opens there, so it holds nobody's
     * session. Null when the phone did not write it down, because then nothing would know of it later, and while the
     * accounts cannot be read, because then nobody can say that this is not one of theirs.
     */
    fun reader(): String? = if (unread) null else word(READER)?.takeIf { it.matches(HANDLE) && !taken(it) } ?: fresh().handle.takeIf { store.edit().putString(READER, it).commit() }

    private fun taken(handle: String) = rows.any { it.handle == handle } || all.any { it.handle == handle } || (SHUT + OLD_UNSHOWN + UNSHOWN + UNFINISHED).any { handle in handles(it) }

    /** Kept from the moment the site opens for it, so that a stopped app never leaves a session nobody knows of. */
    fun started(person: Person): Boolean {
        val kind = if (person.privateViewing) INCOGNITO else UNSHOWN
        return store.edit().putStringSet(kind, handles(kind) + person.handle).commit()
    }

    /** Written down before Google's page opens in it. From then on it is not taken for an unused one. */
    fun shown(person: Person): Boolean {
        val handle = person.handle
        if (unread || closed(handle)) return false
        if (handle.isEmpty() || all.any { it.handle == handle } || handle in handles(UNFINISHED)) return true
        return store.edit().putStringSet(UNFINISHED, handles(UNFINISHED) + handle).putStringSet(UNSHOWN, handles(UNSHOWN) - handle).commit().also { unfinished = begun() }
    }

    /** False when the phone did not write it down. Its things may not open then, because the next start would not know it. */
    fun keep(person: Person): Boolean {
        if (closed(person.handle)) return false
        return write(if (all.any { it.handle == person.handle }) all.map { if (it.handle == person.handle) person else it } else all + person) { settled(person.handle) }.also { unfinished = begun() }
    }

    /** False when the phone did not write it down. The account then stays in the list. */
    fun remove(person: Person): Boolean = write(all.filter { it.handle != person.handle }) {
        settled(person.handle).putStringSet(REMOVED, handles(REMOVED) + person.handle)
        // Nobody was chosen in its place, so the person is asked.
        if (word("current") == person.handle) remove("current")
    }.also { unfinished = begun() }

    private fun SharedPreferences.Editor.settled(handle: String) = apply { for (kind in listOf(UNFINISHED, UNSHOWN)) putStringSet(kind, handles(kind) - handle) }

    fun move(person: Person, by: Int): Boolean {
        val at = all.indexOfFirst { it.handle == person.handle }
        if (at < 0 || at + by !in all.indices) return false
        val next = all.toMutableList()
        next.add(at + by, next.removeAt(at))
        return write(next)
    }

    /** Its profile and everything the app kept for it are gone. */
    fun erased(handle: String) = store.edit().putStringSet(REMOVED, handles(REMOVED) - handle).commit()

    /** The new list has to be readable again before it takes the place of the one that is there. */
    private fun write(next: List<Person>, also: SharedPreferences.Editor.() -> Unit = {}): Boolean {
        if (unread) return false
        val text = JSONArray((next + clashing).map { args("handle" to it.handle, "name" to it.name, "detail" to it.detail, "avatar" to it.avatar, "owner" to it.owner) }).toString()
        val sealed = runCatching { vault.lock(text).takeIf { vault.unlock(it) == text } }.getOrNull() ?: return false
        return store.edit().putString("all", sealed).apply(also).commit().also { if (it) all = next }
    }

    /** One entry that makes no sense is as bad as none, because the next write would drop it. An empty text is only a new list when nothing else is there. */
    private fun read(): List<Person> = try {
        val stored = store.getString("all", null)
        if (stored == null || stored.isEmpty() && store.all.size == 1) emptyList()
        else {
            plain = stored.startsWith("[")
            val rows = JSONArray(if (plain) stored else vault.unlock(stored)!!)
            List(rows.length()) { at ->
                val it = rows.getJSONObject(at)
                Person(it.getString("handle").also { handle -> require(handle.matches(HANDLE)) }, it.optString("name").takeIf { name -> name != "New account" }.orEmpty(), it.optString("detail"), it.optString("avatar"), owner = it.optString("owner"))
            }.also { all -> require(all.distinctBy { it.handle }.size == all.size) }
        }
    } catch (_: Exception) { unread = true; emptyList() }

    // The names carry the version of what they mean, so a mark that another build left is never taken for one of these.
    private companion object {
        /** Made for a sign-in, but Google's page never opened in it. */
        const val UNSHOWN = "unshown 2"
        const val REMOVED = "removed 2"
        const val INCOGNITO = "incognito 2"
        /** Google's page was open in these, so somebody may have signed in. */
        const val UNFINISHED = "unfinished 2"
        const val READER = "chat reader 1"
        const val OLD_UNSHOWN = "unshown"
        /** The last four are of earlier builds. "gone" stood for removed accounts, Incognito and new sign-ins alike, and one build moved all of it to "unfinished". */
        val SHUT = listOf(REMOVED, INCOGNITO, "removed", "incognito", "gone", "unfinished")
        val HANDLE = Regex("[0-9a-f]{32}")
    }
}
