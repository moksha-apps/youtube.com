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

private fun historyChange(video: Video, from: From): Change? {
    if (from.context != MAIN || from.path != "/feed/history" || !videoId.matches(video.id) || video.title.isBlank() ||
        video.unavailable || video.acts.count { it.first == "forget" } != 1) return null
    return Change("forget", video.id, "offered", "sent", "Remove from watch history?",
        "YouTube may remove more than one viewing of this video.", from.path, video.title, listOf(from.path, "/feed/library"))
}

private fun Desk.uniqueVisit(video: Video): Boolean {
    val history = feeds.list("/feed/history")
    return !history.loading && history.rows.singleOrNull { it is Video && it.id == video.id } === video
}

internal fun Sheets.Feedback.current(desk: Desk) = when {
    change.effect == "forget" -> historyRow != null && from.context == MAIN && from.path == "/feed/history" &&
        (desk.place as? Place.Page)?.path == from.path && desk.player.browsing && desk.uniqueVisit(historyRow)
    from.context == MAIN -> (desk.place as? Place.Page)?.path == "/" && desk.player.browsing
    else -> desk.provenHere && desk.player.spread && from.path == "related:${desk.player.id}"
}

@Composable
internal fun FeedbackOption(desk: Desk, sheet: Sheets.VideoMenu, effect: String) {
    val from = sheet.from ?: return
    val history = effect == "forget"
    val change = remember(sheet, effect) {
        if (history) historyChange(sheet.video, from) else recommendation(sheet.video, from, effect)
    } ?: return
    val pending = desk.actions.pending(change.key)
    val sent = desk.actions.feedbackSent(change)
    val unsure = remember(sheet, pending, desk.actions.receiptRevision) { desk.actions.unsettled(change).isNotEmpty() }
    val unique = !history || desk.uniqueVisit(sheet.video)
    val glyph = if (history) Glyph.DELETE else if (effect == "block") Glyph.PERSON_OFF else Glyph.HIDE
    val detail = when {
        history && pending -> "Removing…"
        history && sent -> "Removed from watch history"
        history && unsure -> "Check the earlier removal"
        !unique -> "Wait for one matching history entry"
        pending -> "Sending…"
        sent -> "Feedback sent"
        unsure -> "Earlier feedback not confirmed"
        else -> ""
    }
    Line(glyph, change.title.removeSuffix("?"), detail, enabled = !sent && !desk.actions.busy && desk.proven && (unique || unsure)) {
        if (desk.sheet === sheet) desk.sheet = if (unsure) Sheets.There(change)
            else Sheets.Feedback(change, from, if (history) sheet.video else null)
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
    val history = change.effect == "forget"
    val label = if (history) { if (busy) "Removing…" else "Remove" } else if (busy) "Sending…" else "Send feedback"
    Action(label, Modifier.fillMaxWidth().padding(horizontal = Gutter),
        if (history) Tone.DANGER else Tone.MAIN, enabled = !desk.actions.busy) { desk.actions.confirmFeedback(sheet) }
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
