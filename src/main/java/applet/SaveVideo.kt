package applet

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

private val customList = Regex("PL[A-Za-z0-9_-]{1,78}")
private val listPath = Regex("/playlist\\?list=(PL[A-Za-z0-9_-]{1,78})")

/** A playlist contains occurrences. Two copies of one video can have separate remove actions. */
internal fun removal(video: Video, source: From): Change? {
    if (source.context != MAIN || video.acts.none { it.first == "take" }) return null
    val list = listPath.matchEntire(source.path)?.groupValues?.get(1) ?: return null
    if (video.set.isNotEmpty() && video.set != list) return null
    return entryChange(video.id, video.path, list, video.entry, remove = true)
}

private fun entryChange(video: String, videoPath: String, list: String, entry: String, remove: Boolean): Change? {
    if (!video.matches(Regex("[A-Za-z0-9_-]{11}")) || list != "WL" && !customList.matches(list)) return null
    if (remove && (entry.isBlank() || entry.length > 220 || entry.any(Char::isWhitespace))) return null
    val later = list == "WL"
    val path = "/playlist?list=$list"
    val name = if (later) "Watch later" else "this playlist"
    val change = Change(if (later) "later" else "playlist", video, remove.toString(), (!remove).toString(),
        if (remove) "Remove from $name" else "Save to $name",
        if (remove) "Check this entry in the original playlist before removing it." else "Open the video and use Save to choose the playlist on YouTube.",
        if (remove) path else videoPath, if (remove) name else "Video", listOf(path, "/feed/library", "/feed/playlists"),
        if (remove) entry else "", list)
    return change.takeIf { it.target.length <= 256 }
}

internal data class DestinationList(val id: String, val title: String, val count: String = "")
internal data class PlaylistNames(val items: List<DestinationList>, val more: Boolean)
private data class Selection(val change: Change, val from: From)

/** Reopening the sheet may reuse names under the same proof. Membership always comes from a fresh read. */
internal class PlaylistDirectory {
    private var proof: Held? = null
    private var readAt = 0L
    private var names: PlaylistNames? = null

    fun recent(main: Held?) = names.takeIf {
        main != null && main === proof && SystemClock.elapsedRealtime() - readAt in 0..30_000
    }

    fun update(main: Held?, value: PlaylistNames) {
        proof = main
        readAt = SystemClock.elapsedRealtime()
        names = value
    }

    fun invalidate() { proof = null; names = null }
}

/** The sheet shows one pending edit at a time. Nothing changes on YouTube until Done. */
@Composable
internal fun SaveVideo(desk: Desk, sheet: Sheets.SaveVideo) {
    val main = desk.live.main.now
    val playing = if (desk.onVideo(sheet)) desk.live.playing.now else null
    val visit = desk.live.visits
    val owner = desk.me
    if (sheet.fromQueue && desk.proven && !desk.queuedForSave(sheet)) {
        SheetTitle("The queue changed", "Choose a video again.")
        Line(Glyph.QUEUE, "Return to queue") { if (desk.sheet === sheet) desk.sheet = Sheets.Queue }
        return
    }
    val visible = desk.inSight && desk.proven && !desk.live.guest && owner.isNotEmpty() &&
        (!desk.onVideo(sheet) || desk.provenHere && !desk.player.away) &&
        (!sheet.fromPlayer || desk.player.id == sheet.id) &&
        (sheet.source?.context != PLAYER || sheet.source.path == "related:${desk.player.id}")
    fun current() = visible && desk.sheet === sheet && desk.inSight && desk.proven && desk.me == owner &&
        desk.live.visits == visit && desk.live.main.now === main && (!desk.onVideo(sheet) || desk.live.playing.now === playing) &&
        (!sheet.fromPlayer || desk.player.id == sheet.id) && desk.queuedForSave(sheet) &&
        (sheet.source?.context != PLAYER || sheet.source.path == "related:${desk.player.id}")

    // Keep the last rows during the slide out. Losing proof still removes them immediately.
    if (!visible) return
    SheetTitle("Save to", sheet.title)
    key(sheet, main, playing, visit) {
        var lists by remember { mutableStateOf(desk.actions.directory.recent(main)) }
        var failed by remember { mutableStateOf(false) }
        var refresh by remember { mutableIntStateOf(0) }
        val checked = remember { mutableStateMapOf<String, JSONObject>() }
        var inspecting by remember { mutableStateOf("WL") }
        var pick by remember { mutableStateOf<Selection?>(null) }
        val busy = desk.actions.busy
        val attempts = remember(busy, desk.actions.receiptRevision) { desk.prefs.unsettled() }
        LaunchedEffect(refresh) {
            if (!current() || refresh == 0 && lists != null) return@LaunchedEffect
            failed = false
            val result = withTimeoutOrNull(8_000) { desk.feeds.tell("savedLists", args("owner" to owner)) }
            if (!current()) return@LaunchedEffect
            val items = result?.optJSONArray("items")
            if (items == null) {
                failed = true
                return@LaunchedEffect
            }
            val fresh = items.objects().mapNotNull { item ->
                val id = item.optString("id")
                if (!customList.matches(id)) null else DestinationList(id, item.optString("title"), item.optString("count"))
            }.distinctBy { it.id }
            lists = PlaylistNames(fresh, result.optBoolean("more")).also { desk.actions.directory.update(main, it) }
        }
        LaunchedEffect(inspecting) {
            val list = inspecting
            if (list.isEmpty() || !current()) return@LaunchedEffect
            val result = withTimeoutOrNull(8_000) {
                desk.feeds.tell("membership", args("owner" to owner, "id" to sheet.id, "list" to list))
            }
            if (current() && inspecting == list) {
                checked[list] = result ?: JSONObject()
                inspecting = ""
            }
        }
        val options = remember(lists) { listOf(DestinationList("WL", "Watch later")) + lists?.items.orEmpty() }
        for (option in options) key(option.id) {
            val id = option.id
            val checkedList = checked[id]
            val selected = checkedList?.opt("selected") as? Boolean
            val privacy = if (id == "WL") "Private" else checkedList?.optString("privacy").orEmpty().replaceFirstChar(Char::uppercase)
            val count = checkedList?.optString("count").orEmpty().ifBlank { option.count }
            val details = listOf(privacy, count).filter(String::isNotBlank).joinToString(" · ")
            val edit = entryChange(sheet.id, sheet.path, id, checkedList?.optString("entry").orEmpty(), selected == true)
            // Cached menus can omit a live edit. Recheck the original card or the exact current player on Done.
            val from = when {
                selected == true -> From(MAIN, "/playlist?list=$id")
                sheet.source != null -> sheet.source
                sheet.fromPlayer -> From(PLAYER, "watch:${sheet.id}")
                else -> null
            }
            val picked = pick?.change?.list == id
            when {
                edit != null && desk.actions.unsettled(edit, attempts).isNotEmpty() ->
                    Line(Glyph.CLOCK, option.title, "Check an earlier change on YouTube", enabled = !busy) {
                        desk.sheet = Sheets.There(edit.copy(path = "/playlist?list=$id", name = option.title))
                    }
                inspecting == id -> Tick(option.title, null, "Checking playlist…") { }
                checkedList == null -> Line(Glyph.LIST, option.title, details, value = "Check", enabled = !busy && inspecting.isEmpty() && pick == null) {
                    if (current() && inspecting.isEmpty()) inspecting = id
                }
                selected != null && edit != null && from != null && checkedList.optBoolean("editable") -> {
                    val detail = when {
                        desk.actions.pending(edit.key) -> if (selected) "Removing…" else "Saving…"
                        picked -> if (selected) "Remove when you tap Done" else "Save when you tap Done"
                        else -> details
                    }
                    Tick(option.title, if (picked) !selected else selected, detail, enabled = !busy && (pick == null || picked)) {
                        if (current() && !desk.actions.busy) pick = if (picked) null else Selection(edit, from)
                    }
                }
                selected == null -> {
                    Line(Glyph.REFRESH, option.title, "Couldn’t verify this video", value = "Retry",
                        enabled = !busy && pick == null && inspecting.isEmpty()) {
                        if (current() && inspecting.isEmpty()) inspecting = id
                    }
                    Line(Glyph.LIST, "View playlist", enabled = !busy && pick == null) {
                        if (current()) {
                            desk.sheet = null
                            desk.follow("/playlist?list=$id", option.title)
                        }
                    }
                }
                else -> {
                    val detail = if (selected) "Saved · View entries in this playlist" else "Choose this playlist on YouTube"
                    Line(if (selected) Glyph.CHECK else Glyph.LIST, option.title, detail, enabled = !busy && pick == null) {
                        if (current()) {
                            if (!selected) desk.actions.saveOnSite(sheet) else {
                                desk.sheet = null
                                desk.follow("/playlist?list=$id", option.title)
                            }
                        }
                    }
                }
            }
        }
        if (failed) Line(Glyph.REFRESH, "Couldn’t refresh playlists", value = "Retry", enabled = !busy && pick == null) {
            if (current()) refresh++
        } else if (lists == null) LineBones(2)
        Line(Glyph.ADD, "New playlist", "Choose Save, then New playlist on YouTube", enabled = !busy && pick == null) {
            if (current()) desk.actions.saveOnSite(sheet)
        }
        if (lists?.more == true || failed) Line(Glyph.WEB, "More playlists on YouTube", enabled = !busy && pick == null) {
            if (current()) desk.actions.saveOnSite(sheet)
        }
        val label = if (!busy) "Done" else if (pick?.change?.to == "false") "Removing…" else "Saving…"
        Action(label, Modifier.fillMaxWidth().padding(Gutter, 12.dp), Tone.MAIN, enabled = !busy) {
            if (current()) {
                val selected = pick
                if (selected == null) desk.dismiss() else desk.actions.editList(selected.change, selected.from)
            }
        }
    }
}

internal fun Desk.queuedForSave(sheet: Sheets.SaveVideo): Boolean = when {
    !sheet.fromQueue -> true
    sheet.fromPlayer -> player.stage != Stage.HIDDEN && player.id == sheet.id
    sheet.source?.context == PLAYER && sheet.source.path != "related:${player.id}" -> false
    else -> player.queue.any { it.id == sheet.id } || player.above.any { it.id == sheet.id }
}
