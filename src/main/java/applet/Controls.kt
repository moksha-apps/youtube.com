package applet

import android.os.SystemClock
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val Shade = Night.page.copy(alpha = .55f)
private val Deep = Night.page.copy(alpha = .86f)

/** What lies over the picture. Where nothing is drawn, touches go to the view below. */
@Composable
fun Controls(app: App) {
    val desk = app.desk ?: return
    val player = desk.player
    val frame = LocalFrame.current
    // The window gives its whole size to what is directly in it, and touches beside the picture belong to the page.
    Box(Modifier.fillMaxSize()) { when (player.stage) {
        // The small bar's picture on its way out. The page that played has let go of the video already.
        Stage.HIDDEN -> player.parting?.takeIf { player.pictured }?.let { left -> val rest = Stand.place(player, frame); Box(Modifier.size(px(rest.width), px(rest.height)).placed(player, frame).background(Color.Black)) { Picture(left.image, 720, Modifier.fillMaxSize(), bed = Color.Transparent) } }
        Stage.MINI, Stage.WATCH -> {
            Poster(player, frame)
            if (player.absent && (player.stage == Stage.WATCH || !player.docked)) Gone(desk, frame)
            if (player.untold) Unit
            else if (player.stage == Stage.WATCH) WatchControls(desk, frame)
            else Box(Modifier.offset { IntOffset(0, frame.height - frame.bottom - frame.tabs - frame.mini) }.size(px(frame.mini * 16 / 9), px(frame.mini)).miniTouch(player).then(if (player.docked) Modifier.semantics { contentDescription = "Open the video"; onClick { player.unfold(); true } } else Modifier))
        }
        Stage.SHORTS -> ShortsControls(desk, frame)
    }
        if (desk.sheet == null && covering(player, frame) && !player.picture) Said(app, desk)
        StopHere(desk, frame)
    }
}

/**
 * The button that stops the sound, wherever the open screen has none of its own at that moment. A sheet or a question
 * has it in its own window. The small window has Android's.
 */
@Composable
private fun BoxScope.StopHere(desk: Desk, frame: Frame) {
    val player = desk.player
    if (player.picture) return
    val beside = Stand.beside(player, frame)?.also { BesideAd(player, it) }
    if (!player.sounding || desk.sheet.let { it != null && desk.shows(it) }) return
    val low = frame.bottom + frame.tabs
    // A button that offers Play stops nothing.
    val own = !player.hushing && (player.control.press != Act.PLAY || !player.audio.may) && when (player.stage) {
        Stage.HIDDEN -> false
        Stage.MINI -> player.docked && frame.keyboard <= low
        // The large button in the middle of the picture, or the one beside an ad. The first is away while a finger moves the time.
        Stage.WATCH -> beside != null || player.near && player.stops
        Stage.SHORTS -> true
    }
    if (own) return
    // Most of the time silence is confirmed within a few frames, and then this has hardly begun to show.
    val seen = remember { androidx.compose.animation.core.Animatable(if (player.hushing) 0f else 1f) }
    LaunchedEffect(Unit) { seen.animateTo(1f, Motion.quick()) }
    val fade = Modifier.graphicsLayer { alpha = seen.value }
    val over = player.stage == Stage.WATCH || player.stage == Stage.SHORTS || player.stage == Stage.MINI && !player.docked
    if (over && !player.hushing) {
        val press = if (player.preparing) Act.CANCEL else Act.PAUSE
        val rest = Stand.place(player, frame)
        val edge = if (Stand.filling(player, frame)) Modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 8.dp, vertical = 4.dp) else Modifier
        Box(Modifier.offset { IntOffset(rest.x.roundToInt(), rest.y.roundToInt()) }.width(px(rest.width)).then(edge)) {
            Box(Modifier.align(Alignment.TopEnd).then(fade).size(48.dp).clickable(role = Role.Button) { player.stop() }.semantics { contentDescription = press.said() }, Alignment.Center) {
                Box(Modifier.size(36.dp).background(Shade, Corner), Alignment.Center) { PressMark(press, Night.ink, 20.dp) }
            }
        }
    } else if (over) StopChip(player, Modifier.align(Alignment.TopCenter).padding(top = px(frame.top) + 6.dp).then(fade))
    else {
        val room = maxOf(frame.keyboard, low + if (player.stage == Stage.MINI) frame.bar else 0)
        StopChip(player, Modifier.align(Alignment.BottomCenter).padding(bottom = px(room) + if (desk.app.told != null) 76.dp else 12.dp).then(fade))
    }
}

/** Says what still has sound, or may have it in a moment, and ends that. */
@Composable
internal fun StopChip(player: Player, modifier: Modifier = Modifier) {
    val press = if (player.preparing) Act.CANCEL else Act.PAUSE
    val said = if (player.hushing) "Stopping the sound" else if (press == Act.CANCEL) "Cancel" else "Pause"
    Box(modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { player.stop() }.semantics(true) { contentDescription = if (player.hushing) said else "$said the video" }, Alignment.Center) {
        Row(Modifier.background(Night.page, Corner).border(1.dp, Night.ink.copy(alpha = .4f), Corner).heightIn(min = 40.dp).padding(start = 8.dp, end = 14.dp).clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
            PressMark(if (player.hushing) Act.CANCEL else press, Night.ink, 18.dp)
            Label(said, Modifier.padding(start = 8.dp), 13.5f, Night.ink, FontWeight.Bold, 1)
        }
    }
}

/** The app's own button for an ad lies outside of its picture, since every place in that may be one of YouTube's. */
@Composable
private fun BesideAd(player: Player, at: Box4) {
    val shown = player.control
    val word = when { player.hushing -> "Stopping"; shown.press == Act.PLAY -> "Play"; else -> shown.press.said() }
    val button = @Composable { modifier: Modifier ->
        Box(modifier.size(48.dp).clip(Corner).clickable(role = Role.Button) { if (player.hushing) player.stop() else player.act(shown) }.semantics { contentDescription = if (shown.press == Act.PLAY) "Play the ad" else word }, Alignment.Center) {
            PressMark(if (player.hushing) Act.CANCEL else shown.press, Night.ink, 22.dp)
        }
    }
    val place = Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }.size(px(at.width), px(at.height)).background(Night.page).pointerInput(Unit) { detectTapGestures { } }
    if (at.height > at.width) Column(place, Arrangement.Bottom, Alignment.CenterHorizontally) { button(Modifier.padding(bottom = 12.dp)) }
    else Row(place.padding(start = Gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(if (player.now.state == "paused") "YouTube ad · paused" else "YouTube ad · no sound", Modifier.weight(1f), 14, Night.ink, FontWeight.Medium, 2)
        button(Modifier)
    }
}

/** Where the picture is on its way between its place, the small bar and out of sight. */
private fun Modifier.placed(player: Player, frame: Frame) = graphicsLayer {
    val at = Stand.move(player, frame)
    transformOrigin = TransformOrigin(0f, 0f); scaleX = at.scale; scaleY = at.scale; translationX = at.x; translationY = at.y; alpha = 1f - player.dropped.value
}

/** The still picture of the video, over the player until it has one of its own. */
@Composable
private fun Poster(player: Player, frame: Frame) {
    AnimatedVisibility(!player.shown || player.veiled, enter = EnterTransition.None, exit = fadeOut(Motion.quick())) {
        val rest = Stand.place(player, frame)
        Box(Modifier.size(px(rest.width), px(rest.height)).placed(player, frame).background(Color.Black)) {
            // The thumbnail that was tapped is already here, and the sharper picture comes over it.
            // Without proof of the account it stays black, since the picture may be one that only this account can see.
            if (player.pictured) {
            player.origin?.let { Picture(player.seed?.image.orEmpty(), it.width, Modifier.fillMaxSize(), bed = Color.Black) }
            Still(player.id, player.seed?.image.orEmpty())
            }
        }
    }
}

@Composable
private fun Still(id: String, image: String) { if (id.isNotEmpty()) Picture(image.ifEmpty { "https://i.ytimg.com/vi/$id/hqdefault.jpg" }, 720, Modifier.fillMaxSize(), bed = Color.Transparent) }

/** The time as people write it. */
fun clock(seconds: Double): String {
    val all = seconds.toLong().coerceAtLeast(0)
    val (hours, minutes, rest) = Triple(all / 3600, all / 60 % 60, all % 60)
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, rest) else "%d:%02d".format(minutes, rest)
}

@Composable
private fun WatchControls(desk: Desk, frame: Frame) {
    val player = desk.player
    val now = player.now
    val rest = Stand.place(player, frame)
    val full = Stand.filling(player, frame)
    SideEffect { player.fills = full }
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var touched by remember { mutableLongStateOf(0) }
    var jump by remember { mutableStateOf<Pair<Boolean, Long>?>(null) }
    var fast by remember { mutableStateOf(false) }
    val skip = desk.prefs.skip.toIntOrNull() ?: 10
    val hold = desk.prefs.holdSpeed.toDoubleOrNull() ?: 2.0
    /** Where a finger has put the time, before it is let go. */
    var aim by remember { mutableStateOf<Double?>(null) }
    val waits = player.problem.isNotEmpty() || now.state == "failed" && now.id == player.id && !player.preparing
    val ad = now.ad && now.id == player.id
    val timeout = desk.prefs.timeout.toLongOrNull() ?: 3L
    LaunchedEffect(open, touched, now.playing, aim == null, timeout) {
        if (open && now.playing && aim == null && timeout > 0) { delay(timeout * 1_000); open = false }
    }
    val still = now.id == player.id && now.state == "paused"
    val shown = (open || still || aim != null) && !ad && !waits && player.countdown == null && (player.preparing || !(now.id == player.id && now.state == "ended"))
    LaunchedEffect(shown) { player.raised = shown }
    val stops = !waits && !ad && player.countdown == null && if (shown) aim == null else player.preparing
    SideEffect { player.stops = stops }
    DisposableEffect(Unit) { onDispose { player.raised = false; player.stops = false } }
    LaunchedEffect(jump) { if (jump != null) { delay(650); jump = null } }
    val finished = now.id == player.id && now.state == "ended" && !now.live && !waits && !ad && player.countdown == null && !player.preparing

    Box(Modifier.offset { IntOffset(rest.x.roundToInt(), rest.y.roundToInt()) }.size(px(rest.width), px(rest.height))) {
        // During an ad every touch belongs to YouTube's own player.
        if (!ad) Box(Modifier.fillMaxSize().semantics { contentDescription = "Video"; onClick("Show the controls") { open = !open; true } }
            .pointerInput(player, full, skip, hold) {
                detectTapGestures(
                    onTap = { if (player.spread) open = !open; touched = SystemClock.elapsedRealtime() },
                    onDoubleTap = { at -> if (!player.spread) return@detectTapGestures; val ahead = at.x > size.width / 2; if (!player.now.live || player.now.end > player.now.start) { player.step(if (ahead) skip else -skip); jump = ahead to SystemClock.elapsedRealtime() } },
                    onLongPress = { if (player.spread && hold > 0 && player.now.playing && !player.now.live) { fast = true; player.rate(hold, keep = false) } })
            }
            .pointerInput(player) {
                awaitEachGesture {
                    awaitFirstDown(false, PointerEventPass.Initial)
                    do { val event = awaitPointerEvent(PointerEventPass.Initial) } while (event.changes.any { it.pressed })
                    if (fast) { fast = false; player.rate(desk.prefs.rate.toDoubleOrNull() ?: 1.0, keep = false) }
                }
            }
            .pointerInput(player, full) {
                val speed = VelocityTracker()
                var moved = Offset.Zero
                var across = false
                var decided = false
                var began = 0.0
                var held = false
                try { detectDragGestures(onDragStart = { held = true; moved = Offset.Zero; decided = false; speed.resetTracking(); began = player.now.time() },
                    onDragCancel = { held = false; aim = null; player.rest() },
                    onDragEnd = {
                        held = false
                        val y = speed.calculateVelocity().y
                        if (across) { aim?.let(player::seek); aim = null; touched = SystemClock.elapsedRealtime() }
                        else if (full) { if (moved.y > 48.dp.toPx() || y > 900) player.full = false }
                        else if (moved.y < -48.dp.toPx() || y < -900) { player.full = true; player.rest() }
                        else (frame.height - rest.y - rest.height).let { way -> if (y > 900 || y > -300 && moved.y > size.height * .5f) player.fold(y / way) else player.rest(y / way) }
                    }) { change, by ->
                    change.consume()
                    speed.addPosition(change.uptimeMillis, change.position)
                    moved += by
                    if (!decided) { decided = true; across = abs(moved.x) > abs(moved.y) && !fast }
                    val length = if (player.now.live) player.now.end - player.now.start else player.now.duration
                    if (across) { if (length > 0) aim = (began + moved.x / size.width * length.coerceAtMost(180.0)).coerceIn(if (player.now.live) player.now.start else 0.0, if (player.now.live) player.now.end else length) }
                    else if (!full && moved.y > 0) scope.launch { player.folded.snapTo((moved.y / (frame.height - rest.y - rest.height)).coerceIn(0f, 1f)) }
                } } finally {
                    // The window changed under the finger, so nobody tells how the gesture ended.
                    if (held) { aim = null; player.rest() }
                }
            }
            .then(if (!full) Modifier else Modifier.pointerInput(player) {
                // Only two fingers pinch. One finger is left to the gestures above.
                awaitEachGesture {
                    awaitFirstDown(false)
                    var zoom = 1f
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.count { it.pressed } > 1) {
                            zoom *= event.calculateZoom()
                            event.changes.forEach { it.consume() }
                            if (zoom > 1.15f) player.fit(true) else if (zoom < .87f) player.fit(false)
                        }
                    } while (event.changes.any { it.pressed })
                }
            }))

        val fade = Modifier.graphicsLayer { alpha = (1f - player.folded.value / NEAR).coerceIn(0f, 1f) }
        // The buttons do not move with the picture, so on its way they go, for the finger and for the eye at the same moment.
        Box(Modifier.fillMaxSize().inert(!player.near)) {
            if (!waits && !ad && !shown && player.countdown == null) {
                // The button is there from the press on. What stops for a moment later only says so, and a touch brings the button.
                if (player.preparing) Middle(player, Modifier.align(Alignment.Center).then(fade))
                else if ((now.busy || !player.shown && player.problem.isEmpty()) && player.broadcast?.status != "waiting") {
                    if (player.control.press == Act.PLAY) Middle(player, Modifier.align(Alignment.Center).then(fade))
                    else Slow { Box(Modifier.align(Alignment.Center).then(fade)) { Spinner(color = Color.White, size = 44.dp) } }
                }
            }
            AnimatedVisibility(shown, fade.fillMaxSize(), enter = fadeIn(Motion.quick()), exit = fadeOut(Motion.quick())) {
                val edge = if (full) Modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 8.dp, vertical = 4.dp) else Modifier
                Box(Modifier.fillMaxSize().inert(leaving).background(Shade).then(edge)) {
                    val used = { touched = SystemClock.elapsedRealtime() }
                    if (aim == null) {
                        Row(Modifier.align(Alignment.TopStart).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.width(48.dp))
                            Label(if (full) player.title else "", Modifier.weight(1f), 15, Color.White, FontWeight.Medium, 1)
                            if (now.quiet && now.id == player.id) IconButton(Glyph.MUTED, "Turn the sound on", color = Night.mark) { used(); player.unmute() }
                            if (!desk.live.person.privateViewing) IconButton(Glyph.CAST, "Cast", color = Color.White) { used(); desk.sheet = Sheets.Cast }
                            if (player.choices.tracks.isNotEmpty()) {
                                val on = player.choices.track.isNotEmpty()
                                IconButton(Glyph.CAPTIONS, if (on) "Turn captions off" else "Turn captions on", color = if (on) Night.mark else Night.ink) { used(); player.captions(if (on) "" else player.captions.first().id) }
                            }
                            IconButton(Glyph.SETTINGS, "Playback settings", color = Color.White) { desk.sheet = Sheets.More }
                        }
                        Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) {
                            IconButton(Glyph.PREVIOUS, if (player.hasPrevious && desk.following) "Previous video" else "Back to the start", color = Night.ink, size = 24.dp, room = 52.dp) { used(); if (desk.following) player.previous() else player.seek(0.0) }
                            Middle(player, used = used)
                            IconButton(Glyph.NEXT, "Next video", color = Night.ink, size = 24.dp, room = 52.dp, enabled = desk.following && player.next() != null) { used(); if (desk.following) player.skip() }
                        }
                    }
                    Bar(player, aim, { aim = it; used() }, Modifier.align(Alignment.BottomStart)) {
                        if (frame.phone && frame.wide && !player.full) Unit
                        else IconButton(if (player.full) Glyph.SMALL else Glyph.FULL, if (player.full) "Leave full screen" else "Full screen", color = Color.White) { player.full = !player.full }
                    }
                }
            }
            if (!shown && !ad && !waits && !finished && player.shown && !now.live) Watched(player, Modifier.align(Alignment.BottomStart).then(fade))
            if (!waits && !ad && !shown) Soon(player, fade)
            if (!shown && !ad && !waits && !finished && player.shown && player.countdown == null) SoundOff(player, Modifier.align(Alignment.TopStart).padding(8.dp).then(fade))
            jump?.let { (ahead, at) -> Jumped(ahead, skip, at) }
            if (fast) Label("${desk.prefs.holdSpeed}× speed", Modifier.align(Alignment.TopCenter).padding(top = 14.dp).background(Shade, Corner).padding(horizontal = 14.dp, vertical = 6.dp), 13, Night.ink, FontWeight.Bold)
            if (finished) Finished(desk, Modifier.then(fade))
            player.countdown?.let { left -> Countdown(desk, player, left) }
            if (waits) Trouble(desk, Modifier.then(fade))
            if (shown || finished || waits || ad && now.state == "paused" || player.countdown != null) IconButton(Glyph.DOWN, if (full) "Leave full screen" else "Make the video small", Modifier.align(Alignment.TopStart).then(fade)
                .then(if (full) Modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 8.dp, vertical = 4.dp) else Modifier), Night.ink) { if (full && player.full) player.full = false else player.fold() }
        }
    }
}

/**
 * The button in the middle of the picture. A touch does what the button shows at that moment, also when the video has
 * just moved on. From the press until the first picture it says that it prepares, and a touch ends that.
 */
@Composable
internal fun Middle(player: Player, modifier: Modifier = Modifier, used: () -> Unit = {}) {
    val shown = player.control
    Box(modifier.size(56.dp), Alignment.Center) {
        Box(Modifier.fillMaxSize().clip(Corner).background(Shade).border(1.dp, Night.ink.copy(alpha = .4f), Corner)
            .clickable(role = Role.Button) { used(); player.act(shown) }.semantics { contentDescription = shown.press.said(); if (shown.press == Act.CANCEL) stateDescription = "Preparing" }, Alignment.Center) {
            AnimatedContent(shown.press, transitionSpec = { fadeIn(Motion.press()) togetherWith fadeOut(Motion.press()) }, label = "play") { PressMark(it, Night.ink, 26.dp) }
        }
        if (shown.press == Act.CANCEL) Label("Preparing", Modifier.wrapContentSize(unbounded = true).offset(y = 46.dp).background(Shade, Corner).padding(horizontal = 8.dp, vertical = 2.dp).clearAndSetSemantics { }, 13, Night.ink, FontWeight.Medium, 1)
    }
}
internal fun Act.said() = when (this) { Act.PLAY -> "Play"; Act.PAUSE -> "Pause"; Act.CANCEL -> "Cancel" }
/** A turning ring with a square in it is something that prepares and can be stopped. */
@Composable
internal fun PressMark(press: Act, color: Color, size: Dp) = Box(Modifier.size(size * 1.4f), Alignment.Center) {
    if (press != Act.CANCEL) Icon(if (press == Act.PAUSE) Glyph.PAUSE else Glyph.PLAY, color = color, size = size)
    else { Box(Modifier.clearAndSetSemantics { }) { Spinner(color = color, size = size * 1.4f) }; Box(Modifier.size(size * .42f).background(color)) }
}

/** YouTube's own player was muted there by the person, so the app leaves it so until this is pressed. */
@Composable
internal fun SoundOff(player: Player, modifier: Modifier) {
    if (player.now.quiet && player.now.id == player.id) Action("Turn sound on", modifier.background(Shade, Corner), Tone.NIGHT, icon = Glyph.MUTED, small = true) { player.unmute() }
}

/** The part that was watched, on the lower edge of the picture while the controls are away. */
@Composable
private fun Watched(player: Player, modifier: Modifier) {
    var tick by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(player.now.playing) { while (player.now.playing) { tick = SystemClock.elapsedRealtime(); delay(250) } }
    Canvas(modifier.fillMaxWidth().height(3.dp)) {
        val now = player.now
        if (now.duration <= 0 || now.id != player.id) return@Canvas
        drawRect(Night.ink.copy(alpha = .3f))
        drawRect(Night.mark, size = Size((now.time(maxOf(tick, now.at)) / now.duration).toFloat().coerceIn(0f, 1f) * size.width, size.height))
    }
}

/** What a double tap did, in a half circle on the side that was tapped. */
@Composable
private fun BoxScope.Jumped(ahead: Boolean, seconds: Int, at: Long) {
    val seen = remember(at) { androidx.compose.animation.core.Animatable(.4f) }
    val still = LocalReducedMotion.current
    LaunchedEffect(at) { if (still) seen.snapTo(1f) else seen.animateTo(1f, Motion.press()) }
    Box(Modifier.align(if (ahead) Alignment.CenterEnd else Alignment.CenterStart).fillMaxHeight().fillMaxWidth(.38f).graphicsLayer { alpha = seen.value }.drawBehind {
        val round = size.height * .62f
        clipRect { drawCircle(Shade, round, Offset(if (ahead) round else size.width - round, size.height / 2)) }
    }, Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(if (ahead) Glyph.NEXT else Glyph.PREVIOUS, color = Night.ink, size = 24.dp)
            Label("$seconds seconds", Modifier.padding(top = 6.dp), 13, Night.ink, FontWeight.Bold)
        }
    }
}

/** Why a video does not play. Only the words of the website tell its age limit and its members apart. */
internal class Refusal(player: Player) {
    val said = player.problem.ifEmpty { player.now.error }
    val ended = player.now.broadcast?.status == "ended"
    val age = said.contains("age", true) && (said.contains("confirm", true) || said.contains("restrict", true)) || said.contains("inappropriate", true)
    val members = said.contains("member", true) && player.problem.isEmpty()
    private val words = when {
        ended -> "This stream has ended" to "A replay may appear on the channel later."
        age -> "This video may not suit some viewers" to "YouTube asks for proof of age on its own page."
        members -> "For members of ${player.by.ifEmpty { "this channel" }}" to "Join the channel to watch this video."
        player.problem.isNotEmpty() -> said to ""
        else -> "This video cannot be played" to said
    }
    val title = words.first
    val detail = words.second
}

/** Why there is no picture, said on the left as the page does, and what can be done about it. */
@Composable
private fun Trouble(desk: Desk, modifier: Modifier) {
    val player = desk.player
    val site = { desk.app.website(player.path, player.title) }
    with(Refusal(player)) { Over(title, detail, modifier) {
        when {
            ended -> Unit
            age -> Action("Continue on YouTube", tone = Tone.NIGHT, action = site)
            members -> Action("See membership", tone = Tone.GOLD, action = site)
            else -> {
                if (said == CALL) Action("Play anyway", tone = Tone.NIGHT, icon = Glyph.PLAY) { player.again() }
                else if (said == AD) Action("Play", tone = Tone.NIGHT, icon = Glyph.PLAY) { player.play() }
                else if (said == PAUSED) Action("Play", tone = Tone.NIGHT, icon = Glyph.PLAY) { player.again() }
                else {
                    if (said == OVER && player.offered != null) Action("Play next", tone = Tone.NIGHT, icon = Glyph.PLAY) { player.skip() }
                    Action(if (said == OVER) "Watch again" else "Try again", tone = Tone.NIGHT, icon = Glyph.REFRESH) { player.again() }
                }
                Action("Original page", tone = Tone.NIGHT, action = site)
            }
        }
    } }
}

/** The whole page of a video that is not there. It covers the picture too, and fades while the video becomes small. */
@Composable
private fun Gone(desk: Desk, frame: Frame) {
    val player = desk.player
    val full = Stand.filling(player, frame)
    SideEffect { player.fills = full }
    Column(Modifier.inert(!player.spread).graphicsLayer { alpha = (1f - player.folded.value * 1.2f).coerceIn(0f, 1f) }.fillMaxSize().background(paper)
        .pointerInput(Unit) { detectTapGestures { } }.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(top = px(frame.top), bottom = px(frame.bottom))) {
        PageBar("Video", back = { player.fold() })
        PlayerStuck(desk)
        Row(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            // Keep the actions above the fold when the phone is on its side.
            val beside = frame.wide && frame.phone && frame.width >= 560 * frame.density && !large
            if (beside) Artwork(Art.STRATA, Modifier.padding(start = 28.dp).size(108.dp))
            val why = Refusal(player)
            val known = why.ended || why.age || why.members
            Blank(if (known) why.title else "This video isn't available", if (known) why.detail else "It may be private, removed or blocked where you are.", if (beside) null else Art.STRATA) {
                Action("Back to Home", tone = Tone.MAIN) { player.fold(); player.dismiss(); desk.returnHome() }
                Action(if (why.age) "Continue on YouTube" else if (why.members) "See membership" else "Open original page") { desk.app.website(player.path, player.title.ifEmpty { "Video" }) }
                if (!known) Action("Try again", tone = Tone.PLAIN) { player.again() }
            }
        }
    }
}

@Composable
private fun Over(title: String, detail: String, modifier: Modifier = Modifier, eyebrow: String = "", actions: @Composable RowScope.() -> Unit) =
    Column(modifier.fillMaxSize().background(Deep).pointerInput(Unit) { detectTapGestures { } }.padding(start = 20.dp, end = 20.dp, top = 28.dp), Arrangement.Center) {
        // The buttons take their height first. Large text gets what is left above them, and is cut off there.
        Column(Modifier.weight(1f, false).clipToBounds()) {
            if (eyebrow.isNotEmpty()) Label(eyebrow, Modifier.padding(bottom = 6.dp), 13, Night.mark, FontWeight.Bold, 1)
            Label(title, size = 17, color = Night.ink, weight = FontWeight.Bold, lines = if (eyebrow.isEmpty()) roomy(2) else if (large) 3 else 2)
            if (detail.isNotEmpty()) Label(detail, Modifier.padding(top = 4.dp), 13.5f, Night.muted, lines = 2)
        }
        Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), content = actions)
    }

/** The video is over and nothing follows by itself. */
@Composable
private fun Finished(desk: Desk, modifier: Modifier) {
    val player = desk.player
    // What YouTube offers next is about the account. Watching the same video again is not.
    val more = if (!desk.following || player.offered != null) emptyList() else desk.around.list("related:${player.id}").rows.asSequence().filterIsInstance<Video>().filter { !it.unavailable && !it.live && !it.upcoming }.take(2).toList()
    Column(modifier.fillMaxSize().background(Deep).pointerInput(Unit) { detectTapGestures { } }.padding(start = Gutter, end = Gutter, top = 10.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        CompositionLocalProvider(LocalGrip provides Grip.VIDEO) { Row(Modifier.weight(1f, false).padding(horizontal = 36.dp), Arrangement.spacedBy(10.dp)) {
            for (video in more) Column(Modifier.weight(1f, false).widthIn(max = 260.dp).clip(Corner).clickable(role = Role.Button) { player.play(video) }) {
                Thumb(video, Modifier.weight(1f, false), width = 320)
                Label(video.title, Modifier.padding(top = 4.dp), 12.5f, Night.ink, FontWeight.Bold, 2)
            }
        } }
        val next = player.offered
        if (next != null) Action("Play next: ${next.title}", Modifier.fillMaxWidth(), Tone.NIGHT, icon = Glyph.PLAY) { if (player.offered == next) player.skip() }
        Action("Watch again", Modifier.fillMaxWidth(), Tone.NIGHT, icon = Glyph.REFRESH) { player.play() }
    }
}

/** Shows something only when it is still needed after a moment. */
@Composable
internal fun Slow(content: @Composable () -> Unit) { var late by remember { mutableStateOf(false) }; LaunchedEffect(Unit) { delay(300); late = true }; if (late) content() }

@Composable
private fun Countdown(desk: Desk, player: Player, left: Int) {
    // Which video YouTube picked next is about the account.
    val next = player.proposed.takeIf { desk.following }
    // The time counts only while Cancel can be pressed, so the whole button has to be in sight.
    var whole by remember { mutableStateOf(false) }
    val front = next.takeIf { whole && LocalWindowInfo.current.isWindowFocused && player.spread && !player.picture }
    DisposableEffect(front) { player.faced = front; onDispose { player.faced = null } }
    // At large text the title needs the room of the channel's name, which would be cut through its letters.
    Over(next?.title.orEmpty(), if (large) "" else next?.by?.name.orEmpty(), eyebrow = "Up next in $left") {
        Action("Cancel", Modifier.onGloballyPositioned { val seen = it.boundsInWindow(); whole = it.size.height > 0 && seen.width >= it.size.width - 1 && seen.height >= it.size.height - 1 }, Tone.NIGHT) { player.stay() }
        if (next != null) Action("Play now", tone = Tone.GOLD) { player.hasten(next) }
    }
}

/** The time line. It moves between the player's words only while somebody can see it. */
@Composable
private fun Bar(player: Player, aim: Double?, aimed: (Double?) -> Unit, modifier: Modifier, end: @Composable () -> Unit) {
    val now = player.now
    var tick by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(now.playing) { while (now.playing) { tick = SystemClock.elapsedRealtime(); delay(100) } }
    val first = if (now.live) now.start else 0.0
    val last = if (now.live) now.end else now.duration
    val span by rememberUpdatedState(first to last)
    val at = { aim ?: maxOf(tick, now.at).let(now::time) }
    val shown by remember(now, aim) { derivedStateOf { clock(aim ?: now.time(maxOf(tick, now.at))) } }
    val chapters = player.chapters
    val chapter by remember(now, aim, chapters) { derivedStateOf { chapters.lastOrNull { it.optDouble("at") <= (aim ?: now.time(maxOf(tick, now.at))) }?.optString("title").orEmpty() } }
    val tint = Night.mark
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            if (now.live) Row(Modifier.clip(Corner).clickable(role = Role.Button) { player.edge() }.padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.size(8.dp).background(if (now.head) Night.mark else Night.muted, CircleShape)); Label(if (now.head) "Live" else "Go to live", Modifier.padding(start = 6.dp), 13, Color.White, FontWeight.Medium)
            } else Label("$shown / ${clock(last)}", size = 13, color = Color.White, weight = FontWeight.Medium)
            Label(if (chapter.isEmpty()) "" else " · $chapter", Modifier.weight(1f), 13, Color.White, lines = 1)
            end()
        }
        if (last > first) Canvas(Modifier.fillMaxWidth().height(30.dp).padding(horizontal = 14.dp)
            .semantics { contentDescription = "Time"; stateDescription = shown; progressBarRangeInfo = ProgressBarRangeInfo(((now.time - first) / (last - first)).toFloat().coerceIn(0f, 1f), 0f..1f); setProgress { player.seek(first + it * (last - first)); true } }
            .pointerInput(player) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    // A live stream grows while the finger is down, so it measures against what was there at first.
                    val (first, last) = span
                    val from = down.position.x
                    fun time(x: Float) = first + (x / size.width).coerceIn(0f, 1f) * (last - first)
                    var to = time(from)
                    val id = player.id
                    // A finger that Android takes away has chosen nothing, so the video stays where it is.
                    try {
                        aimed(to)
                        if (drag(down.id) { it.consume(); to = time(it.position.x); aimed(to) } && player.id == id) player.seek(to)
                    } finally { aimed(null) }
                }
            }) {
            val middle = size.height / 2
            val thick = if (aim != null) 6.dp.toPx() else 4.dp.toPx()
            fun part(seconds: Double) = ((seconds - first) / (last - first)).toFloat().coerceIn(0f, 1f) * size.width
            fun strip(to: Float, color: Color) = drawRoundRect(color, Offset(0f, middle - thick / 2), Size(to, thick), CornerRadius(1.dp.toPx()))
            strip(size.width, Night.ink.copy(alpha = .3f)); strip(part(now.buffered), Night.ink.copy(alpha = .35f)); strip(part(at()), tint)
            for (one in chapters.drop(1)) drawRect(Color(0xCC000000), Offset(part(one.optDouble("at")) - 1.dp.toPx(), middle - thick / 2), Size(2.dp.toPx(), thick))
            val thumb = if (aim != null) 16.dp.toPx() else 12.dp.toPx()
            drawRoundRect(Night.ink, Offset((part(at()) - thumb / 2).coerceIn(0f, size.width - thumb), middle - thumb / 2), Size(thumb, thumb), CornerRadius(2.dp.toPx()))
        }
    }
}
