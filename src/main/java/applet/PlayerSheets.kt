package applet

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.abs

// What the open video can be told: how it looks, sounds and ends, and where it is saved.

@Composable
internal fun PlayerSettings(desk: Desk) {
    val player = desk.player
    val choices = player.choices.takeIf { it.id == player.id }
    val live = player.now.live
    SheetTitle("Player settings")
    Line(Glyph.SLIDERS, "Quality", value = qualityName(player, choices), chevron = true, enabled = choices != null) { desk.sheet = Sheets.Quality }
    Line(Glyph.SPEED, "Playback speed", value = if (live) "" else speedName(player.now.rate), chevron = true, enabled = !live) { desk.sheet = Sheets.Speed }
    val tracks = choices?.tracks.orEmpty()
    Line(Glyph.CAPTIONS, "Captions", value = if (tracks.isEmpty()) "None" else tracks.find { it.id == choices?.track }?.label ?: "Off", chevron = true, enabled = tracks.isNotEmpty()) { desk.sheet = Sheets.Captions }
    if (choices != null && choices.audio.size > 1) Line(Glyph.WEB, "Audio track", value = choices.audio.find { it.id == choices.active }?.label.orEmpty(), chevron = true) { desk.sheet = Sheets.Audio }
    Line(Glyph.MOON, "Sleep timer", value = sleepName(player.sleep), chevron = true) { desk.sheet = Sheets.Sleep }
    if (!live) Line(null, "Loop video", on = player.repeatVideo) { player.repeatVideo = !player.repeatVideo }
    Line(null, "Autoplay next video", on = desk.prefs.autoplay) { desk.prefs.autoplay = !desk.prefs.autoplay }
    Line(Glyph.WEB, "Open the original page") { desk.sheet = null; desk.app.website(player.path, player.title) }
}

internal fun speedName(rate: Double) = if (rate == 1.0) "Normal" else "${"%.2f".format(java.util.Locale.ROOT, rate).trimEnd('0').trimEnd('.')}×"

private fun sleepName(at: Long) = when {
    at == 0L -> "Off"
    at == -1L -> "End of video"
    at == -2L -> "End of playlist"
    else -> "${((at - SystemClock.elapsedRealtime()) / 60_000.0).coerceAtLeast(0.0).let { kotlin.math.ceil(it).toInt().coerceAtLeast(1) }} min left"
}

private fun sizeName(id: String, choices: Choices?) = choices?.qualities?.find { it.id == id }?.label ?: QUALITIES.find { it.first == id && id.isNotEmpty() }?.second.orEmpty()

private fun qualityName(player: Player, choices: Choices?): String {
    val now = sizeName(player.now.quality, choices)
    return when (player.selectedQuality) {
        "" -> if (now.isEmpty()) "Auto" else "Auto ($now)"
        "high" -> "Higher"
        "low" -> "Data saver"
        else -> sizeName(player.selectedQuality, choices).ifEmpty { now }
    }
}

@Composable
internal fun QualitySheet(desk: Desk) {
    val player = desk.player
    val choices = player.choices.takeIf { it.id == player.id }
    val now = sizeName(player.now.quality, choices)
    fun choose(to: String) { desk.sheet = null; player.quality(to) }
    SheetTitle("Quality for this video")
    Pick("Auto", player.selectedQuality.isEmpty(), "Adjusts to your connection" + if (now.isEmpty()) "" else ". Now $now") { choose("") }
    Pick("Higher picture quality", player.selectedQuality == "high", "Uses more data") { choose("high") }
    Pick("Data saver", player.selectedQuality == "low", "Lower picture quality") { choose("low") }
    val sizes = choices?.qualities.orEmpty().filter { it.id.isNotEmpty() && it.id != "auto" }
    if (sizes.isEmpty()) return
    Group("Advanced") { for (size in sizes) Pick(size.label, player.selectedQuality == size.id, if (size.playable) "" else "Not offered to this account", size.playable) { choose(size.id) } }
}

@Composable
internal fun SpeedSheet(desk: Desk) {
    val player = desk.player
    val rates = player.choices.takeIf { it.id == player.id }?.rates.orEmpty().sorted().ifEmpty { listOf(.25, .5, .75, 1.0, 1.25, 1.5, 1.75, 2.0) }
    var at by remember(player.id) { mutableDoubleStateOf(player.now.rate) }
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(player.now.rate) { if (!held) at = player.now.rate }
    fun set(to: Double) { at = to; player.rate(to) }
    fun nearest() = rates.indices.minBy { abs(rates[it] - at) }
    SheetTitle("Playback speed")
    Label("${"%.2f".format(java.util.Locale.ROOT, at)}×", Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 12.dp), 28, colors.title, FontWeight.Bold, align = TextAlign.Center)
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(Glyph.LESS, "Slower", enabled = nearest() > 0) { set(rates[nearest() - 1]) }
        val low = rates.first()
        val high = rates.last()
        val rail = line
        val full = accent
        Box(Modifier.weight(1f).height(44.dp).semantics {
            contentDescription = "Speed"
            progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), low.toFloat()..high.toFloat(), (rates.size - 2).coerceAtLeast(0))
            setProgress { to -> set(rates.minBy { abs(it - to) }); true }
        }.pointerInput(rates) {
            awaitEachGesture {
                val down = awaitFirstDown()
                fun move(x: Float) { val to = low + (high - low) * (x / size.width).coerceIn(0f, 1f); at = rates.minBy { abs(it - to) } }
                held = true
                move(down.position.x)
                horizontalDrag(down.id) { it.consume(); move(it.position.x) }
                held = false
                player.rate(at)
            }
        }.drawBehind {
            val thumb = 14.dp.toPx()
            val part = ((at - low) / (high - low).coerceAtLeast(.01)).toFloat().coerceIn(0f, 1f)
            val thick = 4.dp.toPx()
            val y = (size.height - thick) / 2
            val x = part * (size.width - thumb)
            drawRect(rail, Offset(0f, y), Size(size.width, thick))
            drawRect(full, Offset(0f, y), Size(x + thumb / 2, thick))
            drawRoundRect(full, Offset(x, (size.height - thumb) / 2), Size(thumb, thumb), CornerRadius(2.dp.toPx()))
        })
        IconButton(Glyph.ADD, "Faster", enabled = nearest() < rates.lastIndex) { set(rates[nearest() + 1]) }
    }
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(Modifier.padding(horizontal = Gutter, vertical = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(4.dp)) {
        for (rate in rates.filter { it in listOf(.5, .75, 1.0, 1.25, 1.5, 2.0) }) Chip(speedName(rate), rate == at, role = Role.RadioButton) { set(rate) }
    }
}

@Composable
internal fun CaptionsSheet(desk: Desk) {
    val player = desk.player
    fun choose(id: String) { desk.sheet = null; player.captions(id) }
    SheetTitle("Captions")
    Pick("Off", player.choices.track.isEmpty()) { choose("") }
    for (track in player.captions) Pick(track.label, track.id == player.choices.track) { choose(track.id) }
    Line(Glyph.TEXT, "Caption style", chevron = true) { desk.settings(Part.CAPTIONS) }
}

@Composable
internal fun AudioSheet(desk: Desk) {
    val player = desk.player
    val choices = player.choices.takeIf { it.id == player.id } ?: return
    SheetTitle("Audio track")
    for (track in choices.audio) Pick(track.label, track.id == choices.active) { desk.sheet = null; player.audio(track.id) }
}

@Composable
internal fun SleepSheet(desk: Desk) {
    val player = desk.player
    fun choose(minutes: Int) { desk.sheet = null; player.sleepIn(minutes) }
    SheetTitle("Sleep timer", if (player.sleep > 0) sleepName(player.sleep) else "")
    Pick("Off", player.sleep == 0L) { choose(0) }
    for (minutes in listOf(10, 15, 30, 60)) Pick("$minutes minutes", player.sleepFor == minutes) { choose(minutes) }
    if (!player.now.live) Pick("End of video", player.sleep == -1L) { choose(-1) }
    if (player.activeList != null || player.queue.isNotEmpty()) Pick(if (player.activeList != null) "End of playlist" else "End of queue", player.sleep == -2L) { choose(-2) }
}

/** The person's playlists, as the website lists them for the open video. */
@Composable
internal fun SaveSheet(desk: Desk, id: String) {
    val known = remember(id) { desk.around.info("saves:$id") }
    var late by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    var offered by remember { mutableStateOf(true) }
    // What an earlier list said may no longer hold, so nothing shows before this one is open.
    var opened by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id, tries) { late = false; when (desk.actions.playlists(id)) { null -> late = true; false -> offered = false; true -> opened = true } }
    DisposableEffect(id) { onDispose { desk.actions.putAway(id) } }
    SheetTitle("Save to")
    if (!offered) return Note("YouTube does not let this video be saved to a playlist. That is so for videos made for children, for example.")
    val lists = if (opened) known.value?.optJSONArray("items").objects() else emptyList()
    Veil(!desk.provenHere, lines = true) { Column { for (one in lists) {
        val title = one.optString("title")
        val list = one.optString("id")
        val told = one.opt("on") as? Boolean
        // Only a row that says itself which playlist it is gets pressed. Two of one name cannot be told apart here either.
        if (told == null || !one.optBoolean("exact") || lists.count { it.optString("title") == title } > 1) {
            Tick(title, told, "Change this one on YouTube") { desk.sheet = null; desk.app.website("/watch?v=$id", desk.player.title) }
            continue
        }
        val on = desk.actions.chosen["saved $id.$list"]?.let { it == "true" } ?: told
        // The website takes a video out of such a list only on the page of that list.
        if (on && told && one.optBoolean("fixed")) { Tick(title, true, "Open the playlist to take the video out") { desk.sheet = null; desk.follow("/playlist?list=$list", title) }; continue }
        Tick(title, on, when (one.optString("privacy")) { "PRIVATE" -> "Private"; "UNLISTED" -> "Unlisted"; "PUBLIC" -> "Public"; else -> "" }) { desk.actions.save(id, list, told, !on) }
    } } }
    if (lists.isEmpty()) if (late) Line(Glyph.REFRESH, "Try again", "Your playlists did not open") { tries++ } else LineBones(4)
    Line(Glyph.ADD, "New playlist", "On the original page") { desk.sheet = null; desk.app.website("/watch?v=$id", desk.player.title) }
    Action("Done", Modifier.fillMaxWidth().padding(Gutter, 10.dp)) { desk.sheet = null }
}
