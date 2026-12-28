package applet

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Back discards the draft. Only the final Play action can replace the queue. */
@Composable
internal fun ArrangeScreen(desk: Desk, draft: Place.Arrange, room: PaddingValues) {
    val review = draft.reviewing
    val chosen = draft.order
    val positions = remember(chosen) { chosen.mapIndexed { index, video -> video.key to index + 1 }.toMap() }
    val picking = rememberLazyListState()
    val ordering = rememberLazyListState()
    val ad = desk.player.now.ad && desk.player.stage != Stage.HIDDEN
    val replace = desk.player.queue.isNotEmpty()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Gutter), verticalAlignment = Alignment.CenterVertically) {
            Label(if (review) "Play order · ${chosen.size}" else "${chosen.size} selected", Modifier.weight(1f), weight = FontWeight.Bold)
            Action(if (review) "Choose more" else "Review order", enabled = chosen.isNotEmpty()) { draft.reviewing = !review }
        }
        LazyColumn(Modifier.weight(1f), state = if (review) ordering else picking, contentPadding = room) {
            item("instructions") {
                Label(if (review) "Move or remove videos before playing. Your YouTube playlist stays unchanged."
                    else "Tap the loaded videos in the order you want to watch them. Tap again to remove one.",
                    Modifier.padding(Gutter, 10.dp), 13, muted)
                if (review) {
                    if (ad) Label("Wait for the ad to finish.", Modifier.padding(horizontal = Gutter), 13, muted)
                    Action(if (replace) "Replace queue and play" else "Play selection", Modifier.fillMaxWidth().padding(horizontal = Gutter),
                        Tone.MAIN, enabled = !ad && chosen.isNotEmpty()) {
                        if (desk.app.desk === desk && desk.place === draft && desk.app.foreground && !desk.live.website &&
                            draft.reviewing && draft.order == chosen && desk.player.stage != Stage.WATCH &&
                            (desk.player.stage == Stage.HIDDEN || !desk.player.now.ad) && replace == desk.player.queue.isNotEmpty()) {
                            desk.back()
                            desk.playAll(chosen, "")
                        }
                    }
                }
            }
            itemsIndexed(if (review) chosen else draft.choices, key = { _, video -> "item ${video.key}" }) { index, video ->
                val at = positions[video.key]
                val title = video.title.ifBlank { "Untitled video" }
                val pick = if (review) Modifier else Modifier.toggleable(at != null, role = Role.Checkbox) { draft.toggle(video.key) }
                Row(Modifier.fillMaxWidth().then(pick).heightIn(min = 64.dp).padding(start = Gutter, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Label(at?.toString() ?: "○", Modifier.widthIn(min = 32.dp).semantics {
                        if (at != null) stateDescription = "Position $at"
                    }, 14, if (at != null) onSurfaceAccent else muted, FontWeight.Bold)
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Label(title, weight = FontWeight.Medium, lines = roomy(2))
                        Label(listOf(video.by.name, video.length).filter { it.isNotBlank() }.joinToString(" · "), size = 12, color = muted, lines = roomy(1))
                    }
                    if (review) {
                        IconButton(Glyph.PREVIOUS, "Move $title up", Modifier.rotate(90f), enabled = index > 0) { draft.move(video.key, -1) }
                        IconButton(Glyph.NEXT, "Move $title down", Modifier.rotate(90f), enabled = index < chosen.lastIndex) { draft.move(video.key, 1) }
                        IconButton(Glyph.DELETE, "Remove $title from selection") { draft.toggle(video.key) }
                    }
                }
            }
        }
    }
}
