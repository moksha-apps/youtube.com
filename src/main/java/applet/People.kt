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
    init { if (plain != null) write(all, gone) }
    var current: Person
        get() = all.find { it.handle == store.getString("current", "") } ?: Person.GUEST
        set(value) = store.edit().putString("current", value.handle).apply()

    /** Profiles that nobody uses any more. The browser lets go of one only before it is first used, so they wait for the next start. */
    val gone: Set<String> get() = store.getStringSet("gone", emptySet()).orEmpty()

    fun fresh(): Person = Person(ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) })

    fun privateGuest() = fresh().copy(name = "Incognito", privateViewing = true)

    /** Kept from the moment the site opens for it, so that a stopped app never leaves a session nobody knows of. */
    fun started(person: Person) = store.edit().putStringSet("gone", gone + person.handle).commit()

    fun keep(person: Person) =
        write(if (all.any { it.handle == person.handle }) all.map { if (it.handle == person.handle) person else it } else all + person, gone - person.handle)

    /** False when the phone did not write it down. The account then stays in the list. */
    fun remove(person: Person) = write(all.filter { it.handle != person.handle }, gone + person.handle)

    fun move(person: Person, by: Int): Boolean {
        val at = all.indexOfFirst { it.handle == person.handle }
        if (at < 0 || at + by !in all.indices) return false
        val next = all.toMutableList()
        next.add(at + by, next.removeAt(at))
        return write(next, gone)
    }

    fun erased(handle: String) = store.edit().putStringSet("gone", gone - handle).commit()

    private fun write(next: List<Person>, unused: Set<String>): Boolean {
        if (unread) return false
        val rows = JSONArray(next.map { args("handle" to it.handle, "name" to it.name, "detail" to it.detail, "avatar" to it.avatar, "owner" to it.owner) })
        val sealed = runCatching { vault.lock(rows.toString()) }.getOrNull() ?: return false
        return store.edit().putString("all", sealed).putStringSet("gone", unused).commit().also { if (it) all = next }
    }

    private val plain get() = store.getString("all", "")?.takeIf { it.startsWith("[") }
    private fun read(): List<Person> = runCatching { JSONArray(plain ?: runCatching { vault.unlock(store.getString("all", "")) }.onFailure { unread = true }.getOrNull() ?: "[]").objects() }.getOrDefault(emptyList<JSONObject>())
        .map { Person(it.getString("handle"), it.optString("name"), it.optString("detail"), it.optString("avatar"), owner = it.optString("owner")).let { one -> if (one.name == "New account") one.copy(name = "") else one } }
}
