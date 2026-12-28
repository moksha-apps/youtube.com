package applet

import android.content.Context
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
    /** The list is there but could not be opened. Writing now would lose it, so nothing is written until the next start. */
    private var unread = false
    var all by mutableStateOf(read())
        private set
    /** The first builds wrote the list down as it is. */
    init { if (plain != null) write(all) }
    var current: Person
        get() = all.find { it.handle == store.getString("current", "") } ?: Person.GUEST
        set(value) = store.edit().putString("current", value.handle).apply()

    // Kinds of profiles that are not in the list. The browser lets go of one only before it is first used, so
    // everything that may be erased waits for the next start. Their names carry the version of what they mean, so a
    // mark that another build left is never taken for one of these.
    /** Made for a sign-in, but Google's page never opened in it. */
    private val unshown get() = handles(UNSHOWN)
    /** The person asked for these to go. */
    private val removed get() = handles(REMOVED)
    /** Incognito, which says that it goes at the next start. */
    private val incognito get() = handles(INCOGNITO)
    /** Google's page was open in these. Somebody may have signed in, so only the person can say that they may go. */
    var unfinished by mutableStateOf(store.getStringSet("unfinished", emptySet()).orEmpty().toList().map(::left))
        private set
    /** What an earlier build marked in its own way. That may have meant something else, so nothing happens to these before the person decides. */
    var older by mutableStateOf(earlier())
        private set
    private fun earlier() = (OLDER.flatMap(::handles).toSet() - all.map { it.handle }.toSet() - unfinished.map { it.handle }.toSet() - unshown - removed - incognito).map { Person(it, "From an earlier version") }

    private fun handles(name: String) = store.getStringSet(name, emptySet()).orEmpty()
    private fun left(handle: String) = Person(handle, "Unfinished sign-in")

    /** What the next start may erase. An account in the list is never part of it. */
    val gone: Set<String> get() = (unshown + removed + incognito) - all.map { it.handle }.toSet() - unfinished.map { it.handle }.toSet()

    fun fresh(): Person = Person(ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) })

    fun privateGuest() = fresh().copy(name = "Incognito", privateViewing = true)

    /**
     * The browser profile that public chats are read in. Google's sign-in never opens there, so it holds nobody's
     * session. Null when the phone did not write it down, because then nothing would know of it later.
     */
    fun reader(): String? = store.getString(READER, null) ?: fresh().handle.takeIf { store.edit().putString(READER, it).commit() }

    /** Kept from the moment the site opens for it, so that a stopped app never leaves a session nobody knows of. */
    fun started(person: Person): Boolean {
        val kind = if (person.privateViewing) INCOGNITO else UNSHOWN
        return store.edit().putStringSet(kind, handles(kind) + person.handle).commit()
    }

    /** Written down before Google's page opens in it. From then on nothing erases it but the person. */
    fun shown(person: Person): Boolean {
        val handle = person.handle
        if (handle.isEmpty() || all.any { it.handle == handle } || unfinished.any { it.handle == handle }) return true
        return pending(unfinished + left(handle)) { putStringSet(UNSHOWN, unshown - handle).forgetOlder(handle) }
    }

    private fun pending(next: List<Person>, also: android.content.SharedPreferences.Editor.() -> Unit = {}) =
        store.edit().putStringSet("unfinished", next.map { it.handle }.toSet()).apply(also).commit().also { if (it) { unfinished = next; older = earlier() } }

    /** False when the phone did not write it down. Its things may not open then, because the next start would not know it. */
    fun keep(person: Person): Boolean {
        val rest = unfinished.filter { it.handle != person.handle }
        return write(if (all.any { it.handle == person.handle }) all.map { if (it.handle == person.handle) person else it } else all + person) {
            putStringSet("unfinished", rest.map { it.handle }.toSet())
            for (kind in KINDS) putStringSet(kind, handles(kind) - person.handle)
            forgetOlder(person.handle)
        }.also { if (it) { unfinished = rest; older = earlier() } }
    }

    /** False when the phone did not write it down. The account then stays in the list. */
    fun remove(person: Person): Boolean {
        val rest = unfinished.filter { it.handle != person.handle }
        return write(all.filter { it.handle != person.handle }) {
            putStringSet("unfinished", rest.map { it.handle }.toSet()).putStringSet(REMOVED, removed + person.handle).forgetOlder(person.handle)
        }.also { if (it) { unfinished = rest; older = earlier() } }
    }

    private fun android.content.SharedPreferences.Editor.forgetOlder(handle: String) = apply { for (kind in OLDER) putStringSet(kind, handles(kind) - handle) }

    fun move(person: Person, by: Int): Boolean {
        val at = all.indexOfFirst { it.handle == person.handle }
        if (at < 0 || at + by !in all.indices) return false
        val next = all.toMutableList()
        next.add(at + by, next.removeAt(at))
        return write(next)
    }

    fun erased(handle: String) = store.edit().apply { for (kind in KINDS) putStringSet(kind, handles(kind) - handle) }.commit()

    private fun write(next: List<Person>, also: android.content.SharedPreferences.Editor.() -> Unit = {}): Boolean {
        if (unread) return false
        val rows = JSONArray(next.map { args("handle" to it.handle, "name" to it.name, "detail" to it.detail, "avatar" to it.avatar, "owner" to it.owner) })
        val sealed = runCatching { vault.lock(rows.toString()) }.getOrNull() ?: return false
        return store.edit().putString("all", sealed).apply(also).commit().also { if (it) all = next }
    }

    private companion object {
        const val UNSHOWN = "unshown 2"
        const val REMOVED = "removed 2"
        const val INCOGNITO = "incognito 2"
        const val READER = "chat reader 1"
        val KINDS = listOf(UNSHOWN, REMOVED, INCOGNITO)
        /** The names of earlier builds. */
        val OLDER = listOf("unshown", "removed", "incognito", "gone")
    }

    private val plain get() = store.getString("all", "")?.takeIf { it.startsWith("[") }
    private fun read(): List<Person> = runCatching { JSONArray(plain ?: runCatching { vault.unlock(store.getString("all", "")) }.onFailure { unread = true }.getOrNull() ?: "[]").objects() }.getOrDefault(emptyList<JSONObject>())
        .map { Person(it.getString("handle"), it.optString("name"), it.optString("detail"), it.optString("avatar"), owner = it.optString("owner")).let { one -> if (one.name == "New account") one.copy(name = "") else one } }
}
