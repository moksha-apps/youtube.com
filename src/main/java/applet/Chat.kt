package applet

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import computer.nirvana.moksha.client.ClientFailure
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject

/** One message of a live chat. [color] is what YouTube paints a paid one with. */
@Immutable internal data class Said(val id: String, val kind: String, val name: String, val photo: String, val role: String, val verified: Boolean, val body: Words, val amount: String, val color: Color, val at: Long)

internal fun said(row: JSONObject) = Said(row.optString("id"), row.optString("kind"), row.optString("name"), row.optString("photo"), row.optString("role"), row.optBoolean("verified"),
    Read.words(row), row.optString("amount"), if (row.has("color")) Color(row.optLong("color").toInt()) else Color.Unspecified, row.optLong("at"))

/**
 * The live chat beside the video. YouTube's chat page stays out of sight and out of reach, and only its public messages
 * come here, so nothing of the account is needed or shown. Taking part opens YouTube's own chat page.
 */
@Stable
class Chat(private val desk: Desk) {
    enum class Phase { LOADING, OPEN, OFF, ENDED, FAILED }

    var phase by mutableStateOf(Phase.LOADING)
        private set
    /** Why YouTube shows no chat, in its own words. */
    var note by mutableStateOf("")
        private set
    /** The page answers, but YouTube sends it nothing new. */
    var stuck by mutableStateOf(false)
        private set
    /** Which messages YouTube shows: "top" or "live". Empty when it offers no choice. */
    var view by mutableStateOf("")
        private set
    var views by mutableStateOf(emptyMap<String, String>())
        private set
    var switching by mutableStateOf(false)
        private set
    /** YouTube's own chat page is in front. */
    var visiting by mutableStateOf(false)
        private set
    /** The oldest first. */
    internal val rows = mutableStateListOf<Said>()

    private class Page(val video: String, val key: String)
    private var page: Page? = null
    private var video = ""
    private var doc = ""
    private var after = 0L
    private var tries by mutableIntStateOf(0)
    /** The stream that really played when the person left for YouTube's chat page. */
    private var left: Player.Ticket? = null

    private sealed interface Want
    private data class Follow(val video: String, val offline: Boolean, val tries: Int) : Want
    private data object Hold : Want
    private data object Rest : Want

    init {
        desk.scope.launch {
            snapshotFlow {
                val player = desk.player
                when {
                    desk.live.website || desk.app.checking || visiting -> Hold
                    player.panel == Panel.CHAT && player.stage == Stage.WATCH && desk.app.foreground -> Follow(player.id, desk.app.reach.offline, tries)
                    else -> Rest
                }
            }.collectLatest { want ->
                when (want) {
                    is Follow -> follow(want.video)
                    Hold -> Unit
                    // A short look elsewhere does not lose the place in the chat.
                    Rest -> { delay(10_000); release() }
                }
            }
        }
    }

    fun retry() { if (rows.isEmpty()) phase = Phase.LOADING; page = null; stuck = false; tries++ }
    fun choose(next: String) { desk.prefs.chatView = next; if (phase == Phase.OPEN && next != view) switching = true }

    private var mounting: Deferred<Boolean>? = null
    /** Has a place for the page. Whoever stops waiting for it does not stop the browser halfway. */
    internal suspend fun ready(): Boolean {
        val job = mounting ?: desk.scope.async { try { desk.app.stand().holdChat(desk.live); true } catch (_: ClientFailure) { false } }.also { mounting = it }
        return job.await().also { if (!it && mounting === job) mounting = null }
    }

    private suspend fun load(video: String, key: String): Boolean {
        page = null
        return try {
            if (!ready()) return false
            // The mark makes it the page that is only read. See site/chat.ts.
            desk.live.session.loadPath(CHAT, "/live_chat?is_popout=1&$key&$READING").also { if (it) page = Page(video, key) }
        } catch (_: ClientFailure) { false }
    }

    /** Ends the chat's page. The messages that came stay. */
    private suspend fun release() {
        if (page == null) return
        page = null
        try { desk.live.session.loadPath(CHAT, "/robots.txt") } catch (_: ClientFailure) { }
    }

    private suspend fun follow(id: String) {
        if (video != id) { video = id; rows.clear(); views = emptyMap(); view = ""; note = ""; stuck = false; phase = Phase.LOADING; page = null }
        else if (page == null && (phase == Phase.ENDED || phase == Phase.OFF)) return
        if (rows.isEmpty() && phase == Phase.FAILED) phase = Phase.LOADING
        if (page?.video != id && !load(id, "v=$id")) return failed()
        var since = SystemClock.elapsedRealtime()
        // Which messages were asked for by loading them, until the page confirms them.
        var asked = page?.key?.takeIf { it.startsWith("continuation=") }?.let { key -> views.entries.find { "continuation=${it.value}" == key }?.key }
        while (true) {
            val key = page?.key ?: return failed()
            val told = try { desk.live.session.control(CHAT, "chat", args("key" to key, "doc" to doc, "after" to after), Json) { JSONObject(it) } } catch (_: ClientFailure) { null }
            val here = told?.optBoolean("here") == true && told.optBoolean("known")
            if (here) {
                since = SystemClock.elapsedRealtime()
                val offered = told!!.optJSONObject("views")
                val shown = told.optString("view")
                if (told.optString("note").isNotEmpty()) { note = told.optString("note"); rows.clear(); phase = Phase.OFF; switching = false; return release() }
                views = listOf("top", "live").mapNotNull { name -> offered?.optString(name)?.takeIf(String::isNotEmpty)?.let { name to it } }.toMap()
                if (asked != null && shown != asked) { refused(shown); asked = null }
                val wish = desk.prefs.chatView
                val to = views[wish]
                if (to != null && shown != wish && shown.isNotEmpty() && !told.optBoolean("ended")) {
                    switching = true
                    asked = wish
                    if (!load(id, "continuation=$to")) return failed()
                    continue
                }
                take(told)
                view = shown
                switching = false
                if (told.optBoolean("ended")) { stuck = false; phase = Phase.ENDED; return release() }
                phase = Phase.OPEN
                val quiet = told.optLong("quiet")
                stuck = told.optBoolean("failed") && quiet > 15_000 || quiet > 90_000
            } else if (SystemClock.elapsedRealtime() - since > 20_000) {
                if (asked == null) return failed()
                refused(view.ifEmpty { "top" })
                asked = null
                since = SystemClock.elapsedRealtime()
                if (!load(id, "v=$id")) return failed()
            }
            delay(if (!here) 250 else if (told?.optBoolean("more") == true) 30 else 1_000)
        }
    }

    private fun refused(shown: String) {
        switching = false
        desk.prefs.chatView = shown.ifEmpty { "top" }
        desk.app.tell("YouTube did not switch the chat", open = true)
    }

    private suspend fun failed() { switching = false; stuck = false; phase = Phase.FAILED; release() }

    private fun take(told: JSONObject) {
        // Another document starts its own count.
        if (told.optString("doc") != doc) { doc = told.optString("doc"); rows.clear() }
        after = told.optLong("after")
        for (entry in told.optJSONArray("entries").objects()) {
            val gone = entry.optJSONArray("gone")
            if (gone != null) { val ids = List(gone.length()) { gone.optString(it) }.toSet(); rows.removeAll { it.id in ids } }
            val row = entry.optJSONObject("row")?.let(::said) ?: continue
            val at = entry.optString("on").ifEmpty { row.id }.let { id -> rows.indexOfLast { it.id == id } }
            if (at >= 0) rows[at] = row else if (rows.none { it.id == row.id }) rows.add(row)
        }
        if (rows.size > KEPT) rows.removeRange(0, rows.size - KEPT)
    }

    /** YouTube's own chat page, to write, react or pay. */
    fun join() = desk.app.website("/live_chat?is_popout=1&v=${desk.player.id}", "Live chat", CHAT) { page = null; left = desk.player.interrupt() }

    /** The page did not open, so there is nothing to come back from. */
    internal fun stayed() { left = null }

    /**
     * Back from that page the stream goes on at its live edge, once both pages are proven again. A pause, the sleep
     * timer or another video in the meantime ends that.
     */
    internal fun visited(shown: Boolean) {
        visiting = shown
        page = null
        if (shown) return
        val ticket = left ?: return
        left = null
        desk.scope.launch {
            val player = desk.player
            snapshotFlow { !player.holds(ticket) || desk.provenHere && desk.app.foreground && !desk.live.website }.first { it }
            if (player.holds(ticket)) { player.play(); player.edge() }
        }
    }

    private companion object {
        const val READING = "moksha=chat"
        const val KEPT = 300
    }
}

// ---- The screen -----------------------------------------------------------

private val VIEWS = listOf(Triple("top", "Top chat", "Some messages, such as possible spam, may not show"), Triple("live", "Live chat", "Every message"))

@Composable
internal fun LiveChat(desk: Desk, close: () -> Unit) = Column(Modifier.fillMaxSize()) {
    val chat = desk.chat
    val player = desk.player
    val value = player.about.value
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 11.dp)) {
        Label(value?.optString("title").orEmpty().ifEmpty { player.title }, size = 17, color = colors.title, weight = FontWeight.Bold, lines = 2)
        val facts = listOf(value?.optString("views").orEmpty(), value?.optString("age").orEmpty()).filter(String::isNotEmpty).joinToString(" · ")
        if (facts.isNotEmpty()) Label(facts, Modifier.padding(top = 3.dp), 13, muted, lines = 1)
    }
    Divider()
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        val name = VIEWS.find { it.first == chat.view }?.second ?: "Live chat"
        Row(Modifier.clip(Corner).clickable(role = Role.Button, onClickLabel = "Choose what the chat shows") { desk.sheet = Sheets.Chat }.heightIn(min = 48.dp).padding(horizontal = Gutter), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            Label(name, Modifier.semantics { heading() }, 15, colors.title, FontWeight.Bold, 1)
            Icon(Glyph.DOWN, color = muted, size = 16.dp)
        }
        Spacer(Modifier.weight(1f))
        IconButton(Glyph.CLOSE, "Hide chat", action = close)
    }
    Working(chat.switching)
    val failed = chat.phase == Chat.Phase.FAILED && chat.rows.isNotEmpty()
    Notice(chat.stuck || failed, if (desk.app.reach.offline) "You are offline" else "The chat has stopped updating") { Action("Try again", tone = Tone.PLAIN, small = true) { chat.retry() } }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        if (chat.rows.isNotEmpty()) Messages(desk) else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            val own: @Composable () -> Unit = { if (!desk.live.person.privateViewing) Action("Open on YouTube", tone = Tone.SOFT) { chat.join() } }
            when (chat.phase) {
                Chat.Phase.LOADING -> LineBones(7)
                Chat.Phase.OPEN -> Blank("No messages yet", "They appear here as people write them.", null) { own() }
                Chat.Phase.OFF -> Blank("No chat to show", chat.note, null) { Action("Hide chat", action = close); own() }
                Chat.Phase.ENDED -> Blank("The live chat has ended", "", null) { Action("Hide chat", action = close) }
                Chat.Phase.FAILED -> Blank("The chat did not load", if (desk.app.reach.offline) "You are offline. It loads once you are connected." else "YouTube did not send its messages.", null) { Action("Try again") { chat.retry() }; own() }
            }
        }
    }
    if (chat.phase == Chat.Phase.ENDED && chat.rows.isNotEmpty()) Note("The live chat has ended") { Action("Hide chat", tone = Tone.PLAIN, small = true, action = close) }
    if (chat.phase == Chat.Phase.OFF || chat.phase == Chat.Phase.ENDED || desk.live.person.privateViewing) Spacer(Modifier.height(px(LocalFrame.current.bottom)))
    else JoinBar(desk)
}

/** Everything here opens YouTube's own chat page. What is written, sent or paid there never passes through this one. */
@Composable
private fun JoinBar(desk: Desk) = Column(Modifier.fillMaxWidth().background(card)) {
    val guest = desk.live.guest
    Divider()
    Row(Modifier.fillMaxWidth().padding(start = Gutter, end = if (guest) Gutter else 6.dp, top = 9.dp, bottom = 9.dp + px(LocalFrame.current.bottom)), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(Corner).background(paper).border(1.dp, colors.edge, Corner)
            .clickable(role = Role.Button, onClickLabel = if (guest) "Sign in" else "Open YouTube's chat page") { if (guest) desk.app.add() else desk.chat.join() }
            .padding(horizontal = 12.dp, vertical = 8.dp), Alignment.CenterStart) { Label(if (guest) "Sign in to chat" else "Chat on YouTube", color = muted, lines = 1) }
        if (!guest) {
            IconButton(Glyph.GIFT, "Send a Super Chat on YouTube") { desk.chat.join() }
            IconButton(Glyph.HEART, "React on YouTube") { desk.chat.join() }
        }
    }
}

/** The newest message rests at the bottom. Someone who reads further up stays there. */
@Composable
private fun BoxScope.Messages(desk: Desk) {
    val rows = desk.chat.rows
    val state = remember(desk.player.id) { LazyListState() }
    val scope = rememberCoroutineScope()
    val still = LocalReducedMotion.current
    val newest = rows.lastOrNull()?.id
    val pinned = remember(state) { booleanArrayOf(true) }
    val seen = remember(state) { arrayOf<String?>(null) }
    // Before the new rows are measured, so the list never shows them out of place first.
    SideEffect { if (seen[0] != newest) { seen[0] = newest; if (pinned[0]) state.requestScrollToItem(0) } }
    LaunchedEffect(state) { snapshotFlow { state.isScrollInProgress to (state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset < 40) }.collect { (moving, end) -> if (moving || end) pinned[0] = end } }
    val times = desk.prefs.chatTimes
    LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(vertical = 6.dp), reverseLayout = true) {
        items(rows.size, { rows[rows.lastIndex - it].id }, { rows[rows.lastIndex - it].kind }) { at -> rows.getOrNull(rows.lastIndex - at)?.let { Message(desk, it, times) } }
    }
    val away by remember(state) { derivedStateOf { state.firstVisibleItemIndex > 1 } }
    if (away) Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).heightIn(min = 44.dp).clip(Corner).background(accent).clickable(role = Role.Button) {
        pinned[0] = true
        scope.launch { if (still || state.firstVisibleItemIndex > 30) state.scrollToItem(0) else state.animateScrollToItem(0) }
    }.padding(horizontal = 14.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Icon(Glyph.DOWN, color = onAccent, size = 16.dp)
        Label("Jump to latest", size = 14, color = onAccent, weight = FontWeight.Bold, lines = 1)
    }
}

@Composable
private fun Message(desk: Desk, it: Said, times: Boolean) {
    val time = if (times && it.at > 0) android.text.format.DateFormat.getTimeFormat(LocalContext.current).format(java.util.Date(it.at)) else ""
    when (it.kind) {
        "notice" -> Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 7.dp)) { Linked(desk, it.body, size = 13) }
        "paid", "member" -> {
            val member = it.kind == "member"
            val back = if (member) colors.cream else it.color.takeIf { color -> color != Color.Unspecified }?.copy(alpha = 1f) ?: card
            // YouTube picks the colour by the amount, so the words follow whichever reads better on it.
            val tint = if (member || it.color == Color.Unspecified) ink else if (back.luminance() > .183f) Color.Black else Color.White
            Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 6.dp).clip(Corner).background(back).padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(it.photo, it.name, 26.dp, Modifier.padding(end = 9.dp).clip(CircleShape))
                    Label(listOf(it.name, it.amount, time).filter(String::isNotEmpty).joinToString(" · "), size = 13, color = tint, weight = FontWeight.Bold)
                }
                if (it.body.text.isNotEmpty()) Written(desk, it.body, "", tint, tint, 15, Modifier.padding(top = 5.dp))
            }
        }
        else -> Row(Modifier.fillMaxWidth().semantics(true) { }.padding(horizontal = Gutter, vertical = 7.dp)) {
            Avatar(it.photo, it.name, 26.dp, Modifier.clip(CircleShape))
            val role = when (it.role) { "owner" -> " (channel)"; "moderator" -> " (moderator)"; else -> "" } + if (it.verified) " ✓" else ""
            Written(desk, it.body, it.name + role, ink, link, 14.5f, Modifier.weight(1f).padding(start = 10.dp, top = 2.dp), if (it.role == "owner") onSurfaceAccent else muted, time)
        }
    }
}

/** What someone wrote after their name. Its links open the way every link here does. */
@Composable
private fun Written(desk: Desk, words: Words, name: String, color: Color, tint: Color, size: Number, modifier: Modifier, by: Color = color, time: String = "") {
    val faint = muted
    val text = remember(words, name, color, tint, by, time, faint) {
        buildAnnotatedString {
            if (time.isNotEmpty()) withStyle(SpanStyle(color = faint, fontSize = 12.sp)) { append("$time  ") }
            if (name.isNotEmpty()) { withStyle(SpanStyle(color = by, fontWeight = FontWeight.Bold)) { append(name) }; append("  ") }
            val from = length
            append(words.text)
            for ((start, count, to) in words.links) if (start >= 0 && count > 0 && start + count <= words.text.length && to.isNotEmpty())
                addLink(LinkAnnotation.Clickable(to, TextLinkStyles(SpanStyle(color = tint, textDecoration = TextDecoration.Underline))) { desk.follow(to) }, from + start, from + start + count)
        }
    }
    BasicText(text, modifier, TextStyle(color = color, fontSize = size.toFloat().sp, lineHeight = (size.toFloat() * 1.38f).sp, fontFamily = Sans))
}

@Composable
internal fun ChatSheet(desk: Desk) {
    val chat = desk.chat
    SheetTitle("Live chat")
    for ((name, title, detail) in VIEWS) if (name in chat.views) Pick(title, chat.view == name, detail) { desk.sheet = null; chat.choose(name) }
    Line(Glyph.CLOCK, "Show timestamps", on = desk.prefs.chatTimes) { desk.prefs.chatTimes = !desk.prefs.chatTimes }
}
