package applet

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// What stands where content is missing, late or not to be had.

/** A small picture beside the words of an empty page. */
enum class Art { ARCH, PEAK, STILL, DUNES, BLOOM, ORBIT, STRATA }

@Composable
fun Artwork(art: Art, modifier: Modifier = Modifier) {
    val all = colors
    val tones = if (all.brand) listOf(0xFFF6EBE0, 0xFFEBA985, 0xFFD8673F, 0xFFA0322F, 0xFF4E1430).map { Color(it) }
        else listOf(all.surface, lerp(all.surface, all.accent, .25f), lerp(all.surface, all.accent, .55f), all.accent, lerp(all.accent, Color.Black, .55f))
    // Every shape is drawn on a field of 200 by 200.
    Canvas(modifier.clip(Corner)) { scale(size.width / 200f, size.height / 200f, Offset.Zero) { draw(art, tones) } }
}

private fun DrawScope.draw(art: Art, tones: List<Color>) {
    val field = Size(200f, 200f)
    drawRect(Brush.verticalGradient(tones.take(2), 0f, 200f), size = field)
    when (art) {
        Art.ARCH -> for (i in 0..4) {
            val half = 80f - i * 16
            val top = 20f + i * 22
            drawArc(tones[(i + 2) % 5], 180f, 180f, true, Offset(100 - half, top), Size(half * 2, half * 2))
            drawRect(tones[(i + 2) % 5], Offset(100 - half, top + half - .5f), Size(half * 2, 200 - top - half + .5f))
        }
        Art.PEAK -> {
            drawCircle(tones[2], 18f, Offset(66f, 55f))
            drawPath(shape(0f, 200f, 60f, 90f, 95f, 140f, 140f, 65f, 200f, 170f, 200f, 200f), tones[3])
            drawPath(shape(0f, 200f, 40f, 150f, 90f, 185f, 150f, 130f, 200f, 200f), tones[4])
        }
        Art.STILL -> {
            drawRect(tones[2], Offset(0f, 135f), Size(200f, 65f))
            drawRect(tones[4], Offset(89f, 48f), Size(22f, 22f))
            drawRoundRect(tones[4], Offset(75f, 66f), Size(50f, 74f), androidx.compose.ui.geometry.CornerRadius(14f))
            drawCircle(tones[3], 18f, Offset(148f, 124f))
        }
        Art.DUNES -> {
            // A wide field stretches everything, and the sun has to stay round.
            val wide = size.width / size.height
            drawOval(tones[0], Offset(128 - 24 / wide, 38f), Size(48 / wide, 48f), .9f)
            for ((i, y) in listOf(100f, 124f, 148f, 170f).withIndex()) {
                val lift = if (i % 2 == 0) 22f else -18f
                drawPath(Path().apply {
                    moveTo(0f, y); quadraticTo(33f, y - lift, 67f, y); quadraticTo(100f, y + lift, 134f, y); quadraticTo(167f, y - lift, 201f, y)
                    lineTo(200f, 200f); lineTo(0f, 200f); close()
                }, tones[i + 1])
            }
        }
        Art.BLOOM -> {
            for (i in 0..9) rotate(i * 36f, Offset(100f, 100f)) { drawOval(tones[1 + i % 3], Offset(85f, 14f), Size(30f, 88f), .85f) }
            drawCircle(tones[4], 17f, Offset(100f, 100f))
        }
        Art.STRATA -> {
            var y = 0f
            for ((i, high) in listOf(30f, 24f, 28f, 18f, 32f, 22f, 26f, 20f).withIndex()) { drawRect(tones[STRATA[i]], Offset(0f, y), Size(200f, high + .5f)); y += high }
            drawCircle(tones[0], 38f, Offset(100f, 100f))
        }
        Art.ORBIT -> {
            val sun = Offset(123f, 99f)
            drawCircle(tones[3], 26f, sun)
            for (ring in listOf(41f, 57f, 73f)) drawCircle(tones[3], ring, sun, style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
            drawCircle(tones[4], 9f, Offset(173f, 49f))
        }
    }
}

/** Which tone each layer has. None lies on one of its own, and none by the disc is as light as it. */
private val STRATA = intArrayOf(3, 1, 2, 4, 1, 3, 2, 4)

private fun shape(vararg at: Float) = Path().apply {
    moveTo(at[0], at[1])
    for (i in 2 until at.size step 2) lineTo(at[i], at[i + 1])
    close()
}

/** What a page says when it has nothing to list, with the next step when there is one. */
@Composable
fun Blank(title: String, detail: String = "", art: Art? = Art.ARCH, actions: @Composable RowScope.() -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 40.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        if (art != null) Artwork(art, Modifier.padding(bottom = 20.dp).size(120.dp))
        Label(title, Modifier.semantics { heading() }, 23, colors.title, FontWeight.Bold)
        if (detail.isNotEmpty()) Label(detail, Modifier.padding(top = 8.dp), color = muted)
        FlowRow(Modifier.padding(top = 18.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(10.dp)) { actions() }
    }
}

/** A message with its next step, across the page. The step sits beside a short message and below a long one. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier, icon: Glyph = Glyph.INFO, actions: @Composable RowScope.() -> Unit = {}) = Column(modifier.fillMaxWidth().background(colors.cream)) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Gutter), Arrangement.spacedBy(11.dp)) {
        Icon(icon, Modifier.padding(vertical = 14.dp), colors.error, 19.dp)
        FlowRow(Modifier.weight(1f), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Label(text, Modifier.padding(vertical = 13.dp).semantics { liveRegion = LiveRegionMode.Polite }, 13.5f, colors.body)
            Row { actions() }
        }
    }
    Divider()
}

/** A [Note] above the content. It opens and closes in place, so the page below slides instead of jumping. */
@Composable
fun Notice(shown: Boolean, text: String, icon: Glyph = Glyph.INFO, actions: @Composable RowScope.() -> Unit = {}) {
    var last by remember { mutableStateOf(text) }
    if (shown) last = text
    AnimatedVisibility(shown, enter = expandVertically(Motion.quick()) + fadeIn(Motion.quick()),
        exit = shrinkVertically(Motion.quick()) + fadeOut(Motion.quickOut())) { Box(Modifier.inert(leaving)) { Note(last, icon = icon, actions = actions) } }
}

// ---- Loading --------------------------------------------------------------

/** How far the shapes of one page have come. Whatever draws them next goes on from there instead of fading in anew. */
class Shapes { internal var alpha = 0f }

/** Fades in once and then rests. A slow website should not keep drawing frames behind a placeholder. */
@Composable
fun Loading(modifier: Modifier = Modifier, shapes: Shapes? = null, content: @Composable ColumnScope.() -> Unit) {
    val shown = remember { Animatable(shapes?.alpha ?: 0f) }
    LaunchedEffect(Unit) { if (shown.value == 0f) delay(120); shown.animateTo(1f, Motion.quick()) }
    Column(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Loading" }
        .graphicsLayer { alpha = shown.value; shapes?.alpha = shown.value }, content = content)
}

/** A dimmed bar as tall as one line of text of [size], so content replaces it without moving anything. */
@Composable
fun Bone(width: Float, modifier: Modifier = Modifier, size: Int = 15) {
    val height = with(LocalDensity.current) { (size * 1.35f).sp.toDp() }
    Box(modifier.fillMaxWidth(width).height(height), contentAlignment = Alignment.CenterStart) {
        Spacer(Modifier.fillMaxWidth().height(height * .55f).background(colors.skeleton, Corner))
    }
}

@Composable
fun BoneShape(width: Dp, height: Dp, modifier: Modifier = Modifier, shape: Shape = Corner) =
    Spacer(modifier.size(width, height).background(colors.skeleton, shape))

/** The shape of large videos on their way. */
@Composable
fun CardBones(count: Int, shapes: Shapes? = null) = Loading(shapes = shapes) {
    repeat(count) {
        Spacer(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(colors.skeleton))
        Row(Modifier.padding(Gutter, 12.dp, Gutter, 18.dp)) {
            BoneShape(40.dp, 40.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) { Bone(.88f, size = 16); Bone(.55f, size = 13) }
        }
    }
}

/** The shape of small videos on their way. */
@Composable
fun RowBones(count: Int, shapes: Shapes? = null) = Loading(shapes = shapes) {
    repeat(count) { Row(Modifier.padding(horizontal = Gutter, vertical = 8.dp)) { BoneShape(150.dp, 84.dp); Column(Modifier.weight(1f).padding(start = 12.dp)) { Bone(.95f, size = 14); Bone(.7f, size = 14); Bone(.5f, size = 12) } } }
}

/** The shape of people, comments and news on their way. */
@Composable
fun LineBones(count: Int, shapes: Shapes? = null) = Loading(shapes = shapes) {
    repeat(count) { Row(Modifier.padding(horizontal = Gutter, vertical = 11.dp)) { BoneShape(40.dp, 40.dp); Column(Modifier.weight(1f).padding(start = 12.dp)) { Bone(.4f, size = 13); Bone(.9f, size = 14); Bone(.6f, size = 14) } } }
}

/** A thin line for work that leaves the content in place. It always takes the same space. */
@Composable
fun Working(active: Boolean, modifier: Modifier = Modifier, rail: Boolean = true) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(active) { if (active) { delay(250); shown.animateTo(1f, Motion.quick()) } else shown.animateTo(0f, Motion.quickOut()) }
    val color = link
    val edge = if (rail) line else Color.Transparent
    Box(modifier.fillMaxWidth().height(2.dp).drawBehind { drawRect(edge, Offset(0f, size.height - 1f), Size(size.width, 1f)) }) {
        if ((active || shown.value > 0f) && !LocalAway.current.value) {
            val x = rememberInfiniteTransition(label = "working").animateFloat(-.4f, 1f, Motion.turning(), label = "working")
            Spacer(Modifier.fillMaxSize().clipToBounds().semantics { if (active) contentDescription = "Refreshing" }.drawBehind {
                drawRect(color, Offset(size.width * x.value, 0f), Size(size.width * .4f, size.height), alpha = shown.value)
            })
        }
    }
}
