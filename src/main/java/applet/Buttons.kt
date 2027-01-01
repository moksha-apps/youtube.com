package applet

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// Buttons, choices and fields.

/** MAIN is the one next step. GOLD is kept for the single most wanted one. NIGHT lies on the page around a video. */
enum class Tone { MAIN, SOFT, PLAIN, GOLD, DANGER, NIGHT }

internal val Gold = Brush.linearGradient(0f to Color(0xFFF7D98C), .48f to Color(0xFFE8BA5C), 1f to Color(0xFFD29A3C))
internal val GoldEdge = Color(0xFFC99636)

/** One button for every action with words. */
@Composable
fun Action(text: String, modifier: Modifier = Modifier, tone: Tone = Tone.SOFT, enabled: Boolean = true, icon: Glyph? = null, small: Boolean = false, action: () -> Unit) {
    val all = colors
    val dim = !enabled && tone != Tone.PLAIN
    val fill by animateColorAsState(when { dim -> all.disabled; tone == Tone.MAIN -> all.accent; tone == Tone.NIGHT -> Night.ink.copy(alpha = .1f); else -> Color.Transparent }, Motion.quick(), label = "fill")
    val tint = when {
        !enabled -> all.onDisabled
        tone == Tone.MAIN -> all.onAccent
        tone == Tone.PLAIN -> onSurfaceAccent
        tone == Tone.GOLD -> all.onHighlight
        tone == Tone.DANGER -> all.error
        tone == Tone.NIGHT -> Night.ink
        else -> all.title
    }
    val edge = when { dim || tone == Tone.MAIN || tone == Tone.PLAIN -> null; tone == Tone.GOLD -> GoldEdge; tone == Tone.DANGER -> all.error; tone == Tone.NIGHT -> Night.ink.copy(alpha = .5f); else -> all.title.copy(alpha = .55f) }
    // A small button keeps a finger's room around it.
    Box(modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).layout { measurable, room ->
        // As wide as it is told to be, but never taller than it looks.
        val face = measurable.measure(room.copy(minHeight = 0))
        layout(face.width, maxOf(face.height, room.minHeight)) { face.place(0, (maxOf(face.height, room.minHeight) - face.height) / 2) }
    }, propagateMinConstraints = true) {
        Row(Modifier.defaultMinSize(minWidth = 48.dp, minHeight = if (small) 36.dp else 46.dp).clip(Corner).background(fill)
            .then(if (tone == Tone.GOLD && !dim) Modifier.background(Gold) else Modifier)
            .then(if (edge != null) Modifier.border(1.dp, edge, Corner) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = action)
            .padding(horizontal = if (small || tone == Tone.PLAIN) 14.dp else 20.dp, vertical = 6.dp),
            Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            if (icon != null) Icon(icon, color = tint, size = 18.dp)
            Label(text, color = tint, size = if (small) 14 else 15, weight = FontWeight.Bold, align = TextAlign.Center)
        }
    }
}

/** Filters in one line that slides sideways. The chosen one is brought into sight. */
@Composable
fun Chips(all: List<Pair<String, Boolean>>, choose: (Int) -> Unit) {
    val state = rememberLazyListState()
    val chosen = all.indexOfFirst { it.second }
    LaunchedEffect(chosen) { if (chosen > 0 && state.layoutInfo.visibleItemsInfo.none { it.index == chosen && it.offset >= 0 && it.offset + it.size <= state.layoutInfo.viewportEndOffset }) state.animateScrollToItem(chosen, -120) }
    LazyRow(Modifier.fillMaxWidth().padding(vertical = 4.dp).selectableGroup(), state, PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(all) { at, (text, on) -> Chip(text, on) { if (!on) choose(at) } }
    }
}

/** [trail] marks a chip that opens a choice, or one that is taken away again by a tap. */
@Composable
fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier, icon: Glyph? = null, trail: Glyph? = null, role: Role = Role.Tab, press: () -> Unit) {
    val fill by animateColorAsState(if (on) (if (colors.dark) colors.ink else accent) else card, Motion.quick(), label = "chip")
    val tint by animateColorAsState(if (on) (if (colors.dark) colors.paper else onAccent) else colors.body, Motion.quick(), label = "chip text")
    Box(modifier.heightIn(min = 48.dp).clickable(remember { MutableInteractionSource() }, null, role = role, onClick = press).semantics { if (role == Role.Tab) selected = on else if (role == Role.Checkbox) toggleableState = ToggleableState(on) }, Alignment.Center) {
        Row(Modifier.heightIn(min = 36.dp).background(fill, Corner).border(1.dp, if (on) fill else colors.edge, Corner).padding(horizontal = 13.dp, vertical = 5.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (icon != null) Icon(icon, color = tint, size = 17.dp)
            Label(text, size = 14, color = tint, weight = if (on) FontWeight.Bold else FontWeight.Medium, lines = 1)
            if (trail != null) Icon(trail, color = tint, size = 15.dp)
        }
    }
}

/** The parts of a page, with a line under the open one. */
@Composable
fun Tabs(all: List<Pair<String, Boolean>>, choose: (Int) -> Unit) = Column(Modifier.fillMaxWidth()) {
    val state = rememberLazyListState((all.indexOfFirst { it.second } - 1).coerceAtLeast(0))
    val mark = onSurfaceAccent
    LazyRow(Modifier.fillMaxWidth().selectableGroup(), state, PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        itemsIndexed(all) { at, (text, on) ->
            val shown by animateFloatAsState(if (on) 1f else 0f, Motion.quick(), label = "tab")
            Box(Modifier.heightIn(min = 48.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Tab) { if (!on) choose(at) }.semantics { selected = on }
                .drawBehind { val wide = size.width * shown; drawRect(mark, Offset((size.width - wide) / 2, size.height - 2.dp.toPx()), Size(wide, 2.dp.toPx())) }, Alignment.Center) {
                Label(text, size = 14.5f, color = if (on) mark else muted, weight = if (on) FontWeight.Bold else FontWeight.Medium, lines = 1)
            }
        }
    }
    Divider()
}

/** A square switch with a square knob. */
@Composable
fun Switch(on: Boolean, modifier: Modifier = Modifier) {
    val at by animateFloatAsState(if (on) 1f else 0f, Motion.quick(), label = "switch")
    val rail = colors.skeleton
    val full = accent
    val knob = if (colors.dark) Color.White else card
    val edge = colors.edge
    Canvas(modifier.size(46.dp, 26.dp)) {
        val round = CornerRadius(4.dp.toPx())
        drawRoundRect(lerp(rail, full, at), cornerRadius = round)
        drawRoundRect(edge, cornerRadius = round, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()), alpha = 1f - at)
        val side = 20.dp.toPx()
        val gap = 3.dp.toPx()
        drawRoundRect(knob, Offset(gap + at * (size.width - side - gap * 2), gap), Size(side, side), CornerRadius(3.dp.toPx()))
    }
}

/** One of several. */
@Composable
fun RadioMark(on: Boolean, modifier: Modifier = Modifier) {
    val at by animateFloatAsState(if (on) 1f else 0f, Motion.quick(), label = "radio")
    val full = onSurfaceAccent
    val rest = if (colors.brand) Color(0xFFA47F70) else muted
    Canvas(modifier.size(22.dp)) {
        val wide = 1.5.dp.toPx() + at * 5.5.dp.toPx()
        drawCircle(lerp(rest, full, at), size.minDimension / 2 - wide / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(wide))
    }
}

/** Any number of several. */
@Composable
fun CheckMark(on: Boolean, modifier: Modifier = Modifier) {
    val fill by animateColorAsState(if (on) accent else Color.Transparent, Motion.quick(), label = "check")
    Box(modifier.size(22.dp).background(fill, Corner).border(1.5.dp, if (on) accent else if (colors.brand) Color(0xFFA47F70) else muted, Corner), Alignment.Center) {
        if (on) Icon(Glyph.CHECK, color = onAccent, size = 16.dp)
    }
}

/**
 * That the person wants to write in a field, as asked by a press. It is met once. It lives with the page or sheet and not
 * with what is drawn, so a field that is drawn again, or an account that is proven again, does not take the focus back.
 */
@Stable
class Wish(open: Boolean = true) {
    internal var open by mutableStateOf(open)
    fun ask() { open = true }
}

/**
 * Gives the field the focus once [wish] is there, its window is in front and it can be written in. The wish ends with the
 * request that is granted, so a focus that moves on is never taken back. It also ends when the window loses the front
 * meanwhile, and when the field goes away.
 */
@Composable
fun Modifier.wished(wish: Wish, ready: Boolean): Modifier {
    val focus = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    DisposableEffect(wish) { onDispose { wish.open = false } }
    LaunchedEffect(wish, wish.open, ready) {
        if (!wish.open || !ready) return@LaunchedEffect
        snapshotFlow { window.isWindowFocused }.first { it }
        // A page that is still coming in refuses it for some frames. Only a refusal is followed by another request.
        withTimeoutOrNull(1_000) {
            while (true) {
                withFrameNanos { }
                if (!window.isWindowFocused) break
                if (runCatching { focus.requestFocus() }.getOrDefault(false)) { keyboard?.show(); break }
            }
        }
        wish.open = false
    }
    return focusRequester(focus)
}

/** A line to write in. [trail] sits at its end, such as a button that empties it. */
@Composable
fun Field(value: String, change: (String) -> Unit, hint: String, modifier: Modifier = Modifier, name: String = hint, icon: Glyph? = null, lines: Int = 1, high: Dp = 46.dp,
          enabled: Boolean = true, keys: KeyboardOptions = KeyboardOptions.Default, done: KeyboardActions = KeyboardActions.Default,
          startAtEnd: Boolean = false, trail: @Composable RowScope.() -> Unit = {}) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val edge by animateColorAsState(if (focused) colors.error else colors.edge, Motion.quick(), label = "edge")
    val ring = colors.error.copy(alpha = .1f)
    val style = TextStyle(color = ink, fontSize = 15.sp, lineHeight = 21.sp, fontFamily = Sans)
    val field = modifier.semantics { contentDescription = name }
    val decorate: @Composable (@Composable () -> Unit) -> Unit = { inner ->
            Row(Modifier.fillMaxWidth().heightIn(min = high).drawBehind { if (focused) { val out = 2.dp.toPx(); drawRoundRect(ring, Offset(-out, -out), Size(size.width + out * 2, size.height + out * 2), CornerRadius(5.dp.toPx())) } }
                .background(if (icon == null) paper else card, Corner).border(1.dp, edge, Corner).padding(start = 12.dp), Arrangement.spacedBy(10.dp), if (lines == 1) Alignment.CenterVertically else Alignment.Top) {
                if (icon != null) Icon(icon, color = muted, size = 19.dp)
                Box(Modifier.weight(1f).padding(vertical = if (lines == 1) 8.dp else 12.dp), if (lines == 1) Alignment.CenterStart else Alignment.TopStart) { if (value.isEmpty()) Label(hint, color = muted, lines = 1); inner() }
                trail()
                Spacer(Modifier.width(2.dp))
            }
    }
    if (startAtEnd) {
        var input by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
        BasicTextField(input.copy(text = value), { next ->
            input = next
            if (next.text != value) change(next.text)
        }, field, enabled = enabled, singleLine = lines == 1, maxLines = lines, interactionSource = source, keyboardOptions = keys,
            keyboardActions = done, textStyle = style, cursorBrush = SolidColor(onSurfaceAccent), decorationBox = decorate)
    } else BasicTextField(value, change, field, enabled = enabled, singleLine = lines == 1, maxLines = lines,
        interactionSource = source, keyboardOptions = keys, keyboardActions = done, textStyle = style,
        cursorBrush = SolidColor(onSurfaceAccent), decorationBox = decorate)
}

/** A thin bar for how far something is. */
@Composable
fun Progress(part: () -> Float, modifier: Modifier = Modifier, rail: Color = colors.skeleton, full: Color = accent, high: Dp = 4.dp) =
    Canvas(modifier.fillMaxWidth().height(high)) {
        drawRect(rail)
        drawRect(full, size = size.copy(width = size.width * part().coerceIn(0f, 1f)))
    }

/** A count or a state in a small square, such as unread news. */
@Composable
fun Mark(text: String, modifier: Modifier = Modifier, back: Color = surface, tint: Color = onSurfaceAccent) =
    Label(text, modifier.background(back, RoundedTiny).padding(horizontal = 6.dp, vertical = 1.dp), 11.5f, tint, FontWeight.Bold, 1)
private val RoundedTiny = androidx.compose.foundation.shape.RoundedCornerShape(2.dp)

/** A red point that says something is new. */
@Composable
fun Fresh(modifier: Modifier = Modifier) = Spacer(modifier.size(8.dp).background(colors.error, CircleShape))

/** One line of a menu or of settings. A [chevron] says that it opens another page. */
@Composable
fun Line(glyph: Glyph?, text: String, detail: String = "", on: Boolean? = null, enabled: Boolean = true, value: String = "", chevron: Boolean = false,
         tint: Color = Color.Unspecified, press: () -> Unit) = Column(Modifier.fillMaxWidth()) {
    val main = if (!enabled) colors.onDisabled else tint.takeOrElse { ink }
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = if (on == null) Role.Button else Role.Switch, onClick = press)
        .semantics { if (on != null) toggleableState = ToggleableState(on) }
        .heightIn(min = 52.dp).padding(horizontal = Gutter, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (glyph != null) Icon(glyph, color = if (enabled) tint.takeOrElse { muted } else main, size = 21.dp)
        Column(Modifier.weight(1f)) {
            Label(text, size = 15, color = main, weight = FontWeight.Medium)
            if (detail.isNotEmpty()) Label(detail, Modifier.padding(top = 1.dp), 13, muted)
        }
        if (value.isNotEmpty()) Label(value, Modifier.widthIn(max = 150.dp), 13.5f, muted, align = TextAlign.End)
        if (on != null) Switch(on, Modifier.alpha(if (enabled) 1f else .45f))
        if (chevron) Icon(Glyph.FORWARD, color = muted, size = 18.dp)
    }
    Divider()
}

/** One of several choices, of which one holds. */
@Composable
internal fun Pick(text: String, on: Boolean, detail: String = "", enabled: Boolean = true, press: () -> Unit) = Marked(text, on, detail, enabled, Role.RadioButton, press) { RadioMark(on) }

/** One of several choices that hold together. */
@Composable
/** With an unknown state it says so and cannot be pressed. */
internal fun Tick(text: String, on: Boolean?, detail: String = "", enabled: Boolean = true, press: () -> Unit) = Marked(text, on, detail, enabled && on != null, Role.Checkbox, press) { if (on != null) CheckMark(on) }

@Composable
private fun Marked(text: String, on: Boolean?, detail: String, enabled: Boolean, role: Role, press: () -> Unit, mark: @Composable () -> Unit) = Column(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = role, onClick = press).semantics { if (role == Role.Checkbox) toggleableState = if (on == null) ToggleableState.Indeterminate else ToggleableState(on) else selected = on == true }
        .heightIn(min = 52.dp).padding(horizontal = Gutter, vertical = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(text, size = 15, color = if (enabled) ink else colors.onDisabled, weight = FontWeight.Medium)
            if (detail.isNotEmpty()) Label(detail, Modifier.padding(top = 1.dp), 13, muted)
        }
        mark()
    }
    Divider()
}

/** A small spring when something is turned on by hand. */
@Composable
internal fun Modifier.pop(on: Boolean): Modifier {
    val scale = remember { Animatable(1f) }
    var before by remember { mutableStateOf(on) }
    val still = LocalReducedMotion.current
    LaunchedEffect(on) { if (before != on) { before = on; if (on && !still) { scale.snapTo(.7f); scale.animateTo(1f, Motion.pop()) } } }
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

/** A number or a word that rolls to its next value. */
@Composable
internal fun Rolling(text: String, modifier: Modifier = Modifier, size: Float = 14f, color: Color = ink, weight: FontWeight = FontWeight.Medium) {
    val still = LocalReducedMotion.current
    AnimatedContent(text, modifier, transitionSpec = {
        if (still) EnterTransition.None togetherWith ExitTransition.None using null
        else (slideInVertically(Motion.quick()) { it / 2 } + fadeIn(Motion.quick()) togetherWith slideOutVertically(Motion.quickOut()) { -it / 2 } + fadeOut(Motion.quickOut())) using SizeTransform(false)
    }, label = "rolling") { Label(it, size = size, color = color, weight = weight, lines = 1) }
}
