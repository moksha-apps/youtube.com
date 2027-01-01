package applet

import androidx.compose.animation.animateContentSize
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

/** Text whose links open here when this applet can show them. */
@Composable
fun Linked(desk: Desk, words: Words, modifier: Modifier = Modifier, size: Int = 14, lines: Int = Int.MAX_VALUE, video: String = "", current: () -> Boolean = { true }) {
    val tint = link
    val text = remember(desk, words, tint, video, current) {
        buildAnnotatedString {
            append(words.text)
            for ((start, length, to) in words.links) {
                if (!words.containsLink(start, length) || to.isEmpty() || video.isEmpty() && to.startsWith("#")) continue
                addLink(LinkAnnotation.Clickable(to, TextLinkStyles(SpanStyle(color = tint))) {
                    if (current()) desk.followText(video, to)
                }, start, start + length)
            }
        }
    }
    BasicText(text, modifier, TextStyle(color = ink, fontSize = size.sp, lineHeight = (size * 1.42f).sp, fontFamily = Sans), maxLines = lines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

internal data class PostLink(val label: String, val path: String)

// Shelves use the position as a row key. Only the post's own ID identifies the discussion.
internal fun Post.discussion(privateViewing: Boolean): PostLink? {
    if (privateViewing || !id.matches(Regex("[a-zA-Z0-9_-]{1,256}"))) return null
    return PostLink(if (poll.isEmpty()) "View discussion on YouTube" else "View poll on YouTube", "/post/$id")
}

/** What only members may read shows while the account is proven, like everything else that is the account's. */
@Composable
fun PostCard(desk: Desk, post: Post) = Veil(!post.open && !desk.live.guest && !LocalProven.current, Modifier.fillMaxWidth()) { PostBody(desk, post) }

@Composable
private fun PostBody(desk: Desk, post: Post) = Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clip(Corner).background(card).border(1.dp, colors.edge, Corner).padding(bottom = 6.dp)) {
    val discussion = post.discussion(desk.live.person.privateViewing)
    val open = discussion?.let { { desk.open(Place.Page(it.path, "Post")) } }
    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(enabled = post.by.path.isNotEmpty(), role = Role.Button) { desk.follow(post.by.path, post.by.name) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(post.by.avatar, post.by.name, 38.dp)
            Column(Modifier.padding(start = 11.dp)) {
                Label(post.by.name, size = 14.5f, color = colors.title, weight = FontWeight.Bold, lines = roomy(1))
                Label(post.age + if (post.members) " · Members only" else "", size = 12.5f, color = muted)
            }
        }
        IconButton(Glyph.MORE, "More about this post", color = muted, size = 20.dp) { desk.sheet = Sheets.PostMenu(post) }
    }
    var all by remember(post.id) { mutableStateOf(false) }
    if (post.body.text.isNotEmpty()) Linked(desk, post.body, Modifier.animateContentSize(Motion.quick()).clickable { all = !all }.padding(horizontal = 14.dp, vertical = 4.dp), 15, if (all) Int.MAX_VALUE else 6)
    // A picture opens what the line under it opens. Without its own address the post has nothing more to show.
    val seen = if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Open the post", onClick = open).semantics { contentDescription = "Picture in this post" }
    if (post.images.size == 1) Picture(post.images[0], 1080, Modifier.fillMaxWidth().padding(top = 8.dp).aspectRatio(1f).then(seen), fit = true)
    else if (post.images.isNotEmpty()) LazyRow(Modifier.padding(top = 8.dp), contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(post.images) { Picture(it, 720, Modifier.size(260.dp).clip(Corner).then(seen), Corner) } }
    if (post.poll.isNotEmpty()) Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) { for (choice in post.poll) Answer(choice, open) }
    post.video?.let { VideoRow(desk, it) }
    // The post opens here with its comments. Reactions wait on YouTube's own page.
    FlowRow(Modifier.fillMaxWidth().then(if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "View comments", onClick = open)).padding(horizontal = 6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Fact(Glyph.LIKE, post.likes, "likes", LocalProven.current && post.vote == "like")
        Fact(Glyph.DISLIKE, "", "", LocalProven.current && post.vote == "dislike")
        if (post.comments.isNotEmpty()) Fact(Glyph.COMMENT, post.comments, "comments")
        if (post.total.isNotEmpty()) Label(post.total, Modifier.padding(horizontal = 8.dp), 12.5f, muted)
    }
}

/** A post at the top of its own page, with all of its words. */
@Composable
internal fun PostWhole(desk: Desk, post: Post) = Column(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().clickable(enabled = post.by.path.isNotEmpty(), role = Role.Button) { desk.follow(post.by.path, post.by.name) }.padding(horizontal = Gutter, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(post.by.avatar, post.by.name, 38.dp)
        Column(Modifier.padding(start = 11.dp)) {
            Label(post.by.name, size = 14.5f, color = colors.title, weight = FontWeight.Bold, lines = roomy(1))
            Label(post.age + if (post.members) " · Members only" else "", size = 12.5f, color = muted)
        }
    }
    if (post.body.text.isNotEmpty()) Linked(desk, post.body, Modifier.padding(horizontal = Gutter, vertical = 4.dp), 15)
    if (post.images.size == 1) Picture(post.images[0], 1080, Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp).aspectRatio(1f), Corner, fit = true)
    else if (post.images.isNotEmpty()) LazyRow(Modifier.padding(vertical = 8.dp), contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(post.images) { Picture(it, 720, Modifier.size(260.dp), Corner) } }
    val discussion = post.discussion(desk.live.person.privateViewing)
    val original = discussion?.let { { desk.app.website(it.path, it.label) } }
    if (post.poll.isNotEmpty()) Column(Modifier.padding(horizontal = Gutter, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
        for (choice in post.poll) Answer(choice, null)
        if (original != null) Action(if (LocalProven.current && post.poll.any { it.chosen }) "View poll on YouTube" else "Vote on YouTube",
            tone = Tone.PLAIN, icon = Glyph.WEB, small = true, action = original)
    }
    post.video?.let { VideoRow(desk, it) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(Corner).then(if (original == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Like or dislike on YouTube", onClick = original))) {
            Fact(Glyph.LIKE, post.likes, "likes", LocalProven.current && post.vote == "like")
            Fact(Glyph.DISLIKE, "", "", LocalProven.current && post.vote == "dislike")
        }
        if (discussion != null) Action("Share", tone = Tone.PLAIN, icon = Glyph.SHARE, small = true) { desk.send("https://www.youtube.com${discussion.path}", "Post by ${post.by.name}") }
    }
    Divider()
}

/** One answer of a poll. Its share fills the box from the start edge. */
@Composable
private fun Answer(choice: Choice, open: (() -> Unit)?) {
    val share = choice.share.filter { it.isDigit() || it == '.' }.toFloatOrNull()?.div(100f)?.coerceIn(0f, 1f) ?: 0f
    val fill = surface
    val chosen = choice.chosen && LocalProven.current
    Row(Modifier.fillMaxWidth().clip(Corner).background(paper).drawBehind { drawRect(fill, size = Size(size.width * share, size.height)) }
        .border(1.dp, if (chosen) accent else colors.edge, Corner).then(if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Open poll and comments", onClick = open))
        .semantics(mergeDescendants = true) { if (chosen) selected = true }
        .heightIn(min = 44.dp).padding(horizontal = 13.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (choice.image.isNotEmpty()) Picture(choice.image, 160, Modifier.padding(end = 10.dp).size(56.dp), Corner)
        Label(choice.text, Modifier.weight(1f), 14, weight = if (chosen) FontWeight.Bold else FontWeight.Normal)
        if (choice.share.isNotEmpty()) Label(choice.share, Modifier.padding(start = 8.dp), 13, weight = if (chosen) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun Fact(glyph: Glyph, text: String, name: String, on: Boolean = false) = Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 8.dp).semantics(mergeDescendants = true) { if (name.isNotEmpty()) contentDescription = "$text $name" }, verticalAlignment = Alignment.CenterVertically) {
    Icon(glyph, color = if (on) onSurfaceAccent else muted, size = 18.dp)
    if (text.isNotEmpty()) Label(text, Modifier.padding(start = 6.dp), 13, if (on) onSurfaceAccent else muted)
}
