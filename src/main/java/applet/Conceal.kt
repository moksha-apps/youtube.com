package applet

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/**
 * Whether what belongs to the account may show here. [Desk.proven] and [Desk.provenHere] decide it and nothing else
 * does. The page of a video asks its own page of the website, the rest asks the main one. A place that was not told
 * shows nothing private.
 */
internal val LocalProven = compositionLocalOf { false }

/**
 * Hides what belongs to an account while it is not proven that this account's page is open. What is inside keeps its
 * place and its state, but in the same moment it is not drawn, not read aloud and not pressed any more. Quiet shapes of
 * the same size lie there instead, and the way back is a soft one.
 */
@Composable
internal fun Veil(on: Boolean, modifier: Modifier = Modifier, grid: LazyGridState? = null, lines: Boolean = false, content: @Composable () -> Unit) {
    val still = LocalReducedMotion.current
    val bones = remember { Animatable(if (on) 1f else 0f) }
    LaunchedEffect(on, still) {
        val to = if (on) 1f else 0f
        if (still) bones.snapTo(to) else bones.animateTo(to, if (on) Motion.quick() else Motion.quickOut())
    }
    val tint = colors.skeleton
    // A field in here would go on taking what the keyboard sends, so writing ends with the first moment out of sight.
    val focus = LocalFocusManager.current
    var held by remember { mutableStateOf(false) }
    DisposableEffect(on) { if (on && held) focus.clearFocus(true); onDispose { } }
    Box(modifier, propagateMinConstraints = true) {
        Box(Modifier.onFocusChanged { held = it.hasFocus }.graphicsLayer { alpha = if (on) 0f else 1f - bones.value }.then(if (on) Modifier.sealed() else Modifier), propagateMinConstraints = true) { content() }
        Box(Modifier.matchParentSize().drawBehind {
            val part = bones.value
            if (part == 0f) return@drawBehind
            when {
                grid != null -> grid.layoutInfo.let { now ->
                    for (item in now.visibleItemsInfo) bone(Offset(item.offset.x.toFloat(), (item.offset.y - now.viewportStartOffset).toFloat()), Size(item.size.width.toFloat(), item.size.height.toFloat()), tint, part)
                }
                lines -> { val high = 64.dp.toPx(); var y = 0f; while (y + high <= size.height) { bone(Offset(0f, y), Size(size.width, high), tint, part); y += high } }
                else -> bone(Offset.Zero, size, tint, part)
            }
        })
    }
}

/** Takes no finger, no key but Back, and says nothing to a screen reader. */
private fun Modifier.sealed() = clearAndSetSemantics { }
    .onPreviewKeyEvent { it.key != Key.Back }
    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } } }

/** The shape of whatever is this large: a card with its picture, a row with a small one, or a line. */
private fun DrawScope.bone(at: Offset, room: Size, tint: Color, part: Float) {
    val edge = Gutter.toPx()
    val wide = room.width - edge * 2
    if (wide <= 0f || room.height < 12.dp.toPx()) return
    val round = CornerRadius(3.dp.toPx())
    val bar = 12.dp.toPx()
    fun block(x: Float, y: Float, w: Float, h: Float) = drawRoundRect(tint, Offset(at.x + x, at.y + y), Size(w, h), round, alpha = part)
    if (room.height > room.width * .62f) {
        val high = room.width * 9 / 16
        block(0f, 0f, room.width, high)
        if (room.height - high > bar * 4) { block(edge, high + bar, wide * .85f, bar); block(edge, high + bar * 2.6f, wide * .5f, bar) }
    } else if (room.height >= 64.dp.toPx()) {
        val pad = 8.dp.toPx()
        val high = room.height - pad * 2
        val picture = minOf(high * 16 / 9, wide * .42f)
        block(edge, pad, picture, minOf(high, picture * 9 / 16))
        val x = edge + picture + bar
        block(x, pad + bar / 2, (wide - picture - bar) * .9f, bar)
        block(x, pad + bar * 2.1f, (wide - picture - bar) * .55f, bar)
    } else block(edge, (room.height - bar) / 2, wide * .6f, bar)
}

/** Whether this page tells something about the account: what it watches, follows or keeps, and what YouTube picks for it. */
internal fun Desk.personal(place: Place.Page, head: JSONObject?): Boolean = !live.guest && (place.path == "/" || place.path.startsWith("/feed/") || place.kept ||
    place.isList && (head == null || head.optBoolean("editable") || !canSharePlaylist(head.optString("id"), head.optString("privacy"), head.optBoolean("keepable"))))

/**
 * Whether these rows of a post's own page may be the account's alone: its words, pictures and answers are then for
 * members. While the post itself has not come, nobody can tell, and that counts the same.
 */
internal fun Desk.reserved(page: Place.Page, rows: List<Entry>?): Boolean = page.isPost && !live.guest && !rows.isNullOrEmpty() && rows.firstOrNull { it is Post }.let { it !is Post || !it.open }

/** How the account rates it: "like", "dislike" or "none". Null when that is not known now. */
internal fun Desk.vote(told: JSONObject?): String? = if (live.guest) "none" else if (!provenHere) null else when (told?.optString("like")) {
    "LIKE" -> "like"; "DISLIKE" -> "dislike"; "INDIFFERENT" -> "none"; else -> null
}

/** Whether the account follows the channel. Null when that is not known now. */
internal fun Desk.follows(told: JSONObject?, proven: Boolean): Boolean? = if (live.guest) false else if (!proven) null else when (told?.optString("state")) {
    "on" -> true; "off" -> false; else -> null
}

/** The sheets of the open video. They ask the page that plays, and the rest ask the main one. */
internal fun Desk.onVideo(sheet: Sheets) = when (sheet) {
    // Before playback the queue belongs to the browsing page alone.
    Sheets.Queue, Sheets.QueueOptions, Sheets.ClearQueue -> player.stage != Stage.HIDDEN
    Sheets.About, Sheets.Chapters, Sheets.ShortDetails, Sheets.ShortMenu, Sheets.Remix, Sheets.Talk, Sheets.Chat, Sheets.More,
    Sheets.Quality, Sheets.Speed, Sheets.Captions, Sheets.Translate, Sheets.Audio, Sheets.Sleep, is Sheets.CommentOptions, is Sheets.Draft -> true
    is Sheets.Share -> sheet.boundTo != null
    is Sheets.Option -> sheet.commentsOf.isNotEmpty()
    is Sheets.VideoMenu -> sheet.from?.context == PLAYER
    is Sheets.Feedback -> sheet.from.context == PLAYER
    is Sheets.SaveVideo -> sheet.fromPlayer || sheet.source?.context == PLAYER
    is Sheets.Subscription -> sheet.fromPlayer
    is Sheets.Unsubscribe -> sheet.source.fromPlayer
    else -> false
}

/** Whether a sheet may be open now. What only sets how a video plays may stay without the account. */
internal fun Desk.shows(sheet: Sheets): Boolean = !app.checking && when (sheet) {
    Sheets.Cast, Sheets.Quality, Sheets.Speed, Sheets.Captions, Sheets.Translate, Sheets.Audio, Sheets.Sleep, Sheets.More, Sheets.Break, Sheets.Bedtime, Sheets.Chat, Sheets.Microphone, is Sheets.Licence, is Sheets.Mobile -> true
    // It hides what it holds by itself, so that a name somebody typed there is not lost.
    is Sheets.Share -> true
    else -> if (onVideo(sheet)) following else proven
}
