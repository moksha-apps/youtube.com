package applet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val videoId = Regex("[a-zA-Z0-9_-]{11}")
private val channelId = Regex("UC[a-zA-Z0-9_-]{22}")

internal val From.recommendations get() = context == MAIN && path == "/" ||
    context == PLAYER && path.startsWith("related:") && videoId.matches(path.removePrefix("related:"))

internal fun recommendation(video: Video, from: From, effect: String): Change? {
    if (!from.recommendations || !videoId.matches(video.id) || video.unavailable ||
        video.acts.count { it.first == effect } != 1 || from.path == "related:${video.id}") return null
    val block = effect == "block"
    if (block && !channelId.matches(video.by.id) || !block && effect != "hide") return null
    val name = if (block) video.by.name else video.title
    if (name.isBlank()) return null
    return Change(effect, video.id, "offered", "sent",
        if (block) "Don't recommend this channel" else "Not interested",
        if (block) "Ask YouTube to stop recommending videos from this channel." else "Ask YouTube to show fewer videos like this.",
        "", name, channel = if (block) video.by.id else "")
}

internal fun Sheets.Feedback.current(desk: Desk) = if (from.context == MAIN)
    (desk.place as? Place.Page)?.path == "/" && desk.player.browsing
else desk.provenHere && desk.player.spread && from.path == "related:${desk.player.id}"

@Composable
internal fun FeedbackOption(desk: Desk, sheet: Sheets.VideoMenu, effect: String) {
    val from = sheet.from ?: return
    val change = remember(sheet, effect) { recommendation(sheet.video, from, effect) } ?: return
    val pending = desk.actions.pending(change.key)
    val sent = desk.actions.now(change.key, "", 0) == "sent"
    val unsure = remember(sheet, pending, desk.actions.receiptRevision) { desk.actions.unsettled(change).isNotEmpty() }
    val glyph = if (effect == "block") Glyph.PERSON_OFF else Glyph.HIDE
    val detail = when {
        pending -> "Sending…"
        sent -> "Feedback sent"
        unsure -> "Earlier feedback not confirmed"
        else -> ""
    }
    Line(glyph, change.title, detail, enabled = !sent && !desk.actions.busy && desk.proven) {
        if (desk.sheet === sheet) desk.sheet = if (unsure) Sheets.There(change) else Sheets.Feedback(change, from)
    }
}

@Composable
internal fun FeedbackSheet(desk: Desk, sheet: Sheets.Feedback) {
    val change = sheet.change
    if (!sheet.current(desk)) {
        LaunchedEffect(sheet) { if (desk.sheet === sheet && !sheet.current(desk)) desk.sheet = null }
        return
    }
    SheetTitle(change.title, change.name)
    Label(change.how + " This app can’t undo the request.", Modifier.padding(Gutter), color = ink)
    val busy = desk.actions.pending(change.key)
    Action(if (busy) "Sending…" else "Send feedback", Modifier.fillMaxWidth().padding(horizontal = Gutter),
        Tone.MAIN, enabled = !desk.actions.busy) { desk.actions.recommend(sheet) }
    Line(null, if (busy) "Close" else "Cancel") { if (desk.sheet === sheet) desk.sheet = null }
}

@Composable
internal fun FeedbackNotice(effect: String) {
    Column(Modifier.fillMaxWidth().padding(Gutter).background(card, Corner).border(1.dp, colors.edge, Corner)
        .padding(Gutter).semantics { liveRegion = LiveRegionMode.Polite }) {
        Label("Recommendation removed", size = 15, color = colors.title, weight = FontWeight.Bold)
        val detail = if (effect == "block") "You asked YouTube to stop recommending this channel. You can still find it in Search."
            else "You asked YouTube to show fewer videos like this."
        Label(detail, Modifier.padding(top = 4.dp), 14, muted)
    }
}
