package applet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Whole seconds, m:ss or h:mm:ss. Keep the user's selected point fixed as the video advances. */
internal fun shareTime(value: String, duration: Long): Long? {
    val parts = value.trim().split(':')
    if (parts.size !in 1..3) return null
    var seconds = 0L
    for ((index, part) in parts.withIndex()) {
        if (part.length !in 1..8 || !part.all(Char::isDigit)) return null
        val n = part.toLongOrNull() ?: return null
        if (index > 0 && (part.length != 2 || n >= 60)) return null
        seconds = seconds * 60 + n
    }
    return seconds.takeIf { it in 0 until duration }
}

internal data class Clip(val id: String, val title: String, val start: Long, val end: Long)

internal fun passage(id: String, title: String, start: Long, length: Long, duration: Long): String? {
    if (!id.matches(Regex("[A-Za-z0-9_-]{11}")) || title.isBlank() || title.length > 100 ||
        title.any(Char::isISOControl) || length !in 1..60 || start < 0 || duration <= start || length > duration - start) return null
    val span = clock(start.toDouble()) + "–" + clock((start + length).toDouble())
    return "${title.trim()} · $span\nhttps://youtu.be/$id?t=$start"
}

@Composable
internal fun ShareOptions(desk: Desk, sheet: Sheets.Share) {
    var time by remember(sheet) { mutableStateOf(clock(sheet.seconds.toDouble())) }
    var named by remember(sheet) { mutableStateOf(false) }
    var title by remember(sheet) { mutableStateOf("") }
    var length by remember(sheet) { mutableStateOf(minOf(30L, sheet.duration - sheet.seconds).toString()) }
    val start = shareTime(time, sheet.duration)
    val id = sheet.videoId
    fun current() = desk.app.desk === desk && desk.sheet === sheet && desk.player.id == id
    if (desk.player.id != id) {
        LaunchedEffect(sheet) { if (desk.sheet === sheet && desk.player.id != id) desk.sheet = null }
        return
    }
    fun share(text: String, subject: String) {
        if (!current()) return
        desk.sheet = null
        desk.send(text, subject)
    }
    SheetTitle("Share video", sheet.title)
    Line(Glyph.SHARE, "From the beginning") { share("https://youtu.be/$id", sheet.title) }
    if (sheet.duration == 0L) {
        Line(Glyph.CLOCK, "Start at ${clock(sheet.seconds.toDouble())}") {
            share("https://youtu.be/$id?t=${sheet.seconds}", sheet.title)
        }
        return
    }
    ShareField("Start time", time, 12) { time = it }
    if (start == null) {
        Label("Enter seconds, m:ss or h:mm:ss before ${clock(sheet.duration.toDouble())}.",
            Modifier.padding(horizontal = Gutter), 14, colors.error)
    }
    desk.player.clip?.takeIf { it.id == id && it.end <= sheet.duration }?.let { clip ->
        Line(Glyph.CLOCK, "Last preview · ${clip.title}", "Load the name and times for this video") {
            time = clock(clip.start.toDouble())
            length = (clip.end - clip.start).toString()
            title = clip.title
            named = true
        }
    }
    Line(Glyph.CLOCK, "Name a passage", on = named) { named = !named }
    if (named) {
        ShareField("Name", title, 100, counter = "${title.length}/100") { title = it }
        ShareField("Length in seconds", length, 2, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)) { length = it }
        val seconds = length.toLongOrNull() ?: 0
        val most = start?.let { minOf(60L, sheet.duration - it) } ?: 60L
        val text = start?.let { passage(id, title, it, seconds, sheet.duration) }
        PassageRange(start, seconds, most)
        val detail = when {
            start == null -> "Check the start time"
            seconds !in 1..most -> "Choose 1 to $most seconds"
            text == null -> "Give this passage a name"
            else -> "The link opens at the start. The message names the end. Playback keeps going past it."
        }
        Line(Glyph.PLAY, "Preview here", if (text == null) detail else "Play this range without publishing. Reopen Share to use it again.",
            enabled = text != null) {
            if (start != null && text != null && current()) {
                desk.sheet = null
                desk.player.preview(Clip(id, title.trim(), start, start + seconds))
            }
        }
        Line(Glyph.SHARE, "Share passage", if (text == null) "" else detail, enabled = text != null) { if (text != null) share(text, title.trim()) }
        if (!desk.live.guest && !desk.live.person.privateViewing) {
            Line(Glyph.WEB, "Open video on YouTube", "Opens youtube.com to make a clip, if your account allows it. Re-enter the name and times there.", enabled = start != null) {
                if (current() && start != null) {
                    desk.sheet = null
                    desk.app.website("/watch?v=$id&t=${start}s", "YouTube")
                }
            }
        }
    } else {
        Line(Glyph.SHARE, start?.let { "Start at ${clock(it.toDouble())}" } ?: "Share from here", enabled = start != null) {
            if (start != null) share("https://youtu.be/$id?t=$start", sheet.title)
        }
    }
}

/** The chosen range beside the length it is allowed, the way the clip screen reads it back. */
@Composable
private fun PassageRange(start: Long?, seconds: Long, most: Long) {
    val ok = start != null && seconds in 1..most
    val range = when {
        start == null -> "Set a start time"
        ok -> "${clock(start.toDouble())} to ${clock((start + seconds).toDouble())}"
        else -> clock(start.toDouble())
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(range, Modifier.weight(1f), 15, color = if (start == null) muted else ink, weight = FontWeight.Bold)
        Label(if (ok) "$seconds s · up to $most" else "up to $most s", size = 13, color = muted)
    }
}

@Composable
private fun ShareField(label: String, value: String, limit: Int, counter: String? = null,
                       keyboard: KeyboardOptions = KeyboardOptions.Default, change: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(label, Modifier.weight(1f), 13, color = muted)
            if (counter != null) Label(counter, size = 12, color = muted)
        }
        BasicTextField(value, { if (it.length <= limit && it.none(Char::isISOControl)) change(it) },
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 4.dp).background(surface, RoundedCornerShape(10.dp))
                .semantics { contentDescription = label }.padding(12.dp),
            singleLine = true, keyboardOptions = keyboard, textStyle = TextStyle(color = ink, fontSize = 16.sp, fontFamily = Sans),
            cursorBrush = SolidColor(onSurfaceAccent))
    }
}
