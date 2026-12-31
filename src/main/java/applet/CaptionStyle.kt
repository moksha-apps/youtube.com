package applet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What captions look like until the person chooses something else. */
internal const val CAPTION_COLOUR = "Cream"
internal const val CAPTION_BACK = "Dark"

/** The first name of each is what YouTube draws by itself. The page knows the same names. */
private val SIZES = listOf("Small", "Default", "Large", "Extra large")
private val COLOURS = listOf("Default" to Color.White, "Cream" to Color(0xFFF7F1E6), "Yellow" to Color(0xFFFFE66B), "Cyan" to Color(0xFF8CF0FF))
private val BEDS = listOf("Default" to Color(0xBF080808), "Dark" to Color(0xD9231A1D), "Black" to Color.Black, "None" to Color.Transparent)
private val FONTS = listOf("Default" to FontFamily.SansSerif, "Serif" to FontFamily.Serif, "Monospace" to FontFamily.Monospace)
private val EDGES = listOf("Default", "Shadow", "Outline")

/** One choice of each. */
data class CaptionLook(val size: String = "Default", val colour: String = CAPTION_COLOUR, val back: String = CAPTION_BACK, val font: String = "Default", val edge: String = "Default")

private fun named(value: String, plain: String) = if (value == "Default") plain else if (value == "Dark") "Dark, 85%" else value

@Composable
internal fun CaptionSettings(desk: Desk) {
    val prefs = desk.prefs
    @Composable
    fun choice(title: String, names: List<String>, plain: String, now: String, choose: (CaptionLook, String) -> CaptionLook) = Line(null, title, value = named(now, plain), chevron = true) {
        desk.sheet = Sheets.Option(title, names.map { it to named(it, plain) }, now) { to -> desk.player.styleCaptions { choose(it, to) } }
    }
    Box(Modifier.padding(Gutter).fillMaxWidth().aspectRatio(16 / 9f).clip(Corner), Alignment.BottomCenter) {
        Artwork(Art.DUNES, Modifier.matchParentSize())
        val size = when (prefs.captionSize) { "Small" -> 14; "Large" -> 22; "Extra large" -> 28; else -> 17 }
        val words = COLOURS.find { it.first == prefs.captionColour }?.second ?: Color.White
        val bed = BEDS.find { it.first == prefs.captionBack }?.second ?: BEDS[0].second
        val edge = when (prefs.captionEdge) {
            "Shadow" -> Shadow(Color.Black, Offset(3f, 3f), 5f)
            "Outline" -> Shadow(Color.Black, Offset.Zero, 8f)
            else -> null
        }
        BasicText("Everyone was very kind.", Modifier.padding(bottom = 12.dp, start = 12.dp, end = 12.dp).background(bed).padding(8.dp, 3.dp),
            TextStyle(words, size.sp, fontFamily = FONTS.find { it.first == prefs.captionFont }?.second, shadow = edge))
    }
    choice("Text size", SIZES, "100%", prefs.captionSize) { look, to -> look.copy(size = to) }
    choice("Text colour", COLOURS.map { it.first }, "White", prefs.captionColour) { look, to -> look.copy(colour = to) }
    choice("Background", BEDS.map { it.first }, "Dark, 75%", prefs.captionBack) { look, to -> look.copy(back = to) }
    choice("Font", FONTS.map { it.first }, "Plain", prefs.captionFont) { look, to -> look.copy(font = to) }
    choice("Edge", EDGES, "None", prefs.captionEdge) { look, to -> look.copy(edge = to) }
    Line(Glyph.REFRESH, "Reset to default") { desk.player.styleCaptions { CaptionLook() } }
}
