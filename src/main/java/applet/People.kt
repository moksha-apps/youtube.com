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

/** What a mark that was left on this phone says about a browser profile that is not in the list. */
enum class Past {
    /** The person removed this account. It never opens again. */
    REMOVED,
    /** It was used for Incognito. It never opens again and is nobody's account. */
    PRIVATE,
    /** One mark stood for removed accounts, Incognito and new sign-ins alike, so nobody can tell. It never opens again. */
    UNSURE,
    /** Made for a sign-in, but Google's page never opened in it. */
    BEGUN,
}

@Immutable data class Leftover(val person: Person, val past: Past)

/** The accounts on this phone and which one is in use. Signing in stays with Google: no password or token comes here. */
class People(context: Context) {
    private val store = context.getSharedPreferences("people", Context.MODE_PRIVATE)
    private val vault = Vault.notes(context)
    /** The list is there but could not be read. Writing now would lose it, so it stays as it is and nobody can be added. */
    var unread = false
        private set
    var all by mutableStateOf(read())
        private set
    /** The first builds wrote the list down as it is. */
    init { if (plain != null) write(all) }
    var current: Person
        get() = all.find { it.handle == chosen } ?: Person.GUEST
        set(value) { if (!unread) store.edit().putString("current", value.handle).apply() }

    /** Null when nothing usable was written down. */
    private val chosen get() = runCatching { store.getString("current", null) }.getOrNull()
    /** The account used last is not in the list, so a guest watches until the person chooses. */
    val strayed get() = !unread && all.isNotEmpty() && chosen.let { at -> at == null || at.isNotEmpty() && all.none { it.handle == at } }

    // Kinds of profiles that are not in the list. A mark alone never erases anything: the person asks for that, and
    // after a restart is asked again. The browser lets go of a profile only while this process has not used it. The
    // names carry the version of what they mean, so a mark that another build left is never taken for one of these.
    /** Made for a sign-in, but Google's page never opened in it. */
    private val unshown get() = handles(UNSHOWN)
    /** The person asked for these to go. */
    private val removed get() = handles(REMOVED)
    /** Incognito. It is never an account. */
    private val incognito get() = handles(INCOGNITO)
    /** Google's page was open in these. Somebody may have signed in, so only the person can say that they may go. */
    var unfinished by mutableStateOf(handles(UNFINISHED).map(::left))
        private set
    /** What this process marked itself. It was asked for just now, so it is not asked about before the next start. */
    private val recent = HashSet<String>()
    /** What was marked before this start, each kind apart. Nothing happens to these before the person decides, and only [Past.BEGUN] may still open. */
    var older by mutableStateOf(earlier())
        private set
    private fun earlier(): List<Leftover> {
        val settled = all.map { it.handle }.toSet() + unfinished.map { it.handle } + unshown + recent
        return MARKS.flatMap { (name, past) -> handles(name).map { it to past } }.distinctBy { it.first }.filter { it.first !in settled }
            .map { (handle, past) -> Leftover(Person(handle, privateViewing = past == Past.PRIVATE), past) }
    }

    /** Whether a mark keeps this profile from ever opening again. */
    fun closed(handle: String) = handle in removed || older.any { it.person.handle == handle && it.past != Past.BEGUN }

    /** A profile that was made for a sign-in, but Google's page never opened in it. It serves the next one. */
    fun spare(): Person? = unshown.firstOrNull { handle -> !closed(handle) && all.none { it.handle == handle } && unfinished.none { it.handle == handle } }?.let(::Person)

    private fun handles(name: String) = store.getStringSet(name, emptySet()).orEmpty()
    private fun left(handle: String) = Person(handle, "Unfinished sign-in")

    fun fresh(): Person = Person(ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) })

    fun privateGuest() = fresh().copy(name = "Incognito", privateViewing = true)

    /**
     * The browser profile that public chats are read in. Google's sign-in never opens there, so it holds nobody's
     * session. Null when the phone did not write it down, because then nothing would know of it later, and while the
     * accounts cannot be read, because then nobody can say that this is not one of theirs.
     */
    fun reader(): String? = if (unread) null else store.getString(READER, null)?.takeIf { it.isNotEmpty() && !taken(it) } ?: fresh().handle.takeIf { store.edit().putString(READER, it).commit() }

    private fun taken(handle: String) = all.any { it.handle == handle } || unfinished.any { it.handle == handle } || older.any { it.person.handle == handle } || KINDS.any { handle in handles(it) }

    /** Kept from the moment the site opens for it, so that a stopped app never leaves a session nobody knows of. */
    fun started(person: Person): Boolean {
        val kind = if (person.privateViewing) INCOGNITO else UNSHOWN
        recent += person.handle
        return store.edit().putStringSet(kind, handles(kind) + person.handle).commit()
    }

    /** Written down before Google's page opens in it. From then on nothing erases it but the person. */
    fun shown(person: Person): Boolean {
        val handle = person.handle
        if (unread || closed(handle)) return false
        if (handle.isEmpty() || all.any { it.handle == handle } || unfinished.any { it.handle == handle }) return true
        return pending(unfinished + left(handle)) { putStringSet(UNSHOWN, unshown - handle).forgetOlder(handle) }
    }

    private fun pending(next: List<Person>, also: android.content.SharedPreferences.Editor.() -> Unit = {}) =
        store.edit().putStringSet(UNFINISHED, next.map { it.handle }.toSet()).apply(also).commit().also { if (it) { unfinished = next; older = earlier() } }

    /** False when the phone did not write it down. Its things may not open then, because the next start would not know it. */
    fun keep(person: Person): Boolean {
        if (closed(person.handle)) return false
        val rest = unfinished.filter { it.handle != person.handle }
        return write(if (all.any { it.handle == person.handle }) all.map { if (it.handle == person.handle) person else it } else all + person) {
            putStringSet(UNFINISHED, rest.map { it.handle }.toSet())
            for (kind in KINDS) putStringSet(kind, handles(kind) - person.handle)
            forgetOlder(person.handle)
        }.also { if (it) { unfinished = rest; older = earlier() } }
    }

    /** False when the phone did not write it down. The account then stays in the list. */
    fun remove(person: Person): Boolean {
        val rest = unfinished.filter { it.handle != person.handle }
        recent += person.handle
        return write(all.filter { it.handle != person.handle }) {
            putStringSet(UNFINISHED, rest.map { it.handle }.toSet()).putStringSet(REMOVED, removed + person.handle).putStringSet(UNSHOWN, unshown - person.handle).putStringSet(INCOGNITO, incognito - person.handle).forgetOlder(person.handle)
            if (chosen == person.handle) putString("current", "")
        }.also { if (it) { unfinished = rest; older = earlier() } else recent -= person.handle }
    }

    private fun android.content.SharedPreferences.Editor.forgetOlder(handle: String) = apply { for (kind in OLDER.keys) putStringSet(kind, handles(kind) - handle) }

    fun move(person: Person, by: Int): Boolean {
        val at = all.indexOfFirst { it.handle == person.handle }
        if (at < 0 || at + by !in all.indices) return false
        val next = all.toMutableList()
        next.add(at + by, next.removeAt(at))
        return write(next)
    }

    /** Its profile and everything the app kept for it are gone. */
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
        const val UNFINISHED = "unfinished 2"
        const val READER = "chat reader 1"
        val KINDS = listOf(UNSHOWN, REMOVED, INCOGNITO)
        /**
         * The names of earlier builds. The strictest meaning comes first and wins. One build moved everything from
         * "gone" to "unfinished", so that says no more than "gone" does.
         */
        val OLDER = linkedMapOf("removed" to Past.REMOVED, "incognito" to Past.PRIVATE, "gone" to Past.UNSURE, "unfinished" to Past.UNSURE, "unshown" to Past.BEGUN)
        val MARKS = listOf(REMOVED to Past.REMOVED, INCOGNITO to Past.PRIVATE) + OLDER.toList()
    }

    private val plain get() = store.getString("all", "")?.takeIf { it.startsWith("[") }
    /** One entry that makes no sense is as bad as none, because the next write would drop it. */
    private fun read(): List<Person> {
        val stored = runCatching { store.getString("all", "") }.getOrNull()
        if (stored != null && stored.isEmpty()) return emptyList()
        return runCatching {
            val rows = JSONArray(plain ?: vault.unlock(stored)!!)
            List(rows.length()) { at ->
                val it = rows.getJSONObject(at)
                Person(it.getString("handle").also { handle -> require(handle.isNotEmpty()) }, it.optString("name").takeIf { name -> name != "New account" }.orEmpty(), it.optString("detail"), it.optString("avatar"), owner = it.optString("owner"))
            }
        }.getOrElse { unread = true; emptyList() }
    }
}
