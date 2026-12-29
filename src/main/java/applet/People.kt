package applet

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONTokener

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
class People(context: Context, private val owners: () -> Map<String, *>) {
    private val store = context.getSharedPreferences("people", Context.MODE_PRIVATE)
    private val vault = Vault.notes(context)
    /**
     * Something here can't be read or doesn't fit together. Any write could lose the last word about somebody's profile,
     * so all of it stays as it is. No account opens then, and nobody can be added.
     */
    var unread by mutableStateOf(false)
        private set
    /**
     * What was marked before this start as removed, as Incognito, or in a way that nobody can tell apart from those. It
     * never opens again and is not shown as anybody's. Its data and its marks stay as they are.
     */
    private val shut: Set<String>
    private val rows: List<Person>
    /** In the list and marked as well, so nobody can say what it is. It does not open, and it stays in what is written. */
    private val clashing: List<Person>
    var all by mutableStateOf(emptyList<Person>())
        private set
    init {
        val found = sound()
        unread = found == null
        rows = found.orEmpty()
        shut = SHUT.flatMap(::handles).toSet()
        clashing = rows.filter { it.handle in shut }
        all = rows - clashing.toSet()
        // The first builds wrote the list down as it is.
        if (word("all")?.startsWith("[") == true) write(all)
    }

    /**
     * The list, or null when anything about the accounts is of the wrong kind or names a profile that nothing else
     * explains. The choice, the marks and the owners that the app keeps elsewhere count as much as the list does.
     */
    private fun sound(): List<Person>? = try {
        val kept = store.all
        for (name in MARKS) kept[name]?.let { set -> require(set is Set<*> && set.all { it is String && it.matches(HANDLE) }) }
        val list = kept["all"]
        // An empty text is only a new list when nothing else is there.
        val found = if (list == null || list == "" && kept.size == 1) emptyList() else rows(list as String)
        val current = kept["current"]
        require(current == null || current == "" || found.any { it.handle == current })
        val known = found.map { it.handle } + MARKS.flatMap(::handles) + ""
        for ((name, value) in owners()) if (name.startsWith(OWNERS)) require(value is Set<*> && name.removePrefix(OWNERS) in known)
        found
    } catch (_: Exception) { null }

    /** Every change goes through here, once everything that is there has been found sound again. */
    private fun edit(): SharedPreferences.Editor? {
        if (!unread && sound() == null) { unread = true; all = emptyList() }
        return if (unread) null else store.edit()
    }

    /** Who was chosen, also a guest. Null when nobody was, or when that can't be read or is not in the list: then the person is asked. */
    val chosen: Person? get() {
        val handle = if (unread) null else word("current")
        return if (handle == null || handle.isEmpty()) handle?.let { Person.GUEST } else all.find { it.handle == handle }
    }
    fun choose(person: Person) { edit()?.putString("current", person.handle)?.apply() }

    /** The one sign-in that Google's page was opened for and that did not end. With more than one, or with another mark on it, nobody can say whose it is. */
    var unfinished by mutableStateOf(begun())
        private set
    private fun begun(): Person? = handles(UNFINISHED).singleOrNull()?.takeIf { it.matches(HANDLE) && !closed(it) && it !in handles(UNSHOWN) && all.none { one -> one.handle == it } }?.let { Person(it, "Unfinished sign-in") }

    /** Whether there is saved data that belongs to none of the accounts here, as far as anybody can tell. */
    val leftover get() = shut.isNotEmpty() || handles(OLD_UNSHOWN).isNotEmpty() || unfinished == null && handles(UNFINISHED).isNotEmpty()

    /** Whether a mark keeps this profile from ever opening again. */
    fun closed(handle: String) = handle in shut || handle in handles(REMOVED)

    /** A profile that was made for a sign-in, but Google's page never opened in it. It serves the next one. */
    fun spare(): Person? = if (unread) null else handles(UNSHOWN).firstOrNull { handle -> handle.matches(HANDLE) && !closed(handle) && handle !in handles(UNFINISHED) && all.none { it.handle == handle } }?.let(::Person)

    /** A value of another kind than expected is not read as nothing. [sound] has refused it before. */
    private fun handles(name: String): Set<String> = try { store.getStringSet(name, null).orEmpty() } catch (_: ClassCastException) { emptySet() }
    private fun word(name: String): String? = try { store.getString(name, null) } catch (_: ClassCastException) { null }

    fun fresh(): Person = Person(ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) })

    fun privateGuest() = fresh().copy(name = "Incognito", privateViewing = true)

    /**
     * The browser profile that public chats are read in. Google's sign-in never opens there, so it holds nobody's
     * session. Null when the phone did not write it down, because then nothing would know of it later, and while the
     * accounts cannot be read, because then nobody can say that this is not one of theirs. One that is there and can't
     * be used is not replaced either, since its name is all that is known of its profile.
     */
    fun reader(): String? {
        if (unread) return null
        if (store.contains(READER)) return word(READER)?.takeIf { it.matches(HANDLE) && !taken(it) }
        return fresh().handle.takeIf { edit()?.putString(READER, it)?.commit() == true }
    }

    private fun taken(handle: String) = rows.any { it.handle == handle } || all.any { it.handle == handle } || MARKS.any { handle in handles(it) }

    /** Kept from the moment the site opens for it, so that a stopped app never leaves a session nobody knows of. */
    fun started(person: Person): Boolean {
        val kind = if (person.privateViewing) INCOGNITO else UNSHOWN
        return edit()?.putStringSet(kind, handles(kind) + person.handle)?.commit() == true
    }

    /** Written down before Google's page opens in it. From then on it is not taken for an unused one. */
    fun shown(person: Person): Boolean {
        val handle = person.handle
        if (unread || closed(handle)) return false
        if (handle.isEmpty() || all.any { it.handle == handle } || handle in handles(UNFINISHED)) return true
        val edit = edit() ?: return false
        return edit.putStringSet(UNFINISHED, handles(UNFINISHED) + handle).putStringSet(UNSHOWN, handles(UNSHOWN) - handle).commit().also { unfinished = begun() }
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
    fun erased(handle: String) = edit()?.putStringSet(REMOVED, handles(REMOVED) - handle)?.commit() == true

    /** The new list has to be readable again before it takes the place of the one that is there. */
    private fun write(next: List<Person>, also: SharedPreferences.Editor.() -> Unit = {}): Boolean {
        val edit = edit() ?: return false
        val text = JSONArray((next + clashing).map { args("handle" to it.handle, "name" to it.name, "detail" to it.detail, "avatar" to it.avatar, "owner" to it.owner) }).toString()
        val sealed = runCatching { vault.lock(text).takeIf { vault.unlock(it) == text } }.getOrNull() ?: return false
        return edit.putString("all", sealed).apply(also).commit().also { if (it) all = next }
    }

    /** One entry that makes no sense is as bad as none, because the next write would drop it. The first builds did not write every field. */
    private fun rows(stored: String): List<Person> {
        val text = JSONTokener(if (stored.startsWith("[")) stored else vault.unlock(stored)!!)
        val rows = text.nextValue() as JSONArray
        // A list that is damaged after its first rows still begins like a whole one.
        require(text.nextClean() == '\u0000')
        return List(rows.length()) { at ->
            val row = rows.getJSONObject(at)
            require(row.keys().asSequence().all { it in FIELDS && row.get(it) is String })
            Person(row.getString("handle").also { require(it.matches(HANDLE)) }, row.optString("name").takeIf { it != "New account" }.orEmpty(), row.optString("detail"), row.optString("avatar"), owner = row.optString("owner"))
        }.also { all -> require(all.distinctBy { it.handle }.size == all.size) }
    }

    // The names carry the version of what they mean, so a mark that another build left is never taken for one of these.
    companion object {
        /** Made for a sign-in, but Google's page never opened in it. */
        private const val UNSHOWN = "unshown 2"
        private const val REMOVED = "removed 2"
        private const val INCOGNITO = "incognito 2"
        /** Google's page was open in these, so somebody may have signed in. */
        private const val UNFINISHED = "unfinished 2"
        private const val READER = "chat reader 1"
        private const val OLD_UNSHOWN = "unshown"
        /** The last four are of earlier builds. "gone" stood for removed accounts, Incognito and new sign-ins alike, and one build moved all of it to "unfinished". */
        private val SHUT = listOf(REMOVED, INCOGNITO, "removed", "incognito", "gone", "unfinished")
        private val MARKS = SHUT + OLD_UNSHOWN + UNSHOWN + UNFINISHED
        private val FIELDS = setOf("handle", "name", "detail", "avatar", "owner")
        /** What the app calls the channels that were ever used in a profile, followed by its handle. */
        const val OWNERS = "owners "
        private val HANDLE = Regex("[0-9a-f]{32}")
    }
}
