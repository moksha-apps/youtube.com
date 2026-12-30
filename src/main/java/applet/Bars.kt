package applet

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// The bars around a page: its title above, the tabs and the small player below, and the message over them.

internal val TopHeight = 56.dp
/** The raised Create square and the gap it keeps above the bar below it. */
internal val FabSize = 52.dp
internal val FabLift = 16.dp

/** A bar with a title. The start pages wear a large one, and every deeper page has its way back beside it. */
@Composable
internal fun PageBar(title: String, detail: String = "", back: (() -> Unit)? = null, night: Boolean = false, press: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val tint = if (night) Night.ink else colors.title
    val touch = if (press == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Back to the top", onClick = press)
    Column(Modifier.fillMaxWidth().background(if (night) Night.page else paper)) {
        Row(Modifier.fillMaxWidth().heightIn(min = TopHeight).padding(start = if (back != null) 4.dp else Gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (back != null) IconButton(Glyph.BACK, "Back", color = tint, action = back)
            Column(Modifier.weight(1f).then(touch).padding(horizontal = if (back != null) 4.dp else 0.dp)) {
                if (title.isNotEmpty()) Label(title, Modifier.semantics { heading() }, if (back != null) held(18f, 1.5f) else held(24f, 1.15f), tint, FontWeight.Bold, roomy(1), spacing = if (back != null) androidx.compose.ui.unit.TextUnit.Unspecified else TITLE)
                if (detail.isNotEmpty()) Label(detail, size = 12.5f, color = if (night) Night.muted else muted, lines = roomy(1))
            }
            actions()
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(if (night) Color.Transparent else line))
    }
}
private val TITLE = androidx.compose.ui.unit.TextUnit(-.02f, androidx.compose.ui.unit.TextUnitType.Em)

/** The bar of one page. A search brings its own field instead. */
@Composable
internal fun TopBar(desk: Desk, place: Place) {
    if (place is Place.Search) return
    val root = desk.root(place)
    val person = desk.live.person
    val night = root && person.privateViewing
    val back: (() -> Unit)? = if (root) null else ({ desk.back() })
    Column {
        Spacer(Modifier.fillMaxWidth().height(px(LocalFrame.current.top)).background(if (night) Night.page else paper))
        when (place) {
            is Place.Page -> if (root) PageBar(if (night) "Incognito" else place.title.ifEmpty { "YouTube" }, night = night) { RootActions(desk, night, place) } else InnerBar(desk, place)
            is Place.Arrange -> PageBar("Arrange playback", back = back)
            is Place.Settings -> PageBar(place.part.title, back = back)
            is Place.People -> PageBar("Manage accounts", back = back)
            is Place.Make -> PageBar(if (place.post) "Create a post" else if (place.audience) "Audience" else if (place.short) "Post a Short" else "Video details", back = back) { MakeActions(desk, place) }
            is Place.Search -> Unit
        }
        if (night) Row(Modifier.fillMaxWidth().background(Night.page).padding(start = Gutter, end = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Label("Nothing you watch or search is saved to your account.", Modifier.weight(1f), 13.5f, Night.muted)
            Action("Turn off", tone = Tone.NIGHT, small = true) { desk.sheet = Sheets.Private }
        }
    }
}

@Composable
private fun RowScope.RootActions(desk: Desk, night: Boolean, place: Place.Page) {
    val tint = if (night) Night.ink else ink
    val guest = desk.live.guest
    if (guest && !night && place.path == "/feed/library") return
    if (!night) IconButton(Glyph.CAST, "Cast", color = tint) { desk.sheet = Sheets.Cast }
    if (!guest && !night) IconButton(Glyph.BELL, "Notifications", color = tint) { desk.open(Place.Page(NOTICES, "Notifications")) }
    IconButton(Glyph.SEARCH, "Search", color = tint) { desk.open(Place.Search()) }
    when {
        night -> IconButton(Glyph.MORE, "Incognito options", color = tint) { desk.sheet = Sheets.Private }
        guest -> Action("Sign in", Modifier.padding(horizontal = 6.dp), small = true) { desk.app.add() }
        else -> Face(desk.face, Modifier.padding(horizontal = 4.dp)) { desk.sheet = Sheets.Accounts }
    }
}

/** What was searched for, ready to be changed, and the way to narrow it. */
@Composable
private fun ResultsBar(desk: Desk, place: Place.Page) = Column(Modifier.fillMaxWidth().background(paper)) {
    val proven = desk.proven
    val many = place.sift.picks.size
    // Inside a channel YouTube offers no filters.
    val within = if (place.path.startsWith("/results?")) "" else place.path.substringBefore("/search")
    Row(Modifier.fillMaxWidth().heightIn(min = TopHeight).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(Glyph.BACK, "Back") { desk.back() }
        Row(Modifier.weight(1f).padding(vertical = 6.dp).heightIn(min = 44.dp).background(card, Corner).border(1.dp, colors.edge, Corner)
            .clickable(proven, role = Role.Button, onClickLabel = "Change the search") { desk.open(Place.Search(place.title, within)) }.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Glyph.SEARCH, color = muted, size = 20.dp)
            Label(if (proven) place.title else "", Modifier.weight(1f).padding(start = 10.dp), 15, lines = 1)
            IconButton(Glyph.CLOSE, "Start a new search", color = muted, size = 20.dp, room = 44.dp) { desk.open(Place.Search(channel = within)) }
        }
        if (within.isNotEmpty()) Spacer(Modifier.width(8.dp)) else IconButton(Glyph.FILTER, if (many == 0) "Filters" else "Filters, $many on", color = if (many == 0) ink else colors.error) { desk.sheet = Sheets.Sifting(place) }
    }
    Divider()
}

/** A channel keeps its name for when its own header has scrolled away. */
@Composable
private fun InnerBar(desk: Desk, place: Place.Page) {
    val head = desk.feeds.info("page:${place.path}").value?.optJSONObject("head")
    val channel = head?.takeIf { it.optString("kind") == "channel" && it.optString("title").isNotBlank() }
    val below by remember(place) { derivedStateOf {
        place.part.isNotEmpty() || place.list.firstVisibleItemIndex > 0 && place.list.layoutInfo.visibleItemsInfo.none { it.key == "head" }
    } }
    val scope = rememberCoroutineScope()
    val still = LocalReducedMotion.current
    val top: () -> Unit = { scope.launch { if (still) place.list.scrollToItem(0) else place.list.animateScrollToItem(0) } }
    val listing = head?.takeIf { it.optString("kind") == "playlist" }
    val bare = listing != null && desk.feeds.list(place.path).let { it.known && it.rows.isEmpty() }
    val hidden = !desk.proven && desk.personal(place, head)
    // Which channel this is belongs to the account, so nothing of it is said or offered while the account is not proven.
    val unnamed = hidden && place.channel.isNotEmpty()
    val title = when { unnamed -> "Subscriptions"; hidden && place.isList && !place.kept -> ""; listing != null && !below && !place.kept && !bare -> ""; channel == null -> place.title.ifEmpty { head?.optString("title").orEmpty() }; below -> channel.optString("title"); else -> "" }
    if (place.path.startsWith("/results?") || place.part == "search") return ResultsBar(desk, place)
    AnimatedContent(place.finding, transitionSpec = { fadeIn(Motion.quick()) togetherWith fadeOut(Motion.quickOut()) }, label = "find") { finding -> Box(Modifier.inert(finding != place.finding)) { if (finding) FindBar(desk, place) else PageBar(title, if (hidden) "" else if (place.kept) listOf(listing?.optString("count").orEmpty(), desk.feeds.list(place.path).playtime()).filter(String::isNotEmpty).joinToString(" · ") else if (place.tagged) head?.optJSONArray("lines").words().joinToString(" · ").replace(" • ", " · ") else if (channel == null) place.note else "", back = { desk.back() }, press = if (channel != null && below) top else null) {
        when {
            place.isPost || unnamed -> Unit
            head?.optString("kind") == "sound" -> IconButton(Glyph.SHARE, "Share sound") { desk.send("https://www.youtube.com${place.path}", "YouTube sound") }
            place.tagged -> IconButton(Glyph.SHARE, "Share hashtag") { desk.send("https://www.youtube.com${place.path}", place.title) }
            place.channel.isNotEmpty() -> {
                IconButton(Glyph.PERSON, "Open the channel") { desk.open(Place.Page(place.channel, place.title)) }
                // The rows name their channel, and the menu needs its identity rather than its name.
                val who = desk.feeds.list(place.path).rows.firstNotNullOfOrNull { (it as? Video)?.by?.takeIf { by -> by.path == place.channel } }
                if (who != null && !desk.live.guest) IconButton(Glyph.BELL, "Notifications from ${place.title}, on YouTube", enabled = desk.proven) { desk.sheet = Sheets.Subscription(who.id, who.path, who.name, null) }
            }
            place.searchable -> {
                if (place.path == "/feed/channels") IconButton(Glyph.SORT, "Sort") { desk.sheet = place.sorting() }
                if (!bare) IconButton(Glyph.SEARCH, "Search this list") { place.find() }
                if (desk.proven && listing?.optBoolean("editable") == true && !place.kept) IconButton(Glyph.EDIT, "Edit playlist") { desk.app.website(place.path, "Edit playlist") }
                if (listing != null) IconButton(Glyph.MORE, "Playlist options") { desk.sheet = Sheets.PlaylistMenu(listing, place) }
                if (place.path == "/feed/playlists" && !desk.live.guest) IconButton(Glyph.ADD, "New playlist") { desk.visit(Destination.PLAYLIST) }
                if (place.path == "/feed/history") IconButton(Glyph.MORE, "History options") { desk.sheet = Sheets.History }
            }
            channel != null -> {
                val id = channel.optString("id")
                if (!desk.live.person.privateViewing) IconButton(Glyph.CAST, "Cast") { desk.sheet = Sheets.Cast }
                IconButton(Glyph.SEARCH, "Search this channel") { desk.open(if (id.matches(Regex("[a-zA-Z0-9_-]+"))) Place.Search(channel = "/channel/$id") else Place.Search()) }
                IconButton(Glyph.MORE, "Channel options") { desk.sheet = Sheets.ChannelMenu(channel, place.path) }
            }
            place.path == NOTICES -> IconButton(Glyph.SETTINGS, "Notification settings") { desk.visit(Destination.SETTINGS, "Notification settings") }
            else -> IconButton(Glyph.SEARCH, "Search") { desk.open(Place.Search()) }
        }
    } } }
}

/** Takes the place of the title while a list is searched. It looks only through what the phone has of the list. */
@Composable
private fun FindBar(desk: Desk, place: Place.Page) = Column(Modifier.fillMaxWidth().background(paper)) {
    Row(Modifier.fillMaxWidth().heightIn(min = TopHeight).padding(start = 4.dp, end = Gutter), verticalAlignment = Alignment.CenterVertically) {
        IconButton(Glyph.BACK, "Close the search") { place.unfind() }
        Veil(!desk.proven, Modifier.weight(1f)) { Field(place.query, { if (desk.proven) place.query = it }, if (place.path == "/feed/history") "Search watch history" else "Find in this list", Modifier.fillMaxWidth().padding(vertical = 6.dp).wished(place.wish, desk.proven), icon = Glyph.SEARCH, high = 44.dp) {
            if (place.query.isNotEmpty()) IconButton(Glyph.CLOSE, "Clear", color = muted, size = 20.dp, room = 44.dp) { place.query = ""; place.wish.ask() }
        } }
    }
    Divider()
}

/** The account in use, as a picture or a letter. */
@Composable
fun Face(person: Person, modifier: Modifier = Modifier, size: Dp = 32.dp, press: (() -> Unit)? = null) {
    val touch = if (press == null) Modifier else Modifier.clickable(role = Role.Button, onClick = press).semantics { contentDescription = "Accounts" }
    Box(modifier.size(if (press == null) size else size.coerceAtLeast(44.dp)).clip(CircleShape).then(touch), Alignment.Center) {
        if (LocalProven.current && person.avatar.isNotEmpty()) CompositionLocalProvider(LocalImages provides LocalAlbum.current(person)) { Picture(person.avatar, with(LocalDensity.current) { size.roundToPx() }, Modifier.size(size), CircleShape) }
        else Box(Modifier.size(size).background(surface, CircleShape), Alignment.Center) { Icon(Glyph.PERSON, color = muted, size = size * .6f) }
    }
}

/** A gold, gently raised square that opens the Create sheet. */
@Composable
internal fun CreateButton(enabled: Boolean, modifier: Modifier, press: () -> Unit) {
    val shape = RoundedCornerShape(4.dp)
    Box(modifier.size(FabSize).shadow(6.dp, shape).background(Gold).border(1.dp, GoldEdge, shape)
        .clickable(enabled = enabled, role = Role.Button, onClick = press).semantics { contentDescription = "Create" }, Alignment.Center) {
        Icon(Glyph.ADD, color = colors.onHighlight, size = 26.dp)
    }
}

@Composable
internal fun TabBar(desk: Desk, modifier: Modifier) {
    val frame = LocalFrame.current
    // Under a Short the bar is dark like the picture, so both read as one screen.
    val dark = desk.tab == Tab.SHORTS
    Column(modifier.fillMaxWidth().background(if (dark) Night.page else card).pointerInput(Unit) { detectTapGestures { } }) {
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(if (dark) Night.ink.copy(alpha = .14f) else line))
        val tabs = desk.tabs
        val mark = if (dark) Night.mark else onSurfaceAccent
        val selectedIndex = tabs.indexOf(desk.tab)
        val position = animateFloatAsState(selectedIndex.coerceAtLeast(0).toFloat(),
            if (LocalReducedMotion.current) snap() else Motion.quick(), label = "selected tab")
        Row(Modifier.fillMaxWidth().height(px(frame.tabs)).selectableGroup().drawBehind {
            if (selectedIndex < 0) return@drawBehind
            val wide = size.width / tabs.size
            val at = position.value.coerceIn(0f, tabs.lastIndex.toFloat())
            val x = if (layoutDirection == LayoutDirection.Rtl) tabs.lastIndex - at else at
            drawRect(mark, Offset(x * wide, 0f), Size(wide, 2.dp.toPx()))
        }) {
            for (tab in tabs) {
                val on = tab == desk.tab
                val tint = if (dark) if (on) Night.ink else Night.muted else if (on) onSurfaceAccent else muted
                Column(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Tab) { desk.show(tab) }.semantics { selected = on }.padding(top = 2.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Icon(tab.glyph, color = tint, size = 23.dp, fill = if (on) mark.copy(alpha = if (dark) .28f else .14f) else Color.Transparent)
                    Label(tab.title, Modifier.padding(top = 2.dp), held(11.5f, 1.2f), tint, if (on) FontWeight.Bold else FontWeight.Medium, 1)
                }
            }
        }
        Spacer(Modifier.height(px(frame.bottom)))
    }
}

/** The small bar follows a finger: up opens the video and down ends it. A tap opens it too. */
@Composable
internal fun Modifier.miniTouch(player: Player): Modifier {
    val frame = LocalFrame.current
    val scope = rememberCoroutineScope()
    return pointerInput(player) { detectTapGestures { if (player.docked) player.unfold() } }.pointerInput(player, frame) {
        val way = (frame.height - frame.bottom - frame.tabs - frame.mini - Stand.place(player, frame).y).coerceAtLeast(1f)
        val speed = VelocityTracker()
        var moved = 0f
        var held = false
        try { detectVerticalDragGestures(
            onDragStart = { held = true; moved = 0f; speed.resetTracking() },
            onDragCancel = { held = false; player.rest(); player.stays() },
            onDragEnd = {
                held = false
                val y = speed.calculateVelocity().y
                when {
                    moved < 0 && (y < -600 || y < 300 && moved < -way * .25f) -> player.unfold(y / way)
                    moved > 0 && (y > 600 || y > -300 && moved > size.height * .5f) -> player.dismiss()
                    else -> { player.rest(y / way); player.stays() }
                }
            }) { change, by ->
            change.consume()
            moved += by
            speed.addPosition(change.uptimeMillis, Offset(0f, moved))
            scope.launch { player.folded.snapTo(1f + moved.coerceAtMost(0f) / way); player.dropped.snapTo(moved.coerceAtLeast(0f) / size.height) }
        } } finally {
            // The window changed under the finger, so nobody tells how the gesture ended.
            if (held) { player.rest(); player.stays() }
        }
    }
}

@Composable
internal fun MiniBar(desk: Desk, modifier: Modifier, move: GraphicsLayerScope.() -> Unit) {
    val frame = LocalFrame.current
    val player = desk.player
    val now = player.now
    // A bar on its way out is only a picture.
    val left = player.parting.takeIf { player.stage == Stage.HIDDEN }
    val mark = onSurfaceAccent
    val rail = line
    // The touch area stays where it is while the bar in it moves, so a finger is measured from one place.
    Box(modifier.fillMaxWidth().height(px(frame.bar)).then(if (player.stage == Stage.MINI) Modifier.miniTouch(player) else Modifier)) { Column(Modifier.fillMaxSize().inert(!player.docked).graphicsLayer(move).background(surface).drawWithContent {
        drawContent()
        drawRect(rail, size = size.copy(height = 1.dp.toPx()))
        if (!now.live && now.duration > 0) drawRect(mark, size = Size(size.width * (now.time / now.duration).toFloat().coerceIn(0f, 1f), 2.dp.toPx()))
    }.semantics { onClick("Open the video") { player.unfold(); true } }) {
        val title = (left?.title ?: player.title).ifEmpty { "Video" }
        val press = left?.let { if (it.ran) Act.PAUSE else Act.PLAY } ?: player.control.press
        val control = player.control
        val by = if (press == Act.CANCEL) "Preparing…" else left?.by ?: player.by
        // It asks for the room that all of it takes. What a low window can't give ends in dots, and the video's own page has the rest.
        if (frame.title > 0) Column(Modifier.fillMaxWidth().height(px(frame.title)).layout { inside, room ->
            desk.app.stand().titled(inside.maxIntrinsicHeight(room.maxWidth))
            inside.measure(room).let { layout(it.width, it.height) { it.place(0, 0) } }
        }.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp)) {
            Label(title, Modifier.weight(1f, false), size = held(14f), color = colors.title, weight = FontWeight.Bold)
            Label(left?.by ?: player.by, size = held(12f), color = muted, lines = 2)
        }
        Row(Modifier.fillMaxWidth().height(px(frame.mini)), verticalAlignment = Alignment.CenterVertically) {
        // The picture itself lies above this.
        Spacer(Modifier.width(px(frame.mini * 16 / 9)))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            if (frame.title == 0) Label(title, size = held(14f), color = colors.title, weight = FontWeight.Bold, lines = 1)
            if (frame.title == 0 || press == Act.CANCEL) Label(by, size = held(12f), color = muted, lines = 1)
        }
        Box(Modifier.size(44.dp).clip(Corner).clickable(role = Role.Button) { player.act(control) }.semantics { contentDescription = press.said(); if (press == Act.CANCEL) stateDescription = "Preparing" }, Alignment.Center) { PressMark(press, colors.title, 22.dp) }
        IconButton(Glyph.CLOSE, "Close the video", room = 44.dp) { player.dismiss() }
        }
    } }
}

/** A short message above the tabs. */
@Composable
internal fun BoxScope.Said(app: App, desk: Desk) {
    val frame = LocalFrame.current
    val told = app.told
    var last by remember { mutableStateOf(told) }
    if (told != null) last = told
    LaunchedEffect(told) { if (told != null) { delay(if (told.action.isEmpty()) 3_500 else 6_500); if (app.told === told) app.told = null } }
    // What it tells about the account goes with the account, even while it fades out.
    if (last?.open == false && !desk.proven) return
    val room = frame.bottom + if (desk.sheet != null || desk.player.stage == Stage.WATCH) 0 else frame.tabs + if (desk.player.stage == Stage.MINI) frame.bar else 0
    // Over a full screen it stays clear of the time and the bar to seek with.
    val lift = if (desk.sheet == null && Stand.filling(desk.player, frame)) 64.dp else 0.dp
    AnimatedVisibility(told != null, Modifier.align(Alignment.BottomCenter).padding(bottom = px(room) + lift), enter = fadeIn(Motion.quick()) + slideInVertically(Motion.quick()) { it / 2 }, exit = fadeOut(Motion.quickOut())) {
        Row(Modifier.inert(leaving).padding(12.dp).widthIn(max = 560.dp).fillMaxWidth().heightIn(min = 48.dp).clip(Corner).background(colors.title).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(last?.text.orEmpty(), Modifier.weight(1f).padding(vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, 14.5f, if (colors.dark) paper else Night.ink)
            val action = last?.action.orEmpty()
            if (action.isNotEmpty()) Box(Modifier.heightIn(min = 48.dp).clip(Corner).clickable(role = Role.Button) { val message = last; if (message != null && app.told === message) { app.told = null; message.run() } }.padding(horizontal = 12.dp), Alignment.Center) {
                Label(action, size = 14.5f, color = if (colors.dark) MokshaLight.accent else Night.mark, weight = FontWeight.Bold)
            }
        }
    }
}
