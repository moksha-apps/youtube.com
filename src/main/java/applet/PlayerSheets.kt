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
import kotlinx.coroutines.launch

// What the open video can be told: how it looks, sounds and ends, and where it is saved.

@Composable
internal fun PlayerSettings(desk: Desk) {
    val player = desk.player
    val choices = player.choices.takeIf { it.id == player.id }
    val live = player.now.live
    SheetTitle("Player settings")
    QualityOption(desk)
    Line(Glyph.SPEED, "Playback speed", value = if (live) "" else speedName(player.now.rate), chevron = true, enabled = !live) { desk.sheet = Sheets.Speed }
    val tracks = choices?.tracks.orEmpty()
    Line(Glyph.CAPTIONS, "Captions", value = if (tracks.isEmpty()) "None" else tracks.find { it.id == choices?.track }?.label ?: "Off", chevron = true, enabled = tracks.isNotEmpty()) { desk.sheet = Sheets.Captions }
    if (choices != null && choices.audio.size > 1) Line(Glyph.WEB, "Audio track", value = choices.audio.find { it.id == choices.active }?.label.orEmpty(), chevron = true) { desk.sheet = Sheets.Audio }
    Line(Glyph.MOON, "Sleep timer", value = sleepName(player.sleep), chevron = true) { desk.sheet = Sheets.Sleep }
    if (!live) Line(null, "Stay on this video", "At its end it waits, and one press plays it again", on = player.repeatVideo) { player.repeatVideo = !player.repeatVideo }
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

@Composable
internal fun QualityOption(desk: Desk) {
    val player = desk.player
    val id = player.id
    val choices = player.choices.takeIf { it.id == id && id.isNotEmpty() }
    Line(Glyph.SLIDERS, "Quality", value = if (choices == null) "Unavailable" else qualityName(player, choices),
        chevron = true, enabled = choices != null) {
        if (player.id == id && player.choices.id == id) desk.sheet = Sheets.Quality
    }
}

private fun qualityName(player: Player, choices: Choices?): String {
    val now = sizeName(player.now.quality, choices)
    return when (player.selectedQuality) {
        "" -> if (now.isEmpty()) "Auto" else "Auto ($now)"
        "high" -> "Higher"
        "low" -> "Data saver"
        else -> sizeName(player.selectedQuality, choices).let { if (it.isEmpty() || it == now || now.isEmpty()) it.ifEmpty { now } else "$it (now $now)" }
    }
}

@Composable
internal fun QualitySheet(desk: Desk) {
    val player = desk.player
    val choices = player.choices.takeIf { it.id == player.id }
    val now = sizeName(player.now.quality, choices)
    val id = player.id
    fun choose(to: String) {
        if (desk.sheet != Sheets.Quality || player.id != id || player.choices.id != id) return
        desk.sheet = null
        player.quality(to)
    }
    SheetTitle(if (player.stage == Stage.SHORTS) "Quality for this Short" else "Quality for this video")
    if (choices == null || id.isEmpty()) {
        Label("No quality settings are available for this video yet.", Modifier.padding(Gutter), color = muted)
        return
    }
    Pick("Auto", player.selectedQuality.isEmpty(), "Adjusts to your connection" + if (now.isEmpty()) "" else ". Now $now") { choose("") }
    // YouTube may take a moment, or play another size than was asked for.
    fun plays(what: String, on: Boolean) = if (on && now.isNotEmpty()) "$what. Now $now" else what
    Pick("Higher picture quality", player.selectedQuality == "high", plays("Uses more data", player.selectedQuality == "high")) { choose("high") }
    Pick("Data saver", player.selectedQuality == "low", plays("Lower picture quality", player.selectedQuality == "low")) { choose("low") }
    val sizes = choices.qualities.filter { it.id.isNotEmpty() && it.id != "auto" }
    if (sizes.isEmpty()) return
    Group("Advanced") { for (size in sizes) Pick(size.label, player.selectedQuality == size.id, if (!size.playable) "Not offered to this account" else if (player.selectedQuality == size.id && now.isNotEmpty() && now != size.label) "YouTube still plays $now" else "", size.playable) { choose(size.id) } }
}

@Composable
internal fun SpeedSheet(desk: Desk) {
    val player = desk.player
    val rates = player.choices.takeIf { it.id == player.id }?.rates.orEmpty().sorted().ifEmpty { listOf(.25, .5, .75, 1.0, 1.25, 1.5, 1.75, 2.0) }
    var at by remember(player.id) { mutableDoubleStateOf(player.now.rate) }
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(player.now.rate) { if (!held) at = player.now.rate }
    fun choose(to: Double) = player.rate(to) { if (!held) at = player.now.rate }
    fun set(to: Double) { at = to; choose(to) }
    fun nearest() = rates.indices.minBy { abs(rates[it] - at) }
    SheetTitle("Playback speed")
    Label("${"%.2f".format(java.util.Locale.ROOT, at)}×", Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 12.dp), 34, colors.title, FontWeight.Bold, align = TextAlign.Center)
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
                // A finger that Android takes away has chosen nothing, so the speed stays what it was.
                var whole = false
                try {
                    move(down.position.x)
                    whole = horizontalDrag(down.id) { it.consume(); move(it.position.x) }
                } finally { held = false; if (!whole) at = player.now.rate }
                if (whole) choose(at)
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
    val choices = player.choices.takeIf { it.id == player.id }
    if (choices != null && choices.track.isNotEmpty() && choices.languages.isNotEmpty())
        Line(Glyph.WEB, "Auto-translate", value = if (choices.into.isEmpty()) "Off" else tongueName(choices.into), chevron = true) { desk.sheet = Sheets.Translate }
    Line(Glyph.TEXT, "Caption style", chevron = true) { desk.settings(Part.CAPTIONS) }
}

/** YouTube sends the codes of the languages, and Android knows what they are called here. */
private fun tongueName(code: String): String = java.util.Locale.forLanguageTag(code).displayName.ifEmpty { code }.replaceFirstChar(Char::uppercase)

@Composable
internal fun TranslateSheet(desk: Desk) {
    val player = desk.player
    val choices = player.choices.takeIf { it.id == player.id }
    val names = remember(choices?.languages) { choices?.languages.orEmpty().map { it to tongueName(it) }.sortedBy { it.second } }
    SheetTitle("Auto-translate", "A machine translates the captions.")
    if (choices == null || choices.track.isEmpty()) return
    fun choose(code: String) { desk.sheet = null; player.translate(code) }
    // YouTube offers more than a hundred of them.
    var sought by remember { mutableStateOf("") }
    if (names.size > 12) Field(sought, { sought = it }, "Search languages", Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp), icon = Glyph.SEARCH) {
        if (sought.isNotEmpty()) IconButton(Glyph.CLOSE, "Clear", color = muted, size = 20.dp, room = 44.dp) { sought = "" }
    }
    val found = remember(names, sought) { sought.trim().let { text -> names.filter { (code, name) -> name.contains(text, true) || code.equals(text, true) || java.util.Locale.forLanguageTag(code).let { it.getDisplayName(it).contains(text, true) } } } }
    if (sought.isBlank()) Pick("Off", choices.into.isEmpty()) { choose("") }
    if (found.isEmpty()) Label("No language matches.", Modifier.padding(horizontal = Gutter, vertical = 16.dp), color = muted)
    for ((code, name) in found) Pick(name, code == choices.into) { choose(code) }
}

@Composable
internal fun AudioSheet(desk: Desk) {
    val player = desk.player
    val choices = player.choices.takeIf { it.id == player.id } ?: return
    SheetTitle("Audio track")
    for (track in choices.audio) {
        val (name, kind) = audioName(track.label)
        Pick(name, track.id == choices.active, kind) { desk.sheet = null; player.audio(track.id) }
    }
}

private val AUDIO_KINDS = mapOf("original" to "Original", "dubbed" to "Dubbed", "descriptive" to "Audio description")
/** The kind stands behind the language as a word of its own, in brackets, after a dash or comma, or after a space. */
private val AUDIO_LABEL = AUDIO_KINDS.keys.joinToString("|").let { Regex("(\\S.*?)(?:\\s*\\(($it)\\)|\\s*,\\s*($it)|\\s+[-–]\\s+($it)|\\s+($it))", RegexOption.IGNORE_CASE) }

/** The language, and what kind of track YouTube's own name says it is. A name that says nothing stays as it is. */
internal fun audioName(label: String): Pair<String, String> {
    val found = AUDIO_LABEL.matchEntire(label.trim()) ?: return label to ""
    val word = found.groupValues.drop(2).first(String::isNotEmpty)
    return found.groupValues[1] to AUDIO_KINDS.getValue(word.lowercase())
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

/** A change that is made on YouTube's own page, and what became of an earlier try from here. */
@Composable
internal fun There(desk: Desk, change: Change) {
    val sheet = remember(change) { desk.showing }
    val scope = rememberCoroutineScope()
    var checking by remember(sheet) { mutableStateOf(false) }
    var result by remember(sheet) { mutableStateOf<Outcome?>(null) }
    fun here() = desk.showing === sheet && desk.proven && desk.inSight
    fun check() {
        if (!here() || checking || desk.actions.busy) return
        checking = true
        scope.launch {
            try {
                val answer = desk.actions.checkEarlier(change)
                if (here()) result = answer
            } finally { checking = false }
        }
    }
    if (result == Outcome.DONE || result == Outcome.FAILED) {
        SheetTitle(if (result == Outcome.DONE) "Earlier change confirmed" else "Earlier change didn’t go through",
            "Nothing was sent again. Refresh to see the current state.")
        Action("Close", Modifier.fillMaxWidth().padding(Gutter, 10.dp)) { if (here()) desk.sheet = null }
        return
    }
    val open = remember(desk, change, desk.actions.busy, desk.actions.receiptRevision) { desk.actions.unsettled(change) }
    val reviewing = remember(sheet) { open.isNotEmpty() }
    if (reviewing && open.isEmpty()) {
        SheetTitle("Review finished", "Nothing was sent again. Refresh to see the current state.")
        Action("Close", Modifier.fillMaxWidth().padding(Gutter, 10.dp)) { if (here()) desk.sheet = null }
        return
    }
    SheetTitle(if (open.isEmpty()) change.title else "Check an earlier change",
        if (open.isEmpty()) change.how else "Check the result before trying again. This app won’t repeat the change.")
    val noted = open.filterNot(desk.prefs::hidden)
    if (open.size == 1) {
        Line(Glyph.REFRESH, if (checking) "Checking…" else "Check again",
            if (result == Outcome.UNSURE) "Still unconfirmed. Nothing was sent again." else "Read the original result without sending anything.",
            enabled = !checking && !desk.actions.busy && desk.proven) { check() }
    } else if (open.size > 1) Note("Several earlier changes need checking on YouTube.")
    // Each try by itself, because they can be about different playlists or directions.
    noted.forEachIndexed { at, attempt -> Line(Glyph.CLOSE, if (noted.size == 1) "Hide this note" else "Hide the note of try ${at + 1} of ${noted.size}", "The try stays unconfirmed. Nothing changes on YouTube.") { if (here()) desk.actions.hide(attempt) } }
    if (change.feedback) {
        Label(if (change.effect == "forget") "Check your watch history before trying to remove this video again."
            else "YouTube has no direct link to this recommendation.", Modifier.padding(Gutter), color = muted)
        Action("Close", Modifier.fillMaxWidth().padding(Gutter, 10.dp)) { if (here()) desk.sheet = null }
    } else Action("Open on YouTube", Modifier.fillMaxWidth().padding(Gutter, 10.dp), Tone.MAIN, enabled = !checking) {
        if (here()) desk.actions.visit(change)
    }
}
