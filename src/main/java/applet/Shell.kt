package applet

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Composable
internal fun px(value: Int): Dp = with(LocalDensity.current) { value.toDp() }

/** The applet's pages. The picture of a video lies above this, in a view of its own, and [Controls] above that. */
@Composable
fun Shell(app: App) {
    val desk = app.desk
    Box(Modifier.fillMaxSize()) {
        if (desk != null) {
            key(desk) {
                CompositionLocalProvider(LocalProven provides desk.proven, LocalGrip provides Grip.PAGE) {
                    Screens(desk)
                    // Each of these is a window above the pages, so it goes at once and without a movement. It is only
                    // there again when the same account is proven.
                    val last = remember { arrayOfNulls<Sheets>(1) }
                    desk.sheet?.let { last[0] = it }
                    val video = last[0]?.let(desk::onVideo) == true
                    if (last[0].let { it == null || desk.shows(it) }) CompositionLocalProvider(LocalProven provides if (video) desk.provenHere else desk.proven, LocalGrip provides if (video) Grip.VIDEO else Grip.PAGE) {
                        SheetOf(desk); AskOf(desk)
                    }
                }
            }
            if (desk.sheet.let { it == null || desk.asks(it) } && !covering(desk.player, LocalFrame.current)) Said(app, desk)
        }
    }
}

/** Whether the picture fills the window, so that nothing of the pages below it can be seen. */
internal fun covering(player: Player, frame: Frame) = player.stage == Stage.SHORTS || Stand.filling(player, frame)

/** 1 when the video's page is away, 0 when it fills the window. Read it only while drawing. */
private fun away(player: Player) = when (player.stage) { Stage.WATCH, Stage.MINI -> player.folded.value; else -> if (player.parting != null) player.folded.value else 1f }

@Composable
private fun BoxScope.Screens(desk: Desk) {
    val frame = LocalFrame.current
    val player = desk.player
    val small = player.stage == Stage.WATCH || player.stage == Stage.MINI
    val low = frame.bottom + frame.tabs
    // A field left behind the video would take the keyboard with it whenever the applet has focus again.
    val focus = LocalFocusManager.current
    LaunchedEffect(player.stage == Stage.WATCH) { if (player.stage == Stage.WATCH) focus.clearFocus() }
    // This visibility switch belongs to drawing. Rebuilding the enclosing screen on the first
    // frame of Back would also invalidate the list that has just been uncovered.
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (away(player) == 0f) 0f else 1f }.inert(player.behind)) {
        Travel(desk, low + if (small) frame.bar else 0)
    }
    if (small) {
        val idle = remember(player) { derivedStateOf { !player.spread || !desk.following } }
        CompositionLocalProvider(LocalProven provides desk.provenHere, LocalGrip provides Grip.VIDEO, LocalAway provides idle, LocalIdle provides idle) {
            WatchPage(desk, Modifier.inert(!player.spread || player.untold || covering(player, frame)).graphicsLayer {
                val at = Stand.move(player, frame)
                val part = away(player)
                if (player.origin != null) {
                    // A new video grows out of its own thumbnail.
                    translationY = at.y - at.rest.y
                    alpha = if (player.absent) 0f else (1f - part * 1.2f).coerceIn(0f, 1f)
                } else {
                    // Keep Watch opaque and attached to the picture. Blending two full pages costs a
                    // screen-sized offscreen buffer on every frame of a drag or Back animation.
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = at.scale
                    scaleY = at.scale
                    translationX = at.x
                    translationY = at.y - at.rest.y * at.scale * (1f - part)
                    alpha = if (player.absent || part == 1f) 0f else 1f
                }
            })
        }
    }
    // The Create square rests above the bars and rises with the small player.
    if (desk.creates && player.stage != Stage.SHORTS) {
        // Stand by during a drag. Read drafts only when the button is available.
        val ready = desk.proven && desk.app.foreground && player.browsing
        LaunchedEffect(desk, ready) { if (ready) { delay(1_500); desk.place.list.rested(); desk.readDrafts() } }
        val lift = animateFloatAsState(if (small) frame.bar.toFloat() else 0f, Motion.quick(), label = "lift")
        CreateButton(desk.proven, Modifier.align(Alignment.BottomEnd).padding(end = Gutter, bottom = px(low) + FabLift)
            .graphicsLayer { translationY = -lift.value; alpha = if (small) away(player) else 1f }.inert(player.behind)) { desk.sheet = Sheets.Create }
    }
    // Opening Watch already built the mini player. Keep it idle and transparent at the
    // top so the first frame of Back or a cancelled drag does not have to rebuild it.
    if (small || player.parting != null && desk.following) CompositionLocalProvider(LocalGrip provides Grip.FREE) { MiniBar(desk, Modifier.align(Alignment.BottomCenter).padding(bottom = px(low))) {
        alpha = if (player.origin != null) 0f else ((away(player) - .4f) / .6f).coerceIn(0f, 1f) * (1f - player.dropped.value)
        translationY = player.dropped.value * size.height
    } }
    CompositionLocalProvider(LocalGrip provides Grip.FREE) { TabBar(desk, Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = (1f - away(player)) * size.height }.inert(player.behind)) }
}

/** Whether the page on screen offers to make something. */
private val Desk.creates get() = !live.guest && !live.person.privateViewing && tab == Tab.HOME && root(place)

/**
 * Whether the page stays built while another is open: the first page of a tab, the one a tab would show again, and the
 * one Back leads to. Only lists are worth it, and what is written in a field is not left lying about.
 */
private fun Desk.keeps(place: Place) = place is Place.Page && place.path != "/shorts" && (root(place) || returns(place))

/**
 * The open page, and the way from one to the next. A deeper page comes in from the end edge and Back returns it there.
 * Between tabs the new page is there at once and only shifts a little, in the order of the bar. While a finger holds the Back gesture, [Desk.leaving]
 * moves the page part of the way.
 */
@Composable
private fun Travel(desk: Desk, low: Int) {
    val still = LocalReducedMotion.current
    val seek = remember(desk) { SeekableTransitionState(desk.spot) }
    LaunchedEffect(desk, still) {
        snapshotFlow { desk.leaving to desk.spot }.collectLatest { (part, now) ->
            val beneath = desk.beneath
            when {
                still -> seek.snapTo(now)
                part != null && beneath != null -> seek.seekTo(part * .6f, beneath)
                seek.currentState.place !== now.place -> seek.animateTo(now)
                // Another tab was on its way and shows already, while presses belong to this page again.
                seek.targetState.tab != now.tab -> seek.snapTo(now)
                seek.fraction > 0f -> {
                    // The gesture was given up, so the page goes back to where it rests.
                    coroutineScope { animate(seek.fraction, 0f, animationSpec = Motion.quick()) { at, _ -> launch { seek.seekTo(at) } } }
                    seek.snapTo(now)
                }
                else -> seek.snapTo(now)
            }
        }
    }
    val move = rememberTransition(seek, "place")
    val from = move.currentState
    val to = move.targetState
    // The pages on their way, in the order they came. One that was overtaken stays until all rest, because it may still be fading.
    val going = remember { ArrayList<Spot>() }
    if (from.place === to.place) going.removeAll { it.place !== to.place }
    for (one in listOf(from, to)) going.indexOfFirst { it.place === one.place }.let { at -> if (at < 0) going.add(one) else going[at] = one }
    // A list that was open is kept as it is, so that going back to it only moves it.
    val built = remember { ArrayList<Spot>() }
    built.removeAll { old -> going.none { it.place === old.place } && !desk.keeps(old.place) }
    for (one in going) built.indexOfFirst { it.place === one.place }.let { at -> if (at < 0) built.add(one) else built[at] = one }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        for (one in built.toList()) key(one.place) { Leaf(desk, move, one, going.indexOfFirst { it.place === one.place }, low) }
    }
}

/** One page of [Travel], the [order]th of those on their way, or one that waits out of sight when that is below 0. */
@Composable
private fun Leaf(desk: Desk, move: Transition<Spot>, mine: Spot, order: Int, low: Int) {
    val dp = LocalDensity.current.density
    val shown = move.animateFloat({ fading(initialState, targetState, mine) }, "shown") { if (it.place === mine.place) 1f else 0f }
    val shift = move.animateFloat({ sliding(initialState, targetState, mine) }, "shift") { aside(mine, it) * dp }
    val away = rememberUpdatedState(order < 0)
    // What waits is not laid out anew for a bar that comes or goes meanwhile.
    val held = remember { intArrayOf(low) }
    if (order >= 0) held[0] = low
    Box(Modifier.zIndex(mine.depth + order * .01f).graphicsLayer { alpha = if (away.value) 0f else shown.value; translationX = shift.value }.fillMaxSize().inert(mine.place !== desk.place)) {
        // A page that nobody can see, or that may not be seen now, begins nothing new. It goes on when it is back in sight.
        val idle = remember { derivedStateOf { away.value || !desk.sees(mine.place) } }
        CompositionLocalProvider(LocalAway provides idle, LocalIdle provides idle) { PageOf(desk, mine.place, held[0]) }
    }
}

/** Whether [place] is the open page, with its account proven, the app in front and neither a video nor the website over all of it. */
internal fun Desk.sees(place: Place) = inSight && this.place === place && (live.guest || proven) && player.browsing

/** Whether the page something is on may start nothing now, such as a picture or the next rows. */
internal val LocalIdle = staticCompositionLocalOf<androidx.compose.runtime.State<Boolean>> { mutableStateOf(false) }

/** Whether the page something is on waits out of sight, so that nothing on it turns for nobody. */
internal val LocalAway = staticCompositionLocalOf<androidx.compose.runtime.State<Boolean>> { mutableStateOf(false) }

/** Where a page lies while another is open, in dp from its place. A deeper one is to the end, one before it a little to the start. */
private fun aside(mine: Spot, open: Spot) = when {
    mine.place === open.place -> 0
    mine.tab != open.tab -> if (mine.tab > open.tab) 8 else -8
    mine.depth > open.depth -> 24
    mine.depth < open.depth -> -8
    else -> 0
}

/** Between tabs nothing fades. Two whole pages that can be seen through cost more to draw than all the rest of a tab change. */
private fun fading(from: Spot, to: Spot, mine: Spot): FiniteAnimationSpec<Float> = when {
    from.tab != to.tab -> snap()
    mine.place === to.place -> if (to.depth > from.depth) Motion.page() else Motion.quick()
    mine.place === from.place && to.depth != from.depth -> Motion.pageOut()
    else -> Motion.quickOut()
}

/** Between tabs only the page that comes moves. */
private fun sliding(from: Spot, to: Spot, mine: Spot): FiniteAnimationSpec<Float> = when {
    mine.place === to.place -> if (from.tab == to.tab) Motion.page() else Motion.quick()
    mine.place === from.place && from.tab == to.tab -> if (to.depth < from.depth) Motion.pageOut() else Motion.page()
    else -> Motion.gone()
}

/** One page with the bar that belongs to it. */
@Composable
private fun PageOf(desk: Desk, at: Place, low: Int) {
    // Shorts lie over their page, which stays black below them.
    if (at is Place.Page && at.path == "/shorts" && desk.root(at)) { if (desk.player.limited != null) ShortsLimit(desk, px(low)) else Spacer(Modifier.fillMaxSize().background(Color.Black)); return }
    val clear = if (at is Place.Page && at.path == "/") FabSize + FabLift + 12.dp else 12.dp
    val room = PaddingValues(bottom = px(low) + clear)
    Column(Modifier.fillMaxSize().background(paper)) {
        TopBar(desk, at)
        val late = remember(desk) { mutableStateOf(false) }
        Stuck(desk, late)
        when (at) {
            // The bar comes first and the list a frame later. A list that was kept is there already.
            is Place.Page -> if (steps(2) > 1) PageScreen(desk, at, room, late) else if (at.shapes.alpha > 0f) Bones(at, false)
            is Place.Arrange -> Veil(!desk.proven, lines = true) { ArrangeScreen(desk, at, room) }
            is Place.Search -> SearchScreen(desk, at, room)
            is Place.Settings -> SettingsScreen(desk, at, room)
            is Place.People -> Veil(!desk.proven, lines = true) { PeopleScreen(desk, at, room) }
            is Place.Make -> Veil(!desk.proven, lines = true) { MakeScreen(desk, at, room) }
        }
    }
}

/** How long the account may stay unproven before that is explained, and how long without a connection. */
private const val SLOW = 12_000L
private const val SLOW_OFFLINE = 2_000L

/** What belongs to the account is hidden while it is not proven. When that lasts, this says so and what can be done. [late] tells the page below. */
@Composable
private fun Stuck(desk: Desk, late: MutableState<Boolean>) {
    val app = desk.app
    Unproven(desk, !desk.proven && app.foreground && !app.checking && !desk.live.website, { app.prove() }, late) { Others(app, desk.live.person) }
}

/** The page that plays is proven by itself, so it waits and is asked again by itself, whatever the page behind it says. */
@Composable
internal fun PlayerStuck(desk: Desk) {
    val player = desk.player
    // A video that does not load says so in its own place and has its own button.
    val own = desk.live.playing.now?.owner == desk.owner || player.problem.isNotEmpty() || player.path.isEmpty()
    Unproven(desk, !own && desk.app.foreground && !player.away && !desk.live.website, { player.reprove() })
}

@Composable
private fun Unproven(desk: Desk, waits: Boolean, again: () -> Unit, late: MutableState<Boolean> = remember(desk) { mutableStateOf(false) }, more: @Composable RowScope.() -> Unit = {}) {
    val offline = desk.app.reach.offline
    var tries by remember(desk) { mutableIntStateOf(0) }
    var stuck by late
    // Once it is said it stays, also when the connection comes or goes. Only the answer or another try takes it away.
    LaunchedEffect(desk, waits, tries, offline) { if (!waits) stuck = false else if (!stuck) { delay(if (offline) SLOW_OFFLINE else SLOW); stuck = true } }
    Notice(stuck && waits, when {
        offline -> "You're offline. What belongs to your account is hidden until the connection is back."
        desk.live.guest -> "YouTube is taking a while to answer."
        else -> "YouTube has not said whose page this is, so what belongs to your account is hidden."
    }, if (offline) Glyph.OFFLINE else Glyph.CLOCK) {
        Action("Try again", tone = Tone.PLAIN, small = true) { stuck = false; tries++; again() }
        more()
    }
}
