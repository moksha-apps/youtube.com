package applet

import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import androidx.compose.ui.input.key.onPreviewKeyEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

// What opens over a page: a sheet for choices and a question in the middle.

/** Far outside any window, in pixels. */
private const val FAR_OFF = 100_000

/**
 * What is only a picture: something on its way in or out, or behind something else. It is drawn where it was, but it is
 * no longer there for a finger, a key or a screen reader. So a touch reaches whatever is in its place now.
 */
@Composable
internal fun Modifier.inert(on: Boolean): Modifier {
    val focus = LocalFocusManager.current
    val within = remember { booleanArrayOf(false) }
    LaunchedEffect(on) { if (on && within[0]) focus.clearFocus(true) }
    val watched = onFocusChanged { within[0] = it.hasFocus }
    if (!on) return watched
    return watched.focusProperties { canFocus = false; onEnter = { cancelFocusChange() } }.focusGroup().clearAndSetSemantics { }
        .drawWithContent { translate(-FAR_OFF.toFloat()) { this@drawWithContent.drawContent() } }
        .layout { inside, room -> val it = inside.measure(room); layout(it.width, it.height) { it.place(FAR_OFF, 0) } }
}

/** Whether this is going away, so that it is only a picture. */
internal val AnimatedVisibilityScope.leaving @Composable get() = transition.targetState != EnterExitState.Visible

/** Where something that opens and closes is. The last value stays on screen until it is out of sight. */
private class Opening<T : Any> {
    var last by mutableStateOf<T?>(null)
    /** What should be open now. */
    var wanted: T? = null
    val part = Animatable(0f)
    /** How fast a finger threw it, in parts a second. */
    var thrown = 0f
    /** Android has shown its window. Building that takes a while, and a movement that began before would be over unseen. */
    var there by mutableStateOf(false)
    /** What a frame has shown so far that somebody can read it. Until then it takes no answer. */
    var seen by mutableStateOf<Any?>(null)
    /** Says from the drawing itself that this was on it, since a frame that was only counted may have drawn nothing. */
    val drawn = Channel<Any>(Channel.CONFLATED)
}

/** From here on, of the way in, something is plain enough to be answered. */
private const val PLAIN = .5f

@Composable
private fun <T : Any> opening(value: T?, enter: AnimationSpec<Float>, leave: AnimationSpec<Float>): Opening<T> {
    val state = remember { Opening<T>() }
    state.wanted = value
    val still = LocalReducedMotion.current
    LaunchedEffect(value != null, value, still) {
        if (value != null) {
            state.last = value
            if (still) state.part.snapTo(1f) else {
                snapshotFlow { state.there }.first { it }
                state.part.animateTo(1f, enter)
            }
        } else if (state.last != null) {
            val speed = state.thrown
            state.thrown = 0f
            if (still) state.part.snapTo(0f) else if (speed < 0) state.part.animateTo(0f, Motion.settle(), speed) else state.part.animateTo(0f, leave)
            state.last = null
        }
    }
    return state
}

internal val LocalStop = staticCompositionLocalOf<App?> { null }

/** The room above a sheet or a question. Once the button that stops the sound was there its place is kept, so nothing jumps. */
@Composable
private fun above(): androidx.compose.ui.unit.Dp {
    val app = LocalStop.current
    var kept by remember { mutableStateOf(false) }
    val needed = app?.sounding != null
    SideEffect { if (needed) kept = true }
    return if (needed || kept) 60.dp else 24.dp
}

/** A window of its own, without a dim or a movement from Android. It has every touch and key from the start, also those it does not answer yet. */
@Composable
private fun Over(state: Opening<*>, asked: Any?, leave: () -> Unit, content: @Composable BoxScope.() -> Unit) =
    Dialog({ if (asked != null && state.seen === asked) leave() }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setDimAmount(0f); window?.setWindowAnimations(0)
            // While it goes away what lies below has every touch and key again.
            val away = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            window?.setFlags(if (asked == null) away else 0, away)
        }
        Within(state, asked, content)
    }

/** What is in that window. Only the button that stops the sound acts before [asked] has been seen. */
@Composable
private fun Within(state: Opening<*>, asked: Any?, content: @Composable BoxScope.() -> Unit) {
    val app = LocalStop.current
    // The first frame puts the window up and draws it, the second comes after that.
    LaunchedEffect(state) { repeat(2) { withFrameNanos { } }; state.there = true }
    LaunchedEffect(state, asked) {
        if (asked == null) return@LaunchedEffect
        while (state.drawn.receive() !== asked) Unit
        // It was drawn for the frame that ends now, so it is on the screen with the next.
        withFrameNanos { }
        state.seen = asked
        app?.asked = asked
    }
    DisposableEffect(state) { onDispose { state.there = false; if (app?.asked === state.seen) app?.asked = null; state.seen = null } }
    Box(Modifier.fillMaxSize().inert(asked == null)) {
        val ready = asked == null || state.seen === asked
        Box(Modifier.fillMaxSize().drawBehind { if (asked != null && state.part.value >= PLAIN) state.drawn.trySend(asked) }
            .pointerInput(state) { touches({ state.seen != null && state.seen === state.wanted }, app?.touch) }
            .onPreviewKeyEvent { state.seen !== state.wanted }
            .then(if (ready) Modifier else Modifier.clearAndSetSemantics { })) { content() }
        // The page below cannot be reached from here, so what stops its sound is here too.
        app?.sounding?.let { player -> CompositionLocalProvider(LocalGrip provides Grip.FREE) { StopChip(player, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 6.dp)) } }
    }
}

/** Passes on the touches that begin while [open]. One that began before that, or on what was there before, does nothing until every finger is up. */
private suspend fun PointerInputScope.touches(open: () -> Boolean, touch: Touch?) = awaitPointerEventScope {
    var refused = false
    while (true) {
        val all = awaitPointerEvent(PointerEventPass.Initial).changes
        if (all.all { it.changedToDownIgnoreConsumed() }) { refused = !open(); touch?.began() }
        if (refused) all.forEach { it.consume() }
        if (all.none { it.pressed }) { awaitPointerEvent(PointerEventPass.Final); touch?.ended() }
    }
}

@Composable
private fun Scrim(part: () -> Float, press: () -> Unit) {
    val scrim = colors.scrim
    Spacer(Modifier.fillMaxSize().drawBehind { drawRect(scrim, alpha = part().coerceIn(0f, 1f)) }.pointerInput(Unit) { detectTapGestures { press() } })
}

/** The finger on a sheet: which sheet it moves and how far that is open. */
private class Hand {
    var sheet: Any? = null
    var part = 1f
    var moving: Job? = null
    /** Android took the last gesture away, as it does for its own Back. That chose nothing. */
    var cancelled = false
    /** A gesture that is taken away ends with fingers that are up and were already used, before anybody here has seen them. */
    suspend fun watch(scope: PointerInputScope) = scope.awaitPointerEventScope {
        while (true) {
            val all = awaitPointerEvent(PointerEventPass.Initial).changes
            if (all.all { it.changedToDownIgnoreConsumed() }) { cancelled = false; sheet = null }
            else if (all.any { it.changedToUpIgnoreConsumed() && it.isConsumed }) cancelled = true
        }
    }
}

/** A sheet from the bottom edge. It follows the finger, also when its content is already at the top. */
@Composable
fun <T : Any> Sheet(value: T?, close: () -> Unit, back: () -> Unit = close, over: @Composable BoxScope.() -> Unit = {}, content: @Composable ColumnScope.(T) -> Unit) {
    val state = opening(value, Motion.sheet(), Motion.sheetOut())
    val open = state.part
    val shown = value ?: state.last ?: return
    val dismiss by rememberUpdatedState(close)
    val leave by rememberUpdatedState(back)
    val wanted by rememberUpdatedState(value)
    Over(state, value, { leave() }) {
        val scope = rememberCoroutineScope()
        var height by remember { mutableIntStateOf(0) }
        val hand = remember { Hand() }
        val still by rememberUpdatedState(LocalReducedMotion.current)
        // One finger moves one sheet. A sheet that takes its place meanwhile is not moved and not closed by it.
        fun drag(by: Float) {
            if (height <= 0 || wanted == null) return
            if (hand.sheet == null) { hand.sheet = wanted; hand.part = open.value }
            if (hand.sheet !== wanted) return
            hand.part = (hand.part - by / height).coerceIn(0f, 1f)
            hand.moving?.cancel()
            hand.moving = scope.launch { open.snapTo(hand.part) }
        }
        suspend fun release(speed: Float) {
            // Android tells everybody about a gesture it takes back before this goes on.
            yield()
            val held = hand.sheet ?: return
            hand.sheet = null
            hand.moving?.cancel()
            if (wanted == null) return
            if (wanted === held && !hand.cancelled && (speed > 900f || hand.part < .7f && speed > -300f)) {
                state.thrown = -(speed / height.coerceAtLeast(1)).coerceAtLeast(1f)
                dismiss()
                // Something may keep it open, such as text that is not saved yet.
                delay(60)
                if (wanted == null) return
                state.thrown = 0f
            }
            if (still) open.snapTo(1f) else open.animateTo(1f, Motion.settle(), if (hand.cancelled) 0f else -speed / height.coerceAtLeast(1))
        }
        val pulling = remember { object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y >= 0 || (if (hand.sheet == null) open.value else hand.part) >= 1f) return Offset.Zero
                drag(available.y)
                return available
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0) return Offset.Zero
                drag(available.y)
                return available
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (hand.sheet == null) return Velocity.Zero
                release(available.y)
                return available
            }
        } }
        Scrim({ open.value }) { dismiss() }
        val shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)
        Column(Modifier.align(Alignment.BottomCenter).statusBarsPadding().padding(top = above()).widthIn(max = 560.dp).fillMaxWidth()
            .onSizeChanged { height = it.height }
            .graphicsLayer { translationY = (1f - open.value) * size.height }
            .clip(shape).background(colors.edge).padding(top = 1.dp).clip(shape).background(card)
            .pointerInput(Unit) { hand.watch(this) }
            .pointerInput(Unit) { detectTapGestures { } }
            .draggable(rememberDraggableState(::drag), Orientation.Vertical, onDragStopped = { release(it) })
            .navigationBarsPadding().imePadding().semantics { paneTitle = "Options" }) {
            Spacer(Modifier.align(Alignment.CenterHorizontally).padding(top = 9.dp, bottom = 5.dp).size(36.dp, 4.dp).background(if (colors.dark) colors.edge else Night.muted, CircleShape))
            Column(Modifier.weight(1f, false).heightIn(max = 760.dp).nestedScroll(pulling).animateContentSize(Motion.quick()).verticalScroll(rememberScrollState()).padding(bottom = 18.dp)) { content(shown) }
        }
        over()
    }
}

@Composable
fun SheetTitle(title: String, detail: String = "") = Column(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(start = Gutter, end = Gutter, top = 5.dp, bottom = 12.dp)) {
        Label(title, Modifier.semantics { heading() }, 17, colors.title, FontWeight.Bold)
        if (detail.isNotEmpty()) Label(detail, Modifier.padding(top = 2.dp), 13, muted)
    }
    Divider()
}

/** A question in the middle of the window, for what cannot be taken back. */
@Composable
fun <T : Any> Ask(value: T?, close: () -> Unit, content: @Composable ColumnScope.(T) -> Unit) {
    val state = opening(value, Motion.quick(), Motion.quickOut())
    val shown = value ?: state.last ?: return
    val dismiss by rememberUpdatedState(close)
    Over(state, value, { dismiss() }) {
        Scrim({ state.part.value }) { dismiss() }
        Column(Modifier.align(Alignment.Center).systemBarsPadding().imePadding().padding(horizontal = 24.dp, vertical = above()).widthIn(max = 420.dp).fillMaxWidth()
            .graphicsLayer { val part = state.part.value; alpha = part; scaleX = .96f + part * .04f; scaleY = scaleX }
            .shadow(12.dp, RoundedCornerShape(4.dp)).background(card, RoundedCornerShape(4.dp)).border(1.dp, colors.edge, RoundedCornerShape(4.dp))
            .pointerInput(Unit) { detectTapGestures { } }.verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 14.dp).semantics { paneTitle = "Question" }) { content(shown) }
    }
}

/** The words of a question and its answers. The answer that changes something comes last. */
@Composable
fun Question(title: String, detail: String, no: String, leave: () -> Unit, yes: String, danger: Boolean = false, agree: () -> Unit) {
    Label(title, Modifier.semantics { heading() }, 19, colors.title, FontWeight.Bold)
    if (detail.isNotEmpty()) Label(detail, Modifier.padding(top = 8.dp), 14.5f, colors.body)
    FlowRow(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(10.dp, Alignment.End), Arrangement.spacedBy(8.dp)) {
        Action(no, small = true, action = leave)
        Action(yes, tone = if (danger) Tone.DANGER else Tone.MAIN, small = true, action = agree)
    }
}
