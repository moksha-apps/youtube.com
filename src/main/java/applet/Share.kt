package applet

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

private val shareable = Regex("[A-Za-z0-9_-]{11}")

/** A card never borrows the playing video's title, image, timestamp or link. */
internal fun cardShare(id: String, title: String, image: String, short: Boolean, from: From?): Sheets.Share {
    val parent = from?.takeIf { it.context == PLAYER }?.path?.let { path ->
        if (path.startsWith("related:")) path.removePrefix("related:") else ""
    }
    return Sheets.Share(id, title, short = short, image = image, boundTo = parent)
}

internal fun Sheets.Share.matches(playing: String) = shareable.matches(videoId) &&
    (boundTo == null || shareable.matches(boundTo) && boundTo == playing)

internal fun Sheets.Share.link(timed: Boolean) = if (short) "https://www.youtube.com/shorts/$videoId"
    else "https://youtu.be/$videoId" + if (timed && seconds > 0) "?t=$seconds" else ""

internal fun Desk.canShare(target: Sheets.Share) = app.desk === this && !app.checking &&
    if (target.boundTo != null) following else live.guest || proven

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
    if (!shareable.matches(id) || title.isBlank() || title.length > 100 ||
        title.any(Char::isISOControl) || length !in 1..60 || start < 0 || duration <= start || length > duration - start) return null
    val span = clock(start.toDouble()) + "–" + clock((start + length).toDouble())
    return "${title.trim()} · $span\nhttps://youtu.be/$id?t=$start"
}

/** What a web page needs to show the video, as YouTube writes it. */
private fun embed(id: String, start: Long) =
    "<iframe width=\"560\" height=\"315\" src=\"https://www.youtube.com/embed/$id${if (start > 0) "?start=$start" else ""}\" title=\"YouTube video player\" allow=\"encrypted-media; picture-in-picture; fullscreen\" allowfullscreen></iframe>"

@Composable
internal fun ShareOptions(desk: Desk, sheet: Sheets.Share) {
    var time by remember(sheet) { mutableStateOf(clock(sheet.seconds.toDouble())) }
    var named by remember(sheet) { mutableStateOf(false) }
    var title by remember(sheet) { mutableStateOf("") }
    var length by remember(sheet) { mutableStateOf(minOf(30L, sheet.duration - sheet.seconds).toString()) }
    /** What the fields held before the person changed any: the start, the length and the name. */
    var given by remember(sheet) { mutableStateOf(Triple(time, length, title)) }
    var replacing by remember(sheet) { mutableStateOf(false) }
    val start = shareTime(time, sheet.duration)
    val id = sheet.videoId
    fun valid() = desk.canShare(sheet) && sheet.matches(desk.player.id)
    fun current() = desk.sheet === sheet && valid()
    if (!sheet.matches(desk.player.id)) {
        LaunchedEffect(sheet) { if (desk.sheet === sheet && !sheet.matches(desk.player.id)) desk.sheet = null }
        return
    }
    fun share(text: String, subject: String) {
        if (!current()) return
        desk.sheet = null
        desk.send(text, subject, ::valid)
    }
    var from by remember(sheet) { mutableStateOf(false) }
    var code by remember(sheet) { mutableStateOf(false) }
    val timed = !sheet.short && sheet.seconds > 0
    val link = sheet.link(from)
    /** The fields of a passage, right below the row that opens them. */
    @Composable
    fun Passage() {
        ShareField("Start time", time, 12) { time = it }
        if (start == null) {
            Label("Enter seconds, m:ss or h:mm:ss before ${clock(sheet.duration.toDouble())}.",
                Modifier.padding(horizontal = Gutter), 14, colors.error)
        }
        desk.player.clip?.takeIf { it.id == id && it.end <= sheet.duration }?.let { clip ->
            val last = Triple(clock(clip.start.toDouble()), (clip.end - clip.start).toString(), clip.title)
            val held = Triple(time, length, title)
            val edited = held != given && held != last
            fun load() { time = last.first; length = last.second; title = last.third; given = last; replacing = false }
            Line(Glyph.CLOCK, "Last preview · ${clip.title}", if (edited) "Asks before it replaces the name and times you entered" else "Load the name and times for this video") { if (edited) replacing = true else load() }
            if (replacing && edited) Column(Modifier.padding(horizontal = Gutter, vertical = 8.dp)) {
                Label("Replace the name and times you entered?", Modifier.padding(bottom = 8.dp), color = colors.title, weight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("Keep mine") { replacing = false }
                    Action("Replace", tone = Tone.MAIN) { load() }
                }
            }
        }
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
        Line(Glyph.PLAY, "Preview here", if (text == null) detail else "Plays this range without sound. Nothing is published. Reopen Share to use it again.",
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
    }
    SheetTitle("Share")
    Row(Modifier.fillMaxWidth().padding(Gutter, 10.dp).border(1.dp, colors.edge, Corner).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Picture(sheet.image.ifEmpty { "https://i.ytimg.com/vi/$id/hqdefault.jpg" }, 240, Modifier.size(80.dp, 45.dp), Corner)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Label(sheet.title, size = 14, color = colors.title, weight = FontWeight.Bold, lines = roomy(1))
            Label(link.removePrefix("https://"), Modifier.padding(top = 2.dp), 13, muted, lines = roomy(1))
        }
        IconButton(Glyph.COPY, "Copy the link", size = 20.dp) { if (current() && desk.copy("Link", link, "Link copied")) desk.sheet = null }
    }
    if (timed) Tick("Start at ${clock(sheet.seconds.toDouble())}", from) { from = !from }
    Line(Glyph.SHARE, "Share with another app", "Opens Android's share sheet") { share(link, sheet.title) }
    if (!desk.live.guest && !desk.live.person.privateViewing) Line(Glyph.EDIT, "Create post", "Opens the original page. The link is copied") {
        if (current() && desk.copy("Link", link, "Link copied")) { desk.sheet = null; desk.visit(Destination.POST) }
    }
    // YouTube has the length once the video opened; without it no passage can be named.
    if (sheet.duration > 0L) Line(Glyph.CROP, "Name a passage", "Up to a minute, with its start and its end", on = named) { named = !named }
    if (named && sheet.duration > 0L) Passage()
    Line(Glyph.CODE, "Embed code", "Copies it for a web page") {
        if (current() && desk.copy("Embed code", embed(id, if (from) sheet.seconds else 0), "Embed code copied")) desk.sheet = null
    }
    Line(Glyph.QR, if (code) "Hide QR code" else "Show QR code") { code = !code }
    if (code) QrCode(link)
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
                       keyboard: KeyboardOptions = KeyboardOptions.Default, change: (String) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 6.dp)) {
    Row(Modifier.fillMaxWidth().padding(bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(label, Modifier.weight(1f), 13, ink, FontWeight.Bold)
        if (counter != null) Label(counter, size = 12, color = muted)
    }
    var refused by remember { mutableStateOf(false) }
    Field(value, { refused = it.length > limit; if (!refused && it.none(Char::isISOControl)) change(it) }, "", Modifier.fillMaxWidth(), name = label, keys = keyboard)
    if (refused) Label("That did not fit, so nothing was added. This takes up to $limit characters.", Modifier.padding(top = 4.dp), 13, colors.error)
}

fun Desk.send(address: String, title: String, still: () -> Boolean = { true }) {
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, address).putExtra(android.content.Intent.EXTRA_SUBJECT, title)
    // Android's own windows have no button that stops a video.
    app.leaves(still) {
        try {
            app.activity.startActivity(android.content.Intent.createChooser(send, "Share"))
        } catch (_: android.content.ActivityNotFoundException) {
            app.tell("No app is available to share this link", open = true)
        } catch (_: SecurityException) {
            app.tell("This phone did not allow sharing", open = true)
        }
    }
}
