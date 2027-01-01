package applet

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

// What people wrote under the open video. The same list serves the watch page and the sheet over a Short.

/** The name of what covers the page under the picture, and the way out of it. */
@Composable
internal fun PanelHead(title: String, back: (() -> Unit)? = null, more: @Composable RowScope.() -> Unit = {}, close: () -> Unit) = Column {
    Row(Modifier.fillMaxWidth().heightIn(min = TopHeight).padding(start = if (back == null) Gutter else 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) IconButton(Glyph.BACK, "Back", action = back)
        Label(title, Modifier.weight(1f).semantics { heading() }, 18, colors.title, FontWeight.Bold, 1)
        more()
        IconButton(Glyph.CLOSE, "Close", action = close)
    }
    Divider()
}

/** The comments, and the replies to one of them, which slide over the list and leave it where it was. */
@Composable
internal fun Comments(desk: Desk, modifier: Modifier, close: () -> Unit) {
    val player = desk.player
    val id = player.id
    val list = remember(desk, id) { desk.around.list("comments:$id") }
    val state = list.discussion.position
    val still = LocalReducedMotion.current
    AnimatedContent(player.thread, modifier, transitionSpec = {
        val deeper = targetState != null
        if (still) EnterTransition.None togetherWith ExitTransition.None using null
        else (slideInHorizontally(if (deeper) Motion.page() else Motion.pageOut()) { if (deeper) it / 4 else -it / 12 } + fadeIn(Motion.quick()) togetherWith
            slideOutHorizontally(if (deeper) Motion.page() else Motion.pageOut()) { if (deeper) -it / 12 else it / 4 } + fadeOut(Motion.quickOut())) using null
    }, contentKey = { it?.key }, label = "thread") { thread ->
        Column(Modifier.fillMaxSize().inert(thread?.key != player.thread?.key)) {
            if (thread != null) Replies(desk, thread, close) else Everything(desk, id, list, state, close)
        }
    }
}

@Composable
private fun ColumnScope.Everything(desk: Desk, id: String, list: Listing, state: LazyListState, close: () -> Unit) {
    val player = desk.player
    val closed = player.about.value?.optString("closed").orEmpty()
    val header = remember(desk, id) { desk.around.info("comments:$id") }.value
    val held by desk.live.playing.held.collectAsState()
    val watched by remember(list) { derivedStateOf { desk.watches(list.key) } }
    val view = list.discussion
    val selection = view.selection
    val order = selection.order
    val source = list.rows
    val revision = list.answers
    val main = desk.live.main.now
    val playing = desk.live.playing.now
    LaunchedEffect(selection, revision, watched, main, playing) {
        if (!watched || selection.ranked?.revision == revision) return@LaunchedEffect
        val ranked = withContext(Dispatchers.Default) { selection.rank(source, revision) }
        if (desk.app.desk === desk && desk.watches(list.key) && desk.live.main.now === main &&
            desk.live.playing.now === playing && view.selection === selection && list.rows === source)
            selection.accept(ranked, list.answers)
    }
    val ready = selection.ready(revision)
    val rows = remember(selection, source, selection.ranked) { selection.rows(source) }
    val local = selection.ranked?.local.orEmpty()
    val link = player.commentLink?.takeIf { it.video == id }
    val at = remember(link, rows) { if (link == null) -1 else rows.indexOfFirst { it is Comment && it.key == link.comment } }
    LaunchedEffect(link, at, watched, ready) {
        if (link == null || link.placed || !watched || !ready || at < 0 || player.thread != null) return@LaunchedEffect
        state.scrollToItem(at)
        link.placed = true
    }
    var live by remember(list, held) { mutableStateOf<org.json.JSONObject?>(null) }
    LaunchedEffect(list, held, watched, list.known, view.changing) {
        if (!watched || !list.known || view.changing || closed.isNotEmpty()) return@LaunchedEffect
        val result = withTimeoutOrNull(3_000) { desk.around.tell("commentTools", args("id" to id)) }
        if (watched && held == desk.live.playing.now && player.id == id) live = result
    }
    val sorts = remember(header, live) { live.orders().ifEmpty { header.orders() } }
    LaunchedEffect(list, held, watched) { if (watched && closed.isEmpty() && !list.known) desk.around.ask(list, "comments", args("id" to id)) }
    LaunchedEffect(list) {
        snapshotFlow { (desk.watches(list.key) && view.order == SUPPLIED && !view.changing && list.ready && state.layoutInfo.let { (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - 6 }) to list.answers }
            .collect { (near) -> if (near) desk.around.ask(list, "moreComments", args("id" to id)) }
    }
    PanelHead("Comments", more = {
        if (closed.isEmpty() && (order != SUPPLIED || sorts.isNotEmpty() || local.isNotEmpty())) IconButton(Glyph.SORT, "Sort by", enabled = !view.changing) {
            desk.sortComments(id, list, sorts, local)
        }
    }, close = close)
    if (view.changing || !ready) Working(true)
    if (order != SUPPLIED) Label("$order · loaded comments only", Modifier.padding(horizontal = Gutter, vertical = 6.dp), 13, muted)
    if (closed.isNotEmpty()) return Blank("Comments are turned off", closed.takeUnless { it.startsWith("Comments are turned off", true) } ?: "The channel has closed comments on this video.", Art.STILL)
    if (!ready && rows.isEmpty() && source.isNotEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { Spinner() }
        return WriteBar(desk, id, null)
    }
    if (ready && link != null && at < 0 && list.known && list.problem.isEmpty() && !desk.live.person.privateViewing)
        Note("The linked comment isn’t in the loaded discussion.") {
            Action("Open on YouTube", tone = Tone.PLAIN, small = true) {
                if (desk.following && player.id == id && player.commentLink === link) desk.app.website(player.path, "Comment")
            }
        }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state, PaddingValues(vertical = 4.dp)) {
        items(rows, { it.key }) {
            if (it is Comment) {
                if (it.key == link?.comment) Label("Highlighted comment", Modifier.padding(start = Gutter, top = 8.dp), 13, colors.error, FontWeight.Bold)
                fun current() = desk.app.desk === desk && desk.watches(list.key) && player.thread == null &&
                    view.selection === selection && it in list.rows
                CommentRow(desk, it, video = id, current = ::current) { if (current()) player.thread = it }
            }
        }
        if (list.problem.isEmpty() && (!list.known || list.rows.isEmpty() && list.more)) item("bones") { CommentBones() }
        else if (list.problem.isNotEmpty()) item("problem") { Problem(desk, null, list.problem, list.rows.isEmpty(), { if (player.id == id) desk.app.website(player.path, "Comments") }) { desk.around.again(list, if (list.rows.isEmpty()) "comments" else "moreComments", args("id" to id)) } }
        else if (list.rows.isEmpty()) item("empty") { Blank("No comments yet", "Say something about the video.", Art.BLOOM) }
        else if (list.more) item("more") {
            if (order != SUPPLIED && !list.loading) Action("Show more comments", Modifier.padding(Gutter), Tone.PLAIN, icon = Glyph.DOWN) {
                if (desk.watches(list.key) && list.ready) desk.around.ask(list, "moreComments", args("id" to id))
            } else Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) { Spinner() }
        }
        else if (list.full) item("full") { Full(list) { desk.app.website(desk.player.path, "Comments") } }
    }
    SideEffect {
        if (watched && rows.isNotEmpty() && player.thread == null && view.selection === selection && revision == list.answers)
            selection.placed(revision) { state.requestScrollToItem(0) }
    }
    WriteBar(desk, id, null)
}

@Composable
private fun ColumnScope.Replies(desk: Desk, thread: Comment, close: () -> Unit) {
    val video = desk.player.id
    val list = remember(desk, video, thread.key) { desk.around.list("replies:$video:${thread.key}") }
    fun load() {
        if (desk.player.id == video && desk.player.thread?.key == thread.key) desk.around.ask(list, "replies", args("id" to thread.key, "video" to video))
    }
    val watched by remember(list) { derivedStateOf { desk.watches(list.key) } }
    LaunchedEffect(video, thread.key, watched) { if (watched && !list.known) load() }
    PanelHead("Replies", { desk.player.thread = null }) { desk.player.thread = null; close() }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 4.dp)) {
        item("thread") { CommentRow(desk, thread, video = video, whole = true); Divider(Modifier.padding(top = 4.dp)) }
        items(list.rows, { it.key }) { item ->
            if (item is Comment) CommentRow(desk, item, child = true, video = video, thread = thread.key,
                current = { desk.player.id == video && desk.player.thread?.key == thread.key && item in list.rows })
        }
        if (!list.known && list.problem.isEmpty()) item("bones") { CommentBones() }
        else if (list.problem.isNotEmpty()) item("problem") { Problem(desk, null, list.problem, false, { if (desk.player.id == video) desk.app.website(desk.player.path, "Replies") }) { load() } }
        else if (list.rows.isEmpty() && !list.more) item("empty") { Label("No replies yet.", Modifier.padding(horizontal = 56.dp, vertical = 16.dp), color = muted) }
        else if (list.more) item("more") { if (list.loading) Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) { Spinner() } else Action("Show more replies", Modifier.padding(start = 48.dp), Tone.PLAIN, icon = Glyph.DOWN) { load() } }
        else if (list.full) item("full") { Full(list) { desk.app.website(desk.player.path, "Replies") } }
    }
    WriteBar(desk, video, thread)
}

private val handlePath = Regex("/@[\\p{L}\\p{M}\\p{N}_.-]{1,64}")

private fun Comment.replyDraft(video: String, thread: String = key): Sheets.Draft {
    val handle = by.path.takeIf(handlePath::matches)?.removePrefix("/").orEmpty()
    return Sheets.Draft(video, key, by.name, thread, handle)
}

/** Open the draft belonging to this video or reply thread. */
@Composable
private fun WriteBar(desk: Desk, video: String, to: Comment?) {
    if (desk.live.person.privateViewing || commentPath(video) == null) return Spacer(Modifier.height(px(LocalFrame.current.bottom)))
    val guest = desk.live.guest
    val unsaved = !guest && desk.provenHere && desk.drafts.unsaved(video, to?.key.orEmpty())
    Column(Modifier.fillMaxWidth().background(card)) {
        Divider()
        Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 9.dp, bottom = 9.dp + if (desk.player.stage == Stage.SHORTS) 0.dp else px(LocalFrame.current.bottom)), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Face(desk.face, size = 30.dp)
            Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(Corner).background(paper).border(1.dp, colors.edge, Corner).clickable(role = Role.Button) {
                if (desk.player.id != video || to != null && desk.player.thread?.key != to.key) return@clickable
                when { guest -> desk.app.add(); to == null -> desk.sheet = Sheets.Draft(video); else -> desk.sheet = to.replyDraft(video) }
            }.padding(horizontal = 12.dp, vertical = 8.dp), Alignment.CenterStart) { Label(if (guest) "Sign in to comment" else if (unsaved) "Your draft isn't saved. Open it" else if (to == null) "Add a comment" else "Add a reply", color = if (unsaved) colors.error else muted, lines = 1) }
        }
    }
}

@Composable
internal fun CommentRow(desk: Desk, it: Comment, child: Boolean = false, video: String = "", whole: Boolean = child, thread: String = it.key, current: () -> Boolean = { true }, menu: (() -> Unit)? = null, open: (() -> Unit)? = null) = Row(Modifier.fillMaxWidth().padding(start = if (child) 56.dp else Gutter, end = 4.dp, top = 8.dp)) {
    val comment = it
    val reachable = comment.key.isNotEmpty() && commentPath(video, comment.key) != null
    val author = if (it.by.path.isEmpty()) Modifier else Modifier.clickable(role = Role.Button) {
        if (current()) desk.follow(it.by.path, it.by.name)
    }
    Avatar(it.by.avatar, it.by.name, if (child) 26.dp else 34.dp, Modifier.padding(top = 3.dp).clip(if (it.owner) Corner else CircleShape).then(author),
        people = !it.owner, label = if (it.by.path.isEmpty()) "" else "Open ${it.by.name}")
    Column(Modifier.weight(1f).padding(start = 12.dp)) {
        if (it.pinned.isNotEmpty()) Row(Modifier.padding(bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Glyph.PIN, color = muted, size = 13.dp); Label(it.pinned, Modifier.padding(start = 5.dp), 12, muted, lines = 1) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(it.by.name, Modifier.weight(1f, false).then(if (it.owner) Modifier.background(accent, Corner).padding(horizontal = 6.dp, vertical = 1.dp) else Modifier), 13, if (it.owner) onAccent else colors.title, FontWeight.Bold, 1)
            if (it.by.verified) Icon(Glyph.CHECK, Modifier.padding(start = 4.dp).semantics { contentDescription = "Verified" }, muted, 13.dp)
            Label(it.age, Modifier.padding(start = 5.dp), 12.5f, muted, lines = 1)
        }
        var all by remember { mutableStateOf(whole) }
        Linked(desk, it.body, Modifier.fillMaxWidth().clickable(enabled = !all, onClickLabel = "Read all") { all = true }.animateContentSize(Motion.quick()).padding(top = 3.dp), 15, if (all) Int.MAX_VALUE else 5, video = video, current = current)
        Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            val key = "commentVote $video/${comment.key}"
            val initial = it.vote.lowercase().ifEmpty { "none" }
            val vote = if (LocalProven.current) desk.actions.now(key, initial, it.voteAt) else "none"
            val liked = vote == "like"
            val voting = desk.actions.pending(key)
            val offered = reachable && !desk.live.person.privateViewing && (desk.live.guest || comment.canRate)
            val active = offered && !desk.actions.busy && video == desk.player.id
            fun choose(choice: String) {
                if (!current()) return
                if (desk.live.guest) desk.app.add() else desk.actions.rateComment(video, comment.key, vote, choice)
            }
            Row(Modifier.widthIn(min = 62.dp).heightIn(min = 44.dp).clip(Corner)
                .clickable(enabled = active, role = Role.Button) { choose("like") }
                .semantics(mergeDescendants = true) { contentDescription = if (!offered) "${comment.likes.ifEmpty { "0" }} likes" else if (voting) "Saving rating" else if (liked) "Remove comment like" else "Like comment" }, verticalAlignment = Alignment.CenterVertically) {
                Icon(Glyph.LIKE, color = if (liked) onSurfaceAccent else muted, size = 17.dp, fill = if (liked) onSurfaceAccent else androidx.compose.ui.graphics.Color.Transparent)
                Label(if (voting) "…" else if (vote == initial) it.likes else "", Modifier.padding(start = 6.dp), 13, muted)
            }
            if (offered) IconButton(Glyph.DISLIKE,
                if (vote == "dislike") "Remove comment dislike" else "Dislike comment",
                color = if (vote == "dislike") onSurfaceAccent else muted, size = 17.dp, room = 44.dp, enabled = active) { choose("dislike") }
            if (reachable && !desk.live.person.privateViewing) Row(Modifier.heightIn(min = 44.dp).clip(Corner).clickable(role = Role.Button) {
                if (!current()) return@clickable
                if (desk.live.guest) desk.app.add() else if (video == desk.player.id) desk.sheet = comment.replyDraft(video, thread)
            }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Glyph.COMMENT, color = muted, size = 17.dp); Label("Reply", Modifier.padding(start = 6.dp), 13, colors.body, FontWeight.Medium) }
            if (it.hearted) Icon(Glyph.HEART, Modifier.padding(start = 8.dp).semantics { contentDescription = "The channel liked this" }, colors.error, 16.dp, colors.error)
        }
        val replied = reachable && open != null && desk.actions.replied(video, it.key)
        if ((it.replies > 0 || replied) && open != null) Row(Modifier.heightIn(min = 44.dp).clip(Corner).clickable(role = Role.Button, onClick = open).padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Glyph.DOWN, color = link, size = 16.dp)
            Label(if (replied) "View replies" else if (it.replies == 1) "1 reply" else "${it.replies} replies", Modifier.padding(start = 6.dp), 14, link, FontWeight.Bold)
        }
    }
    if (reachable) IconButton(Glyph.MORE, "More about this comment", color = muted, size = 20.dp) { if (current() && desk.player.id == video) desk.sheet = Sheets.CommentOptions(video, comment) }
    else if (menu != null) IconButton(Glyph.MORE, "More about this comment", color = muted, size = 20.dp) { if (current()) menu() }
}

@Composable
private fun CommentBones() = Loading { repeat(6) { Row(Modifier.padding(horizontal = Gutter, vertical = 12.dp)) { BoneShape(34.dp, 34.dp, shape = CircleShape); Column(Modifier.padding(start = 12.dp)) { Bone(.35f, size = 12); Bone(.95f, size = 15); Bone(.6f, size = 15) } } } }

@Composable
internal fun CommentOptions(desk: Desk, options: Sheets.CommentOptions) {
    val comment = options.comment
    val video = options.video
    val path = commentPath(video, comment.key)
    val main by desk.live.main.held.collectAsState()
    val playing by desk.live.playing.held.collectAsState()
    fun current() = desk.app.desk === desk && !desk.app.checking && video == desk.player.id &&
        desk.live.main.held.value?.owner == desk.owner && desk.live.playing.held.value?.owner == desk.owner
    if (path == null || comment.key.isEmpty() || main?.owner != desk.owner || playing?.owner != desk.owner || !current()) {
        SheetTitle("This comment is not available", "Return to this video to try again.")
        return
    }
    fun act(what: () -> Unit) { if (current()) { desk.sheet = null; what() } }
    SheetTitle("Comment by ${comment.by.name}")
    if (comment.body.text.isNotEmpty()) Line(Glyph.COPY, "Copy text") { act { desk.copy("Comment", comment.body.text, "Copied") } }
    if (comment.by.path.isNotEmpty()) Line(Glyph.PERSON, "Go to channel") { act { desk.follow(comment.by.path, comment.by.name) } }
    Line(Glyph.LINK, "Share link") { act { desk.send("https://www.youtube.com$path", "YouTube comment") } }
    if (desk.live.person.privateViewing) return
    Line(Glyph.WEB, if (comment.canRate) "Translate on YouTube" else "Open comment on YouTube",
        if (comment.canRate) "Opens the original page" else "YouTube hasn’t provided rating controls here.") { act { desk.app.website(path, "Comment") } }
    if (comment.mine && !desk.live.guest) Line(Glyph.EDIT, "Edit or delete", "Opens the original page") { act { desk.app.website(path, "Comment") } }
    else Line(Glyph.FLAG, "Report", "Opens YouTube, where you can report it", tint = colors.error) { act { desk.app.website(path, "Comment") } }
}

private const val DRAFT_MAX = 10_000

/** A draft stays on this profile until posting is confirmed or the viewer discards it. */
@Composable
internal fun CommentDraft(desk: Desk, draft: Sheets.Draft) {
    // The field belongs to this one opening and to these two proofs. With any other of them it is a new one, so whatever
    // the keyboard still sends for the old one is lost, also when the same draft is open again.
    val asked = remember { desk.showing?.takeIf { it.sheet === draft } }
    val primary = desk.live.main.now
    val playing = desk.live.playing.now
    val path = commentPath(draft.video, draft.parent)
    if (desk.live.guest || path == null || primary?.owner != desk.owner || playing?.owner != desk.owner ||
        desk.app.checking || desk.player.id != draft.video || desk.app.desk !== desk) {
        SheetTitle("Draft unavailable", "Return to this video with the same account.")
        return
    }
    val scope = rememberCoroutineScope()
    val it = remember(draft.video, draft.parent) { desk.drafts.of(draft.video, draft.parent) }
    var discard by remember(it) { mutableStateOf(false) }
    fun same() = asked != null && desk.showing === asked && desk.live.main.now === primary && desk.live.playing.now === playing &&
        desk.provenHere && desk.player.id == draft.video
    if (!it.ready) return Slow { Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), Alignment.Center) { Spinner() } }
    if (it.shut) {
        if (discard) SheetTitle("Discard this draft?", "Nobody has read what it says. Discarding it can't be undone.")
        else SheetTitle("This draft could not be opened", if (it.failed) "It could not be discarded either. Try again in a moment." else "It is still on this phone. Try again, or discard it to start a new one.")
        return Row(Modifier.padding(Gutter, 10.dp), Arrangement.spacedBy(8.dp)) {
            Action(if (discard) "Keep it" else "Try again", tone = Tone.MAIN) { if (discard) discard = false else scope.launch { it.read() } }
            Action("Discard draft", tone = Tone.DANGER) { if (discard) { if (same()) { discard = false; scope.launch { it.discard() } } } else discard = true }
        }
    }
    // A suggested handle alone must not create a draft or enable posting.
    var suggest by remember(draft) { mutableStateOf(it.text.isEmpty() && draft.handle.isNotEmpty()) }
    val text = if (suggest && it.text.isEmpty()) draft.handle + " " else it.text
    val hasBody = it.text.isNotBlank() && it.text.trim() != draft.handle
    val failed = it.failed
    val reply = draft.parent.isNotEmpty()
    val change = remember(draft) { desk.actions.comment(draft) }
    val pending = desk.actions.pending(change.key)
    val header = remember(draft) { desk.around.info("comments:${draft.video}") }.value
    var setup by remember(draft, primary, playing) { mutableStateOf<Boolean?>(null) }
    var checkForm by remember(draft) { mutableIntStateOf(0) }
    var reading by remember(draft, primary, playing) { mutableStateOf(false) }
    LaunchedEffect(draft, primary, playing, checkForm) {
        if (!same()) return@LaunchedEffect
        reading = true
        val status = withTimeoutOrNull(3_000) { desk.around.tell("postStatus", args("owner" to desk.me, "id" to change.id,
            "video" to draft.video, "parent" to draft.parent, "thread" to draft.thread)) }
        if (same()) {
            setup = if (status?.optBoolean("ready") == true) false else status?.opt("channel") as? Boolean
            reading = false
        }
    }
    val channelNeeded = setup ?: (header?.optBoolean("needsChannel") == true)
    var outcome by remember(draft, primary, playing) { mutableStateOf(if (desk.actions.unsettled(change).isNotEmpty()) Outcome.UNSURE else null) }
    var checking by remember(draft) { mutableStateOf(false) }
    val uncertain = outcome == Outcome.UNSURE
    val confirmed = outcome == Outcome.DONE
    fun check() {
        if (!same() || checking || pending) return
        checking = true
        scope.launch {
            try {
                val result = desk.actions.checkEarlier(change)
                if (same()) outcome = result
            } finally { checking = false }
        }
    }
    LaunchedEffect(draft, primary, playing, pending, desk.actions.receiptRevision) {
        if (!pending && desk.actions.unsettled(change).isNotEmpty()) {
            outcome = Outcome.UNSURE
            check()
        } else if (!pending && outcome == Outcome.UNSURE) outcome = null
    }
    val website = outcome == Outcome.WEBSITE || channelNeeded || outcome == Outcome.CHANNEL
    var long by remember(it) { mutableStateOf(false) }
    fun write(next: String) {
        if (!same() || confirmed || desk.actions.pending(change.key)) return
        long = next.length > DRAFT_MAX
        if (!long) { suggest = false; it.write(next); discard = false }
    }
    fun mine() = same() && desk.app.foreground && !desk.live.website
    // The copy goes out only once the text is safe here, and only if everything still is as it was at the press.
    fun copyAndOpen() { scope.launch {
        if (!mine() || desk.actions.busy || !it.store() || !mine() || desk.actions.busy || !desk.copy("Draft", it.text, "")) return@launch
        desk.sheet = null
        desk.app.website(path, if (reply) "Reply" else "Comment")
    } }
    Row(Modifier.padding(start = Gutter, end = Gutter, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Face(desk.face, size = 28.dp)
        Label(if (reply) "Replying to ${draft.author}" else if (desk.face.name.isEmpty()) "Commenting from your channel" else "Commenting as ${desk.face.name}", Modifier.padding(start = 10.dp).weight(1f), 14, muted, lines = roomy(1))
        IconButton(Glyph.CLOSE, if (reply) "Close reply" else "Close comment", color = muted) {
            if (same()) desk.dismiss()
        }
    }
    Column(Modifier.padding(horizontal = Gutter)) {
        Label(if (reply) "Reply" else "Comment", Modifier.padding(bottom = 6.dp), 13.5f, colors.title, FontWeight.Bold)
        key(primary, playing) { Field(text, ::write, if (reply) "Write a reply" else "Write a comment",
            Modifier.fillMaxWidth().heightIn(max = 216.dp).wished(draft.wish, !it.going), if (reply) "Reply draft" else "Comment draft", enabled = !it.going && !pending && !confirmed && desk.provenHere, lines = 9, high = 88.dp, startAtEnd = true) }
        val hint = when {
            failed -> "This phone couldn’t save the draft. Try saving it before closing the app."
            pending -> "Posting… Your draft stays here until YouTube confirms."
            checking -> "Checking your earlier post…"
            confirmed -> "YouTube confirmed the earlier post. Discard this saved copy before writing another."
            uncertain -> "YouTube didn’t confirm the post. Check the discussion before posting again. Your draft is still here."
            channelNeeded || outcome == Outcome.CHANNEL -> "YouTube needs you to set up your channel first. Your draft stays here."
            website -> "The posting form isn’t available here. Copy your draft and finish on YouTube."
            outcome == Outcome.FAILED -> "Couldn’t post. Your draft is saved."
            it.unkept -> "Saving…"
            !hasBody -> "You need a YouTube channel to post. You can save a draft without one."
            long -> "The last change didn’t fit. A draft holds up to 10,000 characters."
            else -> "Saved on this phone. Posting makes your words public."
        }
        Label(hint, Modifier.padding(vertical = 8.dp), 13, if (failed || long || uncertain || outcome == Outcome.FAILED) colors.error else muted)
        if (uncertain && !pending && !discard) Action(if (checking) "Checking…" else "Check again", enabled = !checking, action = ::check)
        if (discard) {
            Label("Discard this draft?", Modifier.padding(bottom = 8.dp), color = colors.title, weight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Keep") { discard = false }
                Action("Discard", tone = Tone.DANGER) {
                    if (mine() && !desk.actions.pending(change.key)) scope.launch {
                        if (!it.discard()) discard = false else {
                            if (confirmed) desk.actions.finishPost(change)
                            if (desk.showing === asked) desk.returnToDiscussion(draft.video)
                        }
                    }
                }
            }
        } else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            if (failed) IconButton(Glyph.REFRESH, "Try to save the draft again", color = colors.error) { it.save() }
            IconButton(Glyph.CLOCK, "Add the moment you are watching", color = muted, enabled = !pending && !confirmed && !desk.player.now.live && !it.going) { write((text.trimEnd() + " " + clock(desk.player.now.time())).trimStart() + " ") }
            IconButton(Glyph.DELETE, "Discard draft", color = muted, enabled = !pending && (it.text.isNotEmpty() || failed || confirmed)) { discard = true }
            Spacer(Modifier.weight(1f))
            if (!uncertain && !confirmed && !website) {
                Action(if (pending) "Posting…" else if (reply) "Reply" else "Post", tone = Tone.MAIN, icon = Glyph.SEND,
                    enabled = hasBody && !it.going && !desk.actions.busy) {
                    if (mine()) desk.actions.post(draft, text) { result -> outcome = result }
                }
            }
        }
        if (!discard && !pending) {
            if (website && !uncertain && !confirmed) Action(if (reading) "Checking…" else "Check posting form again",
                Modifier.fillMaxWidth(), Tone.PLAIN, enabled = !reading && !desk.actions.busy) {
                if (mine()) { outcome = null; checkForm++ }
            }
            if (uncertain || confirmed) Action("Check on YouTube", Modifier.fillMaxWidth(), Tone.MAIN) {
                if (mine()) desk.actions.visit(change)
            } else if (website && !hasBody) Action("Open on YouTube", Modifier.fillMaxWidth(), Tone.MAIN) {
                if (mine()) desk.actions.visit(change)
            } else if (website) Action("Copy and open YouTube", Modifier.fillMaxWidth(), Tone.MAIN,
                icon = Glyph.COPY, enabled = text.isNotBlank() && !it.going && !desk.actions.busy, action = ::copyAndOpen)
        }
    }
}
