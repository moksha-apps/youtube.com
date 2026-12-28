package applet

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
internal fun Place.Page.filtered(rows: List<Entry>, now: Long = System.currentTimeMillis()): List<Entry> {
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
        else -> unique
    }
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
