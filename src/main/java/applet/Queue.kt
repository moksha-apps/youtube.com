package applet

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

// What plays after the open video: the person's own queue, and the playlist it was opened from.

/** "48:12" and "2:58:00" as seconds, or nothing for a live one. */
internal fun lengthSeconds(text: String): Long? = text.split(':').takeIf { it.size in 2..3 }?.map { it.toLongOrNull() ?: return null }?.fold(0L) { all, part -> all * 60 + part }

internal fun totalLength(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = (seconds % 3600 + 59) / 60
    return if (hours > 0) "$hours h $minutes min" else "$minutes min"
}

/** The same video can wait twice, so its key also counts which of them it is. */
private fun keyed(videos: List<Video>): List<Pair<String, Video>> {
    val seen = mutableMapOf<String, Int>()
    return videos.map { video -> val turn = seen.merge(video.id, 1, Int::plus); "${video.id} $turn" to video }
}

@Composable
internal fun QueueSheet(desk: Desk) {
    val player = desk.player
    val current = player.seed?.takeIf { it.id == player.id }
    val waiting = player.queue.toList()
    SheetTitle("Queue")
    Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        val known = (listOfNotNull(current) + waiting).mapNotNull { lengthSeconds(it.length) }.sum()
        val count = waiting.size + 1
        Label((if (count == 1) "1 video" else "$count videos") + if (known > 0) " · ${totalLength(known)}" else "", Modifier.weight(1f), 13.5f, muted)
        IconButton(Glyph.SHUFFLE, "Shuffle", enabled = waiting.size > 1) { player.editQueue { shuffle() } }
        IconButton(Glyph.REPEAT, "Repeat the queue", Modifier.semantics { selected = player.repeatQueue }, if (player.repeatQueue) onSurfaceAccent else ink, back = if (player.repeatQueue) surface else Color.Transparent, enabled = waiting.isNotEmpty()) { player.repeatQueue = !player.repeatQueue }
        IconButton(Glyph.DELETE, "Clear the queue", enabled = waiting.isNotEmpty()) { desk.sheet = Sheets.ClearQueue }
    }
    val state = rememberLazyListState()
    val start = remember(waiting) { keyed(waiting) }
    var order by remember(start) { mutableStateOf(start) }
    var held by remember { mutableStateOf<String?>(null) }
    /** Where the held row's top is under the finger, in the list's own measure. */
    var top by remember { mutableFloatStateOf(0f) }
    val haptics = LocalHapticFeedback.current
    fun place() = state.layoutInfo.visibleItemsInfo.find { it.key == held }
    /** Changes places as soon as the held row covers the middle of another. */
    fun settle() {
        val me = place() ?: return
        val from = order.indexOfFirst { it.first == held }
        // The list has not been laid out since the last change yet.
        if (from + 1 != me.index) return
        val middle = top + me.size / 2f
        val other = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key != held && it.index in 1..order.size && middle >= it.offset && middle <= it.offset + it.size } ?: return
        val to = other.index - 1
        val crossed = if (to > from) middle > other.offset + other.size / 2f else middle < other.offset + other.size / 2f
        if (!crossed) return
        // The list would otherwise keep its first row in view and move along with it.
        if (me.index == state.firstVisibleItemIndex || other.index == state.firstVisibleItemIndex) state.requestScrollToItem(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        order = order.toMutableList().apply { add(to, removeAt(from)) }
    }
    fun commit() {
        held = null
        if (order != start && player.queue.toList() == waiting) player.editQueue { clear(); addAll(order.map { it.second }) }
    }
    LaunchedEffect(held != null) {
        while (held != null) withFrameNanos { }.also {
            val me = place() ?: return@also
            val room = state.layoutInfo
            val by = when { top < room.viewportStartOffset + 8 -> -10f; top + me.size > room.viewportEndOffset - 8 -> 10f; else -> 0f }
            if (by != 0f) { state.scrollBy(by); settle() }
        }
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp), state, userScrollEnabled = held == null) {
        item("now") {
            QueueRow(current ?: Video(player.id, player.id, player.title, "https://i.ytimg.com/vi/${player.id}/hqdefault.jpg", Who(player.by, "", ""), "", "", "", "", false, false, 0, 0, false, "", "", ""), "Playing now",
                Modifier.background(surface), {}, null)
        }
        itemsIndexed(order, { _, it -> it.first }) { at, (key, video) ->
            val lifted by animateFloatAsState(if (held == key) 1f else 0f, Motion.quick(), label = "lifted")
            val moved = if (held == key) Modifier.zIndex(1f).graphicsLayer { translationY = place()?.let { top - it.offset } ?: 0f; scaleX = 1f + lifted * .02f; scaleY = scaleX }
                else Modifier.animateItem(fadeInSpec = null, placementSpec = Motion.settle(), fadeOutSpec = Motion.quickOut())
            fun move(to: Int): Boolean { player.editQueue { if (getOrNull(at) == video && to in indices) add(to, removeAt(at)) }; return true }
            QueueRow(video, video.facts, moved.background(if (held == key) surface else card), {
                if (order.size > 1) Box(Modifier.size(48.dp, 64.dp).semantics {
                    contentDescription = "Move ${video.title}"
                    customActions = listOfNotNull(if (at > 0) CustomAccessibilityAction("Move up") { move(at - 1) } else null, if (at < order.lastIndex) CustomAccessibilityAction("Move down") { move(at + 1) } else null)
                }.pointerInput(key, start) {
                    detectDragGestures(onDragStart = {
                        state.layoutInfo.visibleItemsInfo.find { it.key == key }?.let { top = it.offset.toFloat(); held = key; haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                    }, onDragCancel = { held = null; order = start }, onDragEnd = ::commit) { change, by -> change.consume(); if (held == key) { top += by.y; settle() } }
                }, Alignment.Center) { Icon(Glyph.DRAG, color = muted, size = 20.dp) }
            }, { val here = player.queue.indexOf(video); if (player.queue.getOrNull(at) == video) player.advance(at) else if (here >= 0) player.advance(here) }) {
                IconButton(Glyph.CLOSE, "Take ${video.title} out", color = muted, size = 20.dp) { player.editQueue { if (getOrNull(at) == video) removeAt(at) else remove(video) } }
            }
        }
        if (waiting.isEmpty()) item("empty") { Label("Nothing waits yet. Add videos from their menu.", Modifier.padding(horizontal = Gutter, vertical = 14.dp), 14, muted) }
    }
    Divider()
    Line(null, "Autoplay", "Play something similar when the queue ends", desk.prefs.autoplay) { desk.prefs.autoplay = !desk.prefs.autoplay }
}

@Composable
private fun QueueRow(video: Video, detail: String, modifier: Modifier, grip: @Composable () -> Unit, tap: (() -> Unit)?, end: @Composable () -> Unit = {}) =
    Row(modifier.fillMaxWidth().clickable(enabled = tap != null, onClickLabel = "Play", role = Role.Button) { tap?.invoke() }.padding(top = 6.dp, bottom = 6.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(48.dp), Alignment.Center) { grip() }
        Thumb(video, Modifier.width(116.dp), width = 256)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Label(video.title.ifEmpty { "Unavailable video" }, size = 14, color = colors.title, weight = FontWeight.Bold, lines = roomy(2))
            if (video.by.name.isNotEmpty()) Label(video.by.name, Modifier.padding(top = 2.dp), 12.5f, muted, lines = roomy(1))
            if (detail.isNotEmpty()) Label(detail, size = 12.5f, color = muted, lines = roomy(1))
        }
        end()
    }

/** The queue in one line on the page of the open video. */
@Composable
internal fun QueueCard(desk: Desk) = Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 6.dp).background(card, Corner).border(1.dp, colors.edge, Corner)
    .clickable(role = Role.Button) { desk.sheet = Sheets.Queue }.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(Glyph.QUEUE, color = muted, size = 20.dp)
    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
        Label("Next: ${desk.player.next()?.title.orEmpty()}", size = 14, color = colors.title, weight = FontWeight.Bold, lines = 1)
        Label("Your queue · ${desk.player.queue.size}", size = 12.5f, color = muted, lines = 1)
    }
    Icon(Glyph.FORWARD, color = muted, size = 18.dp)
}

/** The playlist the open video belongs to, on its page. It folds to its name. */
@Composable
internal fun PlaylistBlock(desk: Desk) {
    val player = desk.player
    val list = player.activeList ?: return
    val id = list.optString("id")
    val (items, at) = player.ofList() ?: return
    var open by rememberSaveable(id) { mutableStateOf(true) }
    val state = remember(id) { LazyListState((at - 1).coerceAtLeast(0)) }
    val still = LocalReducedMotion.current
    LaunchedEffect(id, at) { if (at >= 0) if (still) state.scrollToItem((at - 1).coerceAtLeast(0)) else state.animateScrollToItem((at - 1).coerceAtLeast(0)) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).background(card)) {
        Divider()
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open") { open = !open }.padding(start = Gutter, end = 4.dp).heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(list.optString("title").ifEmpty { "Playlist" }, size = 16, color = colors.title, weight = FontWeight.Bold, lines = 1)
                Label(if (at >= 0) "${at + 1} of ${items.size}" else "${items.size} videos", size = 13, color = muted)
            }
            IconButton(Glyph.SHUFFLE, "Shuffle what is left", size = 20.dp, enabled = at in 0 until items.lastIndex - 1) {
                player.editQueue { removeAll { it.set == id }; addAll(items.drop(at + 1).shuffled()) }
                desk.app.tell("The rest plays in a new order", "View") { desk.sheet = Sheets.Queue }
            }
            IconButton(Glyph.REPEAT, "Repeat the playlist", Modifier.semantics { selected = player.repeatQueue }, if (player.repeatQueue) onSurfaceAccent else ink, 20.dp, back = if (player.repeatQueue) surface else Color.Transparent, enabled = items.size > 1 && at >= 0) {
                if (player.repeatQueue) player.repeatQueue = false
                else { if (player.queue.isEmpty()) player.editQueue { addAll(items.drop(at + 1) + items.take(at)) }; player.repeatQueue = true }
            }
            val turn by animateFloatAsState(if (open) 0f else -90f, Motion.quick(), label = "turn")
            Box(Modifier.size(44.dp), Alignment.Center) { Icon(Glyph.DOWN, Modifier.graphicsLayer { rotationZ = turn }, ink, 20.dp) }
        }
        AnimatedVisibility(open, enter = if (still) EnterTransition.None else expandVertically(Motion.page()) + fadeIn(Motion.quick()), exit = if (still) ExitTransition.None else shrinkVertically(Motion.pageOut()) + fadeOut(Motion.quickOut())) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp), state) {
                itemsIndexed(items, { index, it -> "$index ${it.id}" }) { index, video -> VideoRow(desk, video, index == at, tap = { player.play(video) }) }
            }
        }
        Divider()
    }
}
