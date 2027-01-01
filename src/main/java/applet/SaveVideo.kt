package applet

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

private data class DestinationList(val id: String, val title: String, val count: String = "")
private data class Selection(val change: Change, val from: From)

/** The sheet shows one pending edit at a time. Nothing changes on YouTube until Done. */
@Composable
internal fun SaveVideo(desk: Desk, sheet: Sheets.SaveVideo) {
    val main = desk.live.main.now
    val playing = if (desk.onVideo(sheet)) desk.live.playing.now else null
    val visit = desk.live.visits
    val owner = desk.me
    val active = desk.inSight && desk.sheet === sheet && desk.proven && !desk.live.guest && owner.isNotEmpty() &&
        (!desk.onVideo(sheet) || desk.provenHere && !desk.player.away) &&
        (!sheet.fromPlayer || desk.player.id == sheet.id) &&
        (sheet.source?.context != PLAYER || sheet.source.path == "related:${desk.player.id}")
    fun current() = active && desk.sheet === sheet && desk.inSight && desk.proven && desk.me == owner &&
        desk.live.visits == visit && desk.live.main.now === main && (!desk.onVideo(sheet) || desk.live.playing.now === playing) &&
        (!sheet.fromPlayer || desk.player.id == sheet.id) &&
        (sheet.source?.context != PLAYER || sheet.source.path == "related:${desk.player.id}")

    if (!active) return
    SheetTitle("Save to", sheet.title)
    key(sheet, main, playing, visit) {
        var lists by remember { mutableStateOf<List<DestinationList>?>(null) }
        var partial by remember { mutableStateOf(false) }
        val checked = remember { mutableStateMapOf<String, JSONObject>() }
        var inspecting by remember { mutableStateOf("WL") }
        var pick by remember { mutableStateOf<Selection?>(null) }
        val busy = desk.actions.busy
        val attempts = remember(busy, desk.actions.receiptRevision) { desk.prefs.unsettled() }
        LaunchedEffect(sheet) {
            val result = withTimeoutOrNull(8_000) { desk.feeds.tell("savedLists", args("owner" to owner)) }
            if (!current()) return@LaunchedEffect
            lists = result?.optJSONArray("items").objects().mapNotNull { item ->
                val id = item.optString("id")
                if (!customList.matches(id)) null else DestinationList(id, item.optString("title"), item.optString("count"))
            }
            partial = result?.has("items") != true || result.optBoolean("more")
        }
        LaunchedEffect(inspecting) {
            val list = inspecting
            if (list.isEmpty()) return@LaunchedEffect
            val result = withTimeoutOrNull(8_000) {
                desk.feeds.tell("membership", args("owner" to owner, "id" to sheet.id, "list" to list))
            }
            if (current() && inspecting == list) {
                checked[list] = result ?: JSONObject()
                inspecting = ""
            }
        }
        val options = listOf(DestinationList("WL", "Watch later")) + lists.orEmpty()
        for (option in options) key(option.id) {
            val id = option.id
            val checkedList = checked[id]
            val selected = checkedList?.opt("selected") as? Boolean
            val privacy = if (id == "WL") "Private" else checkedList?.optString("privacy").orEmpty().replaceFirstChar(Char::uppercase)
            val count = checkedList?.optString("count").orEmpty().ifBlank { option.count }
            val details = listOf(privacy, count).filter(String::isNotBlank).joinToString(" · ")
            val edit = entryChange(sheet.id, sheet.path, id, checkedList?.optString("entry").orEmpty(), selected == true)
            val from = if (selected == true) From(MAIN, "/playlist?list=$id")
                else sheet.source?.takeIf { (id == "WL" && "later" in sheet.offered) || "save:$id" in sheet.offered }
            val picked = pick?.change?.list == id
            when {
                edit != null && desk.actions.unsettled(edit, attempts).isNotEmpty() ->
                    Line(Glyph.CLOCK, option.title, "Check an earlier change on YouTube", enabled = !busy) {
                        desk.sheet = Sheets.There(edit.copy(path = "/playlist?list=$id", name = option.title))
                    }
                inspecting == id -> Line(Glyph.CLOCK, option.title, "Checking playlist…", enabled = false) { }
                checkedList == null -> Line(Glyph.LIST, option.title, details, value = "Check", enabled = !busy && inspecting.isEmpty()) {
                    inspecting = id
                }
                selected != null && edit != null && from != null && checkedList.optBoolean("editable") -> {
                    val detail = when {
                        desk.actions.pending(edit.key) -> if (selected) "Removing…" else "Saving…"
                        picked -> if (selected) "Remove when you tap Done" else "Save when you tap Done"
                        else -> details
                    }
                    Tick(option.title, if (picked) !selected else selected, detail, enabled = !busy && (pick == null || picked)) {
                        pick = if (picked) null else Selection(edit, from)
                    }
                }
                else -> {
                    val detail = when (selected) {
                        true -> "Saved · View entries in this playlist"
                        false -> "Choose this playlist on YouTube"
                        null -> "Membership unknown · View playlist"
                    }
                    Line(if (selected == true) Glyph.CHECK else Glyph.LIST, option.title, detail, enabled = !busy && pick == null) {
                        if (current()) {
                            if (selected == false) desk.actions.saveOnSite(sheet) else {
                                desk.sheet = null
                                desk.follow("/playlist?list=$id", option.title)
                            }
                        }
                    }
                }
            }
        }
        if (lists == null) LineBones(2)
        Line(Glyph.ADD, "New playlist", "Choose Save, then New playlist on YouTube", enabled = !busy && pick == null) {
            if (current()) desk.actions.saveOnSite(sheet)
        }
        Line(Glyph.WEB, if (partial) "More playlists on YouTube" else "Choose on YouTube", enabled = !busy && pick == null) {
            if (current()) desk.actions.saveOnSite(sheet)
        }
        val label = if (!busy) "Done" else if (pick?.change?.to == "false") "Removing…" else "Saving…"
        Action(label, Modifier.fillMaxWidth().padding(Gutter, 12.dp), Tone.MAIN, enabled = !busy) {
            if (current()) {
                val selected = pick
                if (selected == null) desk.sheet = null else desk.actions.editList(selected.change, selected.from)
            }
        }
    }
}
