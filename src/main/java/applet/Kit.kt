package applet

import androidx.compose.animation.core.*
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch
import applet.android.R

// Colours, spacing, motion, touch and text. The controls are in Buttons.kt, what opens over a page in Overlays.kt,
// and what stands in for content in Blanks.kt.

/** Every colour of one theme. Text on a filled button has its own colour, so each pair stays readable. */
class Palette(val dark: Boolean, val paper: Color, val card: Color, val surface: Color, val ink: Color, val muted: Color, val line: Color,
              val accent: Color, val onAccent: Color, val link: Color, val highlight: Color, val onHighlight: Color,
              val pressed: Color, val disabled: Color, val onDisabled: Color, val error: Color, val skeleton: Color, val scrim: Color,
              /** Titles, running text under them, a quiet band, and the edge of a field or an outlined button. */
              val title: Color = ink, val body: Color = ink, val cream: Color = surface, val edge: Color = line)

/** Classic Light: the familiar YouTube white page with its red marking actions, labels and the loading rail. */
internal val Light = Palette(false, Color(0xFFFFFFFF), Color(0xFFFFFFFF), Color(0xFFF2F2F2), Color(0xFF0F0F0F), Color(0xFF606060), Color(0xFFE5E5E5),
    Color(0xFFCC0000), Color.White, Color(0xFFCC0000), Color(0xFFFFD54A), Color(0xFF231A1D),
    Color(0xFFE5E5E5), Color(0xFFF1F1F1), Color(0xFF6E6E6E), Color(0xFFCC0000), Color(0xFFE9E9E9), Color(0x66000000), edge = Color(0xFFCCCCCC))
/** Classic Dark: the familiar YouTube near-black. The fill red is deep enough for a white label; a brighter red (link) carries text on the dark. */
internal val Dark = Palette(true, Color(0xFF0F0F0F), Color(0xFF1F1F1F), Color(0xFF272727), Color(0xFFFFFFFF), Color(0xFFAAAAAA), Color(0xFF303030),
    Color(0xFFCC0000), Color.White, Color(0xFFFF5252), Color(0xFFFFD54A), Color(0xFF231A1D),
    Color(0xFF383838), Color(0xFF272727), Color(0xFF8A8A8A), Color(0xFFFF5252), Color(0xFF272727), Color(0x99000000), edge = Color(0xFF4A4A4A))
/** Moksha's own warm paper, ink, wine and gold. */
internal val MokshaLight = Palette(false, Color.White, Color(0xFFFBF7EF), Color(0xFFF1E8DA), Color(0xFF1E1419), Color(0xFF65585E), Color(0x1F3C1828),
    Color(0xFF5E1A14), Color(0xFFFBF7EF), Color(0xFF5E1A14), Color(0xFFE8BA5C), Color(0xFF2A1406),
    Color(0xFFF2E1C8), Color(0xFFE9E1D1), Color(0xFF65585E), Color(0xFFA0322F), Color(0xFFE9E1D1), Color(0x661E1419),
    title = Color(0xFF22100C), body = Color(0xFF3B2F35), cream = Color(0xFFF7F1E6), edge = Color(0x3D3C1828))

/** Moksha is the one branded theme; the two Classic themes stay close to stock YouTube. */
internal val Palette.brand: Boolean get() = this === MokshaLight

/** The page around a playing video, in every theme. */
internal object Night {
    val page = Color(0xFF231A1D)
    val ink = Color(0xFFF7F1E6)
    val muted = Color(0xFFCDBFB3)
    val mark = Color(0xFFECC6A0)
}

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
/** The corner of every control and picture. */
internal val Corner = RoundedCornerShape(3.dp)

internal val LocalReducedMotion = compositionLocalOf { false }

// ---- Motion ---------------------------------------------------------------

/** Every duration, curve and spring of the applet. */
internal object Motion {
    val ease = CubicBezierEasing(.2f, 0f, 0f, 1f)
    private val leaving = CubicBezierEasing(.4f, 0f, 1f, 1f)

    /** A finger landed on a control, or left it. */
    fun <T> press(): TweenSpec<T> = tween(100, easing = LinearOutSlowInEasing)
    /** A switch, a chip, a message. */
    fun <T> quick(): TweenSpec<T> = tween(180, easing = ease)
    fun <T> quickOut(): TweenSpec<T> = tween(150, easing = leaving)
    /** A page that comes, and the one it replaces. */
    fun <T> page(): TweenSpec<T> = tween(300, easing = ease)
    fun <T> pageOut(): TweenSpec<T> = tween(240, easing = leaving)
    fun <T> sheet(): TweenSpec<T> = tween(280, easing = ease)
    fun <T> sheetOut(): TweenSpec<T> = tween(200, easing = leaving)
    /** Stays until [quickOut] has ended, for what must not be seen to move. */
    fun <T> gone(): SnapSpec<T> = snap(150)
    /** What a finger let go of. It keeps the finger's speed and never swings back. */
    fun <T> settle(): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 420f)
    /** The small answer of a like or a save. */
    fun <T> pop(): SpringSpec<T> = spring(dampingRatio = .55f, stiffness = 700f)
    /** Something that turns or passes for as long as work goes on. */
    fun <T> turning(): InfiniteRepeatableSpec<T> = infiniteRepeatable(tween(1_000, easing = LinearEasing))
}

/**
 * How many of [parts] pieces of something large may be there by now. One more comes with each frame, so that a movement
 * can start before all of it is built. What was there once comes back whole.
 */
@Composable
internal fun steps(parts: Int): Int {
    val still = LocalReducedMotion.current
    var now by rememberSaveable { mutableIntStateOf(if (still) parts else 1) }
    LaunchedEffect(parts) { while (now < parts) { withFrameNanos { }; now++ } }
    return now
}

// ---- Press feedback -------------------------------------------------------

/** A soft tint that answers a press and marks the focus. Clip the target before making it clickable. */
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
                launch { level.animateTo(target, if (target > 0) Motion.press() else Motion.quick()) }
            }
        }
    }
    override fun ContentDrawScope.draw() {
        drawContent()
        if (level.value > 0f) drawRect(currentValueOf(palettes).ink, alpha = .1f * level.value)
    }
}

// ---- Text -----------------------------------------------------------------

/** The applet's voice, bundled in weights 400, 500 and 700. The phone's font falls in for anything it lacks. */
internal val Sans = FontFamily(
    Font(R.font.zen_maru_regular, FontWeight.Normal),
    Font(R.font.zen_maru_medium, FontWeight.Medium),
    Font(R.font.zen_maru_bold, FontWeight.Bold))
/** Small all-caps labels, counts and times. */
internal val Mono = FontFamily(Font(R.font.ibm_plex_mono, FontWeight.Normal))

@Composable
fun Label(text: String, modifier: Modifier = Modifier, size: Int = 15, color: Color = ink,
          weight: FontWeight = FontWeight.Normal, lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Unspecified,
          family: FontFamily = Sans, spacing: TextUnit = TextUnit.Unspecified) =
    Label(text, modifier, size.toFloat(), color, weight, lines, align, family, spacing)

@Composable
fun Label(text: String, modifier: Modifier = Modifier, size: Float, color: Color = ink,
          weight: FontWeight = FontWeight.Normal, lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Unspecified,
          family: FontFamily = Sans, spacing: TextUnit = TextUnit.Unspecified) {
    BasicText(text, modifier, maxLines = lines, overflow = TextOverflow.Ellipsis, style = TextStyle(color = color,
        fontSize = size.sp, lineHeight = (size * 1.35f).sp, fontWeight = weight, textAlign = align,
        fontFamily = family, letterSpacing = spacing))
}

/** Text as large as this leaves no room beside a picture, so rows put it below and grow. */
internal val LARGE = 1.5f
internal val large @Composable get() = LocalDensity.current.fontScale >= LARGE

/** How many lines a row gives its text. Large text gets all it needs, because a title cut short says nothing. */
@Composable
internal fun roomy(lines: Int) = if (large) Int.MAX_VALUE else lines

/** The size of text in a bar that keeps its height. It grows with the phone's setting only while it still fits. */
@Composable
internal fun held(size: Float, most: Float = 1.3f) = size * (most / LocalDensity.current.fontScale).coerceAtMost(1f)

/** The small mono line above a set of rows. */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier) =
    Label(text.uppercase(), modifier.padding(start = Gutter, end = Gutter, top = 18.dp, bottom = 8.dp).semantics { heading() }, 11, colors.error,
        FontWeight.Medium, family = Mono, spacing = .88.sp)

/** Rows that belong together, from edge to edge under one heading. */
@Composable
fun Group(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(modifier.fillMaxWidth()) {
    if (title != null) Heading(title)
    content()
}

@Composable
internal fun Divider(modifier: Modifier = Modifier, color: Color = line) =
    Spacer(modifier.fillMaxWidth().height(with(LocalDensity.current) { 1.toDp() }).background(color))
