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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Shade = Night.page.copy(alpha = .55f)
private val Deep = Night.page.copy(alpha = .86f)

/** What lies over the picture. Where nothing is drawn, touches go to the view below. */
@Composable
fun Controls(app: App) {
    val desk = app.desk ?: return
    val player = desk.player
    val frame = LocalFrame.current
    // The window gives its whole size to what is directly in it, and touches beside the picture belong to the page.
    Box(Modifier.fillMaxSize()) { when (player.stage) {
        Stage.HIDDEN -> Unit
        Stage.MINI, Stage.WATCH -> {
            Poster(player, frame)
            if (player.stage == Stage.WATCH) WatchControls(desk, frame)
            else Box(Modifier.offset { IntOffset(0, frame.height - frame.bottom - frame.tabs - frame.mini) }.size(px(frame.mini * 16 / 9), px(frame.mini)).miniTouch(player).semantics { contentDescription = "Open the video"; onClick { player.unfold(); true } })
        }
        Stage.SHORTS -> ShortsControls(desk, frame)
    }
        if (desk.sheet == null && covering(player, frame) && !player.picture) Said(app, desk)
    }
}

/** The still picture of the video, over the player until it has one of its own. */
@Composable
private fun Poster(player: Player, frame: Frame) {
    AnimatedVisibility(!player.shown, enter = EnterTransition.None, exit = fadeOut(Motion.quick())) {
        val rest = Stand.place(player, frame)
        Box(Modifier.size(px(rest.width), px(rest.height)).graphicsLayer {
            val at = Stand.move(player, frame)
            transformOrigin = TransformOrigin(0f, 0f); scaleX = at.scale; scaleY = at.scale; translationX = at.x; translationY = at.y; alpha = 1f - player.dropped.value
        }.background(Color.Black)) {
            // The thumbnail that was tapped is already here, and the sharper picture comes over it.
            player.origin?.let { Picture(player.seed?.image.orEmpty(), it.width, Modifier.fillMaxSize(), bed = Color.Black) }
            Still(player.id, player.seed?.image.orEmpty())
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
    val waits = player.problem.isNotEmpty() || now.state == "failed" && now.id == player.id
    val ad = now.ad && now.id == player.id
    val timeout = desk.prefs.timeout.toLongOrNull() ?: 3L
    LaunchedEffect(open, touched, now.playing, aim == null, timeout) {
        if (open && now.playing && aim == null && timeout > 0) { delay(timeout * 1_000); open = false }
    }
    val still = now.id == player.id && now.state == "paused"
    val shown = (open || still || aim != null) && !ad && !waits && player.countdown == null && !(now.id == player.id && now.state == "ended")
    LaunchedEffect(shown) { player.raised = shown }
    DisposableEffect(Unit) { onDispose { player.raised = false } }
    LaunchedEffect(jump) { if (jump != null) { delay(650); jump = null } }
    val finished = now.id == player.id && now.state == "ended" && !now.live && !waits && !ad && player.countdown == null

    Box(Modifier.offset { IntOffset(rest.x.roundToInt(), rest.y.roundToInt()) }.size(px(rest.width), px(rest.height))) {
        // During an ad every touch belongs to YouTube's own player.
        if (!ad) Box(Modifier.fillMaxSize().semantics { contentDescription = "Video"; onClick("Show the controls") { open = !open; true } }
            .pointerInput(player, full, skip, hold) {
                detectTapGestures(
                    onTap = { open = !open; touched = SystemClock.elapsedRealtime() },
                    onDoubleTap = { at -> val ahead = at.x > size.width / 2; if (!player.now.live || player.now.end > player.now.start) { player.step(if (ahead) skip else -skip); jump = ahead to SystemClock.elapsedRealtime() } },
                    onLongPress = { if (hold > 0 && player.now.playing && !player.now.live) { fast = true; player.rate(hold, keep = false) } })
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
                detectDragGestures(onDragStart = { moved = Offset.Zero; decided = false; speed.resetTracking(); began = player.now.time() },
                    onDragCancel = { aim = null; player.rest() },
                    onDragEnd = {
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
                            if (zoom > 1.15f) player.crop = true else if (zoom < .87f) player.crop = false
                        }
                    } while (event.changes.any { it.pressed })
                }
            }))

        val fade = Modifier.graphicsLayer { alpha = (1f - player.folded.value * 3f).coerceIn(0f, 1f) }
        if ((now.busy || !player.shown && player.problem.isEmpty()) && !waits && !ad) Slow { Box(Modifier.align(Alignment.Center).then(fade)) { Spinner(color = Color.White, size = 44.dp) } }
        AnimatedVisibility(shown, fade.fillMaxSize(), enter = fadeIn(Motion.quick()), exit = fadeOut(Motion.quick())) {
            val edge = if (full) Modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 8.dp, vertical = 4.dp) else Modifier
            Box(Modifier.fillMaxSize().background(Shade).then(edge)) {
                val used = { touched = SystemClock.elapsedRealtime() }
                if (aim == null) {
                    Row(Modifier.align(Alignment.TopStart).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(48.dp))
                        Label(if (full) player.title else "", Modifier.weight(1f), 15, Color.White, FontWeight.Medium, 1)
                        if (player.choices.tracks.isNotEmpty()) {
                            val on = player.choices.track.isNotEmpty()
                            IconButton(Glyph.CAPTIONS, if (on) "Turn captions off" else "Turn captions on", color = if (on) Night.mark else Night.ink) { used(); player.captions(if (on) "" else player.captions.first().id) }
                        }
                        IconButton(Glyph.SETTINGS, "Playback settings", color = Color.White) { desk.sheet = Sheets.More }
                    }
                    Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) {
                        IconButton(Glyph.PREVIOUS, if (player.hasPrevious) "Previous video" else "Back to the start", color = Night.ink, size = 24.dp, room = 52.dp) { used(); player.previous() }
                        val runs = now.playing || now.busy
                        Box(Modifier.size(56.dp).clip(Corner).background(Shade).border(1.dp, Night.ink.copy(alpha = .4f), Corner)
                            .clickable(role = Role.Button) { used(); player.toggle() }.semantics { contentDescription = if (runs) "Pause" else "Play" }, Alignment.Center) {
                            AnimatedContent(runs, transitionSpec = { fadeIn(Motion.press()) togetherWith fadeOut(Motion.press()) }, label = "play") { Icon(if (it) Glyph.PAUSE else Glyph.PLAY, color = Night.ink, size = 26.dp) }
                        }
                        IconButton(Glyph.NEXT, "Next video", color = Night.ink, size = 24.dp, room = 52.dp, enabled = player.next() != null) { used(); player.skip() }
                    }
                }
                Bar(player, aim, { aim = it; used() }, Modifier.align(Alignment.BottomStart)) {
                    if (frame.phone && frame.wide && !player.full) Unit
                    else IconButton(if (player.full) Glyph.SMALL else Glyph.FULL, if (player.full) "Leave full screen" else "Full screen", color = Color.White) { player.full = !player.full }
                }
            }
        }
        if (!shown && !ad && !waits && !finished && player.shown && !now.live) Watched(player, Modifier.align(Alignment.BottomStart).then(fade))
        jump?.let { (ahead, at) -> Jumped(ahead, skip, at) }
        if (fast) Label("${desk.prefs.holdSpeed}× speed", Modifier.align(Alignment.TopCenter).padding(top = 14.dp).background(Shade, Corner).padding(horizontal = 14.dp, vertical = 6.dp), 13, Night.ink, FontWeight.Bold)
        if (finished) Finished(desk, Modifier.then(fade))
        player.countdown?.let { left -> Countdown(player, left) }
        if (waits) Trouble(desk, Modifier.then(fade))
        if (shown || finished || waits || player.countdown != null) IconButton(Glyph.DOWN, if (full) "Leave full screen" else "Make the video small", Modifier.align(Alignment.TopStart).then(fade)
            .then(if (full) Modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 8.dp, vertical = 4.dp) else Modifier), Night.ink) { if (full && player.full) player.full = false else player.fold() }
    }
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

/** Why there is no picture, said on the left as the page does, and what can be done about it. */
@Composable
private fun Trouble(desk: Desk, modifier: Modifier) {
    val player = desk.player
    val now = player.now
    val said = player.problem.ifEmpty { now.error }
    val site = { desk.app.website(player.path, player.title) }
    val ended = now.broadcast?.status == "ended"
    // Only the words of the website tell these apart.
    val age = said.contains("age", true) && (said.contains("confirm", true) || said.contains("restrict", true)) || said.contains("inappropriate", true)
    val members = said.contains("member", true) && player.problem.isEmpty()
    val (title, detail) = when {
        ended -> "This stream has ended" to "A replay may appear on the channel later."
        age -> "This video may not suit some viewers" to "YouTube asks for proof of age on its own page."
        members -> "For members of ${player.by.ifEmpty { "this channel" }}" to "Join the channel to watch this video."
        player.problem.isNotEmpty() -> said to ""
        else -> "This video cannot be played" to said
    }
    Over(title, detail, modifier) {
        when {
            ended -> Unit
            age -> Action("Continue on YouTube", tone = Tone.NIGHT, action = site)
            members -> Action("See membership", tone = Tone.GOLD, action = site)
            else -> {
                Action("Try again", tone = Tone.NIGHT, icon = Glyph.REFRESH) { player.again() }
                // Without a page below, that says what is wrong and leads to the website by itself.
                if (player.about.value != null || player.problem.isNotEmpty()) Action("Original page", tone = Tone.NIGHT, action = site)
            }
        }
    }
}

@Composable
private fun Over(title: String, detail: String, modifier: Modifier = Modifier, eyebrow: String = "", actions: @Composable RowScope.() -> Unit) =
    Column(modifier.fillMaxSize().background(Deep).pointerInput(Unit) { detectTapGestures { } }.padding(start = 20.dp, end = 20.dp, top = 28.dp), Arrangement.Center) {
        if (eyebrow.isNotEmpty()) Label(eyebrow, Modifier.padding(bottom = 6.dp), 13, Night.mark, FontWeight.Bold)
        Label(title, size = 17, color = Night.ink, weight = FontWeight.Bold, lines = 2)
        if (detail.isNotEmpty()) Label(detail, Modifier.padding(top = 4.dp), 13.5f, Night.muted, lines = 2)
        Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), content = actions)
    }

/** The video is over and nothing follows by itself. */
@Composable
private fun Finished(desk: Desk, modifier: Modifier) {
    val player = desk.player
    val more = desk.around.list("related:${player.id}").rows.asSequence().filterIsInstance<Video>().filter { !it.unavailable && !it.live && !it.upcoming }.take(2).toList()
    Column(modifier.fillMaxSize().background(Deep).pointerInput(Unit) { detectTapGestures { } }.padding(start = Gutter, end = Gutter, top = 10.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Row(Modifier.weight(1f, false).padding(horizontal = 36.dp), Arrangement.spacedBy(10.dp)) {
            for (video in more) Column(Modifier.weight(1f, false).widthIn(max = 260.dp).clip(Corner).clickable(role = Role.Button) { player.play(video) }) {
                Thumb(video, Modifier.weight(1f, false), width = 320)
                Label(video.title, Modifier.padding(top = 4.dp), 12.5f, Night.ink, FontWeight.Bold, 1)
            }
        }
        Action("Watch again", Modifier.fillMaxWidth(), Tone.NIGHT, icon = Glyph.REFRESH) { player.play() }
    }
}

/** Shows something only when it is still needed after a moment. */
@Composable
private fun Slow(content: @Composable () -> Unit) { var late by remember { mutableStateOf(false) }; LaunchedEffect(Unit) { delay(300); late = true }; if (late) content() }

@Composable
private fun Countdown(player: Player, left: Int) {
    val next = player.next()
    Over(next?.title.orEmpty(), next?.by?.name.orEmpty(), eyebrow = "Up next in $left") {
        Action("Cancel", tone = Tone.NIGHT) { player.stay() }
        Action("Play now", tone = Tone.GOLD) { player.stay(); player.skip() }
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
    val at = { aim ?: maxOf(tick, now.at).let(now::time) }
    val shown by remember(now, aim) { derivedStateOf { clock(aim ?: now.time(maxOf(tick, now.at))) } }
    val chapters = player.about.value?.optJSONArray("chapters").objects()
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
            .pointerInput(first, last) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val from = down.position.x
                    fun time(x: Float) = first + (x / size.width).coerceIn(0f, 1f) * (last - first)
                    var to = time(from)
                    aimed(to)
                    val whole = drag(down.id) { it.consume(); to = time(it.position.x); aimed(to) }
                    if (whole || currentEvent.changes.none { it.pressed }) player.seek(to)
                    aimed(null)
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

// ---- Shorts ---------------------------------------------------------------

@Composable
private fun ShortsControls(desk: Desk, frame: Frame) {
    val player = desk.player
    val now = player.now
    val rest = Stand.place(player, frame)
    val scope = rememberCoroutineScope()
    val ad = now.ad && now.id == player.id
    var fast by remember(player.id) { mutableStateOf(false) }
    val hold = desk.prefs.holdSpeed.toDoubleOrNull() ?: 2.0
    val waits = player.problem.isNotEmpty() || player.id.isNotEmpty() && now.state == "failed" && now.id == player.id
    Box(Modifier.size(px(rest.width), px(rest.height))) {
        // Paused before its first moment, a Short has not drawn anything yet.
        val blank = player.shown && now.state == "paused" && now.time < .05
        AnimatedVisibility(!player.shown || waits || blank, enter = EnterTransition.None, exit = fadeOut(Motion.quick())) {
            Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
                if (!waits) { if (player.id.isNotEmpty() && player.gone != player.id) Picture("https://i.ytimg.com/vi/${player.id}/oardefault.jpg", 720, Modifier.fillMaxSize(), bed = Color.Black); if (!blank) Slow { Spinner(color = Color.White, size = 44.dp) } }
            }
        }
        val trouble = @Composable {
            if (waits) Column(Modifier.align(Alignment.Center).padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Label(if (player.id.isEmpty()) "No Shorts yet" else player.problem.ifEmpty { now.error.ifEmpty { "This Short cannot be played" } }, color = Color.White, align = androidx.compose.ui.text.style.TextAlign.Center, lines = 3)
                Action("Try again", Modifier.padding(top = 12.dp)) { if (player.id.isEmpty()) player.shorts() else player.again() }
            }
        }
        if (ad || player.id.isEmpty() || player.gone == player.id) { trouble(); return@Box }
        Box(Modifier.fillMaxSize().semantics {
            contentDescription = "Short"
            onClick(if (now.playing) "Pause" else "Play") { player.toggle(); true }
            customActions = listOf(CustomAccessibilityAction("Next Short") { player.nextShort(true); true }, CustomAccessibilityAction("Previous Short") { player.nextShort(false); true })
        }.pointerInput(player.id, hold) {
            val id = player.id
            detectTapGestures(
                onPress = {
                    val before = player.now.rate
                    try { tryAwaitRelease() } finally {
                        if (fast && player.id == id) player.rate(before, keep = false)
                        fast = false
                    }
                },
                onLongPress = {
                    if (hold > 0 && player.now.playing && !player.now.live) { fast = true; player.rate(hold, keep = false) }
                },
                onDoubleTap = { val told = vote(player); if (told != "like") desk.actions.like(player.id, told, "like") },
                onTap = { player.toggle() })
        }
            .pointerInput(player, rest) {
                val speed = VelocityTracker()
                var moved = 0f
                detectVerticalDragGestures(onDragStart = { moved = 0f; speed.resetTracking() }, onDragCancel = { player.pull = 0f }, onDragEnd = {
                    val y = speed.calculateVelocity().y
                    val go = abs(moved) > size.height / 3 || abs(y) > 900 && y * moved > 0
                    val from = moved
                    scope.launch {
                        val end = if (!go) 0f else if (from < 0) -size.height.toFloat() else size.height.toFloat()
                        androidx.compose.animation.core.animate(from, end, animationSpec = Motion.quick()) { at, _ -> player.pull = at }
                        if (go) player.swiped(from < 0)
                        player.pull = 0f
                    }
                }) { change, by -> change.consume(); speed.addPosition(change.uptimeMillis, change.position); moved += by; player.pull = moved }
            })
        IconButton(Glyph.MORE, "Short options", Modifier.align(Alignment.TopEnd).padding(top = px(frame.top)), Color.White) { desk.sheet = Sheets.ShortMenu }
        if (fast) Label("${desk.prefs.holdSpeed}× speed", Modifier.align(Alignment.TopCenter).padding(top = px(frame.top) + 10.dp).background(Shade, Corner).padding(10.dp), 13, Color.White)
        val value = player.about.value
        val told = vote(player)
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = player.pull }) {
            if (!now.playing && !now.busy && player.shown && !waits) Box(Modifier.align(Alignment.Center).size(72.dp).background(Shade, Corner), Alignment.Center) { Icon(Glyph.PLAY, color = Color.White, size = 40.dp) }
            Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000)))).padding(start = Gutter, end = 6.dp, top = 40.dp, bottom = 14.dp), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    val owner = value?.optJSONObject("owner")
                    val who = owner?.let(Read::owner)
                    if (player.by.isNotEmpty() || who != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!who?.avatar.isNullOrEmpty()) Picture(who.avatar, 88, Modifier.padding(end = 10.dp).size(34.dp), Corner)
                        Label(who?.name.orEmpty().ifEmpty { player.by }, Modifier.weight(1f, false).clickable(enabled = !who?.path.isNullOrEmpty()) { who?.let { desk.follow(it.path, it.name) } }.padding(vertical = 10.dp), 14, Color.White, FontWeight.Bold, 1)
                        if (who != null && who.id.isNotEmpty()) {
                            val was = owner.optBoolean("subscribed")
                            val on = desk.actions.chosen["subscribed ${who.id}"]?.let { it == "true" } ?: was
                            Label(if (on) "Subscribed" else "Subscribe", Modifier.padding(start = 12.dp).clip(Corner).background(if (on) Color(0x55FFFFFF) else Color.White)
                                .clickable(role = Role.Button) { if (on) desk.sheet = Sheets.Leave(who.id, was, "", player.id, who.name) else desk.actions.subscribe(who.id, was, true) }.padding(horizontal = 14.dp, vertical = 8.dp), 13, if (on) Color.White else Color.Black, FontWeight.Bold, 1)
                        }
                    }
                    Label(player.title, Modifier.clickable(role = Role.Button, onClickLabel = "Description") { desk.sheet = Sheets.ShortDetails }, size = 14, color = Color.White, lines = 2)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val vote = desk.actions.chosen["like ${player.id}"] ?: told
                    Side(Glyph.LIKE, value?.optString("likes").orEmpty().ifEmpty { "Like" }, vote == "like", "Like") { desk.actions.like(player.id, told, if (vote == "like") "none" else "like") }
                    Side(Glyph.COMMENT, value?.optString("commentCount").orEmpty().ifEmpty { "Comments" }, false, "Comments") { desk.sheet = Sheets.Talk }
                    Side(Glyph.SAVE, "Save", false, "Save") {
                        if (desk.live.guest) desk.app.tell("Sign in to save videos", "Sign in") { desk.app.add() }
                        else desk.sheet = Sheets.Save(player.id)
                    }
                    Side(Glyph.SHARE, "Share", false, "Share") { desk.share(player.id, player.title) }
                }
            }
        }
        if (now.busy && player.shown && !waits) Slow { Box(Modifier.align(Alignment.Center)) { Spinner(color = Color.White, size = 44.dp) } }
        trouble()
    }
}

private fun vote(player: Player) = when (player.about.value?.optString("like")) { "LIKE" -> "like"; "DISLIKE" -> "dislike"; else -> "none" }

@Composable
private fun Side(glyph: Glyph, text: String, on: Boolean, name: String, press: () -> Unit) = Column(Modifier.widthIn(min = 60.dp).clip(Corner).clickable(role = Role.Button, onClick = press).semantics { contentDescription = name; selected = on }.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Icon(glyph, color = if (on) colors.highlight else Color.White, size = 28.dp)
    Label(text, Modifier.padding(top = 2.dp), 12, Color.White, FontWeight.Medium, 1)
}
