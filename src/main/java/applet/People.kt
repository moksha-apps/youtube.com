package applet

import android.content.Context
import android.content.SharedPreferences
import android.util.JsonReader
import android.util.JsonToken
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.StringReader
import java.security.SecureRandom
import org.json.JSONArray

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

/** What everything on this phone together says about one browser profile. */
private enum class Standing {
    /** In the list, and nothing speaks against it. */
    ACCOUNT,
    /** Made for a sign-in, but Google's page never opened in it. */
    UNUSED,
    /** Google's page was open in it, so somebody may have signed in. */
    UNFINISHED,
    /** Removed, of Incognito, or marked by an earlier build in a way that nobody can tell apart from those. */
    SHUT,
    /** What is written down about it does not fit together. */
    DOUBT,
}

/** The accounts on this phone and which one is in use. Signing in stays with Google: no password or token comes here. */
class People(private val context: Context, private val shut: () -> Boolean, private val owners: () -> Map<String, *>) {
    private val opened = { Stores.open(context, Stores.PEOPLE) }
    private var store = opened()
    /**
     * An older list took the place of a newer one, and nobody has picked since. Who that list names doesn't open by
     * itself, also at later starts. A window that opens after a change got lost asks too, since a pick made before it
     * could not be saved.
     */
    var asks by mutableStateOf(Stores.asks(context) || Stores.lost)
        private set
    private val vault = Vault.notes(context)
    /** The list itself can't be read, so nobody can say which accounts there are. No account opens then. */
    var unread by mutableStateOf(false)
        private set
    /**
     * Something about the accounts can't be explained, until the applet starts again. Any write could take away the last
     * word about somebody's profile, so everything stays as it is. The accounts that nothing speaks against still open.
     */
    val frozen get() = failed || doubtful
    private var doubtful by mutableStateOf(false)
    /** The accounts can be read, but the phone takes no change because a spare copy is damaged. Reading again may help. */
    var fixed by mutableStateOf(false)
        private set
    /**
     * The phone did not take a change. The preferences show it from then on all the same, so they are not looked at any
     * more. Everything counts as it was found before, and nothing is changed or erased until a new process reads the disk.
     * Closing the window is not enough for that, so this holds for every window of the process.
     */
    val failed get() = Stores.lost
    /** What was in the file when it was looked at last. */
    private var seen = emptyMap<String, Any?>()
    /** The person can go back to the list as it was saved before the damage. */
    val back get() = store.let { it is Fixed && it.back }
    private var standing by mutableStateOf(emptyMap<String, Standing>())
    /** The rows as they are written down. */
    private var saved by mutableStateOf(emptyList<Person>())
    /** What YouTube said about the open accounts since the start. It is written down only when the person changes something about the accounts. */
    private var heard by mutableStateOf(emptyMap<String, Heard>())
    /** The accounts as every list shows them, with the newest name and picture. */
    val all get() = saved.map { row -> heard[row.handle]?.over(row) ?: row }
    /** The one sign-in that Google's page was opened for and that did not end. With more than one nobody can say whose it is. */
    var unfinished by mutableStateOf<Person?>(null)
        private set
    /** Who was picked while nothing can be written down. It counts until the applet stops, and what is saved stays as it is. */
    private var picked by mutableStateOf<String?>(null)
    /** The Incognito profiles of this start. Those of an earlier one never open again. */
    private val fleeting = HashSet<String>()

    // The first builds wrote the list down as it is. It stays like that until the person changes something about it.
    init { look(first = true) }

    /** What a channel's own page said about it. [sole] when no other channel was ever open in this profile, so a row without a channel is about this one. */
    private class Heard(val said: Person, val sole: Boolean) {
        private fun same(row: Person) = row.owner == said.owner || row.owner.isEmpty() && (sole || row.name.isEmpty() || row.name == said.name)
        private fun joined(row: Person) = row.copy(name = said.name.ifEmpty { row.name }, detail = said.detail.ifEmpty { row.detail }, avatar = said.avatar.ifEmpty { row.avatar }, owner = said.owner)
        fun over(row: Person) = if (same(row)) joined(row) else said
        /** What may be written down. A header with something missing never takes away what is known of another channel. */
        fun kept(row: Person) = if (same(row)) joined(row) else if (said.name.isNotEmpty() && said.detail.isNotEmpty() && said.avatar.isNotEmpty()) said else row
        fun then(next: Person, sole: Boolean) = Heard(if (next.owner == said.owner) joined(next).let { it.copy(name = next.name.ifEmpty { it.name }, detail = next.detail.ifEmpty { it.detail }, avatar = next.avatar.ifEmpty { it.avatar }) } else next, sole)
    }

    /** The [sound] rows of the list, and the handles that a damaged or repeated row names. Those stay reserved. [whole] when there was nothing else. */
    private class Listed(val sound: List<Person>, val disputed: Set<String>, val whole: Boolean)

    /** The list as it was read last. The same text says the same, and opening it again takes the phone's key store each time. */
    private var text0: String? = null
    private var read0: Listed? = null

    /** What was found: the rows of the list, what each profile is, and whether all that could be explained. */
    private class Found(val rows: List<Person>, val standing: Map<String, Standing>, val whole: Boolean)

    /**
     * The one place that says what a profile is, from the list, the choice, the marks and the channels that were used in
     * it. Whatever contradicts something else is in doubt, and stays that for whoever asks. Null when the list can't be read.
     */
    private fun classify(): Found? {
        // Reading either file can fail as a whole, and that is damage like any other.
        val (kept, visited) = try { store.all.also { seen = it } to owners() } catch (_: Exception) { return null }
        val list = try {
            when (val text = kept["all"]) {
                null -> NOBODY
                // An empty text is only a new list when nothing else is there.
                "" -> if (kept.size == 1) NOBODY else return null
                else -> (text as String).let { if (it == text0) read0!! else rows(it).also { list -> text0 = it; read0 = list } }
            }
        } catch (_: Exception) { return null }
        val rows = list.sound
        var whole = list.whole
        // A mark that can't be read may name any profile, so none of them can be told to be free of it.
        var unknown = false
        val marks = (NOW + BEFORE).associateWith { name -> when (val set = kept[name]) { null -> emptySet(); is Set<*> -> set.map { "$it" }.toSet(); else -> { whole = false; unknown = true; emptySet() } } }
        /** The channels that were used in each profile, or null when that can't be read. */
        val used = visited.filterKeys { it.startsWith(OWNERS) }.entries.associate { (name, value) ->
            name.removePrefix(OWNERS) to (value as? Set<*>)?.takeIf { set -> set.all { it is String && it.matches(OWNER) } }?.map { "$it" }
        }
        if (marks.values.any { "" in it }) whole = false
        // The guest has no row, and any channel may have been open there.
        if ("" in used && used[""] == null) whole = false
        val current = when (val word = kept["current"]) { null -> ""; is String -> word; else -> { whole = false; "" } }
        val reader = kept[READER]
        val listed = rows.associateBy { it.handle }
        val standing = (listed.keys + list.disputed + marks.values.flatten() + used.keys + current - "").associateWith { handle ->
            val row = listed[handle]
            val now = NOW.filter { handle in marks.getValue(it) }
            val before = BEFORE.any { handle in marks.getValue(it) }
            val channels = used[handle]
            when {
                unknown || handle in list.disputed || !handle.matches(HANDLE) || handle in used && channels == null || handle == reader -> Standing.DOUBT
                row != null -> if (now.isEmpty() && !before && (row.owner.isEmpty() || row.owner.matches(OWNER)) && (row.owner.isEmpty() || channels.isNullOrEmpty() || row.owner in channels)) Standing.ACCOUNT else Standing.DOUBT
                // Nothing chooses a profile before it is in the list, or after it has left it.
                handle == current || now.size + (if (before) 1 else 0) != 1 -> Standing.DOUBT
                before -> Standing.SHUT
                now.single() == UNSHOWN -> if (channels.isNullOrEmpty()) Standing.UNUSED else Standing.DOUBT
                // A channel is written down a moment before its account is.
                now.single() == UNFINISHED -> Standing.UNFINISHED
                else -> Standing.SHUT
            }
        }
        return Found(rows, standing, whole)
    }

    /** Reads everything again. What can't be explained once keeps all of it from being changed. */
    private fun look(first: Boolean = false) {
        if (failed && !first) return
        val found = if (unread) null else classify()
        if (found == null) unread = true
        fixed = found != null && !failed && (store is Fixed || shut())
        if (found == null || fixed || !found.whole || found.standing.containsValue(Standing.DOUBT)) doubtful = true
        standing = found?.standing.orEmpty()
        saved = found?.rows.orEmpty().filter { standing[it.handle] == Standing.ACCOUNT }
        unfinished = of(Standing.UNFINISHED).singleOrNull()?.takeIf { !frozen }?.let { Person(it, "Unfinished sign-in") }
    }
    /** The person asked to read a list again that could not be read, or not written. A list that still can't be stays as it is. */
    fun again() {
        if (failed) return
        if (unread || fixed) { store = opened(); unread = false; doubtful = false; look() }
        asks = Stores.asks(context)
    }
    private fun of(kind: Standing) = standing.filterValues { it == kind }.keys

    /** Every change goes through here, once everything that is there has been found sound again. */
    private fun edit(): SharedPreferences.Editor? { look(); return if (frozen) null else store.edit() }
    /** False when the phone did not write it down. That ends every change until the next process. */
    private fun SharedPreferences.Editor.kept() = commit().also { if (it) look() else Stores.lose(seen) }

    /** Whether this profile may open now. Everything about it is read again for that. */
    fun opens(person: Person): Boolean {
        look()
        return when {
            person.handle.isEmpty() -> true
            person.privateViewing -> person.handle in fleeting && standing[person.handle] == Standing.SHUT
            else -> when (standing[person.handle]) { Standing.ACCOUNT -> true; Standing.UNUSED, Standing.UNFINISHED -> !frozen; else -> false }
        }
    }

    /**
     * Who was chosen, also a guest, whose name is empty. Null when nobody was, or when that can't be read or can't be
     * trusted: then the person is asked. One account alone is no answer, because somebody else may hold the phone. While
     * a spare copy is damaged, or after an older list came back, the choice that is saved may be an older one, so only a
     * new pick counts.
     */
    val chosen: Person? get() {
        val handle = picked ?: if (unread || fixed || asks) null else word("current")
        return if (handle == null || handle.isEmpty()) handle?.let { Person.GUEST } else all.find { it.handle == handle }
    }
    /** What was chosen last can't be opened, and it can't be replaced for good either. */
    val stale get() = frozen && !unread && !fixed && !asks && picked == null && chosen == null && "current" in seen
    /**
     * While nothing can be written down the choice counts for this session only. The one that is saved is neither used nor
     * changed. After an older list came back the next start asks again until a choice is known to be on the disk.
     */
    fun choose(person: Person) {
        val edit = edit()
        if (person.handle.isNotEmpty() && standing[person.handle] != Standing.ACCOUNT) return
        if (edit == null) picked = person.handle
        else if (asks) {
            asks = !edit.putString("current", person.handle).kept() || !Stores.picked(context)
            picked = person.handle.takeIf { asks }
        } else {
            // Android updates the in-memory preferences even when the disk write fails.
            // Keep the choice in this window, but never trust that failed write in another.
            val saved = word("current") == person.handle || edit.putString("current", person.handle).kept()
            picked = person.handle.takeUnless { saved }
        }
    }

    /** Whether there is saved data that belongs to none of the accounts here, as far as anybody can tell. */
    val leftover get() = standing.any { (handle, kind) -> handle !in fleeting && (kind == Standing.SHUT || kind == Standing.DOUBT) } || of(Standing.UNFINISHED).size > 1

    /** A profile that was made for a sign-in, but Google's page never opened in it. It serves the next one. */
    fun spare(): Person? { look(); return if (frozen) null else of(Standing.UNUSED).firstOrNull()?.let(::Person) }
    /** Whether nobody can have signed in there, since Google's page never opened in it. */
    fun unused(person: Person) = standing[person.handle] == Standing.UNUSED

    /** A value of another kind than expected is not read as nothing: [classify] has seen it. */
    private fun handles(name: String): Set<String> = (seen[name] as? Set<*>).orEmpty().map { "$it" }.toSet()
    private fun word(name: String): String? = seen[name] as? String

    fun fresh(): Person = Person(ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) })

    fun privateGuest() = fresh().copy(name = "Incognito", privateViewing = true)

    /**
     * The browser profile that public chats are read in. Google's sign-in never opens there, so it holds nobody's
     * session. Null when the phone did not write it down, because then nothing would know of it later, and while the
     * accounts cannot be read, because then nobody can say that this is not one of theirs. One that is there and can't
     * be used is not replaced either, since its name is all that is known of its profile.
     */
    fun reader(): String? {
        look()
        if (unread) return null
        if (READER in seen) return word(READER)?.takeIf { it.matches(HANDLE) && it !in standing }
        return fresh().handle.takeIf { edit()?.putString(READER, it)?.kept() == true }
    }

    /** Kept from the moment the site opens for it, so that a stopped app never leaves a session nobody knows of. */
    fun started(person: Person): Boolean {
        val edit = edit() ?: return false
        if (person.handle in standing) return false
        val kind = if (person.privateViewing) INCOGNITO else UNSHOWN
        if (person.privateViewing) fleeting += person.handle
        return edit.putStringSet(kind, handles(kind) + person.handle).kept()
    }

    /** Written down before Google's page opens in it. From then on it is not taken for an unused one. */
    fun shown(person: Person): Boolean {
        val handle = person.handle
        if (!opens(person) || person.privateViewing) return false
        if (standing[handle] != Standing.UNUSED) return true
        val edit = edit() ?: return false
        return edit.putStringSet(UNFINISHED, handles(UNFINISHED) + handle).putStringSet(UNSHOWN, handles(UNSHOWN) - handle).kept()
    }

    /** Puts the account of a finished sign-in in the list. False when the phone did not write it down. Its things may not open then, because the next start would not know it. */
    fun keep(person: Person): Boolean {
        look()
        return standing[person.handle] == Standing.UNFINISHED && write(saved + person) { putStringSet(UNFINISHED, handles(UNFINISHED) - person.handle) }
    }

    /**
     * What YouTube calls the channel that is open and proven. Watching writes nothing down, so it is only remembered,
     * unless [save] says that the person is signing in or let another channel in just now.
     */
    fun name(person: Person, sole: Boolean = false, save: Boolean = false) {
        if (person.owner.isEmpty()) return
        val next = heard[person.handle]?.then(person, sole) ?: Heard(person, sole)
        heard = heard + (person.handle to next)
        if (!save) return
        look()
        if (saved.any { it.handle == person.handle && next.kept(it) != it }) write(saved)
    }

    /** False when the phone did not write it down. The account then stays in the list. */
    fun remove(person: Person): Boolean {
        look()
        return saved.any { it.handle == person.handle } && write(saved.filter { it.handle != person.handle }) {
            putStringSet(REMOVED, handles(REMOVED) + person.handle)
            // Nobody was chosen in its place, so the person is asked.
            if (word("current") == person.handle) remove("current")
        }
    }

    fun move(person: Person, by: Int): Boolean {
        look()
        val at = saved.indexOfFirst { it.handle == person.handle }
        if (at < 0 || at + by !in saved.indices) return false
        val next = saved.toMutableList()
        next.add(at + by, next.removeAt(at))
        return write(next)
    }

    /** The accounts that were removed and still have something on this phone. Their mark goes last, once all of it is gone. */
    val removed: Set<String> get() = of(Standing.SHUT).let { shut -> if (shut.isEmpty()) emptySet() else shut intersect handles(REMOVED) }
    /** Its profile and everything the app kept for it are gone. */
    fun erased(handle: String) = edit()?.putStringSet(REMOVED, handles(REMOVED) - handle)?.kept() == true

    /**
     * Only for something that the person does with the accounts. What YouTube said about them since the start goes with
     * it. The new list has to be readable again before it takes the place of the one that is there.
     */
    private fun write(next: List<Person>, also: SharedPreferences.Editor.() -> Unit = {}): Boolean {
        val edit = edit() ?: return false
        val text = JSONArray(next.map { row -> heard[row.handle]?.kept(row) ?: row }.map { args("handle" to it.handle, "name" to it.name, "detail" to it.detail, "avatar" to it.avatar, "owner" to it.owner) }).toString()
        val sealed = runCatching { vault.lock(text).takeIf { vault.unlock(it) == text } }.getOrNull() ?: return false
        return edit.putString("all", sealed).apply(also).kept()
    }

    /**
     * Reads one row after another, so a damaged one closes itself and not the rest. It is remembered as one that does not
     * fit, and nothing is written then, since a write would drop it. A field may not come twice, because only one of
     * them would be read. A list whose text itself is broken says nothing about what follows, so that one fails.
     */
    private fun rows(stored: String): Listed = JsonReader(StringReader(if (stored.startsWith("[")) stored else vault.unlock(stored)!!)).use { text ->
        val rows = ArrayList<Person>()
        val disputed = HashSet<String>()
        var whole = true
        text.beginArray()
        while (text.hasNext()) {
            if (text.peek() != JsonToken.BEGIN_OBJECT) { whole = false; text.skipValue(); continue }
            val row = HashMap<String, String>()
            val names = HashSet<String>()
            var sound = true
            text.beginObject()
            while (text.hasNext()) {
                val field = text.nextName()
                if (text.peek() != JsonToken.STRING) { sound = false; text.skipValue(); continue }
                val value = text.nextString()
                if (field == "handle") names += value
                if (field !in FIELDS || row.put(field, value) != null) sound = false
            }
            text.endObject()
            // The first builds did not write every field.
            fun word(field: String) = row[field].orEmpty()
            if (sound && word("handle").matches(HANDLE)) rows += Person(word("handle"), word("name").takeIf { it != "New account" }.orEmpty(), word("detail"), word("avatar"), owner = word("owner"))
            else { whole = false; disputed += names }
        }
        text.endArray()
        // A list that is damaged after its first rows still begins like a whole one.
        require(text.peek() == JsonToken.END_DOCUMENT)
        // Of two rows for one profile nobody can say which is right.
        disputed += rows.groupBy { it.handle }.filterValues { it.size > 1 }.keys
        Listed(rows, disputed, whole && disputed.isEmpty())
    }

    // The names carry the version of what they mean, so a mark that another build left is never taken for one of these.
    companion object {
        private val NOBODY = Listed(emptyList(), emptySet(), true)
        private const val UNSHOWN = "unshown 2"
        private const val REMOVED = "removed 2"
        private const val INCOGNITO = "incognito 2"
        private const val UNFINISHED = "unfinished 2"
        private const val READER = "chat reader 1"
        private val NOW = listOf(UNSHOWN, UNFINISHED, REMOVED, INCOGNITO)
        /** Marks of earlier builds. "gone" stood for removed accounts, Incognito and new sign-ins alike, and one build moved all of it to "unfinished". */
        private val BEFORE = listOf("removed", "incognito", "gone", "unfinished", "unshown")
        private val FIELDS = setOf("handle", "name", "detail", "avatar", "owner")
        /** What the app calls the channels that were ever used in a profile, followed by its handle. */
        const val OWNERS = "owners "
        private val HANDLE = Regex("[0-9a-f]{32}")
        /** The host's own name for an account in one profile. */
        private val OWNER = Regex("[0-9a-f]{32,128}")
    }
}
