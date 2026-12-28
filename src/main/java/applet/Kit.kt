package applet

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import applet.android.R

// The applet's shared pieces: colours, spacing, motion, controls and loading shapes.
// Screens arrange these. Change the colours and shapes here to give the applet its own look.

/** Every colour of one theme. Text on a filled button has its own colour, so each pair stays readable. */
class Palette(val dark: Boolean, val paper: Color, val card: Color, val surface: Color, val ink: Color, val muted: Color, val line: Color,
              val accent: Color, val onAccent: Color, val link: Color, val highlight: Color, val onHighlight: Color,
              val pressed: Color, val disabled: Color, val onDisabled: Color, val error: Color, val skeleton: Color, val scrim: Color)

/** Classic Light: the familiar YouTube white page with its red marking actions, labels and the loading rail. */
internal val Light = Palette(false, Color(0xFFFFFFFF), Color(0xFFFFFFFF), Color(0xFFF2F2F2), Color(0xFF0F0F0F), Color(0xFF606060), Color(0xFFE5E5E5),
    Color(0xFFCC0000), Color.White, Color(0xFFCC0000), Color(0xFFFFD54A), Color(0xFF231A1D),
    Color(0xFFE5E5E5), Color(0xFFF1F1F1), Color(0xFF909090), Color(0xFFCC0000), Color(0xFFE9E9E9), Color(0x66000000))
/** Classic Dark: the familiar YouTube near-black. The fill red is deep enough for a white label; a brighter red (link) carries text on the dark. */
internal val Dark = Palette(true, Color(0xFF0F0F0F), Color(0xFF1F1F1F), Color(0xFF272727), Color(0xFFFFFFFF), Color(0xFFAAAAAA), Color(0xFF303030),
    Color(0xFFCC0000), Color.White, Color(0xFFFF5252), Color(0xFFFFD54A), Color(0xFF231A1D),
    Color(0xFF383838), Color(0xFF272727), Color(0xFF717171), Color(0xFFFF5252), Color(0xFF272727), Color(0x99000000))
/** Moksha's own beige, maroon, orange and yellow. */
internal val MokshaLight = Palette(false, Color.White, Color(0xFFFBF7EF), Color(0xFFF1E8DA), Color(0xFF1E1419), Color(0xFF65585E), Color(0x1F3C1828),
    Color(0xFF5E1A14), Color.White, Color(0xFFB5410F), Color(0xFFD9A441), Color(0xFF22100C),
    Color(0xFFF2E1C8), Color(0xFFE9E0CB), Color(0xFF62544B), Color(0xFFA0322F), Color(0xFFE9E1D1), Color(0x661E1419))

/** Moksha is the one branded theme; the two Classic themes stay close to stock YouTube. */
internal val Palette.brand: Boolean get() = this === MokshaLight

private val palettes = staticCompositionLocalOf { Light }
internal val colors: Palette @Composable get() = palettes.current
internal val paper: Color @Composable get() = palettes.current.paper
internal val card: Color @Composable get() = palettes.current.card
internal val surface: Color @Composable get() = palettes.current.surface
internal val ink: Color @Composable get() = palettes.current.ink
internal val muted: Color @Composable get() = palettes.current.muted
internal val line: Color @Composable get() = palettes.current.line
internal val accent: Color @Composable get() = palettes.current.accent
internal val onAccent: Color @Composable get() = palettes.current.onAccent
internal val link: Color @Composable get() = palettes.current.link
/** The accent as a foreground on the page or a card. A dark page needs a brighter red than the fill that sits behind a white label. */
internal val onSurfaceAccent: Color @Composable get() = palettes.current.let { if (it.dark) it.link else it.accent }

@Composable
fun Themed(palette: Palette, content: @Composable () -> Unit) =
    CompositionLocalProvider(palettes provides palette, LocalIndication provides Press, content = content)

/** Every screen edge, and the space between groups. */
internal val Gutter = 16.dp

internal val LocalReducedMotion = compositionLocalOf { false }

internal object Motion {
    val ease = CubicBezierEasing(.2f, 0f, 0f, 1f)
    fun <T> quick(): TweenSpec<T> = tween(180, easing = ease)
    fun <T> page(): TweenSpec<T> = tween(320, easing = ease)
}

// ---- Press feedback -------------------------------------------------------

/** A soft tint that fades in on press and focus. Clip the target before making it clickable. */
private object Press : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(interactionSource)
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 1
}

private class PressNode(private val source: InteractionSource) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private val level = Animatable(0f)
    override fun onAttach() {
        coroutineScope.launch {
            val held = mutableSetOf<Interaction>()
            source.interactions.collect { event ->
                when (event) {
                    is PressInteraction.Press -> held.add(event)
                    is PressInteraction.Release -> held.remove(event.press)
                    is PressInteraction.Cancel -> held.remove(event.press)
                    is FocusInteraction.Focus -> held.add(event)
                    is FocusInteraction.Unfocus -> held.remove(event.focus)
                }
                val target = if (held.isEmpty()) 0f else 1f
                launch { level.animateTo(target, tween(if (target > 0) 60 else 220)) }
            }
        }
    }
    override fun ContentDrawScope.draw() {
        drawContent()
        if (level.value > 0f) drawRect(currentValueOf(palettes).ink, alpha = .1f * level.value)
    }
}

// ---- Text -----------------------------------------------------------------

// Zen Maru Gothic gives the applet its voice: every title, heading and line of body.
// IBM Plex Mono is kept for small all-caps labels, code and the times in logs.
// Both are bundled offline (src/main/res/font) with their OFL notices in assets/licenses.
/** The applet's voice. Weights 400, 500 and 700; the phone's font falls in for anything it lacks. */
internal val Sans = FontFamily(
    Font(R.font.zen_maru_regular, FontWeight.Normal),
    Font(R.font.zen_maru_medium, FontWeight.Medium),
    Font(R.font.zen_maru_bold, FontWeight.Bold))
/** Small all-caps labels, code and times. */
internal val Mono = FontFamily(Font(R.font.ibm_plex_mono, FontWeight.Normal))

@Composable
fun Label(text: String, modifier: Modifier = Modifier, size: Int = 15, color: Color = ink,
          weight: FontWeight = FontWeight.Normal, lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Unspecified,
          family: FontFamily = Sans, spacing: TextUnit = TextUnit.Unspecified) {
    BasicText(text, modifier, maxLines = lines, overflow = TextOverflow.Ellipsis, style = TextStyle(color = color,
        fontSize = size.sp, lineHeight = (size * 1.35f).sp, fontWeight = weight, textAlign = align,
        fontFamily = family, letterSpacing = spacing))
}

// ---- Controls -------------------------------------------------------------

enum class Tone { MAIN, SOFT, PLAIN }

/** One button for every action with words. MAIN is the one next step on a screen. */
@Composable
fun Action(text: String, modifier: Modifier = Modifier, tone: Tone = Tone.SOFT, enabled: Boolean = true, action: () -> Unit) {
    val fill by animateColorAsState(if (!enabled && tone != Tone.PLAIN) colors.disabled else when (tone) { Tone.MAIN -> accent; Tone.PLAIN -> Color.Transparent; Tone.SOFT -> surface }, Motion.quick())
    val tint = if (!enabled) colors.onDisabled else when (tone) { Tone.MAIN -> onAccent; Tone.PLAIN -> onSurfaceAccent; Tone.SOFT -> ink }
    Box(modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(14.dp)).background(fill)
        .clickable(enabled = enabled, role = Role.Button, onClick = action)
        .padding(horizontal = if (tone == Tone.PLAIN) 12.dp else 18.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        Label(text, color = tint, weight = FontWeight.Medium, align = TextAlign.Center)
    }
}

// ---- Groups and messages --------------------------------------------------

@Composable
internal fun Divider(modifier: Modifier = Modifier) =
    Spacer(modifier.fillMaxWidth().height(with(LocalDensity.current) { 1.toDp() }).background(line))

/** A section label above a group: small all-caps mono in the red that marks labels. */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier) =
    Label(text.uppercase(), modifier.padding(start = 4.dp, bottom = 8.dp).semantics { heading() }, 11, colors.error,
        FontWeight.Medium, family = Mono, spacing = 1.sp)

/** Related rows in one card. */
@Composable
fun Group(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth()) {
        if (title != null) Heading(title)
        val shape = RoundedCornerShape(18.dp)
        Column(Modifier.fillMaxWidth().clip(shape).background(card).border(1.dp, line, shape), content = content)
    }
}

/** What a screen says when it has nothing to list, with the next step when there is one. */
@Composable
fun Blank(title: String, detail: String = "", actions: @Composable RowScope.() -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Label(title, size = 17, weight = FontWeight.Bold, align = TextAlign.Center)
        if (detail.isNotEmpty()) Label(detail, Modifier.padding(top = 6.dp), color = muted, align = TextAlign.Center)
        Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), content = actions)
    }
}

/** A message with its next steps, inside a page. The steps sit beside a short message and below a long one. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    Layout({
        Label(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, 14)
        FlowRow { actions() }
    }, modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(surface).animateContentSize(Motion.quick())
        .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)) { (message, steps), space ->
        val loose = space.copy(minWidth = 0, minHeight = 0)
        val gap = 8.dp.roundToPx()
        val end = steps.measure(loose)
        val beside = message.maxIntrinsicWidth(Constraints.Infinity) + gap + end.width <= space.maxWidth
        val start = message.measure(loose.copy(maxWidth = space.maxWidth - gap - if (beside) end.width else 0))
        val height = if (beside) maxOf(start.height + gap * 2, end.height) else start.height + gap * (if (end.height > 0) 1 else 2) + end.height
        layout(space.maxWidth, height) {
            start.placeRelative(0, if (beside) (height - start.height) / 2 else gap)
            end.placeRelative(space.maxWidth - end.width, height - end.height)
        }
    }
}

/** A [Note] above the content. It opens and closes in place, so the page below slides instead of jumping. */
@Composable
fun Notice(shown: Boolean, text: String, actions: @Composable RowScope.() -> Unit = {}) {
    var last by remember { mutableStateOf(text) }
    if (shown) last = text
    AnimatedVisibility(shown, enter = expandVertically(Motion.quick()) + fadeIn(Motion.quick()),
        exit = shrinkVertically(Motion.quick()) + fadeOut(Motion.quick())) {
        Note(last, Modifier.padding(horizontal = Gutter, vertical = 6.dp), actions)
    }
}

// ---- Sheets ---------------------------------------------------------------

/** A bottom sheet for menus and choices. It keeps the last value on screen while it slides away. */
@Composable
fun <T : Any> Sheet(value: T?, close: () -> Unit, back: () -> Unit = close, over: @Composable BoxScope.() -> Unit = {}, content: @Composable ColumnScope.(T) -> Unit) {
    var last by remember { mutableStateOf<T?>(null) }
    val open = remember { Animatable(0f) }
    val reduceMotion = LocalReducedMotion.current
    LaunchedEffect(value, reduceMotion) {
        if (reduceMotion) {
            last = value
            open.snapTo(if (value != null) 1f else 0f)
        } else if (value != null) {
            last = value
            open.animateTo(1f, Motion.page())
        } else if (last != null) {
            open.animateTo(0f, tween(200, easing = Motion.ease))
            last = null
        }
    }
    val shown = value ?: last ?: return
    val dismiss by rememberUpdatedState(close)
    val leave by rememberUpdatedState(back)
    // Only Back reaches the dialog itself: the sheet covers the whole window and takes every touch.
    Dialog({ leave() }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setDimAmount(0f)
            window?.setWindowAnimations(0)
        }
        val scope = rememberCoroutineScope()
        var height by remember { mutableIntStateOf(0) }
        val scrim = colors.scrim
        Box(Modifier.fillMaxSize()) {
            Spacer(Modifier.fillMaxSize().drawBehind { drawRect(scrim, alpha = scrim.alpha * open.value) }
                .pointerInput(Unit) { detectTapGestures { dismiss() } })
            val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            Column(Modifier.align(Alignment.BottomCenter).statusBarsPadding().padding(top = 24.dp).widthIn(max = 560.dp).fillMaxWidth()
                .onSizeChanged { height = it.height }
                .graphicsLayer { translationY = (1f - open.value) * size.height }
                // A lighter top edge keeps the sheet visible on a black page.
                .clip(shape).background(line).padding(top = 1.dp).clip(shape).background(card)
                .pointerInput(Unit) { detectTapGestures { } }
                .draggable(rememberDraggableState { delta ->
                    if (height > 0) scope.launch { open.snapTo((open.value - delta / height).coerceIn(0f, 1f)) }
                }, Orientation.Vertical, onDragStopped = { speed ->
                    if (speed > 900f || open.value < .7f) dismiss() else open.animateTo(1f, Motion.quick())
                }).navigationBarsPadding().imePadding().semantics { paneTitle = "Options" }) {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp, bottom = 6.dp).size(36.dp, 4.dp).background(line, CircleShape))
                Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) { content(shown) }
            }
            over()
        }
    }
}

@Composable
fun SheetTitle(title: String, detail: String = "") {
    Column(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 6.dp, bottom = 10.dp)) {
        Label(title, Modifier.semantics { heading() }, 17, weight = FontWeight.Bold)
        if (detail.isNotEmpty()) Label(detail, Modifier.padding(top = 2.dp), 13, muted)
    }
}

// ---- Loading --------------------------------------------------------------

/** Fade in once. A delayed website should not keep drawing frames behind a static placeholder. */
@Composable
fun Loading(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(120); shown.animateTo(1f, tween(200)) }
    Column(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Loading" }
        .graphicsLayer { alpha = shown.value }, content = content)
}

/** A dimmed bar as tall as one line of text of [size], so content replaces it without moving anything. */
@Composable
fun Bone(width: Float, modifier: Modifier = Modifier, size: Int = 15) {
    val height = with(LocalDensity.current) { (size * 1.35f).sp.toDp() }
    Box(modifier.fillMaxWidth(width).height(height), contentAlignment = Alignment.CenterStart) {
        Spacer(Modifier.fillMaxWidth().height(height * .6f).background(colors.skeleton, RoundedCornerShape(5.dp)))
    }
}

@Composable
fun BoneShape(width: Dp, height: Dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(12.dp)) =
    Spacer(modifier.size(width, height).background(colors.skeleton, shape))

/** A thin line for work that leaves the content in place. It always takes the same space. */
@Composable
fun Working(active: Boolean, modifier: Modifier = Modifier, rail: Boolean = true) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(active) {
        if (active) { delay(250); shown.animateTo(1f, tween(150)) } else shown.animateTo(0f, tween(200))
    }
    val color = link
    val edge = if (rail) line else Color.Transparent
    Box(modifier.fillMaxWidth().height(2.dp).drawBehind { drawRect(edge, Offset(0f, size.height - 1f), Size(size.width, 1f)) }) {
        if (active || shown.value > 0f) {
            val x = rememberInfiniteTransition(label = "working")
                .animateFloat(-.4f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "working")
            Spacer(Modifier.fillMaxSize().clipToBounds().semantics { if (active) contentDescription = "Refreshing" }.drawBehind {
                drawRect(color, Offset(size.width * x.value, 0f), Size(size.width * .4f, size.height), alpha = shown.value)
            })
        }
    }
}
