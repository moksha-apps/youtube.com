package applet

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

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
    val filters = remember(value) { value?.optJSONArray("filters").objects().filter { it.optString("text").isNotEmpty() } }
    // Progress updates do not change which recommendations belong in this list.
    val rows = remember(related.rows, channelOnly, channel, desk.prefs.shorts) {
        when {
            channelOnly && channel.isNotBlank() -> related.rows.filterIsInstance<Video>().filter { it.by.path == channel }
            desk.prefs.shorts -> related.rows
            else -> related.rows.mapNotNull(::withoutShorts)
        }
    }
    val dim = animateFloatAsState(if (related.wanted.isEmpty()) 1f else .4f, Motion.quick(), label = "waiting suggestions")
    LaunchedEffect(player.id) {
        snapshotFlow { (desk.watches(related.key) && state.layoutInfo.let { (it.totalItemsCount > 3 || related.rows.isEmpty()) && (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - 5 } && !channelOnly && related.wanted.isEmpty() && related.ready) to related.answers }
            .collect { (near) -> if (near) desk.around.ask(related, "moreRelated", args("id" to player.id)) }
    }
    // The website brings the first of them by itself. When it does not, the shapes end in a way to ask for them.
    LaunchedEffect(player.id, desk.following, related.known, related.loading, related.problem) {
        if (!desk.following || related.known || related.loading || related.problem.isNotEmpty()) return@LaunchedEffect
        delay(20_000)
        related.problem = "failed"
    }
    // Not every video is everybody's. Whether this one is cannot be told, so all of it waits for the account.
    val hidden = !desk.following
    Column(modifier.fillMaxSize().background(paper).pointerInput(Unit) { detectTapGestures { } }) {
        Spacer(Modifier.fillMaxWidth().height(px(frame.top)).background(Night.page))
        Spacer(Modifier.fillMaxWidth().height(px(rest.height)).background(Color.Black))
        if (player.advert) Spacer(Modifier.height(px(frame.beside)))
        PlayerStuck(desk)
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.TopCenter) {
            if (!hidden && desk.prefs.ambient && player.spread && !player.fills && player.panel == Panel.NONE) {
                player.seed?.takeIf { it.id == player.id && it.image.isNotEmpty() }?.let { video ->
                    key(desk, video.id, video.image) { Ambient(desk.images, video.image) }
                }
            }
            Veil(hidden, lines = true) { Box(Modifier.fillMaxSize().inert(player.panel != Panel.NONE), Alignment.TopCenter) { LazyColumn(Modifier.widthIn(max = 840.dp).fillMaxSize(), state, PaddingValues(bottom = px(frame.bottom) + 16.dp)) {
                item("title") { Head(desk, value) }
                item("owner") { Owner(desk, value) }
                item("broadcast") { key(player.id) { BroadcastStatus(desk) } }
                item("buttons") { Buttons(desk, value) }
                item("talk") { Talk(desk, value) }
                if (player.queue.isNotEmpty()) item("queue") { QueueCard(desk) }
                if (player.activeList != null) item("list") { PlaylistBlock(desk) }
                if (related.known && (filters.isNotEmpty() || channel.isNotBlank())) item("source") {
                    val name = value?.optJSONObject("owner")?.let(Read::owner)?.name.orEmpty()
                    val from = "From ${name.ifEmpty { "this channel" }}"
                    // The website's filters come first. One of its own for this channel is better than the loaded rows.
                    val own = filters.map { it.optString("text") }
                    val here = channel.isNotBlank() && own.none { it.equals(from, true) }
                    val on = related.wanted.ifEmpty { if (channelOnly) from else filters.firstOrNull { it.optBoolean("on") }?.optString("text") ?: if (own.isEmpty()) "All" else "" }
                    val names = own.ifEmpty { listOf("All") } + if (here) listOf(from) else emptyList()
                    Chips(names.map { it to (it == on) }) { at ->
                        val leaves = channelOnly
                        channelOnly = here && at == names.lastIndex
                        val text = names[at]
                        if (!channelOnly && own.isNotEmpty() && !(leaves && filters[at].optBoolean("on"))) desk.beside(player.id, text, value?.optString("rail").orEmpty())
                    }
                }
                if (channelOnly && rows.isEmpty()) item("none") { Label("Nothing more from this channel in these suggestions.", Modifier.padding(Gutter), 14, muted) }
                items(rows, { it.key }, { it::class }) { CompositionLocalProvider(LocalFrom provides from) { Box(Modifier.graphicsLayer { alpha = dim.value }) { Row(desk, it, true) } } }
                if (!related.known && related.problem.isEmpty()) item("bones") { RowBones(5) }
                else if (related.problem.isNotEmpty()) item("problem") { Problem(desk, null, related.problem, false) { desk.around.again(related, "moreRelated", args("id" to player.id)) } }
                else if (related.more && channelOnly && !related.loading) item("load") {
                    Action("Load more suggestions", Modifier.padding(Gutter), Tone.PLAIN) { related.anew(); desk.around.ask(related, "moreRelated", args("id" to player.id)) }
                }
                else if (related.more) item("more") { Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) { Spinner() } }
            } } }
            val still = LocalReducedMotion.current
            AnimatedContent(player.panel, transitionSpec = {
                if (still) EnterTransition.None togetherWith ExitTransition.None using null
                else slideInVertically(Motion.sheet()) { it / 3 } + fadeIn(Motion.quick()) togetherWith
                    slideOutVertically(Motion.sheetOut()) { it / 3 } + fadeOut(Motion.quickOut()) using null
            }, label = "panel") { panel ->
                if (panel != Panel.NONE) Veil(hidden, Modifier.inert(panel != player.panel).widthIn(max = 840.dp).fillMaxSize().background(paper), lines = true) { Column(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
                    when (panel) {
                        Panel.TRANSCRIPT -> Transcript(desk)
                        Panel.CHAT -> LiveChat(desk) { player.panel = Panel.NONE }
                        else -> Comments(desk, Modifier.fillMaxSize()) { player.thread = null; player.panel = Panel.NONE }
                    }
                } }
            }
        }
    }
}

/** Sample the poster once, without reading video frames or asking for a new image. */
@Composable
private fun Ambient(images: Images, url: String) {
    val tint by produceState(Color.Transparent) {
        val poster = images.ready(url, 720) ?: images.ready(url, 384) ?: images.ready(url, 480)
            ?: images.ready(url, 256) ?: return@produceState
        // A hardware image may need a software copy. Skip unusually tall posters.
        if (poster.height > 1024) return@produceState
        value = withContext(Dispatchers.Default) {
            val row = IntArray(poster.width)
            try {
                poster.readPixels(row, startY = poster.height / 2, height = 1)
            } catch (_: IllegalStateException) {
                return@withContext Color.Transparent
            }
            fun mean(shift: Int) = row.sumOf { (it ushr shift) and 255 } / row.size
            Color(mean(16), mean(8), mean(0))
        }
    }
    val strength = if (colors.dark) .14f else .09f
    val opacity = animateFloatAsState(if (tint == Color.Transparent) 0f else strength,
        if (LocalReducedMotion.current) androidx.compose.animation.core.snap() else Motion.quick(), label = "poster tint")
    Spacer(Modifier.fillMaxWidth().height(108.dp).graphicsLayer { alpha = opacity.value }
        .background(Brush.verticalGradient(listOf(tint, tint.copy(alpha = 0f)))))
}

/** The title and what is known at a glance. The rest is in the description. */
@Composable
private fun Head(desk: Desk, value: JSONObject?) = Column(Modifier.fillMaxWidth().clickable(enabled = value != null, onClickLabel = "Show the description") { desk.sheet = Sheets.About }
    .padding(start = Gutter, end = Gutter, top = 13.dp, bottom = 8.dp)) {
    val player = desk.player
    val title = value?.optString("title").orEmpty().ifEmpty { player.title }
    if (title.isEmpty()) Loading { Bone(.95f, size = 18); Bone(.6f, size = 18) } else Label(title, Modifier.semantics { heading() }, 18, colors.title, FontWeight.Bold, roomy(3))
    val facts = if (value == null) player.seed?.facts.orEmpty() else listOf(value.optString("views"), value.optString("age")).filter(String::isNotEmpty).joinToString(" · ")
    Row(Modifier.padding(top = 5.dp)) {
        Label(facts.ifEmpty { " " }, Modifier.weight(1f, false), 13, muted, lines = roomy(1))
        if (value != null) Label("more", Modifier.padding(start = if (facts.isEmpty()) 0.dp else 6.dp), 13, link, FontWeight.Bold, 1)
    }
}

@Composable
private fun Owner(desk: Desk, value: JSONObject?) = Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 6.dp)) {
    val told = value?.optJSONObject("owner")
    val who = told?.let(Read::owner) ?: desk.player.seed?.by ?: Who(desk.player.by, "", "")
    val follow: @Composable (Modifier) -> Unit = { if (told != null && who.id.isNotEmpty()) Follow(desk, who.id, desk.follows(told, desk.provenHere), value.optLong("at"), it, name = who.name) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Row(Modifier.weight(1f).clip(Corner).clickable(enabled = who.path.isNotEmpty(), role = Role.Button) { desk.follow(who.path, who.name) }, verticalAlignment = Alignment.CenterVertically) {
        if (who.name.isNotEmpty() || who.avatar.isNotEmpty()) Avatar(who.avatar, who.name, 40.dp)
        Column(Modifier.padding(horizontal = 12.dp)) {
            Label(who.name, size = 15, color = colors.title, weight = FontWeight.Bold, lines = roomy(1))
            val count = told?.optString("subscribers").orEmpty()
            if (count.isNotEmpty()) Label(count, size = 12.5f, color = muted, lines = roomy(1))
        }
    }
    if (!large) follow(Modifier)
    }
    if (large) follow(Modifier.fillMaxWidth().padding(top = 8.dp))
}

@Composable
private fun Buttons(desk: Desk, value: JSONObject?) {
    val player = desk.player
    val id = player.id
    LazyRow(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        item("votes") { Votes(desk, value) }
        item("share") { Pill(Glyph.SHARE, "Share") { if (player.id == id) desk.shareHere() } }
        desk.watchSource?.takeIf { (video, source) ->
            video.id == id && !desk.live.guest && desk.provenHere &&
                (source.path == Actions.WATCH_LATER || video.acts.any { it.first == "later" })
        }?.let { (video, source) ->
            item("later") {
                val remove = source.path == Actions.WATCH_LATER
                val change = remember(video, remove) { desk.actions.laterChange(video, remove) }
                val pending = desk.actions.pending(change.key)
                val done = desk.actions.now(change.key, "", 0) == change.to
                val label = when {
                    pending -> if (remove) "Removing…" else "Saving…"
                    done -> if (remove) "Removed" else "Saved to Watch later"
                    desk.actions.unsettled(change).isNotEmpty() -> "Check Watch later"
                    else -> change.title
                }
                Pill(if (done) Glyph.CHECK else Glyph.CLOCK, label, !desk.actions.busy && !(done && remove)) {
                    if (player.id == id && desk.watchSource?.first === video) {
                        if (done) desk.actions.save(id, player.title) else desk.actions.later(change, source)
                    }
                }
            }
        }
        item("save") { Pill(Glyph.SAVE, "Save to playlist", value != null && desk.following) {
            desk.actions.save(id, player.title)
        } }
        if (!desk.live.guest) item("report") { Pill(Glyph.FLAG, "Report on YouTube") { desk.app.website(player.path, "Report") } }
        item("site") { Pill(Glyph.WEB, "Original page") { desk.app.website(player.path, player.title.ifEmpty { "Video" }) } }
    }
}

/** Shares the open video, with the moment it is at when it has one. */
private fun Desk.shareHere() {
    if (!following) return
    val now = player.now
    val position = now.time().toLong().coerceAtLeast(0)
    val duration = now.duration.takeIf { it.isFinite() && it >= 1 }?.toLong() ?: 0L
    val start = if (duration > 0) position.coerceAtMost(duration - 1) else position
    val image = player.seed?.takeIf { it.id == player.id }?.image.orEmpty()
    sheet = if (now.id != player.id || now.live || now.ad) Sheets.Share(player.id, player.title, image = image)
        else Sheets.Share(player.id, player.title, start, duration, image = image)
}

/** Like and Dislike in one frame. */
@Composable
private fun Votes(desk: Desk, value: JSONObject?) {
    val id = desk.player.id
    val told = if (value == null) null else desk.vote(value)
    // A rating that is not known is shown as none, but it cannot be pressed.
    val vote = if (told == null) "none" else desk.actions.now("like $id", told, value!!.optLong("at"))
    val pending = desk.actions.pending("like $id")
    val quiet = if (told == null || pending) colors.onDisabled else ink
    Row(Modifier.height(44.dp).clip(Corner).background(card).border(1.dp, colors.edge, Corner), verticalAlignment = Alignment.CenterVertically) {
        val liked = vote == "like"
        val tint = if (liked) onSurfaceAccent else quiet
        Row(Modifier.fillMaxHeight().clickable(enabled = told != null && !pending, role = Role.Button) { if (told != null) desk.actions.like(id, vote, if (liked) "none" else "like") }
            .semantics(true) { contentDescription = "Like"; selected = liked }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Glyph.LIKE, Modifier.pop(liked), tint, 19.dp, if (liked) tint else Color.Transparent)
            val count = value?.optString(if (liked) "likedCount" else "neutralCount").orEmpty()
                .ifEmpty { if (told == vote) value?.optString("likes").orEmpty() else "" }
            Rolling(if (pending) "Saving…" else count.ifEmpty { "Like" }, Modifier.padding(start = 8.dp), 14f, tint, FontWeight.Bold)
        }
        Spacer(Modifier.width(1.dp).height(24.dp).background(line))
        val disliked = vote == "dislike"
        Box(Modifier.fillMaxHeight().width(48.dp).clickable(enabled = told != null && !pending, role = Role.Button) { if (told != null) desk.actions.like(id, vote, if (disliked) "none" else "dislike") }
            .semantics { contentDescription = "Dislike"; selected = disliked }, Alignment.Center) { Icon(Glyph.DISLIKE, Modifier.pop(disliked), if (disliked) onSurfaceAccent else quiet, 19.dp, if (disliked) onSurfaceAccent else Color.Transparent) }
    }
}

@Composable
private fun Pill(glyph: Glyph, text: String, enabled: Boolean = true, press: () -> Unit) =
    Row(Modifier.height(44.dp).clip(Corner).background(card).border(1.dp, colors.edge, Corner).clickable(enabled = enabled, role = Role.Button, onClick = press).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        val tint = if (enabled) ink else colors.onDisabled
        Icon(glyph, color = tint, size = 18.dp)
        Label(text, Modifier.padding(start = 8.dp), 14, tint, FontWeight.Medium, 1)
    }

@Composable
private fun Talk(desk: Desk, value: JSONObject?) = Column {
    if (value?.optBoolean("chat") == true && desk.player.now.let { it.live || it.broadcast?.status == "waiting" }) TalkCard(if (desk.player.now.live) "Live chat" else "Chat while you wait", "", "Read what people say now") { desk.player.panel = Panel.CHAT }
    val closed = value?.optString("closed").orEmpty()
    if (closed.isNotEmpty()) Label(closed, Modifier.padding(horizontal = Gutter, vertical = 12.dp), 13, muted)
    else if (value?.optBoolean("comments") == true) TalkCard("Comments", value.optString("commentCount"), value.optString("remark")) { desk.player.panel = Panel.COMMENTS }
}

@Composable
private fun TalkCard(name: String, count: String, remark: String, press: () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 6.dp).clip(Corner).background(card).border(1.dp, colors.edge, Corner)
        .clickable(role = Role.Button, onClick = press).padding(14.dp, 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(name, size = 14, color = colors.title, weight = FontWeight.Bold)
            if (count.isNotEmpty()) Label(count, Modifier.padding(start = 6.dp), 14, muted)
        }
        if (remark.isNotEmpty()) Label(remark, Modifier.padding(top = 6.dp), 14, colors.body, lines = roomy(2))
    }
