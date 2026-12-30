package applet

import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// What is known about a live stream or a premiere before, while and after it is on.

internal fun broadcastLabel(event: Broadcast, seconds: Long): String = when {
    event.status == "ended" -> "Live stream ended"
    event.status == "live" -> "Live on YouTube"
    event.status == "unknown" -> "Broadcast status unavailable"
    event.startsAt <= 0 -> "Waiting for the broadcast"
    event.startsAt <= seconds -> "Scheduled start time passed · Waiting for an update"
    else -> "Starts in " + clock((event.startsAt - seconds).toDouble())
}

/** [met]: this visit saw it live or waiting. A recording of an old stream says as well that the stream is over, but it is just a video. */
internal fun broadcastFor(id: String, now: Now, seed: Video?, met: Boolean = false): Broadcast? {
    if (id.isEmpty() || now.ad || now.playing || now.short || now.id.isNotEmpty() && now.id != id) return null
    val listed = seed?.takeIf { it.id == id }
    val evidence = now.broadcast?.takeIf { now.id == id }
    return when {
        evidence?.status == "ended" -> evidence.takeIf { met || now.live || now.state == "failed" }
        now.state == "ended" && (now.live || evidence?.status == "live") -> Broadcast("unknown")
        evidence?.status == "waiting" && evidence.startsAt == 0L && listed?.upcoming == true -> Broadcast("waiting", listed.startsAt)
        evidence != null -> evidence
        now.live && now.id == id -> Broadcast("live")
        listed?.upcoming == true -> Broadcast("waiting", listed.startsAt)
        listed?.live == true -> Broadcast("unknown")
        else -> null
    }
}

/** How long until [start], in the largest whole unit. */
internal fun until(start: Long, now: Long): String {
    val minutes = ((start - now) / 60_000).coerceAtLeast(0)
    val (count, unit) = when { minutes < 1 -> return "Starts in less than a minute"; minutes < 60 -> minutes to "minute"; minutes < 48 * 60 -> minutes / 60 to "hour"; else -> minutes / 1440 to "day" }
    return "Starts in $count $unit" + if (count == 1L) "" else "s"
}

/** The day and the time in the phone's own way of writing them, and today and tomorrow by name. */
@Composable
private fun startsOn(start: Long, now: Long): String {
    val context = androidx.compose.ui.platform.LocalContext.current
    val zone = java.time.ZoneId.systemDefault()
    val time = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(start))
    val day = java.time.Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
    return when (java.time.temporal.ChronoUnit.DAYS.between(java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), day)) {
        0L -> "Today at $time"
        1L -> "Tomorrow at $time"
        else -> android.text.format.DateFormat.getMediumDateFormat(context).format(java.util.Date(start)) + " at $time"
    }
}

/** Over the picture of a video that has not begun. */
@Composable
internal fun Soon(player: Player, modifier: Modifier) {
    val event = player.broadcast ?: return
    if (event.status != "waiting") return
    val now by produceState(System.currentTimeMillis(), event) { while (event.startsAt * 1000 > value) { delay(10_000); value = System.currentTimeMillis() } }
    val start = scheduledMillis(player.id, event.startsAt, now) ?: return
    Column(modifier.fillMaxSize().background(Night.page.copy(alpha = .62f)).padding(horizontal = 20.dp), Arrangement.Center) {
        Label(until(start, now), size = 21, color = Night.ink, weight = FontWeight.Bold, lines = 2)
        Label(startsOn(start, now), Modifier.padding(top = 5.dp), 14, Night.muted, lines = 1)
    }
}

@Composable
internal fun BroadcastStatus(desk: Desk) {
    val player = desk.player
    val id = player.id
    if (player.stage != Stage.WATCH) return
    val seed = player.seed?.takeIf { it.id == id }
    val observed = player.broadcast ?: return
    val held by desk.live.playing.held.collectAsState()
    var checked by remember(held, observed) { mutableStateOf<Broadcast?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val event = checked ?: observed
    val seconds by produceState(System.currentTimeMillis() / 1000, event, desk.app.foreground) {
        while (true) {
            value = System.currentTimeMillis() / 1000
            if (!desk.app.foreground || event.startsAt <= value) break
            delay(1000)
        }
    }
    val proof = held
    fun valid() = desk.app.desk === desk && desk.app.foreground && !desk.app.checking && !desk.live.website &&
        !player.away && player.stage == Stage.WATCH && player.id == id && player.now.id == id &&
        player.now.state != "buffering" && proof?.owner == desk.owner &&
        desk.live.playing.held.value === proof && player.broadcast == observed
    fun refresh() {
        if (!valid() || refreshing) return
        refreshing = true
        scope.launch {
            try {
                val reply = withTimeoutOrNull(12_000) { desk.around.tell("refreshBroadcast", args("id" to id)) }
                if (!valid()) return@launch
                val result = reply?.takeIf { it.optString("id") == id }?.broadcast()
                if (result != null) checked = result
                desk.app.tell(if (result == null) "Could not confirm the broadcast status" else "Broadcast status updated", open = true)
            } finally { refreshing = false }
        }
    }
    val start = if (event.status == "waiting" && seed != null && !desk.live.person.privateViewing) scheduledMillis(id, event.startsAt, seconds * 1000) else null
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Divider()
        Row(Modifier.fillMaxWidth().background(colors.cream).heightIn(min = 52.dp).padding(start = Gutter, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(broadcastLabel(event, seconds), Modifier.weight(1f).padding(vertical = 8.dp), 14, onSurfaceAccent, FontWeight.Medium)
            Action(if (refreshing) "Checking…" else "Refresh", tone = Tone.PLAIN, small = true,
                enabled = !refreshing && held?.owner == desk.owner && player.now.id == id && player.now.state != "buffering", action = ::refresh)
        }
        Divider()
        if (start != null && seed != null) Column(Modifier.padding(horizontal = Gutter, vertical = 12.dp)) {
            Action("Notify me", Modifier.fillMaxWidth(), Tone.MAIN, icon = Glyph.BELL) {
                if (player.id == id) desk.calendar(seed.copy(upcoming = true, startsAt = event.startsAt))
            }
            Label("Adds it to your calendar, where you choose a reminder.", Modifier.padding(top = 8.dp), 13, muted)
        }
    }
}

internal fun scheduledMillis(id: String, seconds: Long, now: Long = System.currentTimeMillis()): Long? {
    if (!id.matches(Regex("[a-zA-Z0-9_-]{11}")) || seconds !in 1..253402300799L) return null
    return (seconds * 1000L).takeIf { it > now }
}

/** Only the calendar editor can save an event. No permission to read or write calendars is needed. */
internal fun Desk.calendar(video: Video) {
    if (app.desk !== this || live.person.privateViewing || !video.upcoming) return
    val start = scheduledMillis(video.id, video.startsAt) ?: return app.tell("Check the start time on YouTube", open = true)
    val editor = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
        .putExtra(CalendarContract.Events.TITLE, video.title.take(300).ifBlank { "YouTube" })
        .putExtra(CalendarContract.Events.DESCRIPTION, "https://www.youtube.com/watch?v=" + video.id)
    app.leaves({ scheduledMillis(video.id, video.startsAt) == start }) {
        try {
            app.activity.startActivity(editor)
        } catch (_: android.content.ActivityNotFoundException) {
            app.tell("No calendar app is available", open = true)
        } catch (_: SecurityException) {
            app.tell("This device could not open the calendar", open = true)
        }
    }
}
