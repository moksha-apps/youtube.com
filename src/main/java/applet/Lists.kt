package applet

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject

/** How wide one column of videos may become before there is room for another. */
private val COLUMN = 420.dp

internal fun List<Entry>.hasMedia(shorts: Boolean): Boolean = any {
    when (it) {
        is Video -> !it.unavailable
        is ShortVideo -> shorts
        is Strip -> (shorts || !it.shorts) && it.items.hasMedia(shorts)
        else -> false
    }
}

/** Any list of the website: its header, filters and rows, with paging, and a way out of every problem. */
@Composable
fun PageScreen(desk: Desk, page: Place.Page, room: PaddingValues) {
    if (desk.live.guest && page.path in setOf("/feed/subscriptions", "/feed/library", "/feed/history")) return GuestPage(desk, page, room)
    val list = remember(page) { desk.feeds.list(page.path) }
    val info = remember(page) { desk.feeds.info("page:${page.path}") }
    LaunchedEffect(page) { desk.load(page) }
    // Empty guest Home, settings and private gates don't need a second browser.
    val warm by remember(page) { derivedStateOf {
        desk.app.foreground && desk.place === page && !desk.live.website && !desk.app.checking &&
            desk.player.stage == Stage.HIDDEN && list.rows.hasMedia(desk.prefs.shorts)
    } }
    LaunchedEffect(page, warm) {
        if (warm && !desk.app.stand().playerHeld) {
            kotlinx.coroutines.delay(1_500)
            if (warm && !desk.app.stand().playerHeld) desk.scope.launch { desk.player.prepare() }
        }
    }
    if (!desk.deep) LaunchedEffect(desk.top) { if (desk.top > 0) page.list.animateScrollToItem(0) }
    LaunchedEffect(page) {
        snapshotFlow { page.list.layoutInfo.let { !page.filtering && it.totalItemsCount > 0 && (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - 8 } to list.rows.size }.collect { (near, _) -> if (near) desk.more(page) }
    }
    val refreshing by remember(page) { derivedStateOf { list.loading && list.known && page.list.firstVisibleItemIndex == 0 } }
    CompositionLocalProvider(LocalFrom provides remember(page) { From(MAIN, page.path) }) { Pull(refreshing, { desk.load(page, again = true) }) {
        Rows(desk, page, list, info.value, room)
    } }
}

@Composable
private fun Rows(desk: Desk, page: Place.Page, list: Listing, info: JSONObject?, room: PaddingValues) {
    val head = info?.optJSONObject("head")
    if (head?.optString("kind") == "missingChannel") {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(room)) {
            if (list.problem.isNotEmpty()) Problem(list.problem, true) { desk.load(page, true) }
            else Blank("Channel page unavailable", "Try the link again or search YouTube for the channel.") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action(if (list.loading) "Loading…" else "Try again", tone = Tone.MAIN, enabled = !list.loading) { desk.load(page, true) }
                    Action("Search YouTube") { desk.open(Place.Search(page.title)) }
                }
            }
        }
        return
    }
    val compact = page.path.startsWith("/playlist") || page.path.startsWith("/feed/history") || page.path == "/feed/library" || page.path.startsWith("/feed/playlists")
    val shorts = desk.prefs.shorts
    val scope = rememberCoroutineScope()
    val all = remember(list.rows, shorts, desk.gone.toMap()) {
        (if (shorts) list.rows else list.rows.mapNotNull(::withoutShorts)).filter { page.path to it.key !in desk.gone }
    }
    val recent = page.filter == RECENT
    var now by remember(recent, all, desk.app.foreground) { mutableLongStateOf(System.currentTimeMillis()) }
    val shown = remember(all, page.filter, page.order, page.channel, page.query, now) { page.filtered(all, now) }
    if (recent && desk.app.foreground) {
        // Wake at the next cutoff, not once a second for the lifetime of the feed.
        LaunchedEffect(shown, now) {
            val oldest = shown.filterIsInstance<Video>().minOfOrNull { it.publishedAtMs } ?: return@LaunchedEffect
            kotlinx.coroutines.delay((oldest + DAY_MS - System.currentTimeMillis()).coerceAtLeast(1))
            now = System.currentTimeMillis()
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = (maxWidth / COLUMN).toInt().coerceIn(1, 4)
        val rows = remember(shown, columns) { fullLines(shown, columns) }
        LazyVerticalGrid(GridCells.Fixed(columns * 6), Modifier.fillMaxSize(), page.list, room) {
            val whole: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
            // A list holds on to its first row. This one is always there, so a header that arrives after the videos is seen.
            item("top", whole) { Spacer(Modifier.height(1.dp)) }
            if (page.path == "/feed/subscriptions") item("channels", whole) { Group(modifier = Modifier.padding(horizontal = Gutter).padding(bottom = 12.dp)) { Line(Glyph.PERSON, "All your channels") { desk.open(Place.Page("/feed/channels", "Channels")) } } }
            if (page.path == "/feed/history") item("history", whole) {
                Line(Glyph.HISTORY, "Manage watch history", "Pause, resume or clear on YouTube") { desk.app.website(page.path, "Watch history") }
            }
            if (page.path == "/feed/library") item("you", whole) { YouHead(desk, head) }
            // A plain page has nothing to say but its title, and that is above it already.
            else if (head != null && (head.optString("kind") != "page" || listOf("avatar", "banner", "handle", "text", "lines").any { head.optString(it).isNotEmpty() })) item("head", whole) { PageHead(desk, page, head, rows) }
            val tabs = info?.optJSONArray("tabs").objects().filter { shorts || !it.optString("path").endsWith("/shorts") }
            if (tabs.size > 1) item("tabs", whole) { Chips(tabs.map { it.optString("title") to it.optBoolean("on") }) { at -> desk.turn(page, tabs[at].optString("path")) } }
            val chips = info?.optJSONArray("chips").objects().filter { shorts || it.optString("text") != "Shorts" }
            if (chips.size > 1) item("chips", whole) { Chips(chips.map { it.optString("text") to if (list.wanted.isEmpty()) it.optBoolean("on") else it.optString("text") == list.wanted }) { at ->
                val links = chips[at].optJSONArray("links").objects()
                if (links.isEmpty()) desk.choose(page, chips[at].optString("text")) else desk.sheet = Sheets.Explore(links.map { it.optString("title") to it.optString("path") })
            } }
            if (page.path.startsWith("/results?") && list.known) item("searchFilters", whole) {
                val options = info?.optJSONArray("searchFilters").objects()
                if (options.isNotEmpty()) Chips(options.map { it.optString("title") to it.optBoolean("selected") }) { at ->
                    val path = options[at].optString("path")
                    if (path != page.path && path.startsWith("/results?")) desk.open(Place.Page(path, page.title))
                }
                else if (!desk.live.person.privateViewing) Line(Glyph.WEB, "All search filters on YouTube") { desk.app.website(page.path, page.title) }
            }
            if (page.hasTools && list.known) item("tools", whole) { CollectionTools(page, all, shorts) }
            itemsIndexed(rows, { _, row -> row.key }, { _, row -> GridItemSpan(when (row) { is Video -> if (compact && columns == 1) maxLineSpan else 6; is ShortVideo -> 2; is Playlist, is Channel, is Post -> if (columns > 1) 6 else maxLineSpan; else -> maxLineSpan }) }, { _, row -> row::class }) { _, row ->
                if (page.path == "/" && desk.live.guest && row is Remark && row.title.contains("search", true) && !row.again && rows.size == 1) StartSearch(desk)
                else if (row is Remark && row.again) Blank(row.title, row.text) {
                    if (list.loading) Spinner() else Action("Refresh", tone = Tone.MAIN) { scope.launch { desk.load(page, again = true); snapshotFlow { list.loading }.first { !it }; if (list.problem.isEmpty()) page.list.scrollToItem(0) } }
                } else Box(if (list.wanted.isEmpty()) Modifier else Modifier.alpha(.4f)) { if (row is Playlist && page.path == "/") PlaylistCard(desk, row) else Row(desk, row, compact) }
            }
            if (!list.known && list.problem.isEmpty()) item("bones", whole) { if (compact) RowBones(7) else CardBones(3) }
            else if (list.problem.isNotEmpty()) item("problem", whole) { Problem(list.problem, rows.isEmpty()) { if (rows.isEmpty()) desk.load(page, true) else { list.problem = ""; desk.more(page) } } }
            else if (rows.isEmpty() && page.path == "/") item("empty", whole) { StartSearch(desk) }
            else if (rows.isEmpty() && page.hasTools) item("empty", whole) {
                Blank("No matches", if (list.more) "Check the next results or change the filters." else "Try another search or filter.") {
                    if (list.more) Action("Load more") { desk.more(page) }
                    Action("Reset") { page.query = ""; page.filter = "All"; page.channel = "" }
                }
            }
            else if (rows.isEmpty()) item("empty", whole) { Blank("Nothing here yet") }
            else if (list.more && page.filtering) item("next", whole) {
                Line(Glyph.ADD, if (list.loading) "Loading more" else "Load more", enabled = !list.loading) { desk.more(page) }
            }
            else if (list.more) item("more", whole) { Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) { Spinner() } }
        }
    }
}

internal fun Place.Page.playbackList(id: String): String =
    if (filtering || order != "YouTube order") "" else id

private val Place.Page.filtering get() = filter != "All" || query.isNotBlank() || channel.isNotEmpty()
private const val RECENT = "Last 24 hours"
private const val DAY_MS = 86_400_000L

private val Place.Page.hasTools get() = path.startsWith("/results?") || path.startsWith("/playlist?") ||
    path in setOf("/feed/subscriptions", "/feed/history", "/feed/channels", "/feed/playlists")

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

@Composable
private fun CollectionTools(page: Place.Page, rows: List<Entry>, shorts: Boolean) {
    val following = page.path == "/feed/subscriptions"
    val results = page.path.startsWith("/results?")
    val scope = rememberCoroutineScope()
    fun top() { scope.launch { page.list.scrollToItem(0) } }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Label("Filter and sort loaded items", Modifier.padding(horizontal = Gutter), 13, muted)
        if (following) {
            val authors = remember(rows) { subscriptionAuthors(rows) }
            if (authors.isNotEmpty()) Chips(listOf("All channels" to page.channel.isEmpty()) + authors.map { it.name to (it.path == page.channel) }) {
                page.channel = authors.getOrNull(it - 1)?.path.orEmpty()
                top()
            }
        }
        if (following || results) {
            val options = buildList {
                add("All")
                if (following) add(RECENT)
                add("Videos")
                if (shorts) add("Shorts")
                add("Live")
                if (following) { add("Posts"); add("Continue watching") }
                if (results) { add("Channels"); add("Playlists") }
            }
            Chips(options.map { it to (it == page.filter) }) { page.filter = options[it]; top() }
        } else {
            BasicTextField(page.query, { page.query = it }, Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp)
                .background(surface, RoundedCornerShape(8.dp)).padding(14.dp).semantics { contentDescription = "Find in this list" },
                singleLine = true, textStyle = TextStyle(color = ink, fontSize = 15.sp, fontFamily = Sans), cursorBrush = SolidColor(onSurfaceAccent),
                decorationBox = { inner -> Box { if (page.query.isEmpty()) Label("Find in this list", color = muted); inner() } })
        }
        val orders = listOf("YouTube order", "A to Z", "Z to A", "Reverse")
        Chips(orders.map { it to (it == page.order) }) { page.order = orders[it]; top() }
    }
}

/** Side by side, a shelf of Shorts waits until the line above it is full, so that no half line stays empty. */
private fun fullLines(rows: List<Entry>, columns: Int): List<Entry> {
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

@Composable
private fun StartSearch(desk: Desk) {
    Blank("Start with a search", "YouTube has no recommendations to show right now.") {
        Action("Search videos", tone = Tone.MAIN) { desk.open(Place.Search()) }
        if (desk.live.guest && !desk.live.person.privateViewing) Action("Sign in") { desk.app.add() }
    }
}

@Composable
private fun GuestPage(desk: Desk, page: Place.Page, room: PaddingValues) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(room)) {
    if (desk.live.person.privateViewing) {
        Blank("Incognito is on", "Leave Incognito to see subscriptions and playlists.") {
            Action("Leave Incognito", tone = Tone.MAIN) { desk.sheet = Sheets.Private }
        }
        return@Column
    }
    Blank(when (page.path) { "/feed/subscriptions" -> "New videos from your channels"; else -> "Your history and playlists" }, "Sign in to see them here.") { Action("Sign in", tone = Tone.MAIN) { desk.app.add() } }
    if (page.path == "/feed/library") Group(modifier = Modifier.padding(horizontal = Gutter)) { Line(Glyph.SETTINGS, "Settings") { desk.open(Place.Settings()) } }
}

@Composable
internal fun Problem(problem: String, alone: Boolean, again: () -> Unit) {
    val text = when (problem) {
        "limit" -> "YouTube asks for a short break"
        "changed" -> "This page looks different now, and it cannot be shown here yet"
        "account" -> "The account changed while this was loading"
        else -> "This did not load"
    }
    if (alone) Blank(text) { Action("Try again", tone = Tone.MAIN, action = again) } else Note(text, Modifier.padding(Gutter)) { Action("Try again", tone = Tone.PLAIN, action = again) }
}

// ---- Movement -------------------------------------------------------------

/** Pulling down at the top asks for the list again. */
@Composable
private fun Pull(busy: Boolean, refresh: () -> Unit, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val far = with(LocalDensity.current) { 72.dp.toPx() }
    val pulled = remember { Animatable(0f) }
    val now by rememberUpdatedState(refresh)
    var asked by remember { mutableStateOf(false) }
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
                if (available.y <= 0 || source != NestedScrollSource.UserInput || asked) return Offset.Zero
                scope.launch { pulled.snapTo((pulled.value + available.y * .45f).coerceAtMost(far * 1.4f)) }
                return Offset(0f, available.y)
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pulled.value >= far) { asked = true; now(); pulled.animateTo(far * .8f, Motion.quick()) } else if (!asked) pulled.animateTo(0f, Motion.quick())
                return Velocity.Zero
            }
        }
    }
    Box(Modifier.fillMaxSize().nestedScroll(link)) {
        Box(Modifier.graphicsLayer { translationY = pulled.value }) { content() }
        if (pulled.value > 1f || asked) Box(Modifier.align(Alignment.TopCenter).graphicsLayer { translationY = pulled.value * .5f - 18.dp.toPx(); alpha = (pulled.value / far).coerceIn(0f, 1f) }) { Spinner(asked, { pulled.value / far }) }
    }
}

/** A turning arc. While a finger pulls, it follows the finger. */
@Composable
fun Spinner(turning: Boolean = true, part: () -> Float = { 1f }, color: Color = onSurfaceAccent, size: Dp = 28.dp) {
    val turn = if (!turning) null else androidx.compose.animation.core.rememberInfiniteTransition(label = "spinner").animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing)), label = "spinner")
    Canvas(Modifier.size(size).semantics { contentDescription = "Loading" }) {
        val wide = 3.dp.toPx()
        drawArc(color, (turn?.value ?: part() * 200f) - 90f, 270f * part().coerceIn(.05f, 1f), false, Offset(wide / 2, wide / 2), Size(this.size.width - wide, this.size.height - wide), style = androidx.compose.ui.graphics.drawscope.Stroke(wide, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}

@Composable
fun Chips(all: List<Pair<String, Boolean>>, choose: (Int) -> Unit) = LazyRow(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    itemsIndexed(all) { at, (text, on) ->
        Box(Modifier.heightIn(min = 48.dp).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, role = Role.Tab) { if (!on) choose(at) }.semantics { selected = on }, Alignment.Center) {
            val fill = if (!on) surface else if (colors.brand) accent else ink
            Box(Modifier.height(34.dp).background(fill, RoundedCornerShape(10.dp)).padding(horizontal = 14.dp), Alignment.Center) { Label(text, size = 14, color = if (on) (if (colors.brand) onAccent else paper) else ink, weight = FontWeight.Medium, lines = 1) }
        }
    }
}

// ---- Rows -----------------------------------------------------------------

@Composable
fun Row(desk: Desk, row: Entry, compact: Boolean) = when (row) {
    is Video -> if (compact) VideoRow(desk, row) else VideoCard(desk, row)
    is ShortVideo -> ShortCard(desk, row, Modifier.padding(2.dp).fillMaxWidth())
    is Playlist -> PlaylistRow(desk, row)
    is Channel -> ChannelRow(desk, row)
    is Post -> PostCard(desk, row)
    is Segment -> Label(row.words)
    is Comment -> CommentRow(desk, row)
    is Title -> TitleRow(row.title, if (row.path.isEmpty()) null else ({ desk.follow(row.path, row.title) }))
    is Strip -> StripRow(desk, row)
    is Remark -> Blank(row.title, row.text)
}

@Composable
private fun TitleRow(title: String, open: (() -> Unit)?) = Row(Modifier.fillMaxWidth().then(if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClick = open)).heightIn(min = 48.dp).padding(horizontal = Gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Label(title, Modifier.weight(1f).semantics { heading() }, 18, weight = FontWeight.Bold)
    if (open != null) Icon(Glyph.FORWARD, color = muted, size = 20.dp)
}

/** The picture of a video with its length and how much was watched. */
@Composable
fun Thumb(video: Video, modifier: Modifier, corner: Dp = 12.dp, width: Int = 480, preview: Boolean = false) = Box(modifier.aspectRatio(16f / 9f)) {
    Picture(video.image, width, Modifier.fillMaxSize(), RoundedCornerShape(corner))
    if (preview && android.os.Build.VERSION.SDK_INT >= 28) AnimatedPreview(video.preview, Modifier.fillMaxSize().clip(RoundedCornerShape(corner)))
    val badge = when { video.live -> "LIVE"; video.upcoming -> "UPCOMING"; else -> video.length }
    if (badge.isNotEmpty()) Badge(badge, Modifier.align(Alignment.BottomEnd).padding(6.dp), if (video.live) Color(0xFFC2121F) else Color(0xCC000000))
    if (video.seen > 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp).height(3.dp).clip(CircleShape).background(Color(0x99FFFFFF))) { Spacer(Modifier.fillMaxHeight().fillMaxWidth(video.seen / 100f).background(accent)) }
}

@Composable
internal fun Badge(text: String, modifier: Modifier = Modifier, back: Color = Color(0xCC000000)) =
    Label(text, modifier.background(back, RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp), 12, Color.White, FontWeight.Medium, 1)

/** The first letter of a name, for when a picture is missing. */
private fun initial(name: String): String = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "@"

/**
 * A channel or person's picture, with a letter on the brand colour when there is none.
 * Channels are rounded squares and people are round, as the design language asks.
 */
@Composable
fun Avatar(url: String, name: String, size: Dp, modifier: Modifier = Modifier, people: Boolean = false, label: String = "") {
    val shape = if (people) CircleShape else RoundedCornerShape(size * .22f)
    if (url.isNotEmpty()) Picture(url, with(LocalDensity.current) { size.roundToPx() }, modifier.size(size), shape, label)
    else Box(modifier.size(size).clip(shape).background(accent).semantics { if (label.isNotEmpty()) contentDescription = label }, Alignment.Center) {
        Label(initial(name), size = (size.value * .42f).toInt().coerceAtLeast(10), color = onAccent, weight = FontWeight.Bold, lines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.pressing(label: String, hold: () -> Unit, tap: () -> Unit) = combinedClickable(onClickLabel = label, onLongClickLabel = "More", onLongClick = hold, onClick = tap)

internal fun allowPreview(mode: String, unmeteredWifi: Boolean, dataSaver: Boolean, reducedMotion: Boolean): Boolean =
    !reducedMotion && !dataSaver && (mode == "Always" || mode == "Wi-Fi only" && unmeteredWifi)

@Composable
private fun centered(desk: Desk, video: Video): Boolean {
    val page = desk.place as? Place.Page ?: return false
    if (page.path != "/" || LocalFrom.current?.path != "/" || desk.player.stage != Stage.HIDDEN ||
        desk.sheet != null || !desk.app.foreground || desk.live.website || desk.app.checking ||
        desk.live.person.privateViewing || desk.prefs.previews == "Off" || desk.prefs.dataSaver || desk.prefs.reducedMotion) return false
    val held by desk.live.main.held.collectAsState()
    if (held?.owner != desk.owner) return false
    val centered by remember(page, video.key) { derivedStateOf {
        val info = page.list.layoutInfo
        val middle = (info.viewportStartOffset + info.viewportEndOffset) / 2
        !page.list.isScrollInProgress && info.visibleItemsInfo.firstOrNull {
            middle >= it.offset.y && middle < it.offset.y + it.size.height
        }?.key == video.key
    } }
    if (!centered) return false
    val mode = desk.prefs.previews
    var ready by remember(video.key, mode) { mutableStateOf(false) }
    LaunchedEffect(video.key, mode) {
        kotlinx.coroutines.delay(1_000)
        val manager = desk.app.activity.getSystemService(android.net.ConnectivityManager::class.java)
        val network = manager?.getNetworkCapabilities(manager.activeNetwork)
        val wifi = network?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true &&
            network.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        ready = allowPreview(mode, wifi, desk.prefs.dataSaver, desk.prefs.reducedMotion)
    }
    return ready
}

@androidx.annotation.RequiresApi(28)
@Composable
private fun AnimatedPreview(url: String, modifier: Modifier) {
    val images = LocalImages.current ?: return
    var image by remember(url, images) { mutableStateOf<android.graphics.drawable.AnimatedImageDrawable?>(null) }
    LaunchedEffect(url, images) { image = images.preview(url) }
    val animated = image ?: return
    key(animated) {
        androidx.compose.ui.viewinterop.AndroidView(factory = { context ->
            android.widget.ImageView(context).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setImageDrawable(animated)
            }
        }, modifier = modifier)
        DisposableEffect(animated) {
            animated.start()
            onDispose { animated.stop() }
        }
    }
}

@Composable
fun VideoCard(desk: Desk, video: Video) {
    val from = LocalFrom.current
    val menu = { desk.sheet = Sheets.VideoMenu(video, from) }
    Column(Modifier.fillMaxWidth().pressing("Play", menu) { desk.play(video, from) }.padding(bottom = 18.dp)) {
        val preview = android.os.Build.VERSION.SDK_INT >= 28 && video.preview.isNotEmpty() && !video.live &&
            !video.upcoming && !video.unavailable && centered(desk, video)
        Thumb(video, Modifier.fillMaxWidth(), corner = 0.dp, width = 720, preview = preview)
        Row(Modifier.padding(start = Gutter, top = 12.dp)) {
            Avatar(video.by.avatar, video.by.name, 38.dp, Modifier.padding(end = 12.dp).clickable(role = Role.Button) { desk.follow(video.by.path, video.by.name) }, label = "Open ${video.by.name}")
            Column(Modifier.weight(1f)) {
                Label(video.title, size = 16, weight = FontWeight.Bold, lines = 2)
                Label(listOf(video.by.name, video.facts).filter(String::isNotEmpty).joinToString(" · "), Modifier.padding(top = 3.dp), 13, muted, lines = 2)
                if (video.note.isNotEmpty()) Label(video.note, Modifier.padding(top = 2.dp), 12, link, lines = 1)
            }
            IconButton(Glyph.MORE, "More about ${video.title}", color = muted, size = 20.dp) { menu() }
        }
    }
}

@Composable
fun VideoRow(desk: Desk, video: Video, on: Boolean = false, tap: (() -> Unit)? = null) {
    val from = LocalFrom.current
    val menu = { desk.sheet = Sheets.VideoMenu(video, from) }
    Row(Modifier.fillMaxWidth().background(if (on) surface else Color.Transparent).pressing("Play", menu, tap ?: { desk.play(video, from) }).padding(start = Gutter, top = 6.dp, bottom = 6.dp)) {
        Thumb(video, Modifier.width(152.dp), 10.dp, 384)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Label(video.title.ifEmpty { "Unavailable video" }, size = 14, weight = FontWeight.Medium, lines = 2)
            if (video.by.name.isNotEmpty()) Label(video.by.name, Modifier.padding(top = 3.dp), 12, muted, lines = 1)
            if (video.facts.isNotEmpty()) Label(video.facts, size = 12, color = muted, lines = 1)
        }
        IconButton(Glyph.MORE, "More about ${video.title}", color = muted, size = 20.dp) { menu() }
    }
}

@Composable
fun ShortCard(desk: Desk, short: ShortVideo, modifier: Modifier) = Box(modifier.aspectRatio(9f / 16f).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { desk.follow("/shorts/${short.id}") }) {
    Picture(short.image, 360, Modifier.fillMaxSize())
    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD9000000)))).padding(start = 10.dp, end = 10.dp, top = 28.dp, bottom = 8.dp)) {
        Label(short.title, size = 13, color = Color.White, weight = FontWeight.Medium, lines = 2)
        if (short.views.isNotEmpty()) Label(short.views, size = 12, color = Color(0xE6FFFFFF), lines = 1)
    }
}

private fun Desk.show(list: Playlist) = if (list.mix && list.first.isNotEmpty()) player.open("/watch?v=${list.first}&list=${list.id}") else follow("/playlist?list=${list.id}", list.title)

/** A playlist between the large videos of Home, as large as they are. */
@Composable
private fun PlaylistCard(desk: Desk, list: Playlist) = Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { desk.show(list) }.padding(bottom = 18.dp)) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).aspectRatio(16f / 9f)) {
        Picture(list.image, 720, Modifier.fillMaxSize(), RoundedCornerShape(12.dp))
        Badge(list.count.ifEmpty { if (list.mix) "Mix" else "Playlist" }, Modifier.align(Alignment.BottomEnd).padding(8.dp))
    }
    Label(list.title, Modifier.padding(horizontal = Gutter).padding(top = 10.dp), 16, weight = FontWeight.Medium, lines = 2)
    if (list.lines.isNotEmpty()) Label(list.lines.take(2).joinToString(" · "), Modifier.padding(horizontal = Gutter).padding(top = 3.dp), 13, muted, lines = 2)
}

@Composable
fun PlaylistRow(desk: Desk, list: Playlist) = Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { desk.show(list) }.padding(horizontal = Gutter, vertical = 6.dp)) {
    Box(Modifier.width(152.dp).aspectRatio(16f / 9f)) {
        Picture(list.image, 384, Modifier.fillMaxSize(), RoundedCornerShape(10.dp))
        Badge(list.count.ifEmpty { if (list.mix) "Mix" else "Playlist" }, Modifier.align(Alignment.BottomEnd).padding(6.dp))
    }
    Column(Modifier.weight(1f).padding(start = 12.dp)) {
        Label(list.title, size = 14, weight = FontWeight.Medium, lines = 2)
        for (line in list.lines.take(2)) Label(line, Modifier.padding(top = 2.dp), 12, muted, lines = 1)
    }
}

@Composable
fun ChannelRow(desk: Desk, channel: Channel) = Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { desk.follow(channel.who.path, channel.who.name) }.padding(horizontal = Gutter, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Avatar(channel.who.avatar, channel.who.name, 56.dp)
    Column(Modifier.weight(1f).padding(start = 14.dp)) {
        Label(channel.who.name, size = 16, weight = FontWeight.Medium, lines = 1)
        Label(listOf(channel.handle, channel.subscribers).filter(String::isNotEmpty).joinToString(" · "), size = 13, color = muted, lines = 1)
    }
    Icon(Glyph.FORWARD, color = muted, size = 20.dp)
}

@Composable
private fun StripRow(desk: Desk, strip: Strip) = Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
    if (strip.title.isNotEmpty()) TitleRow(strip.title, if (strip.path.isEmpty()) null else ({ desk.follow(strip.path, strip.title) }))
    val from = LocalFrom.current
    LazyRow(contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(strip.items, { it.key }, { it::class }) { one ->
            when (one) {
                is ShortVideo -> ShortCard(desk, one, Modifier.width(156.dp))
                is Video -> Column(Modifier.width(220.dp).pressing("Play", { desk.sheet = Sheets.VideoMenu(one, from) }) { desk.play(one, from) }) {
                    Thumb(one, Modifier.fillMaxWidth(), width = 480)
                    Label(one.title, Modifier.padding(top = 8.dp), 14, weight = FontWeight.Medium, lines = 2)
                    Label(listOf(one.by.name, one.facts).filter(String::isNotEmpty).joinToString(" · "), Modifier.padding(top = 2.dp), 12, muted, lines = 1)
                }
                is Playlist -> Column(Modifier.width(180.dp).clickable(role = Role.Button) { desk.show(one) }) {
                    Box { Picture(one.image, 384, Modifier.fillMaxWidth().aspectRatio(16f / 9f), RoundedCornerShape(12.dp)); if (one.count.isNotEmpty()) Badge(one.count, Modifier.align(Alignment.BottomEnd).padding(6.dp)) }
                    Label(one.title, Modifier.padding(top = 8.dp), 14, weight = FontWeight.Medium, lines = 2)
                    one.lines.firstOrNull()?.let { Label(it, size = 12, color = muted, lines = 1) }
                }
                is Channel -> Column(Modifier.width(88.dp).clickable(role = Role.Button) { desk.follow(one.who.path, one.who.name) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(one.who.avatar, one.who.name, 64.dp)
                    Label(one.who.name, Modifier.padding(top = 6.dp), 12, lines = 1)
                }
                is Post -> Box(Modifier.width(300.dp)) { PostCard(desk, one) }
                else -> Unit
            }
        }
    }
}

/** Text whose links open here when this applet can show them. */
@Composable
fun Linked(desk: Desk, words: Words, modifier: Modifier = Modifier, size: Int = 14, lines: Int = Int.MAX_VALUE) {
    val tint = link
    val text = remember(words, tint) {
        buildAnnotatedString {
            append(words.text)
            for ((start, length, to) in words.links) if (start >= 0 && length > 0 && start + length <= words.text.length && to.isNotEmpty())
                addLink(LinkAnnotation.Clickable(to, TextLinkStyles(SpanStyle(color = tint))) { Regex("^#(\\d+)$").find(to)?.let { desk.player.seek(it.groupValues[1].toDouble()) } ?: desk.follow(to) }, start, start + length)
        }
    }
    BasicText(text, modifier, TextStyle(color = ink, fontSize = size.sp, lineHeight = (size * 1.42f).sp, fontFamily = Sans), maxLines = lines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

internal data class PostLink(val label: String, val path: String)

// Shelves use the position as a row key. Only the post's own ID identifies the discussion.
internal fun Post.discussion(privateViewing: Boolean): PostLink? {
    if (privateViewing || !id.matches(Regex("[a-zA-Z0-9_-]{1,256}"))) return null
    return PostLink(if (poll.isEmpty()) "View discussion on YouTube" else "View poll on YouTube", "/post/$id")
}

@Composable
fun PostCard(desk: Desk, post: Post) = Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(card).border(1.dp, line, RoundedCornerShape(16.dp)).padding(bottom = 8.dp)) {
    Row(Modifier.clickable(role = Role.Button) { desk.follow(post.by.path, post.by.name) }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Picture(post.by.avatar, 88, Modifier.size(36.dp), CircleShape)
        Column(Modifier.padding(start = 10.dp)) { Label(post.by.name, size = 14, weight = FontWeight.Medium, lines = 1); Label(post.age + if (post.members) " · Members only" else "", size = 12, color = muted) }
    }
    var all by remember { mutableStateOf(false) }
    if (post.body.text.isNotEmpty()) Linked(desk, post.body, Modifier.clickable { all = !all }.padding(horizontal = 14.dp, vertical = 4.dp), 15, if (all) Int.MAX_VALUE else 6)
    if (post.images.size == 1) Picture(post.images[0], 1080, Modifier.fillMaxWidth().padding(top = 8.dp).aspectRatio(1f), fit = true)
    else if (post.images.isNotEmpty()) LazyRow(Modifier.padding(top = 8.dp), contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(post.images) { Picture(it, 720, Modifier.size(260.dp), RoundedCornerShape(12.dp)) } }
    for (choice in post.poll) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
        .border(1.dp, if (choice.chosen) onSurfaceAccent else line, RoundedCornerShape(10.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (choice.image.isNotEmpty()) Picture(choice.image, 160, Modifier.padding(end = 10.dp).size(56.dp), RoundedCornerShape(6.dp))
        Label(choice.text, Modifier.weight(1f), 14)
        if (choice.share.isNotEmpty()) Label(choice.share, size = 13, color = muted)
        if (choice.chosen) Icon(Glyph.CHECK, color = onSurfaceAccent, size = 20.dp)
    }
    if (post.total.isNotEmpty()) Label(post.total, Modifier.padding(horizontal = 14.dp), 12, muted)
    post.video?.let { VideoRow(desk, it) }
    Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Fact(Glyph.LIKE, post.likes, post.vote == "like")
        if (post.comments.isNotEmpty()) Fact(Glyph.COMMENT, post.comments)
    }
    post.discussion(desk.live.person.privateViewing)?.let { link ->
        Line(Glyph.WEB, link.label) { desk.app.website(link.path, link.label) }
    }
}

@Composable
private fun Fact(glyph: Glyph, text: String, on: Boolean = false) = Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(glyph, color = if (on) onSurfaceAccent else muted, size = 18.dp); Label(text, Modifier.padding(start = 6.dp), 13, muted)
}

@Composable
fun CommentRow(desk: Desk, it: Comment, child: Boolean = false, video: String = "", open: (() -> Unit)? = null) = Row(Modifier.fillMaxWidth().padding(start = if (child) 40.dp else Gutter, end = Gutter, top = 10.dp, bottom = 6.dp)) {
    Avatar(it.by.avatar, it.by.name, if (child) 28.dp else 36.dp, Modifier.clickable(role = Role.Button) { desk.follow(it.by.path, it.by.name) }, people = !it.owner, label = "Open ${it.by.name}")
    Column(Modifier.weight(1f).padding(start = 12.dp)) {
        if (it.pinned.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) { Icon(Glyph.PIN, color = muted, size = 13.dp); Label(it.pinned, Modifier.padding(start = 4.dp), 12, muted, lines = 1) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlowRow(Modifier.weight(1f, false), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (it.by.name.isNotBlank()) Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                    val highlight = if (it.owner) Modifier.background(colors.highlight, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp) else Modifier
                    Label(it.by.name, Modifier.weight(1f, false).then(highlight), 12, if (it.owner) colors.onHighlight else muted, FontWeight.Medium, 1)
                    if (it.by.verified) Icon(Glyph.CHECK, Modifier.padding(start = 4.dp)
                        .semantics { contentDescription = "Verified author" }.background(ink, CircleShape).padding(2.dp), color = paper, size = 11.dp)
                }
                if (it.age.isNotBlank()) Label(it.age, size = 12, color = muted, lines = 1)
            }
            val comment = it.key
            if (!desk.live.person.privateViewing && comment.isNotEmpty() && commentPath(video, comment) != null) {
                IconButton(Glyph.MORE, "Comment options", color = muted, size = 20.dp) {
                    if (desk.player.id == video) desk.sheet = Sheets.CommentOptions(video, it)
                }
            }
        }
        var all by remember { mutableStateOf(open == null && !child) }
        Linked(desk, it.body, Modifier.clickable { all = !all }.padding(vertical = 3.dp), 14, if (all) Int.MAX_VALUE else 5)
        Row(Modifier.heightIn(min = if (open != null) 44.dp else 28.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Glyph.LIKE, color = if (it.vote == "like") onSurfaceAccent else muted, size = 15.dp)
            Label(it.likes, Modifier.padding(start = 5.dp, end = 14.dp), 12, muted)
            if (it.hearted) Icon(Glyph.HEART, color = colors.error, size = 14.dp)
            if (!desk.live.guest && it.key.isNotEmpty() && commentPath(video, it.key) != null) {
                val comment = it
                Action("Reply", tone = Tone.PLAIN) { if (video == desk.player.id) desk.sheet = Sheets.Draft(video, comment.key, comment.by.name) }
            }
            if (it.replies > 0 && open != null) Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = open).padding(horizontal = 10.dp), Alignment.Center) { Label(if (it.replies == 1) "1 reply" else "${it.replies} replies", size = 13, color = link, weight = FontWeight.Bold) }
        }
    }
}

/** One line of a menu or of settings. */
@Composable
fun Line(glyph: Glyph?, text: String, detail: String = "", on: Boolean? = null, enabled: Boolean = true, press: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(enabled = enabled, role = if (on == null) Role.Button else Role.Switch, onClick = press).semantics { if (on != null) toggleableState = if (on) androidx.compose.ui.state.ToggleableState.On else androidx.compose.ui.state.ToggleableState.Off }
        .heightIn(min = 54.dp).padding(horizontal = Gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    if (glyph != null) Icon(glyph, Modifier.padding(end = 16.dp), if (enabled) ink else colors.onDisabled, 22.dp)
    Column(Modifier.weight(1f)) { Label(text, size = 15, color = if (enabled) ink else colors.onDisabled); if (detail.isNotEmpty()) Label(detail, size = 13, color = muted) }
    if (on != null) Switch(on)
}

@Composable
private fun Switch(on: Boolean) {
    val at by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, Motion.quick(), label = "switch")
    val (yes, no, dot) = Triple(accent, muted, if (on) onAccent else paper)
    Canvas(Modifier.padding(start = 12.dp).size(44.dp, 26.dp)) {
        drawRoundRect(no, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2), alpha = 1f - at)
        drawRoundRect(yes, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2), alpha = at)
        drawCircle(dot, size.height * .36f, Offset(size.height / 2 + (size.width - size.height) * at, size.height / 2))
    }
}

// ---- Heads ----------------------------------------------------------------

@Composable
private fun YouHead(desk: Desk, head: JSONObject?) = Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
    val person = desk.app.people.all.find { it.handle == desk.live.person.handle } ?: desk.live.person
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { desk.sheet = Sheets.Accounts }.padding(Gutter), verticalAlignment = Alignment.CenterVertically) {
        Face(person, size = 64.dp)
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Label(person.name.ifEmpty { head?.optString("title").orEmpty() }, size = 20, weight = FontWeight.Bold, lines = 1)
            Label(person.detail.ifEmpty { "Switch account" }, size = 13, color = muted, lines = 1)
        }
        Icon(Glyph.DOWN, color = muted)
    }
    Group(modifier = Modifier.padding(horizontal = Gutter)) {
        Line(Glyph.HISTORY, "History") { desk.open(Place.Page("/feed/history", "History")) }
        Line(Glyph.CLOCK, "Watch later") { desk.open(Place.Page("/playlist?list=WL", "Watch later")) }
        Line(Glyph.LIKE, "Liked videos") { desk.open(Place.Page("/playlist?list=LL", "Liked videos")) }
        Line(Glyph.LIST, "Playlists") { desk.open(Place.Page("/feed/playlists", "Playlists")) }
        Line(Glyph.ADD, "Create") { desk.sheet = Sheets.Create }
        DestinationLine(desk, Destination.CHANNEL, Glyph.PERSON)
        DestinationLine(desk, Destination.NOTIFICATIONS)
        Line(Glyph.WEB, "Your videos", "Manage your channel in YouTube Studio") { desk.sheet = Sheets.Studio }
        DestinationLine(desk, Destination.BILLING)
        DestinationLine(desk, Destination.DOWNLOADS)
        Line(Glyph.SETTINGS, "Settings") { desk.open(Place.Settings()) }
    }
}

internal fun canSharePlaylist(id: String, visibility: String, canSave: Boolean): Boolean {
    if (!id.matches(Regex("[A-Za-z0-9_-]{3,}"))) return false
    return visibility == "public" || visibility == "unlisted" || (visibility.isEmpty() && canSave)
}

@Composable
private fun PageHead(desk: Desk, page: Place.Page, head: JSONObject, rows: List<Entry>) = when (head.optString("kind")) {
    "playlist" -> Column(Modifier.fillMaxWidth().padding(Gutter)) {
        val videos = rows.filterIsInstance<Video>()
        val image = head.optString("image").ifEmpty { videos.firstOrNull()?.image.orEmpty() }
        if (image.isNotEmpty()) Picture(image, 720, Modifier.widthIn(max = 480.dp).fillMaxWidth().aspectRatio(16f / 9f), RoundedCornerShape(16.dp))
        Label(head.optString("title"), Modifier.padding(top = 14.dp), 22, weight = FontWeight.Bold)
        val by = head.optString("by")
        val maker = head.optString("handle").ifEmpty { head.optString("channel").let { if (it.isEmpty()) "" else "/channel/$it" } }
        if (maker.isNotEmpty() && by.isNotEmpty()) Label(by, Modifier.clickable(role = Role.Button) { desk.follow(maker, by) }.padding(vertical = 6.dp), 14, onSurfaceAccent, weight = FontWeight.Medium)
        Label(listOf(if (maker.isEmpty()) by else "", head.optString("count"), head.optString("privacy").replaceFirstChar(Char::uppercase)).filter(String::isNotEmpty).joinToString(" · "), Modifier.padding(top = 4.dp), 13, muted)
        if (head.optString("text").isNotEmpty()) Label(head.optString("text"), Modifier.padding(top = 8.dp), 14, lines = 3)
        if (videos.any { !it.unavailable }) Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(10.dp)) {
            val id = page.playbackList(head.optString("id"))
            Action(if (id.isEmpty()) "Play shown" else "Play all", Modifier.weight(1f), Tone.MAIN) { desk.playAll(videos, id) }
            Action("Shuffle", Modifier.weight(1f)) { desk.playAll(videos.shuffled(), "") }
        }
        if (videos.any { !it.unavailable }) Line(Glyph.QUEUE, "Arrange playback", "Choose videos in order without editing the playlist") {
            desk.open(Place.Arrange(videos))
        }
        val id = head.optString("id")
        if (head.optBoolean("editable") && id.length > 2) {
            Line(Glyph.LIST, "Manage playlist", "Edit, reorder or invite collaborators on YouTube") { desk.app.website(page.path, "Manage playlist") }
        }
        val shares = canSharePlaylist(id, head.optString("privacy"), head.optBoolean("keepable"))
        if (shares || head.optBoolean("keepable")) Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
            val now = head.optBoolean("kept")
            val on = desk.actions.chosen["kept $id"]?.let { it == "true" } ?: now
            if (head.optBoolean("keepable")) Pill(Glyph.SAVE, if (on) "Saved" else "Save playlist", on) { desk.actions.keep(id, now, !on, page.path) }
            if (shares) Pill(Glyph.SHARE, "Share") { desk.send("https://www.youtube.com/playlist?list=$id", head.optString("title")) }
        }
    }
    else -> Column(Modifier.fillMaxWidth()) {
        if (head.optString("banner").isNotEmpty()) Picture(head.optString("banner"), 1080, Modifier.fillMaxWidth().padding(horizontal = 12.dp).aspectRatio(if (LocalFrame.current.wide) 8f else 4.4f), RoundedCornerShape(14.dp))
        Row(Modifier.padding(Gutter), verticalAlignment = Alignment.CenterVertically) {
            Avatar(head.optString("avatar"), head.optString("title"), 72.dp, Modifier.padding(end = 16.dp))
            Column(Modifier.weight(1f)) {
                Label(head.optString("title"), size = 22, weight = FontWeight.Bold, lines = 2)
                val facts = listOf(head.optString("handle")) + head.optJSONArray("lines").words()
                Label(facts.filter(String::isNotEmpty).joinToString(" · "), Modifier.padding(top = 3.dp), 13, muted, lines = 2)
            }
        }
        if (head.optString("text").isNotEmpty()) { var all by remember { mutableStateOf(false) }; Label(head.optString("text"), Modifier.clickable { all = !all }.padding(horizontal = Gutter, vertical = 4.dp), 14, muted, lines = if (all) Int.MAX_VALUE else 2) }
        val channel = head.optString("id")
        if (channel.matches(Regex("[a-zA-Z0-9_-]+"))) {
            val path = "/channel/$channel"
            Row(Modifier.padding(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(Glyph.SEARCH, "Search channel") { desk.open(Place.Search(channel = path)) }
                Pill(Glyph.SHARE, "Share") { desk.send("https://www.youtube.com$path", head.optString("title")) }
            }
        }
        if (channel.isNotEmpty() && !desk.live.guest) Line(Glyph.WEB, "Channel options", "Check alerts and membership on YouTube") { desk.app.website(page.path, "Channel options") }
        if (channel.isNotEmpty() && head.optBoolean("subscribable")) Follow(desk, channel, head.optBoolean("subscribed"), Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp), page.path)
    }
}

/** Subscribe, or leave after one question. [page] is the channel's page, when that is what is open. */
@Composable
fun Follow(desk: Desk, channel: String, now: Boolean, modifier: Modifier = Modifier, page: String = "") {
    val on = desk.actions.chosen["subscribed $channel"]?.let { it == "true" } ?: now
    Action(if (on) "Subscribed" else "Subscribe", modifier, if (on) Tone.SOFT else Tone.MAIN) { if (on) desk.sheet = Sheets.Leave(channel, now, page, desk.player.id) else desk.actions.subscribe(channel, now, true, page) }
}

// ---- Placeholders ---------------------------------------------------------

@Composable
fun CardBones(count: Int) = Loading {
    repeat(count) {
        BoneShape(10.dp, 10.dp, Modifier.fillMaxWidth().padding(horizontal = 12.dp).layout { measured, space -> val wide = space.maxWidth; val it = measured.measure(Constraints.fixed(wide, wide * 9 / 16)); layout(wide, it.height) { it.place(0, 0) } })
        Row(Modifier.padding(Gutter, 10.dp, Gutter, 18.dp)) {
            BoneShape(38.dp, 38.dp, shape = CircleShape)
            Column(Modifier.padding(start = 12.dp)) { Bone(.9f, size = 16); Bone(.55f, size = 13) }
        }
    }
}

@Composable
fun RowBones(count: Int) = Loading {
    repeat(count) { Row(Modifier.padding(horizontal = Gutter, vertical = 6.dp)) { BoneShape(152.dp, 85.dp, shape = RoundedCornerShape(10.dp)); Column(Modifier.padding(start = 12.dp)) { Bone(.95f, size = 14); Bone(.7f, size = 14); Bone(.5f, size = 12) } } }
}
