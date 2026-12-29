package applet

import android.util.Log
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.contracts.Bounds
import computer.nirvana.moksha.contracts.Query
import computer.nirvana.moksha.sdk.FeedState
import computer.nirvana.moksha.sdk.Session
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject

/** One list of the website, joined from the parts the page sends. YouTube's order is kept. */
@Stable
class Listing(val key: String) {
    var rows by mutableStateOf<List<Entry>>(emptyList())
        internal set
    /** An answer has come. A list without rows is only empty when there is no [more] of it either. */
    var known by mutableStateOf(false)
        internal set
    var more by mutableStateOf(false)
        internal set
    /** YouTube has more rows than are kept here. */
    var full by mutableStateOf(false)
        internal set
    var loading by mutableStateOf(false)
        internal set
    /** "", "limit", "changed", "account" or "failed". */
    var problem by mutableStateOf("")
        internal set
    /** The filter just chosen, until its rows are here. */
    var wanted by mutableStateOf("")
        internal set
    /** Counts the answers. One that changes nothing else is still an answer, and the next step may follow it. */
    var answers by mutableIntStateOf(0)
        internal set
    /** The next rows may be asked for. */
    val ready get() = known && more && !loading && problem.isEmpty()
    /** What was asked for last adds to the rows. */
    internal var adding = false
    /** What was asked for last, until it comes. Trying again asks for that very thing. */
    internal var last: Pair<String, JSONObject>? = null
    /** What did not come would have taken the place of these rows, not added to them. */
    val renewing get() = last.let { it != null && !it.first.startsWith("more") }
    /** The rows this list has shown since the person last asked for something. */
    internal val met = HashSet<String>()
    /** How many answers promised more and brought nothing new since then. */
    internal var barren = 0
    /** The number of the last answer. The same one is read again whenever the account is proven anew. */
    internal var heard = 0
    /** How often the whole list was replaced since then without getting longer, when only its next rows were asked for. */
    internal var swaps = 0
    /** The person asks, so the count of what comes by itself begins anew. */
    internal fun anew() { barren = 0; swaps = 0; met.clear(); rows.mapTo(met) { it.key } }
    internal var run = ""
    internal var held = 0
    internal var waiting: Job? = null
}

/** One record of the website, such as what it says about a video. Null until it has been read. */
@Stable
class Info(val key: String) { var value by mutableStateOf<JSONObject?>(null); internal set }

/** What one page of the website holds for the proven [owner]. Rows of anybody else are never taken. */
class Feeds(private val session: Session, private val context: String, private val owner: String, private val proof: Proof, private val scope: CoroutineScope, private val open: (String) -> Boolean) {
    /** Whether the person looks at a list now. While they do not, it is not asked for again. */
    internal var seen: (String) -> Boolean = { true }

    // In the order they were used, so that the first ones are those nobody has looked at for longest.
    private val lists = LinkedHashMap<String, Listing>(16, .75f, true)
    private val infos = LinkedHashMap<String, Info>(16, .75f, true)
    private val watches = HashMap<String, Job>()
    private val reading = Semaphore(3)

    fun list(key: String): Listing = lists.getOrPut(key) {
        room(lists, LISTS_MAX, ::forgetList)
        Listing(key).also { list -> watches[key] = scope.launch { reopen("timeline", key) { update(list, it) } } }
    }

    fun knows(key: String) = lists[key]?.known == true

    fun info(key: String): Info = infos.getOrPut(key) {
        room(infos, INFOS_MAX, ::forgetInfo)
        Info(key).also { info -> watches["info $key"] = scope.launch { reopen("info", key) {
            // Both can be long, and one arrives with every page, often while the person already scrolls.
            val before = info.value
            if (before == null || withContext(Dispatchers.Default) { before.toString() != it.toString() }) info.value = it
            true
        } } }
    }

    private fun forgetList(key: String) { lists.remove(key)?.waiting?.cancel(); watches.remove(key)?.cancel() }
    private fun forgetInfo(key: String) { infos.remove(key); watches.remove("info $key")?.cancel() }

    /** Lets go of what was used longest ago, but never of a screen the person can go back to. */
    private fun room(held: Map<String, *>, most: Int, forget: (String) -> Unit) {
        if (held.size >= most) held.keys.filterNot(open).take(held.size - most + 1).forEach(forget)
    }

    /** Gives up what was asked before, for something that matters more. */
    fun drop(list: Listing) { list.waiting?.cancel(); list.loading = false }

    /** Asks once more for what did not come. When nothing says what that was, it is [control]. */
    fun again(list: Listing, control: String, arguments: JSONObject) = (list.last ?: (control to arguments)).let { (what, with) -> list.anew(); ask(list, what, with) }

    /** Asks the page for something that comes back through this list. */
    fun ask(list: Listing, control: String, arguments: JSONObject) {
        if (list.loading) return
        list.loading = true
        list.adding = control.startsWith("more")
        if (!list.adding) list.anew()
        list.last = control to arguments
        list.problem = ""
        list.waiting = scope.launch {
            val started = tell(control, arguments)
            if (started?.optBoolean("started") != true) {
                // The page may still be on its way.
                for (turn in 1..30) { delay(400); snapshotFlow { seen(list.key) }.first { it }; if (tell(control, arguments)?.optBoolean("started") == true) break }
            }
            delay(20_000)
            list.loading = false
            // Also when nobody looks. The page then says so when it is opened again, or asks anew when it has nothing yet.
            list.problem = "failed"
        }
    }

    /** Null when the page did not take it. The log then names the control and the kind of refusal, and never what was asked. */
    suspend fun tell(control: String, arguments: JSONObject = JSONObject()): JSONObject? =
        try {
            session.control(context, control, arguments, Json) { JSONObject(it) }.also { if (it.has("started") && !it.optBoolean("started")) Log.d("applet", "$control did not start") }
        } catch (failure: ClientFailure) { Log.d("applet", "$control refused ${failure.code}"); null }

    /** Follows one record. The host ends a private watch when the page moves, so each new proof opens it again. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun reopen(feed: String, key: String, take: suspend (JSONObject) -> Boolean) = proof.held.collectLatest { held ->
        if (held == null || held.owner != owner) return@collectLatest
        for (wait in WAITS) {
            try {
                session.observeObjects(query(feed, key), Bounds(0, 1)).use { watch ->
                    watch.states.takeWhile { it !is FeedState.Closed && it !is FeedState.Failed }.mapLatest { state ->
                        (state as? FeedState.Rows)?.items?.singleOrNull()?.value?.let { take(it.optJSONObject("value") ?: it) } != false
                    }.firstOrNull { !it }
                }
            } catch (e: ClientFailure) { }
            delay(wait)
        }
    }

    /** False when some of its rows could not be read. */
    private suspend fun update(list: Listing, meta: JSONObject): Boolean {
        val run = meta.getString("run")
        // The page let this list go, or never had it. The rows here stay, and trying again starts it anew.
        if (run.isEmpty()) { list.problem = meta.optString("problem"); list.waiting?.cancel(); list.loading = false; return true }
        val parts = meta.getInt("batches")
        val fresh = run != list.run
        val from = if (fresh) 0 else list.held
        val added = coroutineScope { (from until parts).map { async { read("${list.key}/$run/$it") } }.awaitAll() }
        if (added.any { it == null }) return false
        val rows = added.flatMap { it!! }
        val size = list.rows.size
        if (fresh || rows.isNotEmpty()) {
            val before = if (fresh) emptyList() else list.rows
            list.rows = withContext(Dispatchers.Default) { (before + rows).distinctBy { it.key }.take(ROWS_MAX) }
        }
        list.run = run
        list.held = parts
        list.full = meta.optBoolean("cut") || meta.optBoolean("more") && list.rows.size >= ROWS_MAX
        list.more = meta.optBoolean("more") && !list.full
        list.problem = meta.optString("problem")
        list.known = list.known || list.problem.isEmpty()
        // A list that is replaced again and again would be asked for without an end, or stand still. Two that take turns are
        // no more than one. So a row only counts as new when it has not been here since the person last asked. After a few
        // of these the person decides whether to go on. The same holds for next rows that were all here already.
        val gained = rows.count { list.met.add(it.key) } > 0
        val swapped = list.adding && fresh
        val answered = meta.optInt("replies") != list.heard
        list.heard = meta.optInt("replies")
        if (!swapped && gained) { list.barren = 0; list.swaps = 0 }
        else if (swapped) { list.swaps = if (list.rows.size > size) 0 else list.swaps + 1; if (gained) list.barren = 0 }
        if (list.known && list.more && list.problem.isEmpty()) {
            if (list.rows.isEmpty() || list.adding && answered && !gained) list.barren++
            if (list.barren >= BARREN_MAX || list.swaps >= SWAPS_MAX) list.problem = "failed"
        }
        list.waiting?.cancel()
        list.loading = false
        if (list.problem.isEmpty()) list.last = null
        list.answers++
        return true
    }

    private suspend fun read(key: String): List<Entry>? = reading.withPermit {
        try {
            session.observeObjects(query("batch", key), Bounds(0, 150)).use { watch ->
                withTimeoutOrNull(6_000) {
                    val state = watch.states.first { it is FeedState.Closed || it is FeedState.Failed || it is FeedState.Rows && it.complete && it.items.size >= it.total }
                    if (state !is FeedState.Rows) null else withContext(Dispatchers.Default) { Read.rows(state.items.map { it.id to it.value }) }
                }
            }
        } catch (_: ClientFailure) { null }
    }

    private fun query(feed: String, key: String) =
        Query(context, if (context == PLAYER) "player" + feed.replaceFirstChar(Char::uppercase) else feed, mapOf("feedKey" to key), "account", emptyList(), "private")

    private companion object {
        val WAITS = listOf(300L, 700L, 1_500L, 3_000L, 8_000L, 8_000L, 8_000L)
        /** Nobody scrolls further than this, and every row stays in memory. */
        const val ROWS_MAX = 2_000
        const val BARREN_MAX = 3
        const val SWAPS_MAX = 12
        const val LISTS_MAX = 48
        const val INFOS_MAX = 96
    }
}

const val MAIN = "main"
const val PLAYER = "player"
const val CHAT = "chat"

/** Follows a record that says nothing about the person. It stays open while the website moves. */
internal suspend fun Session.follow(context: String, feed: String, take: suspend (JSONObject) -> Unit) {
    while (true) {
        try {
            observeObjects(Query(context, feed, emptyMap(), "memory", emptyList(), "memory"), Bounds(0, 1)).use { watch ->
                watch.states.takeWhile { it !is FeedState.Closed && it !is FeedState.Failed }.collect { state ->
                    (state as? FeedState.Rows)?.items?.singleOrNull()?.value?.let { take(it.optJSONObject("value") ?: it) }
                }
            }
        } catch (_: ClientFailure) { }
        delay(500)
    }
}
