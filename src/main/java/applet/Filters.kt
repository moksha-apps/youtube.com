package applet

import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// What is picked out of a list that is on the phone. The website's own order stays unless the person asks for another.

internal fun List<Entry>.hasMedia(shorts: Boolean): Boolean = any {
    when (it) {
        is Video -> !it.unavailable
        is ShortVideo -> shorts
        is Strip -> (shorts || !it.shorts) && it.items.hasMedia(shorts)
        else -> false
    }
}

internal fun Place.Page.playbackList(id: String): String =
    if (filtering || order != "YouTube order") "" else id

internal val Place.Page.filtering get() = filter != "All" || query.isNotBlank() || channel.isNotEmpty()
internal const val UNWATCHED = "Unwatched"
internal const val RECENT = "Last 24 hours"
internal const val DAY_MS = 86_400_000L

private val mention = Regex("""\bmentioned you\b""", RegexOption.IGNORE_CASE)

/** Keep YouTube's own headings only where at least one notification below remains. */
internal fun notices(rows: List<Entry>, filter: String, query: String, hidden: Set<String>): List<Entry> = buildList {
    val needle = query.trim()
    var group: Title? = null
    for (row in rows) when (row) {
        is Title -> group = row
        is Alert -> {
            if (row.key in hidden || !row.text.contains(needle, ignoreCase = true)) continue
            if (filter == "Mentions" && !mention.containsMatchIn(row.text.substringBefore(':'))) continue
            if (filter == "Unread" && !row.fresh) continue
            group?.let { add(it) }
            group = null
            add(row)
        }
        is Remark -> if (filter == "All" && needle.isEmpty()) add(row)
        else -> Unit
    }
}

private fun Entry.label() = when (this) {
    is Video -> title
    is ShortVideo -> title
    is Playlist -> title
    is Channel -> who.name
    is Post -> body.text
    else -> ""
}

private fun Entry.creator() = when (this) {
    is Video -> by
    is ShortVideo -> by
    is Post -> by
    is Channel -> who
    else -> null
}

/** Use the same shelf contents for filtering and for the channel choices. */
private fun List<Entry>.unpacked(): List<Entry> = flatMap { row ->
    if (row is Strip) row.items.unpacked().map { it.withShelfKey(row.key) } else listOf(row)
}

internal fun subscriptionAuthors(rows: List<Entry>): List<Who> = rows.unpacked()
    .mapNotNull { it.creator() }.filter { it.name.isNotBlank() && it.path.isNotBlank() }.distinctBy { it.path }

// YouTube paginates these collections. Local sorting never changes the website's order.
internal fun Place.Page.filtered(rows: List<Entry>, now: Long = System.currentTimeMillis(), posted: List<Who> = emptyList()): List<Entry> {
    val shown = filtered(if (tidy) rows.filterNot { it is Video && it.unavailable } else rows, now, order)
    return if (order == ACTIVE) shown.byActivity(posted) else shown
}

/** How many of these channels [byActivity] can put first. */
internal fun List<Entry>.ranked(posted: List<Who>): Int {
    val names = posted.flatMapTo(HashSet()) { listOf(it.path, it.id) } - ""
    return count { it is Channel && (it.who.path in names || it.who.id in names) }
}

/** Puts the channels of [posted] first, in that order. The others stay as YouTube listed them. */
private fun List<Entry>.byActivity(posted: List<Who>): List<Entry> {
    val places = HashMap<String, Int>()
    posted.forEachIndexed { at, who -> for (name in listOf(who.path, who.id)) if (name.isNotEmpty()) places.putIfAbsent(name, at) }
    return sortedBy { row -> row.creator()?.let { places[it.path] ?: places[it.id] } ?: Int.MAX_VALUE }
}

private fun Place.Page.filtered(rows: List<Entry>, now: Long, order: String): List<Entry> {
    if (!filtering && order == "YouTube order") return rows
    val needle = query.trim()
    val found = rows.unpacked().filter {
        val author = it.creator()
        (channel.isEmpty() || author?.path == channel) &&
            (it.label().contains(needle, true) || author?.name?.contains(needle, true) == true) && when (filter) {
                "Videos" -> it is Video && !it.live && !it.upcoming
                UNWATCHED -> it is Video && it.seen == 0 && !it.upcoming
                "Live" -> it is Video && it.live
                "Shorts" -> it is ShortVideo
                "Posts" -> it is Post
                "Playlists" -> it is Playlist
                "Channels" -> it is Channel
                "Continue watching" -> it is Video && it.seen in 1..99
                RECENT -> it is Video && !it.upcoming && it.publishedAtMs > 0 && now - it.publishedAtMs in 0 until DAY_MS
                else -> it !is Title && it !is Remark
            }
    }
    val unique = found.distinctBy { it.key }
    return when (order) {
        "A to Z" -> unique.sortedBy { it.label().lowercase() }
        "Z to A" -> unique.sortedByDescending { it.label().lowercase() }
        "Reverse" -> unique.asReversed()
        POPULAR -> unique.sortedByDescending { (it as? Video)?.watched() ?: -1.0 }
        NEW_FIRST -> unique.sortedBy { (it as? Video)?.hours() ?: Double.MAX_VALUE }
        OLD_FIRST -> unique.sortedByDescending { (it as? Video)?.hours() ?: -1.0 }
        else -> unique
    }
}

internal const val ACTIVE = "New activity"
internal const val POPULAR = "Most popular"
internal const val NEW_FIRST = "Date published, newest"
internal const val OLD_FIRST = "Date published, oldest"

private val WATCHED = Regex("""(\d+(?:[.,]\d+)*)\s*([KMB]?)\s+views?""", RegexOption.IGNORE_CASE)
private val AGE = Regex("""(\d+)\s+(second|minute|hour|day|week|month|year)s? ago""", RegexOption.IGNORE_CASE)

/** How often it was watched, from the words under it. Null when they do not say. */
private fun Video.watched(): Double? = WATCHED.find("$views $meta")?.destructured?.let { (count, unit) ->
    val scale = when (unit.uppercase()) { "K" -> 1e3; "M" -> 1e6; "B" -> 1e9; else -> 1.0 }
    // A comma groups thousands. A point is a fraction, and only a short count has one.
    count.replace(",", "").toDoubleOrNull()?.times(scale)
}

/** How long ago it came out, as roughly as YouTube says it. */
private fun Video.hours(): Double? = ageHours("$age $meta")

internal fun ageHours(label: String): Double? = AGE.find(label)?.destructured?.let { (count, unit) ->
    count.toDoubleOrNull()?.times(when (unit.lowercase()) { "second" -> 1 / 3600.0; "minute" -> 1 / 60.0; "hour" -> 1.0; "day" -> 24.0; "week" -> 168.0; "month" -> 730.0; else -> 8760.0 })
}

/** The orders this playlist can be put in. Dates and views are offered only where most videos state them. */
internal fun playlistOrders(rows: List<Entry>): List<String> {
    val videos = rows.filterIsInstance<Video>().filterNot { it.unavailable }
    fun most(read: (Video) -> Double?) = videos.isNotEmpty() && videos.count { read(it) != null } * 2 > videos.size
    return listOfNotNull("YouTube order", POPULAR.takeIf { most { it.watched() } }) +
        (if (most { it.hours() }) listOf(NEW_FIRST, OLD_FIRST) else emptyList()) + listOf("A to Z", "Z to A", "Reverse")
}

private fun Entry.withShelfKey(parent: String): Entry = when (this) {
    is Video -> copy(key = "shelf $parent $key", acts = emptyList())
    is ShortVideo -> copy(key = "shelf $parent $key")
    is Channel -> copy(key = "shelf $parent $key")
    is Playlist -> copy(key = "shelf $parent $key")
    is Post -> copy(key = "shelf $parent $key")
    else -> this
}

/** Side by side, a shelf of Shorts waits until the line above it is full, so that no half line stays empty. */
internal fun fullLines(rows: List<Entry>, columns: Int): List<Entry> {
    if (columns == 1) return rows
    val waiting = ArrayList<Entry>()
    var filled = 0
    return buildList {
        for (row in rows) when {
            row is Video || row is Playlist || row is Channel || row is Post -> { add(row); filled = (filled + 1) % columns; if (filled == 0) { addAll(waiting); waiting.clear() } }
            row is Strip && row.shorts && filled > 0 -> waiting += row
            else -> { addAll(waiting); waiting.clear(); add(row); filled = 0 }
        }
        addAll(waiting)
    }
}

internal fun withoutShorts(row: Entry): Entry? = when {
    row is ShortVideo || row is Strip && row.shorts -> null
    row is Strip -> row.items.filter { it !is ShortVideo }.let { if (it.isEmpty()) null else row.copy(items = it) }
    else -> row
}

/** Everything that decides which rows a page shows, and in what order. */
internal class Sought(
    val rows: List<Entry>, val shorts: Boolean, val filter: String, val order: String, val channel: String, val query: String,
    val tidy: Boolean, val now: Long, val posted: List<Entry>, val columns: Int, val makers: Boolean, val plain: Boolean,
    val hiddenNotices: Set<String> = emptySet(),
) {
    /** Nothing has to be picked, sorted or counted. */
    val simple get() = rows.isEmpty() || hiddenNotices.isEmpty() && shorts && columns == 1 && !makers && !tidy && order == "YouTube order" && filter == "All" && query.isBlank() && channel.isEmpty()
    fun same(other: Sought) = rows === other.rows && hiddenNotices === other.hiddenNotices && posted === other.posted && shorts == other.shorts && filter == other.filter && order == other.order && channel == other.channel &&
        query == other.query && tidy == other.tidy && now == other.now && columns == other.columns && makers == other.makers && plain == other.plain
}

/** The rows of [list] as a page shows them. [makers] are the channels on it, with the time of their newest video. */
internal class Laid(val list: Listing, val asked: Sought, val rows: List<Entry>, val makers: List<Pair<Who, Long>> = emptyList(), val ranked: Int = 0, val channels: Int = 0)

private fun lay(list: Listing, asked: Sought): Laid {
    if (list.key == NOTICES) return Laid(list, asked, notices(asked.rows, asked.filter, asked.query, asked.hiddenNotices))
    val all = if (asked.shorts) asked.rows else asked.rows.mapNotNull(::withoutShorts)
    val authors = if (asked.order == ACTIVE) subscriptionAuthors(asked.posted) else emptyList()
    // A page of its own, because the person may change the real one meanwhile.
    val page = Place.Page("").apply { filter = asked.filter; order = asked.order; channel = asked.channel; query = asked.query; tidy = asked.tidy }
    val shown = if (asked.plain) all else page.filtered(all, asked.now, authors)
    val newest = HashMap<String, Long>()
    if (asked.makers) for (row in all) if (row is Video && row.publishedAtMs > 0) newest[row.by.path] = maxOf(newest[row.by.path] ?: 0, row.publishedAtMs)
    return Laid(list, asked, fullLines(shown, asked.columns), if (asked.makers) subscriptionAuthors(all).map { it to (newest[it.path] ?: 0) } else emptyList(),
        if (asked.order == ACTIVE) all.ranked(authors) else 0, if (asked.order == ACTIVE) all.count { it is Channel } else 0)
}

/**
 * The rows for [asked]. Long lists are picked and sorted away from the screen, and the rows from before stay until that is done.
 * Null while there is nothing from before. [Sought.plain] rows never wait, because those before them may tell about the account.
 */
@Composable
internal fun laid(page: Place.Page, list: Listing, asked: Sought, recall: suspend (List<String>) -> Unit): Laid? {
    var done by remember(page, list) { mutableStateOf(page.laid?.takeIf { it.list === list }) }
    val ready = done?.takeIf { it.asked.same(asked) }
    val direct = remember(list, asked) { if (ready != null) null else if (asked.simple) Laid(list, asked, asked.rows) else if (asked.plain) lay(list, asked) else null }
    LaunchedEffect(page, list, asked) {
        // Only rows that were waited for are news to the screen.
        val now = ready ?: direct ?: withContext(Dispatchers.Default) { lay(list, asked) }.also { recall(it.makers.map { (who) -> who.path }); done = it }
        page.laid = now
    }
    val before = page.laid?.takeIf { it.list === list }
    return ready ?: direct ?: before?.takeIf { !it.asked.plain }
}
