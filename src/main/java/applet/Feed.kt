package applet

import android.os.SystemClock
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import kotlinx.coroutines.delay
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import org.json.JSONObject

/** How wide one column of videos may become before there is room for another. */
private val COLUMN = 420.dp
/** After this long away the feed offers to be read again. */
private const val OLD_MS = 15 * 60_000L
private const val FOLLOWING = "/feed/subscriptions"
internal const val NOTICES = "/feed/notifications"

/** Any list of the website: its header, filters and rows, with paging, and a way out of every problem. */
@Composable
fun PageScreen(desk: Desk, page: Place.Page, room: PaddingValues, late: androidx.compose.runtime.State<Boolean>) {
    if (desk.live.guest && page.path in setOf(FOLLOWING, "/feed/library", "/feed/history")) return GuestPage(desk, page, room)
    val list = remember(page) { desk.feeds.list(page.path) }
    page.postThread?.let { return PostReplies(desk, page, it, list, room) }
    val info = remember(page) { desk.feeds.info("page:${page.path}") }
    // The page may have waited out of sight, and what it shows may have changed on the website since.
    val open by remember(page) { derivedStateOf { desk.sees(page) } }
    LaunchedEffect(page, open) { if (open) desk.load(page) }
    // Empty guest Home, settings and private gates don't need a second browser.
    val warm by remember(page) { derivedStateOf {
        desk.inSight && desk.place === page &&
            desk.player.stage == Stage.HIDDEN && list.rows.hasMedia(desk.prefs.shorts)
    } }
    LaunchedEffect(page, warm) {
        if (warm && !desk.app.stand().playerHeld) {
            delay(1_500)
            // Starting a browser holds the screen up, so it waits until the list has rested. Play starts it at once.
            page.list.rested()
            if (warm && !desk.app.stand().playerHeld) desk.scope.launch { desk.player.prepare() }
        }
    }
    val still = LocalReducedMotion.current
    // Only a tab pressed while its page is open goes to the top. Coming back to the page leaves it as it was.
    if (desk.root(page)) LaunchedEffect(page) {
        val before = desk.top
        snapshotFlow { desk.top }.collect { if (it != before && desk.place === page) if (still) page.list.scrollToItem(0) else page.list.animateScrollToItem(0) }
    }
    val idle = LocalIdle.current
    // A retained tab can return with its last row already visible. Read the restored
    // layout on each visit, even if it never emits another scroll event.
    LaunchedEffect(page, list, idle.value) {
        if (idle.value) return@LaunchedEffect
        withFrameNanos { }
        snapshotFlow {
            val layout = page.list.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()?.index
            if (!idle.value && list.ready && !page.filtering && list.wanted.isEmpty() &&
                last != null && page.settled(list, layout.totalItemsCount) && last >= layout.totalItemsCount - 8)
                list.answers else null
        }.collect { answer ->
            if (answer != null && answer == list.answers && !idle.value && !page.filtering) desk.more(page, list)
        }
    }
    val refreshing by remember(page) { derivedStateOf { list.loading && list.known && page.list.firstVisibleItemIndex == 0 } }
    CompositionLocalProvider(LocalFrom provides remember(page) { From(MAIN, page.path) }) { Pull(refreshing, { desk.load(page, again = true) }) {
        // The rows on the screen can be older than the list, and either may be private.
        val hidden = !desk.proven && (desk.personal(page, info.value?.optJSONObject("head")) || desk.reserved(page, list.rows) || desk.reserved(page, page.laid?.rows))
        // Shapes tell nothing about anybody, so they stay as they are until there is something to hide.
        val plain = page.path != "/feed/library" && info.value.plain
        // First rows that come before the account is proven stay behind the shapes, which do not change until the rows may show.
        val early = hidden && !page.begun && plain && list.problem.isEmpty()
        val shapes = early || list.rows.isEmpty() && page.awaits(list) && plain
        Veil(hidden && !shapes && (list.known || info.value != null || page.path == "/feed/library"), grid = page.list) {
            Rows(desk, page, list, info.value, early, late.value && !desk.proven, if (page.isPost) PaddingValues(bottom = room.calculateBottomPadding() + 72.dp) else room)
        }
        if (page.isPost && list.known && !hidden && !desk.live.person.privateViewing) Column(Modifier.align(Alignment.BottomCenter).padding(bottom = (room.calculateBottomPadding() - 12.dp).coerceAtLeast(0.dp)).fillMaxWidth().background(card)) {
            Divider()
            Action(if (desk.live.guest) "Sign in to comment" else "Comment on YouTube", Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 12.dp)) {
                if (desk.sees(page)) { if (desk.live.guest) desk.app.add() else desk.app.website(page.path, "Add a comment") }
            }
        }
        if (page.path == "/" && !desk.live.guest && desk.proven) FreshPill(desk, page, list, room)
    } }
}

/** Returns once nobody has moved the list for a moment. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal suspend fun LazyGridState.rested() { snapshotFlow { isScrollInProgress }.mapLatest { moving -> if (!moving) delay(700); !moving }.first { it } }

/** Whether the first rows are still to come. Without any, a list is only empty when YouTube has no more of it. */
private fun Place.Page.awaits(list: Listing) = list.problem.isEmpty() && (!list.known || list.rows.isEmpty() && list.more && !filtering)

/** Whether the page, with [total] items on it, holds the rows that [list] has now. */
private fun Place.Page.settled(list: Listing, total: Int) = list.rows.isEmpty() || placed === list.rows && total > (laid?.rows?.size ?: 0)

/** What is above the rows says no more than a title. */
private val JSONObject?.plain get() = this?.optJSONObject("head").let { it == null || it.optString("kind") == "page" }

/** Offers the feed again after a while away. Nothing moves under the reader until they ask for it. */
@Composable
private fun BoxScope.FreshPill(desk: Desk, page: Place.Page, list: Listing, room: PaddingValues) {
    var offered by remember(page) { mutableStateOf(false) }
    LaunchedEffect(list.loading) { if (!list.loading && list.known) { page.readAt = SystemClock.elapsedRealtime(); offered = false } }
    LaunchedEffect(desk.app.foreground, desk.place === page) { if (desk.app.foreground && list.known && page.readAt > 0 && SystemClock.elapsedRealtime() - page.readAt > OLD_MS) offered = true }
    val scope = rememberCoroutineScope()
    AnimatedVisibility(offered && !list.loading, Modifier.align(Alignment.TopCenter).padding(top = room.calculateTopPadding() + 60.dp),
        enter = fadeIn(Motion.quick()) + slideInVertically(Motion.quick()) { -it }, exit = fadeOut(Motion.quickOut()) + slideOutVertically(Motion.quickOut()) { -it }) {
        Action("New videos", Modifier.inert(leaving), tone = Tone.MAIN, icon = Glyph.TO_TOP, small = true) { offered = false; scope.launch { page.list.scrollToItem(0) }; desk.load(page, again = true) }
    }
}

@Composable
private fun Rows(desk: Desk, page: Place.Page, list: Listing, info: JSONObject?, early: Boolean, late: Boolean, room: PaddingValues) {
    val head = info?.optJSONObject("head")
    if (head?.optString("kind") == "missingChannel") return MissingChannel(desk, page, list, room)
    val compact = page.path.startsWith("/playlist") || page.path.startsWith("/feed/history") || page.path == "/feed/library" || page.path.startsWith("/feed/playlists") || page.part.isNotEmpty() || head?.optString("kind") == "channel"
    val shorts = desk.prefs.shorts
    val scope = rememberCoroutineScope()
    val recent = page.filter == RECENT
    var now by remember(recent, list.rows, desk.app.foreground) { mutableLongStateOf(System.currentTimeMillis()) }
    // How much of a video was watched is the account's, and a list of only those would tell it.
    val neutral = !desk.live.guest && !desk.proven && (page.filter == UNWATCHED || page.filter == "Continue watching")
    // The Subscriptions page lists the newest first, so it says which channels posted last.
    val posted = if (page.order == ACTIVE) desk.feeds.list(FOLLOWING).rows else emptyList()
    val open by remember(page) { derivedStateOf { desk.sees(page) } }
    if (page.order == ACTIVE) LaunchedEffect(page, open) { if (open) desk.load(Place.Page(FOLLOWING)) }
    val makers = page.path == FOLLOWING && desk.root(page)
    val still = LocalReducedMotion.current
    fun reload() { scope.launch { desk.load(page, again = true); snapshotFlow { list.loading }.first { !it }; if (list.problem.isEmpty()) page.list.scrollToItem(0) } }
    val signedOut = desk.app.signedOut?.takeIf { page.path == "/" }
    val dim = animateFloatAsState(if (list.wanted.isEmpty()) 1f else .4f, Motion.quick(), label = "waiting rows")
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // A page that has nothing but a message holds it in the middle.
        val middle = maxHeight - room.calculateTopPadding() - room.calculateBottomPadding() - 2.dp
        val columns = (maxWidth / COLUMN).toInt().coerceIn(1, 4)
        val time = if (recent) now else 0
        val asked = remember(list.rows, shorts, page.filter, page.order, page.channel, page.query, page.tidy, time, neutral, posted, columns, makers, page.hiddenNotices) {
            Sought(list.rows, shorts, page.filter, page.order, page.channel, page.query, page.tidy, time, posted, columns, makers, neutral, page.hiddenNotices)
        }
        val laid = laid(page, list, asked, desk.prefs::recall)
        // The list itself waits too, because one without rows would forget how far it was scrolled.
        if (laid == null) return@BoxWithConstraints Column(Modifier.padding(room)) { Bones(page, compact) }
        val rows = if (early) emptyList() else laid.rows
        // Rows can be here and still wait for their order. Until then the page looks as it did before they came.
        val waits = early || page.awaits(list) || list.problem.isEmpty() && rows.isEmpty() && laid.asked.rows !== list.rows
        val shapes = waits && info.plain
        if (!waits) SideEffect { page.shapes.alpha = 0f; page.begun = true }
        if (recent && desk.app.foreground && laid.asked.same(asked)) {
            // Wake at the next cutoff, not once a second for the lifetime of the feed.
            LaunchedEffect(laid) {
                val oldest = rows.filterIsInstance<Video>().minOfOrNull { it.publishedAtMs } ?: return@LaunchedEffect
                delay((oldest + DAY_MS - System.currentTimeMillis()).coerceAtLeast(1))
                now = System.currentTimeMillis()
            }
        }
        LazyVerticalGrid(GridCells.Fixed(columns * 6), Modifier.fillMaxSize(), page.list, room) {
            val whole: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
            // A list holds on to its first row. This one is always there, so a header that arrives after the videos is seen.
            item("top", whole) { Spacer(Modifier.height(1.dp)) }
            if (makers && !early) item("channels", whole) { Following(desk, laid.makers) }
            if (page.path == "/feed/library") item("you", whole) { YouHead(desk, head) }
            else if (page.finding || page.isList && list.known && list.rows.isEmpty()) Unit
            // A plain page has nothing to say but its title, and that is above it already.
            else if (head != null && !page.tagged && !page.isPost && page.part.isEmpty() && (rows.isNotEmpty() || head.optString("kind") != "search") && (head.optString("kind") != "page" || listOf("avatar", "banner", "handle", "text", "lines").any { head.optString(it).isNotEmpty() })) item("head", whole) { PageHead(desk, page, head, rows) }
            val tabs = info?.optJSONArray("tabs").objects().filter { shorts || !it.optString("path").endsWith("/shorts") }
            if (tabs.size > 1 && page.part != "search") stickyHeader("tabs") { Box(Modifier.background(paper)) { Tabs(tabs.map { it.optString("title") to it.optBoolean("on") }) { at -> desk.turn(page, tabs[at].optString("path")) } } }
            val chips = info?.optJSONArray("chips").objects().filter { shorts || it.optString("text") != "Shorts" }
            // The way out of a chosen filter stays.
            if (chips.size > 1 && !page.finding && (!shapes || !early && chips.drop(1).any { it.optBoolean("on") })) item("chips", whole) { Chips(chips.map { it.optString("text") to if (list.wanted.isEmpty()) it.optBoolean("on") else it.optString("text") == list.wanted }) { at ->
                val links = chips[at].optJSONArray("links").objects()
                if (links.isEmpty()) desk.choose(page, chips[at].optString("text")) else desk.sheet = Sheets.Explore(links.map { it.optString("title") to it.optString("path") })
            } }
            if (page.path.startsWith("/results?")) item("sift", whole) { SiftChips(desk, page, shorts) }
            else if (page.hasTools && list.known && !waits && !page.finding && (list.rows.isNotEmpty() || page.path == FOLLOWING)) item("tools", whole) { CollectionTools(desk, page, info, shorts) }
            if (page.order == ACTIVE && list.known && rows.isNotEmpty()) item("active", whole) {
                val news = desk.feeds.list(FOLLOWING)
                val found = laid.ranked
                Label(when {
                    found > 0 -> "The $found of ${laid.channels} channels with the newest loaded videos come first. The others are in YouTube's order."
                    news.loading || !news.known && news.problem.isEmpty() -> "Looking for new activity"
                    else -> "New activity isn't available now. This is YouTube's order."
                }, Modifier.padding(horizontal = Gutter, vertical = 10.dp), 13.5f, muted)
            }
            if (page.part == "playlists") item("sort", whole) { Box(Modifier.padding(horizontal = Gutter, vertical = 6.dp)) { ListSort(desk, page) } }
            if (page.part == "search" && list.known && !list.more && !list.full && rows.isNotEmpty()) item("count", whole) { Heading(if (rows.size == 1) "1 result" else "${rows.size} results") }
            item("signed out", whole) { Notice(signedOut != null, (if (desk.proven && desk.app.people.all.size > 1) "Google signed ${signedOut?.name?.ifEmpty { null } ?: "this account"} out." else "Google signed this account out.") + " You can still watch.", Glyph.WARN) {
                Action("Sign in", tone = Tone.PLAIN, small = true) { signedOut?.let(desk.app::renew) }
            } }
            item("offline", whole) { Notice(desk.app.reach.offline && list.known && !early, "You're offline. This is what was here last.", Glyph.OFFLINE) }
            // What was asked for at the top is missed there, however long the list is.
            if (list.problem.isNotEmpty() && rows.isNotEmpty() && list.renewing) item("not renewed", whole) { Note("This is what was here last. It didn't load again.", icon = Glyph.WARN) { Action("Try again", tone = Tone.PLAIN, small = true) { desk.retry(page) } } }
            val bare = tabs.size <= 1 && chips.size <= 1 && signedOut == null && head?.optString("kind") != "channel" && !page.path.startsWith("/results?") && page.path != FOLLOWING && page.path != "/feed/library"
            val alone = if (bare) Modifier.heightIn(min = middle) else Modifier
            itemsIndexed(rows, { _, row -> row.key }, { _, row -> GridItemSpan(when (row) { is Video -> if (compact && columns == 1) maxLineSpan else 6; is ShortVideo -> if (columns == 1) 3 else 2; is Playlist, is Channel, is Post -> if (columns > 1) 6 else maxLineSpan; else -> maxLineSpan }) }, { _, row -> row::class }) { at, row ->
                // Rows make room and close up, but a page of new ones does not perform its arrival.
                Box(if (still) Modifier else Modifier.animateItem(null, Motion.quick(), Motion.quickOut())) {
                    if (page.path == "/" && desk.live.guest && row is Remark && row.title.contains("search", true) && !row.unclear && rows.size == 1) Box(alone, Alignment.CenterStart) { StartSearch(desk) }
                    else if (row is Remark && row.unclear) Box(if (rows.size == 1) alone else Modifier, Alignment.CenterStart) { Blank(row.title, row.text, Art.PEAK) { Action(if (list.loading) "Loading…" else "Refresh", tone = Tone.MAIN, icon = Glyph.REFRESH, enabled = !list.loading) { reload() }; Action("Open original page") { desk.app.website(page.path, page.title.ifEmpty { "YouTube" }) } } }
                    else if (page.path == "/" && row is Remark && row.title.contains("history", true)) Box(if (rows.size == 1) alone else Modifier, Alignment.CenterStart) { Blank("Your watch history is off", "YouTube needs it to suggest videos. Turn it on, or search for something.", Art.STILL) {
                        Action("History settings", tone = Tone.MAIN) { desk.visit(Destination.HISTORY) }
                        Action("Search") { desk.open(Place.Search()) }
                    } }
                    else Box(Modifier.graphicsLayer { alpha = dim.value }) { when {
                        row is Strip && page.path == "/feed/library" && row.items.all { it is Playlist } -> Column(Modifier.fillMaxWidth()) {
                            TitleRow(row.title, "View all") { if (row.path.isNotEmpty()) desk.follow(row.path, row.title) else desk.open(Place.Page("/feed/playlists", "Playlists")) }
                            for (one in row.items) if (one is Playlist) PlaylistRow(desk, one)
                        }
                        row is Strip && page.path == "/feed/library" -> StripRow(desk, row, "View all")
                        page.isPost && row is Post -> PostWhole(desk, row)
                        page.isPost && row is Comment -> PostComment(desk, page, list, row)
                        head?.optString("kind") == "channel" && row is Title && row.path.isPlaylist -> TitleRow(row.title, "Play all", { desk.follow(row.path, row.title) }) {
                            val videos = rows.drop(at + 1).takeWhile { it is Video }.filterIsInstance<Video>()
                            desk.playAll(videos, row.path.substringAfter("list=").substringBefore('&')) { page.filtered(list.rows, System.currentTimeMillis()).under(row).keeps(videos) }
                        }
                        head?.optString("kind") == "channel" && row is Strip && columns == 1 && row.items.all { it is Video } -> Shelf(desk, row) { page.filtered(list.rows, System.currentTimeMillis()).under(row) }
                        row is Title && (page.path == "/feed/history" || page.path == NOTICES) -> Heading(row.title)
                        row is Playlist && page.path == "/" -> PlaylistCard(desk, row)
                        else -> Row(desk, row, compact)
                    } }
                }
            }
            // Shapes promise that something comes in a moment. When that has been taken back above, the page says what it waits for.
            if (shapes && late && page.path != "/feed/library") item("late", whole) { Box(alone, Alignment.CenterStart) { Late(desk) } }
            else if (waits) item("bones", whole) { Bones(page, compact) }
            else if (list.problem.isNotEmpty()) item("problem", whole) { Box(if (rows.isEmpty()) alone else Modifier, Alignment.CenterStart) { Problem(desk, page, list.problem, rows.isEmpty()) { desk.retry(page) } } }
            else if (rows.isEmpty() && page.path != "/feed/library") item("empty", whole) { Box(alone, Alignment.CenterStart) { Nothing(desk, page, list) } }
            else if (list.more && page.filtering) item("next", whole) {
                Line(Glyph.ADD, if (list.loading) "Loading more" else "Load more", enabled = !list.loading) { desk.further(page) }
            }
            else if (list.more) item("more", whole) { Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) { Spinner() } }
            else if (list.full) item("full", whole) { Full(list) { desk.app.website(page.path, page.title.ifEmpty { "YouTube" }) } }
            if (page.isPost && list.known && !list.more && rows.isNotEmpty() && rows.none { it is Comment }) item("quiet", whole) { Blank("No comments yet", "The first one can be yours.", Art.BLOOM) }
            if (page.path == "/feed/library" && !waits && (list.known || list.problem.isNotEmpty())) item("foot", whole) { YouFoot(desk, rows) }
        }
    }
}

@Composable
private fun Late(desk: Desk) =
    if (desk.app.reach.offline) Blank("You're offline", "This page shows as soon as the connection is back.", Art.PEAK)
    else Blank("Waiting for YouTube", if (desk.live.guest) "This page shows as soon as YouTube answers." else "This page shows as soon as YouTube says whose it is.", Art.PEAK)

@Composable
internal fun Bones(page: Place.Page, compact: Boolean) = if (page.path == "/feed/channels" || page.path == NOTICES) LineBones(8, page.shapes) else if (compact) RowBones(7, page.shapes) else CardBones(3, page.shapes)

/** What the website lists under [head] now. Nothing when that is gone or leads elsewhere. */
private fun List<Entry>.under(head: Entry): List<Entry> {
    val at = indexOfFirst { it.key == head.key && (it is Title && head is Title && it.path == head.path && it.title == head.title || it is Strip && head is Strip && it.path == head.path && it.title == head.title) }
    return (getOrNull(at) as? Strip)?.items ?: if (at < 0) emptyList() else drop(at + 1).takeWhile { it is Video }
}

/** Whether these rows still begin with exactly [videos], and all of them can be watched as before. More may have come after them. */
internal fun List<Entry>.keeps(videos: List<Video>): Boolean {
    fun Video.mark() = Triple(key, id, unavailable)
    return videos.isNotEmpty() && filterIsInstance<Video>().take(videos.size).map { it.mark() } == videos.map { it.mark() }
}

/** Videos of a channel under their title, which [listed] reads anew. The rest of a long group is behind the title. */
@Composable
private fun Shelf(desk: Desk, strip: Strip, listed: () -> List<Entry>) = Column(Modifier.fillMaxWidth()) {
    val videos = strip.items.filterIsInstance<Video>()
    if (strip.path.isPlaylist) TitleRow(strip.title, "Play all", { desk.follow(strip.path, strip.title) }) { desk.playAll(videos, strip.path.substringAfter("list=").substringBefore('&')) { listed().keeps(videos) } }
    else if (strip.title.isNotEmpty()) TitleRow(strip.title, open = if (strip.path.isEmpty()) null else ({ desk.follow(strip.path, strip.title) }))
    for (one in if (strip.path.isEmpty()) videos else videos.take(4)) VideoRow(desk, one)
}

@Composable
private fun ListSort(desk: Desk, page: Place.Page) {
    val now = if (page.path.endsWith("sort=dd")) "sort=dd" else "sort=lad"
    val names = listOf("sort=lad" to "Last video added", "sort=dd" to "Newest playlist")
    Chip(names.first { it.first == now }.second, false, trail = Glyph.DOWN, role = Role.Button) {
        desk.sheet = Sheets.Option("Sort by", names, now) { if (it != now) desk.sorted(page, page.path.substringBefore('?') + "?view=1&" + it) }
    }
}

private val String.isPlaylist get() = startsWith("/playlist?list=")
private val PART = Regex("^/(?:@[^/?]+|(?:channel|c|user)/[^/?]+)/(\\w+)")
/** The tab of a channel, such as "videos". Its first page has none. */
internal val Place.Page.part get() = PART.find(path)?.groupValues?.get(1)?.takeIf { it != "featured" && it != "home" }.orEmpty()
internal val Place.Page.isPost get() = path.startsWith("/post/")

/** The channels that posted last, newest first. One of them shows only its own videos. */
@Composable
private fun Following(desk: Desk, makers: List<Pair<Who, Long>>) {
    if (makers.isEmpty()) return
    LaunchedEffect(makers) { desk.prefs.recall(makers.map { (who) -> who.path }) }
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                items(makers, { it.first.path }) { (who, newest) ->
                    val fresh = desk.prefs.visited(who.path)?.let { newest > it } == true
                    ChannelTile(who, fresh) { desk.open(Place.Page(FOLLOWING, who.name).apply { channel = who.path; note = if (fresh) "New since your last visit" else "Latest videos" }); desk.prefs.visit(who.path) }
                }
            }
            Box(Modifier.heightIn(min = 48.dp).clip(Corner).clickable(role = Role.Button, onClickLabel = "All subscriptions") { desk.open(Place.Page("/feed/channels", "All subscriptions")) }.padding(horizontal = 18.dp), Alignment.Center) { Label("All", size = 14, color = link, weight = FontWeight.Bold) }
        }
        Divider()
    }
}

/** A page about one hashtag. Its bar says all there is to say. */
internal val Place.Page.tagged get() = path.startsWith("/hashtag/")
internal val Place.Page.isList get() = path.startsWith("/playlist?")
/** Watch later and Liked, which YouTube keeps for everyone. They cannot be renamed, shared or deleted. */
internal val Place.Page.kept get() = path == "/playlist?list=WL" || path == "/playlist?list=LL"
private val Place.Page.hasTools get() = searchable || path == NOTICES || path == FOLLOWING && channel.isEmpty()
/** Lists that can be searched on the phone, for what is loaded of them. */
internal val Place.Page.searchable get() = isList || path in setOf("/feed/history", "/feed/channels", "/feed/playlists")
internal val ORDERS = listOf("YouTube order", "A to Z", "Z to A", "Reverse")

/** What picks rows out of a list. The website's own search filters come first where it offers them. */
@Composable
private fun CollectionTools(desk: Desk, page: Place.Page, info: JSONObject?, shorts: Boolean) {
    val scope = rememberCoroutineScope()
    fun top() { scope.launch { page.list.scrollToItem(0) } }
    Column(Modifier.fillMaxWidth()) {
        val names = when {
            page.path == NOTICES && info?.optJSONArray("chips").objects().size < 2 -> listOf("All", "Mentions", "Unread")
            page.path == FOLLOWING -> listOf("All", RECENT, "Videos", "Shorts", "Live", "Posts", "Continue watching")
            page.path == "/feed/history" && info?.optJSONArray("chips").objects().size < 2 -> listOf("All", "Videos", "Shorts")
            else -> emptyList()
        }.filter { shorts || it != "Shorts" }
        if (names.isNotEmpty()) Chips(names.map { (if (it == RECENT) "Today" else it) to (it == page.filter) }) { page.filter = names[it]; top() }
        if (page.path == NOTICES && page.filter != "All") Label(
            if (page.filter == "Mentions") "Loaded notifications that say “mentioned you”" else "Loaded notifications marked unread by YouTube",
            Modifier.padding(horizontal = Gutter, vertical = 6.dp), 13, muted)
        if (page.path == NOTICES && page.hiddenNotices.isNotEmpty()) Line(Glyph.REFRESH, "Show hidden notifications",
            "Hidden for this visit only") { page.hiddenNotices = emptySet() }
        if (page.isList || page.path == "/feed/playlists") Box(Modifier.padding(horizontal = Gutter, vertical = 4.dp)) {
            Chip(page.orderName(page.order), false, trail = Glyph.DOWN, role = Role.Button) { desk.sheet = page.sorting(desk.feeds.list(page.path).rows) }
        }
    }
}

/** YouTube's own order has no one name. It depends on what the list holds. */
private fun Place.Page.orderName(order: String) = when { order != ORDERS[0] -> order; isList -> "Manual order"; else -> "YouTube's order" }
internal fun Place.Page.sorting(rows: List<Entry> = emptyList()): Sheets.Option {
    val orders = when { isList -> playlistOrders(rows); path == "/feed/playlists" -> ORDERS.take(2); path == "/feed/channels" -> listOf(ORDERS[0], ACTIVE) + ORDERS.drop(1); else -> ORDERS }
    return Sheets.Option(if (isList) "Sort videos" else "Sort by", orders.map { it to orderName(it) }, order, mapOf(ACTIVE to "By the newest videos this phone has loaded")) { order = it }
}

/** A page with no rows says why, and what to do next. */
@Composable
private fun Nothing(desk: Desk, page: Place.Page, list: Listing) = when {
    // Rows that the filter would let through may still be to come, whatever page this is.
    page.filtering && (list.more || list.full) -> Sought(desk, page, list)
    page.path.startsWith("/results?") && (!page.filtering || !list.more && !list.full) -> {
        // It is made from the words that were searched for.
        val known = desk.live.guest || desk.proven
        val guess = if (!known) "" else desk.feeds.info("page:${page.path}").value?.optJSONObject("head")?.optString("guess").orEmpty()
        val narrowed = page.sift.picks.isNotEmpty() || page.filtering
        Blank("Nothing found", if (narrowed) "Check the spelling, try fewer words or remove a filter." else "Check the spelling, or try fewer words.", Art.STRATA) {
            if (guess.isNotEmpty()) Action("Search “$guess”", tone = Tone.MAIN) { desk.open(Place.Page(searchPath(guess), guess)) }
            else Action("Change the search", tone = Tone.MAIN, icon = Glyph.SEARCH) { desk.open(Place.Search(if (known) page.title else "")) }
            if (narrowed) Action("Clear filters") { page.filter = "All"; if (page.sift.picks.isNotEmpty()) desk.sift(page, Sift()) }
        }
    }
    page.path == "/" -> StartSearch(desk)
    page.part == "search" -> Blank("Nothing found", "Check the spelling, or try fewer words.", Art.STRATA)
    page.part.isNotEmpty() || desk.feeds.info("page:${page.path}").value?.optJSONObject("head")?.optString("kind") == "channel" -> Blank(if (page.part == "posts" || page.part == "community") "No posts yet" else "No videos yet", "This channel hasn't posted anything.", Art.STILL)
    page.filtering -> Sought(desk, page, list)
    page.path == FOLLOWING || page.path == "/feed/channels" -> Blank("Nothing here yet", "Subscribe to a channel and its new videos appear on this page, newest first.", Art.BLOOM) { Action("Find channels", tone = Tone.MAIN, icon = Glyph.SEARCH) { desk.open(Place.Search()) } }
    page.path.startsWith("/playlist?") -> Blank("Nothing in this playlist", "Find a video and tap Save.", Art.STILL) { Action("Find videos", tone = Tone.MAIN, icon = Glyph.SEARCH) { desk.open(Place.Search()) } }
    page.path == "/feed/history" -> Blank("No history", "Videos you watch appear here.", Art.STILL)
    page.path == "/feed/playlists" -> Blank("No playlists yet", "Save a video to start one.", Art.STILL)
    page.path == "/feed/library" -> Unit
    page.path == NOTICES && page.hiddenNotices.isNotEmpty() -> Blank("No visible notifications", "Your hidden items are unchanged on YouTube.", Art.STILL) {
        Action("Show all") { page.hiddenNotices = emptySet() }
    }
    page.path == NOTICES -> Blank("Your notifications live here", "Subscribe to your favorite channels to hear about their latest videos.", Art.BLOOM) { Action("Open the YouTube page") { desk.visit(Destination.NOTIFICATIONS) } }
    else -> Blank("Nothing here yet", art = Art.STILL)
}

/** The filter lets nothing through of what is here. */
@Composable
private fun Sought(desk: Desk, page: Place.Page, list: Listing) =
    Blank("Nothing found", if (list.more) "Only part of this list is here. Load more, or change what you look for." else if (list.full) "Only the first ${list.rows.size} of this list were looked through. Look for the rest on YouTube." else "Try another word or filter.", Art.STILL) {
        if (list.more) Action(if (list.loading) "Loading…" else "Load more", tone = Tone.MAIN, enabled = !list.loading) { desk.further(page) }
        if (list.full) Action("Open original page") { desk.app.website(page.path, page.title.ifEmpty { "YouTube" }) }
        Action("Reset") { page.query = ""; page.filter = "All"; if (desk.root(page)) page.channel = "" }
    }

@Composable
private fun MissingChannel(desk: Desk, page: Place.Page, list: Listing, room: PaddingValues) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(room)) {
    if (list.problem.isNotEmpty()) Problem(desk, page, list.problem, true) { desk.load(page, true) }
    else Blank("Channel page unavailable", "Try the link again or search YouTube for the channel.", Art.PEAK) {
        Action(if (list.loading) "Loading…" else "Try again", tone = Tone.MAIN, enabled = !list.loading) { desk.load(page, true) }
        Action("Search YouTube") { desk.open(Place.Search(page.title)) }
    }
}

@Composable
private fun StartSearch(desk: Desk) {
    Blank("Start with a search", if (desk.live.guest) "YouTube has no history for you yet. Watch a few videos, or sign in to see your subscriptions here." else "YouTube has no videos to suggest right now.") {
        Action("Search videos", tone = Tone.MAIN, icon = Glyph.SEARCH) { desk.open(Place.Search()) }
        if (desk.live.guest && !desk.live.person.privateViewing) Action("Sign in") { desk.app.add() }
    }
}

@Composable
private fun GuestPage(desk: Desk, page: Place.Page, room: PaddingValues) = Column(Modifier.fillMaxSize().padding(room)) {
    Box(Modifier.weight(1f).fillMaxWidth(), Alignment.CenterStart) { Column(Modifier.verticalScroll(rememberScrollState())) {
        if (desk.live.person.privateViewing) Blank("Incognito is on", "Turn it off to see your subscriptions and playlists.", Art.STILL) { Action("Turn off", tone = Tone.MAIN) { desk.sheet = Sheets.Private } }
        else if (page.path == FOLLOWING) Blank("New videos from your channels", "Sign in to see what the channels you follow have posted.", Art.BLOOM) { Action("Sign in", tone = Tone.MAIN) { desk.app.add() } }
        else Blank("Sign in for your library", "History, playlists and subscriptions live with your Google Account.", Art.ORBIT) { Action("Sign in", tone = Tone.MAIN) { desk.app.add() } }
    } }
    if (page.path == "/feed/library") { Divider(); Line(Glyph.SETTINGS, "Settings", chevron = true) { desk.open(Place.Settings()) } }
}

/** Why a page or its next rows did not come. The website's own page stays within reach. */
@Composable
internal fun Problem(desk: Desk, page: Place.Page?, problem: String, alone: Boolean,
                     open: (() -> Unit)? = page?.let { { desk.app.website(it.path, it.title.ifEmpty { "YouTube" }) } }, again: () -> Unit) {
    if (page?.path == NOTICES && problem != "account" && problem != "limit") {
        if (alone) Blank("Notifications unavailable", "Try again or open the bell on YouTube.", Art.STILL) {
            Action("Try again", tone = Tone.MAIN, icon = Glyph.REFRESH, action = again)
            Action("Open YouTube") { desk.visit(Destination.NOTIFICATIONS) }
        } else Note("More notifications didn’t load") { Action("Try again", tone = Tone.PLAIN, small = true, action = again) }
        return
    }
    val (title, detail) = when (problem) {
        "limit" -> "YouTube asks for a short break" to "Too many requests came from here. Wait a minute and try again."
        "changed" -> "This page looks different now" to "It cannot be shown here yet. The original page still works."
        "account" -> "The account changed" to "It changed while this was loading. Try again."
        else -> (when { page?.path == "/" -> "Home"; page == null || page.title.isEmpty() -> "This"; else -> page.title } + " didn't load") to "YouTube didn't answer. Check your connection and try again."
    }
    if (!alone) return Note(title, icon = Glyph.WARN) {
        Action("Try again", tone = Tone.PLAIN, small = true, action = again)
        if (open != null) Action("Open original page", tone = Tone.PLAIN, small = true, action = open)
    }
    Blank(title, detail, Art.PEAK) {
        Action("Try again", tone = Tone.MAIN, icon = Glyph.REFRESH, action = again)
        if (open != null) Action("Open original page", action = open)
    }
}

/** Where a very long list stops here, though YouTube has more of it. */
@Composable
internal fun Full(list: Listing, open: () -> Unit) = Note("The applet stops at ${list.rows.size}. The rest is on YouTube.") { Action("Open original page", tone = Tone.PLAIN, small = true, action = open) }

/** Pulling down at the top asks for the list again. */
@Composable
private fun Pull(busy: Boolean, refresh: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    val far = with(LocalDensity.current) { 72.dp.toPx() }
    val pulled = remember { Animatable(0f) }
    val now by rememberUpdatedState(refresh)
    var asked by remember { mutableStateOf(false) }
    // A pull that began before the account went away does not finish after it.
    val proven = LocalProven.current
    val lost = remember { booleanArrayOf(false) }
    val finger = remember { booleanArrayOf(false) }
    LaunchedEffect(proven) { if (!proven && finger[0] && !asked) { lost[0] = true; pulled.animateTo(0f, Motion.quick()) } }
    LaunchedEffect(busy, asked) { if (asked && !busy) { kotlinx.coroutines.delay(400); asked = false } ; if (!asked) pulled.animateTo(0f, Motion.quick()) }
    val link = remember(far) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y >= 0 || pulled.value <= 0f || asked) return Offset.Zero
                val take = maxOf(available.y, -pulled.value)
                scope.launch { pulled.snapTo((pulled.value + take).coerceAtLeast(0f)) }
                return Offset(0f, take)
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y <= 0 || source != NestedScrollSource.UserInput || asked || lost[0]) return Offset.Zero
                finger[0] = true
                scope.launch { pulled.snapTo((pulled.value + available.y * .45f).coerceAtMost(far * 1.4f)) }
                return Offset(0f, available.y)
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                finger[0] = false
                if (lost[0]) { lost[0] = false; pulled.animateTo(0f, Motion.quick()) } else if (pulled.value >= far) { asked = true; now(); pulled.animateTo(far * .8f, Motion.quick()) } else if (!asked) pulled.animateTo(0f, Motion.quick())
                return Velocity.Zero
            }
        }
    }
    Box(Modifier.fillMaxSize().nestedScroll(link)) {
        Box(Modifier.graphicsLayer { translationY = pulled.value }, content = content)
        if (pulled.value > 1f || asked) Box(Modifier.align(Alignment.TopCenter).graphicsLayer { translationY = pulled.value * .5f - 18.dp.toPx(); alpha = (pulled.value / far).coerceIn(0f, 1f) }) { Spinner(asked, { pulled.value / far }) }
    }
}

/** A turning arc. While a finger pulls, it follows the finger. */
@Composable
fun Spinner(turning: Boolean = true, part: () -> Float = { 1f }, color: Color = onSurfaceAccent, size: Dp = 28.dp) {
    val turn = if (!turning || LocalAway.current.value) null else androidx.compose.animation.core.rememberInfiniteTransition(label = "spinner").animateFloat(0f, 360f, Motion.turning(), label = "spinner")
    Canvas(Modifier.size(size).semantics { contentDescription = "Loading" }) {
        val wide = 3.dp.toPx()
        drawArc(color, (turn?.value ?: part() * 200f) - 90f, 270f * part().coerceIn(.05f, 1f), false, Offset(wide / 2, wide / 2), Size(this.size.width - wide, this.size.height - wide), style = androidx.compose.ui.graphics.drawscope.Stroke(wide, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}
