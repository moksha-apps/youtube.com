package applet

import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The page of the open video. It leaves room for the picture, which another view draws. */
@Composable
fun WatchPage(desk: Desk, modifier: Modifier) {
    val frame = LocalFrame.current
    val player = desk.player
    val rest = Stand.place(player, frame)
    val about = remember(player.id) { player.about }
    val value = about.value
    val related = remember(player.id) { desk.around.list("related:${player.id}") }
    val state = remember(player.id) { LazyListState() }
    var channelOnly by remember(player.id) { mutableStateOf(false) }
    val channel = value?.optJSONObject("owner")?.let(Read::owner)?.path.orEmpty()
    val from = remember(player.id) { From(PLAYER, "related:${player.id}") }
    // Progress updates do not change which recommendations belong in this list.
    val rows = remember(related.rows, channelOnly, channel, desk.prefs.shorts, desk.gone.toMap(), from) {
        val selected = when {
            channelOnly && channel.isNotBlank() -> related.rows.filterIsInstance<Video>().filter { it.by.path == channel }
            desk.prefs.shorts -> related.rows
            else -> related.rows.mapNotNull(::withoutShorts)
        }
        selected.filter { from.path to it.key !in desk.gone }
    }
    LaunchedEffect(player.id) {
        snapshotFlow { state.layoutInfo.let { it.totalItemsCount > 3 && (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - 5 } && !channelOnly && related.known && related.more && !related.loading && related.problem.isEmpty() }
            .collect { if (it) desk.around.ask(related, "moreRelated", args("id" to player.id)) }
    }
    Column(modifier.fillMaxSize().background(paper).pointerInput(Unit) { detectTapGestures { } }) {
        Spacer(Modifier.fillMaxWidth().height(px(frame.top)).background(Color.Black))
        Spacer(Modifier.fillMaxWidth().height(px(rest.height)).background(Color.Black))
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 840.dp).fillMaxSize(), state, PaddingValues(bottom = px(frame.bottom) + 16.dp)) {
                item("title") { Head(desk, value) }
                item("owner") { Owner(desk, value) }
                item("buttons") { Buttons(desk, value) }
                item("talk") { Talk(desk, value) }
                if (player.queue.isNotEmpty() || player.activeList != null) item("queue") { UpNext(desk) }
                item("gap") { Spacer(Modifier.height(10.dp)) }
                if (channel.isNotBlank() && related.known) item("source") {
                    Chips(listOf("All suggestions" to !channelOnly, "From this channel" to channelOnly)) { channelOnly = it == 1 }
                }
                if (channelOnly && rows.isEmpty()) item("none") { Blank("No matches in loaded suggestions") }
                items(rows, { it.key }, { it::class }) { CompositionLocalProvider(LocalFrom provides from) { Row(desk, it, !frame.phone) } }
                if (!related.known && related.problem.isEmpty()) item("bones") { if (value == null && player.now.state == "failed") Spacer(Modifier) else RowBones(5) }
                else if (related.problem.isNotEmpty()) item("problem") { Problem(related.problem, false) { related.problem = "" } }
                else if (related.more && channelOnly && !related.loading) item("load") {
                    Action("Load more suggestions", Modifier.padding(Gutter)) { desk.around.ask(related, "moreRelated", args("id" to player.id)) }
                }
                else if (related.more) item("more") { Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) { Spinner() } }
            }
            val reduceMotion = LocalReducedMotion.current
            AnimatedContent(player.panel, transitionSpec = {
                if (reduceMotion) EnterTransition.None togetherWith ExitTransition.None using null
                else slideInVertically(Motion.page()) { it / 3 } + fadeIn(Motion.quick()) togetherWith
                    slideOutVertically(Motion.page()) { it / 3 } + fadeOut(Motion.quick()) using null
            }, label = "panel") { panel ->
                if (panel != Panel.NONE) Column(Modifier.widthIn(max = 840.dp).fillMaxSize().background(paper).pointerInput(Unit) { detectTapGestures { } }) {
                    val thread = player.thread
                    Row(Modifier.fillMaxWidth().height(TopHeight).padding(start = if (thread == null) Gutter else 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (thread != null) IconButton(Glyph.BACK, "Back to the comments") { player.thread = null }
                        Label(when (panel) { Panel.ABOUT -> "Description"; Panel.CHAPTERS -> "Chapters"; Panel.TRANSCRIPT -> "Transcript"; Panel.QUEUE -> "Up next"; Panel.CHAT -> "Live chat"; else -> if (thread == null) "Comments" else "Replies" }, Modifier.weight(1f).semantics { heading() }, 18, weight = FontWeight.Bold)
                        IconButton(Glyph.CLOSE, "Close") { player.thread = null; player.panel = Panel.NONE }
                    }
                    Divider()
                    when (panel) {
                        Panel.ABOUT -> About(desk, value)
                        Panel.CHAPTERS -> Chapters(desk, value)
                        Panel.TRANSCRIPT -> Transcript(desk)
                        Panel.QUEUE -> Queue(desk)
                        // The website's own chat lies over this. See Stand.
                        Panel.CHAT -> Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner() }
                        else -> Comments(desk, value)
                    }
                }
            }
        }
    }
}

@Composable
private fun Head(desk: Desk, value: JSONObject?) = Column(Modifier.fillMaxWidth().clickable(enabled = value != null, onClickLabel = "Show the description") { desk.player.panel = Panel.ABOUT }.padding(horizontal = Gutter, vertical = 12.dp)) {
    val player = desk.player
    val title = value?.optString("title").orEmpty().ifEmpty { player.title }
    if (title.isEmpty()) Loading { Bone(.95f, size = 18); Bone(.6f, size = 18) } else Label(title, Modifier.semantics { heading() }, 18, weight = FontWeight.Bold, lines = 3)
    key(player.id) { BroadcastStatus(desk) }
    val facts = if (value == null) player.seed?.facts.orEmpty() else listOf(value.optString("views"), value.optString("age")).filter(String::isNotEmpty).joinToString(" · ")
    Row(Modifier.padding(top = 4.dp)) { Label(facts.ifEmpty { " " }, size = 13, color = muted, lines = 1); if (value != null) Label("  more", size = 13, weight = FontWeight.Bold) }
}

internal fun broadcastLabel(event: Broadcast, seconds: Long): String = when {
    event.status == "ended" -> "Live stream ended"
    event.status == "live" -> "Live on YouTube"
    event.status == "unknown" -> "Broadcast status unavailable"
    event.startsAt <= 0 -> "Waiting for the broadcast"
    event.startsAt <= seconds -> "Scheduled start time passed · Waiting for an update"
    else -> "Starts in " + clock((event.startsAt - seconds).toDouble())
}

internal fun broadcastFor(id: String, now: Now, seed: Video?): Broadcast? {
    if (id.isEmpty() || now.ad || now.playing || now.short || now.id.isNotEmpty() && now.id != id) return null
    val listed = seed?.takeIf { it.id == id }
    val evidence = now.broadcast?.takeIf { now.id == id }
    return when {
        evidence?.status == "ended" -> evidence
        now.state == "ended" && (now.live || evidence?.status == "live") -> Broadcast("unknown")
        evidence?.status == "waiting" && evidence.startsAt == 0L && listed?.upcoming == true -> Broadcast("waiting", listed.startsAt)
        evidence != null -> evidence
        now.live && now.id == id -> Broadcast("live")
        listed?.upcoming == true -> Broadcast("waiting", listed.startsAt)
        listed?.live == true -> Broadcast("unknown")
        else -> null
    }
}

@Composable
private fun BroadcastStatus(desk: Desk) {
    val player = desk.player
    val id = player.id
    if (player.stage != Stage.WATCH) return
    val seed = player.seed?.takeIf { it.id == id }
    val observed = broadcastFor(id, player.now, seed) ?: return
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
    Label(broadcastLabel(event, seconds), color = onSurfaceAccent)
    Action(if (refreshing) "Checking…" else "Refresh status", tone = Tone.PLAIN,
        enabled = !refreshing && held?.owner == desk.owner && player.now.id == id && player.now.state != "buffering") {
        val proof = held
        fun valid() = desk.app.desk === desk && desk.app.foreground && !desk.app.checking && !desk.live.website &&
            !player.away && player.stage == Stage.WATCH && player.id == id && player.now.id == id &&
            player.now.state != "buffering" && proof?.owner == desk.owner &&
            desk.live.playing.held.value === proof && broadcastFor(id, player.now, player.seed) == observed
        if (valid() && !refreshing) {
            refreshing = true
            scope.launch {
                try {
                    val reply = kotlinx.coroutines.withTimeoutOrNull(12_000) { desk.around.tell("refreshBroadcast", args("id" to id)) }
                    if (!valid()) return@launch
                    val result = reply?.takeIf { it.optString("id") == id }?.broadcast()
                    if (result == null) desk.app.tell("Could not confirm the broadcast status")
                    else {
                        checked = result
                        desk.app.tell("Broadcast status updated")
                    }
                } finally { refreshing = false }
            }
        }
    }
    if (event.status == "waiting" && seed != null && !desk.live.person.privateViewing) {
        val start = scheduledMillis(id, event.startsAt, seconds * 1000)
        if (start != null) {
            val local = remember(start) { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(start)) }
            Line(Glyph.CLOCK, "Add to calendar", "$local · Choose a reminder in your calendar") {
                if (player.id == id) desk.calendar(seed.copy(upcoming = true, startsAt = event.startsAt))
            }
        }
    }
}

@Composable
private fun Owner(desk: Desk, value: JSONObject?) = Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    val it = value?.optJSONObject("owner")
    val who = it?.let(Read::owner) ?: desk.player.seed?.by ?: Who(desk.player.by, "", "")
    Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(enabled = who.path.isNotEmpty(), role = Role.Button) { desk.follow(who.path, who.name) }, verticalAlignment = Alignment.CenterVertically) {
        Picture(who.avatar, 128, Modifier.size(40.dp), CircleShape)
        Column(Modifier.padding(horizontal = 12.dp)) { Label(who.name, size = 15, weight = FontWeight.Medium, lines = 1); Label(it?.optString("subscribers").orEmpty(), size = 12, color = muted, lines = 1) }
    }
    if (it != null && who.id.isNotEmpty()) Follow(desk, who.id, it.optBoolean("subscribed"))
}

@Composable
private fun Buttons(desk: Desk, value: JSONObject?) {
    val player = desk.player
    val id = player.id
    val told = when (value?.optString("like")) { "LIKE" -> "like"; "DISLIKE" -> "dislike"; else -> "none" }
    val vote = desk.actions.chosen["like $id"] ?: told
    LazyRow(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Pill(Glyph.LIKE, value?.optString("likes").orEmpty().ifEmpty { "Like" }, vote == "like", value != null, "Like") { desk.actions.like(id, told, if (vote == "like") "none" else "like") } }
        item { Pill(Glyph.DISLIKE, "", vote == "dislike", value != null, "Dislike") { desk.actions.like(id, told, if (vote == "dislike") "none" else "dislike") } }
        item { Pill(Glyph.SHARE, "Share") {
            val now = player.now
            if (player.id != id) return@Pill
            val position = now.time().toLong().coerceAtLeast(0)
            val duration = now.duration.takeIf { it.isFinite() && it >= 1 }?.toLong() ?: 0L
            if (now.id != id || now.live || now.ad || (duration == 0L && position == 0L)) {
                desk.share(id, player.title)
            } else {
                val start = if (duration > 0) position.coerceAtMost(duration - 1) else position
                desk.sheet = Sheets.Share(id, player.title, start, duration)
            }
        } }
        item { Pill(Glyph.QUEUE, "Queue") { player.panel = Panel.QUEUE } }
        item { Pill(Glyph.SAVE, "Save", enabled = value != null) {
            if (desk.live.guest) desk.app.tell("Sign in to save videos", "Sign in") { desk.app.add() }
            else desk.sheet = Sheets.Save(id)
        } }
        if (value?.optJSONArray("chapters").objects().isNotEmpty()) item { Pill(Glyph.LIST, "Chapters") { player.panel = Panel.CHAPTERS } }
        if (value?.optBoolean("transcript") == true) item { Pill(Glyph.LIST, "Transcript") { player.panel = Panel.TRANSCRIPT } }
        item { Pill(Glyph.WEB, "Website") { desk.app.website(player.path, player.title) } }
    }
}

@Composable
internal fun Pill(glyph: Glyph, text: String, on: Boolean = false, enabled: Boolean = true, name: String = text, press: () -> Unit) =
    Row(Modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).background(if (on) accent else surface).clickable(enabled = enabled, role = Role.Button, onClick = press).semantics { contentDescription = name; if (on) selected = true }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        val tint = if (!enabled) colors.onDisabled else if (on) onAccent else ink
        Icon(glyph, color = tint, size = 20.dp)
        if (text.isNotEmpty()) Label(text, Modifier.padding(start = 8.dp), 14, tint, FontWeight.Medium, 1)
    }

@Composable
private fun Talk(desk: Desk, value: JSONObject?) = Column {
    if (desk.player.now.live && value?.optBoolean("chat") == true) TalkRow("Live chat") { desk.player.panel = Panel.CHAT }
    val closed = value?.optString("closed").orEmpty()
    if (closed.isNotEmpty()) Label(closed, Modifier.padding(horizontal = 26.dp, vertical = 12.dp), 13, muted)
    else if (value?.optBoolean("comments") == true) TalkRow("Comments", value.optString("commentCount"), value.optString("remark")) { desk.player.panel = Panel.COMMENTS }
}

@Composable
private fun TalkRow(name: String, count: String = "", remark: String = "", press: () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clip(RoundedCornerShape(14.dp)).background(card).border(1.dp, line, RoundedCornerShape(14.dp))
        .clickable(role = Role.Button, onClick = press).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Glyph.COMMENT, color = muted, size = 20.dp)
        Column(Modifier.padding(horizontal = 12.dp).weight(1f)) {
            Label(name, size = 15, weight = FontWeight.Medium)
            if (remark.isNotEmpty()) Label(remark, Modifier.padding(top = 2.dp), 13, muted, lines = 2)
        }
        Label(count, size = 13, color = muted)
        Icon(Glyph.FORWARD, color = muted, size = 20.dp)
    }

@Composable
private fun UpNext(desk: Desk) = Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(card).border(1.dp, line, RoundedCornerShape(14.dp)).clickable(role = Role.Button) { desk.player.panel = Panel.QUEUE }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
    val list = desk.player.activeList?.optString("title").orEmpty()
    val next = desk.player.next()
    Icon(Glyph.QUEUE, color = muted, size = 20.dp)
    Column(Modifier.weight(1f).padding(start = 12.dp)) {
        Label("Next: ${next?.title.orEmpty()}", size = 14, weight = FontWeight.Medium, lines = 1)
        Label(if (desk.player.queue.isNotEmpty()) "Your queue · ${desk.player.queue.size}" else if (next?.set.isNullOrEmpty()) "End of $list" else list, size = 12, color = muted, lines = 1)
    }
    Icon(Glyph.FORWARD, color = muted, size = 20.dp)
}

@Composable
private fun About(desk: Desk, value: JSONObject?) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Gutter).padding(bottom = px(LocalFrame.current.bottom))) {
    Label(value?.optString("title").orEmpty(), size = 18, weight = FontWeight.Bold)
    Label(listOf(value?.optString("views").orEmpty(), value?.optString("date").orEmpty()).filter(String::isNotEmpty).joinToString(" · "), Modifier.padding(top = 6.dp, bottom = 14.dp), 13, muted)
    if (value?.optBoolean("transcript") == true) Line(Glyph.LIST, "Show transcript") { desk.player.panel = Panel.TRANSCRIPT }
    val words = Read.words(value?.optJSONObject("text"))
    if (words.text.isEmpty()) Label("No description", color = muted) else androidx.compose.foundation.text.selection.SelectionContainer { Linked(desk, words, size = 15) }
}

/** The last caption that started at or before the playhead, including simultaneous cues. */
internal fun List<Segment>.currentSegment(time: Double): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) / 2
        if (this[middle].seconds <= time) low = middle + 1 else high = middle
    }
    return low - 1
}

@Composable
private fun Transcript(desk: Desk) {
    val player = desk.player
    val id = player.id
    val list = remember(id) { desk.around.list("transcript:$id") }
    val cues = remember(list.rows) { list.rows.filterIsInstance<Segment>() }
    val state = remember(id) { LazyListState() }
    var follow by remember(id) { mutableStateOf(true) }
    val current by remember(id, cues) { derivedStateOf {
        if (player.now.id == id && !player.now.ad) cues.currentSegment(player.now.time()) else -1
    } }
    fun load() = desk.around.ask(list, "transcript", args("id" to id))
    LaunchedEffect(id) { if (!list.known) load() }
    LaunchedEffect(current, follow) {
        if (follow && current >= 0) state.scrollToItem((current - 1).coerceAtLeast(0))
    }
    when {
        list.problem.isNotEmpty() -> Blank("Transcript unavailable", "YouTube did not return a transcript.") {
            Action("Try again") { load() }
            Action("Open YouTube") { desk.app.website(player.path, player.title) }
        }
        !list.known -> Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner() }
        cues.isEmpty() -> Blank("No transcript for this video")
        else -> Column {
            Line(null, "Follow playback", on = follow) { follow = !follow }
            LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(bottom = px(LocalFrame.current.bottom))) {
                itemsIndexed(cues, { _, cue -> cue.key }) { at, cue ->
                    Row(Modifier.fillMaxWidth().background(if (at == current) surface else Color.Transparent)
                        .clickable(enabled = !player.now.ad, role = Role.Button) { player.seek(cue.seconds) }
                        .heightIn(min = 48.dp).padding(Gutter, 10.dp)) {
                        Label(clock(cue.seconds), Modifier.padding(end = 12.dp), 13, link)
                        Label(cue.words, weight = if (at == current) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}

@Composable
private fun Chapters(desk: Desk, value: JSONObject?) {
    val all = value?.optJSONArray("chapters").objects()
    val now by remember(all) { derivedStateOf { all.indexOfLast { it.optDouble("at") <= desk.player.now.time() } } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = px(LocalFrame.current.bottom) + 12.dp)) {
        itemsIndexed(all) { at, one ->
            Row(Modifier.fillMaxWidth().background(if (at == now) surface else Color.Transparent).clickable(role = Role.Button) { desk.player.seek(one.optDouble("at")) }.padding(horizontal = Gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Picture(one.optString("image"), 256, Modifier.width(112.dp).aspectRatio(16f / 9f), RoundedCornerShape(8.dp))
                Column(Modifier.padding(start = 12.dp)) { Label(one.optString("title"), size = 14, weight = FontWeight.Medium, lines = 2); Label(one.optString("time"), size = 13, color = link) }
            }
        }
    }
}

@Composable
private fun Queue(desk: Desk) {
    val player = desk.player
    val list = player.activeList
    val state = rememberLazyListState()
    val queue = player.queue.toList()
    var target by remember(queue) { mutableIntStateOf(-1) }
    val items = remember(list) { list?.optJSONArray("items").objects().mapNotNull { runCatching { Read.video(it.getString("id"), it).copy(set = list!!.optString("id")) }.getOrNull() } }
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(bottom = px(LocalFrame.current.bottom) + 12.dp)) {
        item("current") {
            Column(Modifier.padding(Gutter)) {
                Label("Now playing", size = 13, color = muted)
                Label(player.title, weight = FontWeight.Bold, lines = 2)
                val now = player.now
                if (now.id == player.id && now.duration > 0 && !now.live && !now.ad) {
                    Label("${clock(now.duration - now.time())} remaining", size = 13, color = muted)
                }
            }
        }
        if (player.queue.isNotEmpty()) {
            item("options") {
                Row(Modifier.padding(start = Gutter, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("Your queue · ${player.queue.size}", Modifier.weight(1f), 15, weight = FontWeight.Bold)
                    Action("Shuffle", tone = Tone.PLAIN, enabled = player.queue.size > 1) { player.editQueue { shuffle() } }
                    Action("Clear", tone = Tone.PLAIN) { desk.sheet = Sheets.ClearQueue }
                }
                Line(Glyph.REPLAY, "Repeat queue", on = player.repeatQueue) { player.repeatQueue = !player.repeatQueue }
            }
            itemsIndexed(queue, { at, it -> "$at ${it.id}" }) { at, video ->
                Row(Modifier.background(if (target == at) colors.highlight else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
                    if (queue.size > 1) Box(Modifier.size(48.dp).semantics { contentDescription = "Drag ${video.title} to reorder" }
                        .pointerInput(queue, at) {
                            var y = 0f
                            detectDragGestures(
                                onDragStart = {
                                    val item = state.layoutInfo.visibleItemsInfo.find { it.key == "$at ${video.id}" }
                                    if (item != null) { y = item.offset + item.size / 2f; target = at }
                                },
                                onDragCancel = { target = -1 },
                                onDragEnd = {
                                    val destination = target
                                    target = -1
                                    if (destination in queue.indices && destination != at && player.queue.toList() == queue)
                                        player.editQueue { add(destination, removeAt(at)) }
                                }
                            ) { change, delta ->
                                change.consume()
                                y += delta.y
                                // Current video and options occupy the two rows above the queue.
                                val nearest = state.layoutInfo.visibleItemsInfo.filter { it.index - 2 in queue.indices }
                                    .minByOrNull { kotlin.math.abs(it.offset + it.size / 2f - y) }
                                if (nearest != null) target = nearest.index - 2
                            }
                        }, Alignment.Center) { Icon(Glyph.LIST, color = muted, size = 20.dp) }
                    Box(Modifier.weight(1f)) { VideoRow(desk, video) { if (player.queue.getOrNull(at) == video) player.advance(at) } }
                    Column {
                        IconButton(Glyph.REMOVE, "Take ${video.title} out", color = muted, size = 20.dp) { player.editQueue { if (getOrNull(at) == video) removeAt(at) } }
                        if (at > 0) IconButton(Glyph.PREVIOUS, "Move ${video.title} up", Modifier.rotate(90f), muted, 20.dp) { player.editQueue { if (getOrNull(at) == video) add(at - 1, removeAt(at)) } }
                        if (at < player.queue.lastIndex) IconButton(Glyph.NEXT, "Move ${video.title} down", Modifier.rotate(90f), muted, 20.dp) {
                            player.editQueue { if (at < lastIndex && getOrNull(at) == video) add(at + 1, removeAt(at)) }
                        }
                    }
                }
            }
        }
        if (items.isEmpty() && player.queue.isEmpty()) item("empty") { Blank("Queue is empty", "Choose Add to the queue from a video's menu.") }
        if (items.isNotEmpty()) {
            item { Label(list?.optString("title").orEmpty(), Modifier.padding(Gutter, 12.dp), 15, weight = FontWeight.Bold) }
            itemsIndexed(items, { at, it -> "list $at ${it.key}" }) { _, video -> VideoRow(desk, video, video.id == player.id) }
        }
    }
}

@Composable
internal fun Comments(desk: Desk, value: JSONObject?) {
    val player = desk.player
    val id = player.id
    val thread = player.thread
    val closed = value?.optString("closed").orEmpty()
    if (closed.isNotBlank()) return Blank(closed)
    val list = remember(id) { desk.around.list("comments:$id") }
    val header = remember(id) { desk.around.info("comments:$id") }.value
    val sorts = remember(header) { header?.optJSONArray("sorts").objects().filter { it.optString("title").isNotBlank() } }
    val scope = rememberCoroutineScope()
    val state = rememberLazyListState()
    val held by desk.live.playing.held.collectAsState()
    LaunchedEffect(id, held) { if (!list.known) desk.around.ask(list, "comments", args("id" to id)) }
    LaunchedEffect(id) {
        snapshotFlow { state.layoutInfo.let { (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - 6 } && list.known && list.more && !list.loading && list.problem.isEmpty() }
            .collect { if (it) desk.around.ask(list, "moreComments", args("id" to id)) }
    }
    if (thread != null) return Replies(desk, thread)
    LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(bottom = px(LocalFrame.current.bottom) + 12.dp)) {
        if (sorts.size > 1) item("sort") {
            Chips(sorts.map { it.optString("title") to it.optBoolean("on") }) { at ->
                val sort = sorts[at]
                if (!sort.optBoolean("on")) scope.launch {
                    val response = desk.around.tell("sortComments", args("id" to id, "title" to sort.optString("title")))
                    if (response?.optBoolean("done") != true && player.id == id)
                        desk.app.tell("Choose the sort on YouTube", "Open") { if (player.id == id) desk.app.website(player.path, "Comments") }
                }
            }
        }
        if (!desk.live.person.privateViewing && commentPath(id) != null) item("add") {
            Line(Glyph.COMMENT, if (desk.live.guest) "Sign in to comment" else "Write a comment") {
                if (desk.live.guest) desk.app.add() else desk.sheet = Sheets.Draft(id)
            }
        }
        items(list.rows, { it.key }) { if (it is Comment) CommentRow(desk, it, video = id) { player.thread = it } }
        if (!list.known && list.problem.isEmpty()) item("bones") { CommentBones() }
        else if (list.problem.isNotEmpty()) item("problem") { Problem(list.problem, list.rows.isEmpty()) { desk.around.ask(list, if (list.rows.isEmpty()) "comments" else "moreComments", args("id" to id)) } }
        else if (list.rows.isEmpty()) item("empty") { Blank("No comments yet") }
        else if (list.more) item("more") { Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) { Spinner() } }
    }
}

@Composable
private fun Replies(desk: Desk, thread: Comment) {
    val video = desk.player.id
    val list = remember(video, thread.key) { desk.around.list("replies:$video:${thread.key}") }
    fun load() {
        if (desk.player.id == video && desk.player.thread?.key == thread.key)
            desk.around.ask(list, "replies", args("id" to thread.key, "video" to video))
    }
    LaunchedEffect(video, thread.key) { if (!list.known) load() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = px(LocalFrame.current.bottom) + 12.dp)) {
        item("thread") { CommentRow(desk, thread, video = desk.player.id); Divider() }
        items(list.rows, { it.key }) { if (it is Comment) CommentRow(desk, it, child = true, video = desk.player.id) }
        if (!list.known && list.problem.isEmpty()) item("bones") { CommentBones() }
        else if (list.problem.isNotEmpty()) item("problem") { Problem(list.problem, false) { load() } }
        else if (list.rows.isEmpty() && !list.more) item("empty") { Blank("No replies yet") }
        else if (list.more) item("more") { Action("Show more replies", Modifier.padding(start = 40.dp), Tone.PLAIN) { load() } }
    }
}

@Composable
private fun CommentBones() = Loading { repeat(6) { Row(Modifier.padding(horizontal = Gutter, vertical = 10.dp)) { BoneShape(36.dp, 36.dp, shape = CircleShape); Column(Modifier.padding(start = 12.dp)) { Bone(.35f, size = 12); Bone(.95f, size = 14); Bone(.6f, size = 14) } } } }

internal fun scheduledMillis(id: String, seconds: Long, now: Long = System.currentTimeMillis()): Long? {
    if (!id.matches(Regex("[a-zA-Z0-9_-]{11}")) || seconds !in 1..253402300799L) return null
    return (seconds * 1000L).takeIf { it > now }
}

/** Only the calendar editor can save an event. No permission to read or write calendars is needed. */
internal fun Desk.calendar(video: Video) {
    if (app.desk !== this || live.person.privateViewing || !video.upcoming) return
    val start = scheduledMillis(video.id, video.startsAt) ?: return app.tell("Check the start time on YouTube")
    val editor = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
        .putExtra(CalendarContract.Events.TITLE, video.title.take(300).ifBlank { "YouTube" })
        .putExtra(CalendarContract.Events.DESCRIPTION, "https://www.youtube.com/watch?v=" + video.id)
    try {
        app.activity.startActivity(editor)
    } catch (_: android.content.ActivityNotFoundException) {
        app.tell("No calendar app is available")
    } catch (_: SecurityException) {
        app.tell("This device could not open the calendar")
    }
}

/** Offers the address of a video to other apps. */
fun Desk.share(id: String, title: String) = send("https://youtu.be/$id", title)

fun Desk.send(address: String, title: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, address).putExtra(Intent.EXTRA_SUBJECT, title)
    try {
        app.activity.startActivity(Intent.createChooser(send, "Share"))
    } catch (_: android.content.ActivityNotFoundException) {
        app.tell("No app is available to share this link")
    } catch (_: SecurityException) {
        app.tell("This phone did not allow sharing")
    }
}
