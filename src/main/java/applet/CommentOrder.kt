package applet

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** A thread, sort menu or Shorts editor can temporarily replace the whole list. */
internal class Discussion {
    val position = LazyListState()
    var selection by mutableStateOf(CommentSelection(SUPPLIED))
        private set
    val order get() = selection.order
    var changing by mutableStateOf(false)

    fun choose(order: String) { selection = CommentSelection(order, moveFirst = true) }
}

/** The listing belongs to one profile and video. Keep only its sort keys between reads and visits. */
internal class CommentSelection(val order: String, private var moveFirst: Boolean = false) {
    var ranked by mutableStateOf<RankedComments?>(null)
        private set

    fun rank(source: List<Entry>, revision: Int) = RankedComments(revision,
        if (order == SUPPLIED) emptyList() else orderComments(source, order).map { it.key }, loadedOrders(source))

    fun accept(next: RankedComments, revision: Int) {
        if (next.revision == revision) ranked = next
    }

    /** Removed rows disappear immediately. Updated bodies and controls come from the current list. */
    fun rows(source: List<Entry>): List<Entry> {
        if (order == SUPPLIED) return source
        val keys = ranked?.keys ?: return emptyList()
        val current = source.associateBy { it.key }
        return keys.mapNotNull(current::get)
    }

    fun ready(revision: Int) = order == SUPPLIED || ranked?.revision == revision

    /** Only a deliberate order change starts at the top, after its rows reach the layout. */
    fun placed(revision: Int, first: () -> Unit) {
        if (!moveFirst || !ready(revision)) return
        moveFirst = false
        first()
    }
}

internal class RankedComments(val revision: Int, val keys: List<String>, val local: List<String>)

internal const val SUPPLIED = "YouTube order"
internal const val RECENT_COMMENTS = "Newest first"
internal const val LIKED_COMMENTS = "Most liked"
private const val SITE = "site/"
private val count = Regex("""([0-9]+(?:,[0-9]{3})*(?:\.[0-9]+)?)\s*([KMB]?)""", RegexOption.IGNORE_CASE)

private fun likes(value: String): Double? {
    val (digits, suffix) = count.matchEntire(value.trim())?.destructured ?: return null
    val amount = digits.replace(",", "").toDoubleOrNull() ?: return null
    return amount * when (suffix.uppercase()) { "K" -> 1e3; "M" -> 1e6; "B" -> 1e9; else -> 1.0 }
}

private fun rank(row: Entry, order: String): Double? {
    if (row !is Comment) return null
    return when (order) {
        RECENT_COMMENTS -> ageHours(row.age)
        LIKED_COMMENTS -> likes(row.likes)?.let { -it }
        else -> null
    }
}

/** Keep ties in site order and leave unknown counts and ages at the end. */
internal fun orderComments(rows: List<Entry>, order: String): List<Entry> {
    if (order == SUPPLIED) return rows
    return rows.map { row -> row to (rank(row, order) ?: Double.POSITIVE_INFINITY) }.sortedBy { it.second }.map { it.first }
}

internal fun loadedOrders(rows: List<Entry>) = listOf(RECENT_COMMENTS, LIKED_COMMENTS).filter { choice ->
    rows.asSequence().mapNotNull { rank(it, choice) }.take(2).count() == 2
}

internal fun JSONObject?.orders() = this?.optJSONArray("sorts").objects().map { it.optString("title") to it.optBoolean("on") }
    .filter { it.first.isNotBlank() }.takeIf { all -> all.size > 1 && all.distinctBy { it.first }.size == all.size }.orEmpty()

internal fun Desk.sortComments(video: String, list: Listing, sorts: List<Pair<String, Boolean>>, local: List<String>) {
    val view = list.discussion
    val main = live.main.now
    val playing = live.playing.now
    val visit = live.visits
    fun current() = player.id == video && app.desk === this && inSight && following && live.visits == visit &&
        main === live.main.now && playing === live.playing.now && player.thread == null
    if (!current() || view.changing) return
    val selected = if (view.order != SUPPLIED) view.order else sorts.singleOrNull { it.second }?.let { SITE + it.first } ?: SUPPLIED
    val options = buildList {
        for ((title, _) in sorts) add(SITE + title to title)
        if (sorts.none { it.second }) add(SUPPLIED to SUPPLIED)
        for (title in local) add(title to if (sorts.isEmpty()) title else "$title · loaded")
    }
    val details = mapOf(
        SITE + "Top" to "Popular and featured", SITE + "Top comments" to "Popular and featured",
        SITE + "Timed" to "Follows the moment you are watching",
        RECENT_COMMENTS to "Loaded comments only, by the age shown",
        LIKED_COMMENTS to "Loaded comments only, by the count shown",
    )
    sheet = Sheets.Option("Sort by", options, selected, details, commentsOf = video) { selection ->
        if (!current()) return@Option
        returnToDiscussion(video)
        if (selection == selected || view.changing) return@Option
        if (!selection.startsWith(SITE)) {
            view.choose(selection)
            return@Option
        }
        val title = selection.removePrefix(SITE)
        if (sorts.singleOrNull { it.first == title }?.second == true) {
            view.choose(SUPPLIED)
            return@Option
        }
        val before = list.answers
        view.changing = true
        scope.launch {
            try {
                val sent = current() && around.tell("sortComments", args("id" to video, "title" to title))?.optBoolean("done") == true
                if (!current() || !watches(list.key)) return@launch
                val arrived = sent && withTimeoutOrNull(8_000) {
                    snapshotFlow { list.answers != before || !current() || !watches(list.key) }.first { it }
                } == true
                if (!current() || !watches(list.key)) return@launch
                val reported = if (arrived) around.tell("commentTools", args("id" to video)).orders() else emptyList()
                if (!current() || !watches(list.key)) return@launch
                val actual = reported.singleOrNull { it.second } ?: around.info(list.key).value.orders().singleOrNull { it.second }
                if (arrived && list.problem.isEmpty() && actual?.first == title) {
                    view.choose(SUPPLIED)
                } else app.tell("YouTube hasn’t confirmed that order", "Open page") {
                    if (player.id == video && following) app.website(player.path, "Comments")
                }
            } finally { view.changing = false }
        }
    }
}
