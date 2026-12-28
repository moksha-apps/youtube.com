package applet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The first thing a new visitor sees: a full-bleed arch illustration over a warm gradient, a short
 * promise, and a two-action footer. The art bleeds behind the status bar and is clipped to its box;
 * everything that must be read or tapped keeps inside the safe insets. [settings] stays in reach at
 * the top, above the art, whatever the visitor scrolls.
 */
@Composable
internal fun Welcome(signIn: () -> Unit, guest: () -> Unit, settings: @Composable () -> Unit) {
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    Box(Modifier.fillMaxSize().background(paper)) {
        Column(Modifier.fillMaxSize()) {
            // The art and words scroll together; a short screen still anchors the footer below.
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Arches(safe.calculateTopPadding())
                Column(Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 20.dp).padding(top = 28.dp, bottom = 12.dp)) {
                    Label("MOKSHA  ·  YOUTUBE.COM", size = 12, color = colors.error, weight = FontWeight.Medium, family = Mono, spacing = 1.5.sp)
                    // Two-tone with its own tight leading, so the two lines sit close as drawn.
                    BasicText(buildAnnotatedString {
                        withStyle(SpanStyle(color = ink)) { append("Watch first,") }
                        append("\n")
                        withStyle(SpanStyle(color = accent)) { append("everything else after.") }
                    }, Modifier.padding(top = 14.dp).semantics { heading() },
                        style = TextStyle(fontSize = 32.sp, lineHeight = 37.sp, fontWeight = FontWeight.Bold, fontFamily = Sans))
                    Label("You sign in on youtube.com itself. Your password goes only to them, and the session stays on this phone.",
                        Modifier.padding(top = 16.dp), 16, muted)
                }
            }
            Footer(signIn, guest, safe.calculateBottomPadding())
        }
        // Always within reach, above the illustration, inside the top and side insets.
        Box(Modifier.align(Alignment.TopEnd)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(4.dp)) { settings() }
    }
}

/** The warm action shelf pinned to the foot: the one next step filled, the quiet alternative below. */
@Composable
private fun Footer(signIn: () -> Unit, guest: () -> Unit, bottom: Dp) {
    Column(Modifier.fillMaxWidth().background(card)) {
        Divider()
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 20.dp).padding(top = 12.dp, bottom = bottom + 12.dp)) {
            Action("Sign in with Google", Modifier.fillMaxWidth(), Tone.MAIN, action = signIn)
            Action("Watch without an account", Modifier.fillMaxWidth().padding(top = 4.dp), Tone.PLAIN, action = guest)
        }
    }
}

/** The colours of one arch illustration: the gradient behind it and the bands from outside in. */
private class Scene(val top: Color, val bottom: Color, val bands: List<Color>)

/** The branded peach-and-arches artwork; the Classic themes draw the same shapes in their own palette. */
@Composable
private fun artColors(): Scene = if (colors.brand)
    Scene(Color(0xFFF1CCB5), Color(0xFFE07B38),
        listOf(Color(0xFFB4472E), Color(0xFF5C1B30), Color(0xFF2A1020), Color(0xFFEAD6BF), Color(0xFFE2803C)))
else Scene(lerp(paper, accent, .12f), lerp(paper, accent, .42f),
    listOf(accent, lerp(accent, ink, .45f), ink, surface, lerp(accent, paper, .25f)))

/**
 * Concentric arches over a vertical gradient, drawn on a 390 by 330 feel and scaled to the width.
 * Each band is a rounded-top column whose foot runs past the box, so the clip leaves open ends.
 */
@Composable
private fun Arches(topInset: Dp) {
    val art = artColors()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val height = maxWidth * (330f / 390f) + topInset
        Canvas(Modifier.fillMaxWidth().height(height).clipToBounds()) {
            drawRect(Brush.verticalGradient(listOf(art.top, art.bottom), 0f, size.height))
            val w = size.width
            val centre = w / 2f
            val band = w * 0.066f
            val step = w * 0.112f
            var half = w * 0.405f
            var top = topInset.toPx() + w * 0.040f
            for (colour in art.bands) {
                drawRoundRect(colour, topLeft = Offset(centre - half, top),
                    size = Size(half * 2f, size.height + half - top), cornerRadius = CornerRadius(half, half))
                half -= band
                top += step
            }
        }
    }
}
