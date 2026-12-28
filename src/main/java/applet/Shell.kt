package applet

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import computer.nirvana.moksha.runtime.MokshaSettings

internal val TopHeight = 56.dp
/** The raised Create square and the gap it keeps above the bar below it. */
private val FabSize = 56.dp
private val FabLift = 16.dp

@Composable
internal fun px(value: Int): Dp = with(LocalDensity.current) { value.toDp() }

/** The applet's pages. The picture of a video lies above this, in a view of its own, and [Controls] above that. */
@Composable
fun Shell(app: App) {
    val desk = app.desk
    Box(Modifier.fillMaxSize()) {
        if (desk != null) {
            key(desk) {
                Screens(desk)
                SheetOf(desk)
            }
            if (desk.sheet == null && !covering(desk.player, LocalFrame.current)) Said(app, desk)
        }
    }
}

/** Whether the picture fills the window, so that nothing of the pages below it can be seen. */
internal fun covering(player: Player, frame: Frame) = player.stage == Stage.SHORTS || Stand.filling(player, frame)

/** 1 when the video's page is away, 0 when it fills the window. Read it only while drawing. */
private fun away(player: Player) = when (player.stage) { Stage.WATCH, Stage.MINI -> player.folded.value; else -> 1f }

@Composable
private fun BoxScope.Screens(desk: Desk) {
    val frame = LocalFrame.current
    val player = desk.player
    val small = player.stage == Stage.WATCH || player.stage == Stage.MINI
    val low = frame.bottom + frame.tabs
    // The floating Create square shows over the feeds; the feed then needs room to clear it.
    val fab = player.stage == Stage.HIDDEN && !desk.deep && !desk.live.guest && desk.place is Place.Page && desk.tab != Tab.SHORTS
    val content = @Composable {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            val place = desk.place
            if (desk.tab != Tab.SHORTS && place !is Place.Search) TopBar(desk, place)
            val reduceMotion = LocalReducedMotion.current
            AnimatedContent(place, Modifier.weight(1f), transitionSpec = {
                if (reduceMotion) EnterTransition.None togetherWith ExitTransition.None using null
                else fadeIn(Motion.quick()) togetherWith fadeOut(Motion.quick()) using null
            }, label = "place") { at ->
                val clear = if (fab && at is Place.Page) FabSize + FabLift + 12.dp else 12.dp
                val room = PaddingValues(bottom = px(low + if (small) frame.mini else 0) + clear)
                when (at) {
                    is Place.Page -> if (desk.tab != Tab.SHORTS || at.path != "/shorts") PageScreen(desk, at, room) else Spacer(Modifier.fillMaxSize().background(Color.Black))
                    is Place.Arrange -> ArrangeScreen(desk, at, room)
                    is Place.Search -> SearchScreen(desk, at, room)
                    is Place.Settings -> SettingsScreen(desk, at, room)
                    is Place.People -> PeopleScreen(desk, at, room)
                }
            }
        }
    }
    // A field left behind the video would take the keyboard with it whenever the applet has focus again.
    val focus = LocalFocusManager.current
    LaunchedEffect(player.stage == Stage.WATCH) { if (player.stage == Stage.WATCH) focus.clearFocus() }
    val hidden by remember { derivedStateOf { player.stage == Stage.WATCH && player.folded.value == 0f } }
    // A page nobody can see is neither drawn nor read aloud, but it keeps its place.
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (hidden) 0f else 1f }.then(if (hidden) Modifier.clearAndSetSemantics { } else Modifier)) { content() }
    if (player.stage == Stage.WATCH || small && !hidden) WatchPage(desk, Modifier.graphicsLayer {
        translationY = away(player) * (size.height - low - frame.mini)
        alpha = (1f - away(player) * 1.2f).coerceIn(0f, 1f)
    })
    if (small) MiniBar(desk, Modifier.align(Alignment.BottomCenter).padding(bottom = px(low)).graphicsLayer { alpha = ((away(player) - .4f) / .6f).coerceIn(0f, 1f); translationY = if (away(player) == 0f) size.height * 4 else 0f })
    TabBar(desk, Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = (1f - away(player)) * size.height })
    // The raised Create button floats over the feeds, clear of the bar below it.
    if (fab) CreateButton(Modifier.align(Alignment.BottomEnd).padding(end = Gutter, bottom = px(low) + FabLift)) { desk.sheet = Sheets.Create }
}

/** A gold, gently raised square that opens the Create sheet. */
@Composable
private fun CreateButton(modifier: Modifier, press: () -> Unit) {
    val gold = colors.highlight
    val shape = RoundedCornerShape(18.dp)
    Box(modifier.size(56.dp).clip(shape).background(Brush.verticalGradient(listOf(lerp(gold, Color.White, .12f), lerp(gold, Color.Black, .12f))))
        .border(1.dp, lerp(gold, Color.Black, .22f).copy(alpha = .5f), shape)
        .clickable(role = Role.Button, onClick = press).semantics { contentDescription = "Create" }, Alignment.Center) {
        Icon(Glyph.ADD, color = colors.onHighlight, size = 28.dp)
    }
}

@Composable
private fun TopBar(desk: Desk, place: Place) {
    val frame = LocalFrame.current
    val head = if (place is Place.Page && place.path != "/" && (desk.deep || place.title.isEmpty()))
        desk.feeds.info("page:${place.path}").value?.optJSONObject("head") else null
    val name = when (place) {
        // The home feed wears the wordmark; other feeds keep their own name.
        is Place.Page -> if (place.path == "/") "YouTube" else place.title.ifEmpty { head?.optString("title").orEmpty() }
        is Place.Arrange -> "Arrange playback"
        is Place.Settings -> "Settings"
        is Place.People -> "Accounts"
        is Place.Search -> ""
    }
    Row(Modifier.fillMaxWidth().padding(top = px(frame.top)).height(TopHeight).padding(start = if (desk.deep) 4.dp else Gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (desk.deep) IconButton(Glyph.BACK, "Back") { desk.back() }
        val channel = head?.takeIf { it.optString("kind") == "channel" && it.optString("title").isNotBlank() }
        val collapsed by remember(place, channel) { derivedStateOf {
            channel != null && place.list.firstVisibleItemIndex > 0 && place.list.layoutInfo.visibleItemsInfo.none { it.key == "head" }
        } }
        // Keep the return animation alive as the full header comes back into view.
        val scope = key(place) { rememberCoroutineScope() }
        if (collapsed && channel != null) {
            val reduced = LocalReducedMotion.current
            val title = channel.optString("title")
            val handle = channel.optString("handle")
            Row(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, onClickLabel = "Return to channel header") {
                scope.launch { if (reduced) place.list.scrollToItem(0) else place.list.animateScrollToItem(0) }
            }.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(channel.optString("avatar"), title, 32.dp, Modifier.clearAndSetSemantics {})
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Label(title, Modifier.semantics { heading() }, 16, weight = FontWeight.Bold, lines = 1)
                    if (handle.isNotBlank() && LocalDensity.current.fontScale <= 1.3f) Label(handle, size = 12, color = muted, lines = 1)
                }
            }
        } else Label(name, Modifier.weight(1f).padding(horizontal = if (desk.deep) 4.dp else 0.dp).semantics { heading() }, if (desk.deep) 18 else 22, weight = FontWeight.Bold, lines = 1)
        // While the player holds the lower-right corner the floating Create is hidden, so it rides here instead.
        if (place is Place.Page && !desk.deep && !desk.live.guest && desk.player.stage != Stage.HIDDEN) IconButton(Glyph.ADD, "Create") { desk.sheet = Sheets.Create }
        if (place is Place.Page) IconButton(Glyph.SEARCH, "Search") { desk.open(Place.Search()) }
        if (!desk.deep && desk.live.guest) BrowserSettings(desk.app)
        if (desk.live.person.privateViewing) Action("Incognito") { desk.sheet = Sheets.Private }
        else if (!desk.deep) Face(desk.live.person, Modifier.padding(horizontal = 8.dp)) { desk.sheet = Sheets.Accounts }
    }
}

/** The account in use, as a picture or a letter. */
@Composable
fun Face(person: Person, modifier: Modifier = Modifier, size: Dp = 32.dp, press: (() -> Unit)? = null) {
    val touch = if (press == null) Modifier else Modifier.clickable(role = Role.Button, onClick = press).semantics { contentDescription = "Accounts" }
    Box(modifier.size(size.coerceAtLeast(if (press == null) size else 40.dp)).clip(CircleShape).then(touch), Alignment.Center) {
        if (person.avatar.isNotEmpty()) CompositionLocalProvider(LocalImages provides LocalAlbum.current(person)) { Picture(person.avatar, with(LocalDensity.current) { size.roundToPx() }, Modifier.size(size), CircleShape) }
        else Box(Modifier.size(size).background(surface, CircleShape), Alignment.Center) { Icon(Glyph.PERSON, color = muted, size = size * .6f) }
    }
}

@Composable
private fun TabBar(desk: Desk, modifier: Modifier) {
    val frame = LocalFrame.current
    // Under a Short the bar is black like the picture, so both read as one screen.
    val black = desk.tab == Tab.SHORTS
    Column(modifier.fillMaxWidth().background(if (black) Color.Black else card).pointerInput(Unit) { detectTapGestures { } }) {
        if (!black) Divider()
        Row(Modifier.fillMaxWidth().height(px(frame.tabs)).selectableGroup(), Arrangement.SpaceEvenly) {
            for (tab in desk.tabs) {
                val on = tab == desk.tab
                val tint = if (black) Color.White.copy(alpha = if (on) 1f else .65f) else if (on) onSurfaceAccent else muted
                Box(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Tab) { desk.show(tab) }.semantics { selected = on }) {
                    // A slim marker along the top edge calls out the open tab.
                    if (on) Spacer(Modifier.align(Alignment.TopCenter).padding(top = 1.dp).size(32.dp, 3.dp)
                        .background(if (black) Color.White else onSurfaceAccent, RoundedCornerShape(bottomStart = 3.dp, bottomEnd = 3.dp)))
                    Column(Modifier.align(Alignment.Center), Arrangement.Center, Alignment.CenterHorizontally) {
                        Icon(tab.glyph, color = tint)
                        Label(tab.title, Modifier.padding(top = 2.dp), 11, tint, if (on) FontWeight.Bold else FontWeight.Medium, 1)
                    }
                }
            }
        }
        Spacer(Modifier.height(px(frame.bottom)))
    }
}

/** Opens the small bar on a tap or a swipe up, and ends the video on a swipe down. */
internal fun Modifier.miniTouch(player: Player): Modifier = pointerInput(player) { detectTapGestures { player.unfold() } }.pointerInput(player) {
    var moved = 0f
    detectVerticalDragGestures(onDragStart = { moved = 0f }, onDragEnd = { if (moved < -24.dp.toPx()) player.unfold() else if (moved > 24.dp.toPx()) player.close() }) { change, by -> change.consume(); moved += by }
}

@Composable
private fun MiniBar(desk: Desk, modifier: Modifier) {
    val frame = LocalFrame.current
    val player = desk.player
    val now = player.now
    val line = accent
    Row(modifier.fillMaxWidth().height(px(frame.mini)).background(card).drawWithContent {
        drawContent()
        drawRect(colorOf(desk).line, size = size.copy(height = 1f))
        if (!now.live && now.duration > 0) drawRect(line, androidx.compose.ui.geometry.Offset(0f, size.height - 2.dp.toPx()), androidx.compose.ui.geometry.Size(size.width * (now.time / now.duration).toFloat().coerceIn(0f, 1f), 2.dp.toPx()))
    }.miniTouch(player).semantics { onClick("Open the video") { player.unfold(); true } }, verticalAlignment = Alignment.CenterVertically) {
        // The picture itself lies above this.
        Spacer(Modifier.width(px(frame.mini * 16 / 9)))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Label(player.title, size = 14, weight = FontWeight.Medium, lines = 1)
            Label(player.by, size = 12, color = muted, lines = 1)
        }
        IconButton(if (now.playing || now.busy) Glyph.PAUSE else Glyph.PLAY, if (now.playing) "Pause" else "Play") { player.toggle() }
        IconButton(Glyph.CLOSE, "Close the video") { player.close() }
    }
}

private fun colorOf(desk: Desk) = desk.app.palette

/** A short message above the tabs. */
@Composable
internal fun BoxScope.Said(app: App, desk: Desk) {
    val frame = LocalFrame.current
    val told = app.told
    var last by remember { mutableStateOf(told) }
    if (told != null) last = told
    LaunchedEffect(told) { if (told != null) { delay(if (told.action.isEmpty()) 3_500 else 6_500); if (app.told === told) app.told = null } }
    val room = frame.bottom + if (desk.sheet != null || desk.player.stage == Stage.WATCH) 0 else frame.tabs + if (desk.player.stage == Stage.MINI) frame.mini else 0
    // Over a full screen it stays clear of the time and the bar to seek with.
    val lift = if (desk.sheet == null && Stand.filling(desk.player, frame)) 64.dp else 0.dp
    AnimatedVisibility(told != null, Modifier.align(Alignment.BottomCenter).padding(bottom = px(room) + lift), enter = fadeIn(Motion.quick()) + slideInVertically(Motion.quick()) { it / 2 }, exit = fadeOut(Motion.quick())) {
        Row(Modifier.padding(12.dp).widthIn(max = 560.dp).fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(ink).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(last?.text.orEmpty(), Modifier.weight(1f).padding(vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, 14, paper)
            val action = last?.action.orEmpty()
            if (action.isNotEmpty()) Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { val message = last; if (message != null && app.told === message) { app.told = null; message.run() } }.padding(horizontal = 12.dp), Alignment.Center) {
                Label(action, size = 14, color = colors.highlight.takeIf { !colors.dark } ?: colors.accent.let { MokshaLight.accent }, weight = FontWeight.Bold)
            }
        }
    }
}

/** Lies over everything for as long as it is not proven whose page is open. */
@Composable
fun Cover(app: App) {
    val state = app.state
    if (state == State.Welcome) {
        Welcome({ app.chooseEntry(true) }, { app.chooseEntry(false) }) { BrowserSettings(app) }
        return
    }
    val frame = LocalFrame.current
    Column(Modifier.fillMaxSize().background(paper).pointerInput(Unit) { detectTapGestures { } }.padding(top = px(frame.top), bottom = px(frame.bottom))) {
        Row(Modifier.fillMaxWidth().height(TopHeight).padding(start = Gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Label("YouTube", Modifier.weight(1f), 22, weight = FontWeight.Bold)
            if ((app.state as? State.Opening)?.person == Person.GUEST && app.live != null)
                Action("Sign in", tone = Tone.PLAIN) { app.add() }
            BrowserSettings(app)
        }
        when (state) {
            State.Welcome -> Unit
            is State.Opening -> CardBones(3)
            is State.SigningIn -> Middle("Sign in with Google",
                if (state.refused) "The sign-in page did not open. Try again or check Moksha Settings."
                else "Google's own page opens here. This applet never sees your password.") {
                if (app.live?.website != true) Action("Open again", tone = Tone.MAIN) { app.signInAgain() }
                Others(app, state.person)
            }
            is State.Expired -> Middle("Signed out", "YouTube asks ${state.person.name.ifEmpty { "this account" }} to sign in again.") {
                Action("Sign in again", tone = Tone.MAIN) { app.signInAgain() }
                Others(app, state.person)
            }
            is State.Broken -> Middle("YouTube did not open", "Check the connection and try again.") {
                Action("Try again", tone = Tone.MAIN) { app.retry() }
                if (state.person == Person.GUEST) Action("Sign in") { app.add() }
                Others(app, state.person)
            }
            is State.Open -> Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner() }
        }
    }
}

@Composable
private fun BrowserSettings(app: App) {
    IconButton(Glyph.SETTINGS, "Moksha Settings", room = 48.dp) { MokshaSettings.show(app.activity) }
}

@Composable
private fun Middle(title: String, detail: String, actions: @Composable RowScope.() -> Unit) = Box(Modifier.fillMaxSize(), Alignment.Center) { Blank(title, detail, actions) }

@Composable
private fun Others(app: App, person: Person) {
    val next = app.people.all.firstOrNull { it.handle != person.handle } ?: Person.GUEST
    if (person.privateViewing) Action("Leave Incognito") { app.switch(app.people.current) }
    else if (!person.guest) Action(if (next.guest) "Use as guest" else "Use ${next.name}") { app.switch(next) }
}
