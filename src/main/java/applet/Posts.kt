package applet

import androidx.compose.animation.animateContentSize
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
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
fun Linked(desk: Desk, words: Words, modifier: Modifier = Modifier, size: Int = 14, lines: Int = Int.MAX_VALUE) {
    val tint = link
    val text = remember(words, tint) {
        buildAnnotatedString {
            append(words.text)
            for ((start, length, to) in words.links) if (start >= 0 && length > 0 && start + length <= words.text.length && to.isNotEmpty())
                addLink(LinkAnnotation.Clickable(to, TextLinkStyles(SpanStyle(color = tint))) { Regex("^#(\\d+)$").find(to)?.let { desk.player.seek(it.groupValues[1].toDouble()) } ?: desk.follow(to) }, start, start + length)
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

@Composable
fun PostCard(desk: Desk, post: Post) = Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clip(Corner).background(card).border(1.dp, colors.edge, Corner).padding(bottom = 6.dp)) {
    val discussion = post.discussion(desk.live.person.privateViewing)
    val open = { discussion?.let { desk.app.website(it.path, it.label) } ?: Unit }
    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(role = Role.Button) { desk.follow(post.by.path, post.by.name) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(post.by.avatar, post.by.name, 38.dp)
            Column(Modifier.padding(start = 11.dp)) {
                Label(post.by.name, size = 14.5f, color = colors.title, weight = FontWeight.Bold, lines = 1)
                Label(post.age + if (post.members) " · Members only" else "", size = 12.5f, color = muted)
            }
        }
        IconButton(Glyph.MORE, "More about this post", color = muted, size = 20.dp) { desk.sheet = Sheets.PostMenu(post) }
    }
    var all by remember { mutableStateOf(false) }
    if (post.body.text.isNotEmpty()) Linked(desk, post.body, Modifier.animateContentSize(Motion.quick()).clickable { all = !all }.padding(horizontal = 14.dp, vertical = 4.dp), 15, if (all) Int.MAX_VALUE else 6)
    if (post.images.size == 1) Picture(post.images[0], 1080, Modifier.fillMaxWidth().padding(top = 8.dp).aspectRatio(1f), fit = true)
    else if (post.images.isNotEmpty()) LazyRow(Modifier.padding(top = 8.dp), contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(post.images) { Picture(it, 720, Modifier.size(260.dp), Corner) } }
    if (post.poll.isNotEmpty()) Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) { for (choice in post.poll) Answer(choice, if (discussion == null) null else open) }
    post.video?.let { VideoRow(desk, it) }
    // Reactions and votes belong to the post's own page, so the whole line leads there.
    FlowRow(Modifier.fillMaxWidth().then(if (discussion == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = discussion.label, onClick = open)).padding(horizontal = 6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Fact(Glyph.LIKE, post.likes, "likes", post.vote == "like")
        Fact(Glyph.DISLIKE, "", "", post.vote == "dislike")
        if (post.comments.isNotEmpty()) Fact(Glyph.COMMENT, post.comments, "comments")
        if (post.total.isNotEmpty()) Label(post.total, Modifier.padding(horizontal = 8.dp), 12.5f, muted)
    }
}

/** One answer of a poll. Its share fills the box from the start edge. */
@Composable
private fun Answer(choice: Choice, open: (() -> Unit)?) {
    val share = choice.share.filter { it.isDigit() || it == '.' }.toFloatOrNull()?.div(100f)?.coerceIn(0f, 1f) ?: 0f
    val fill = surface
    Row(Modifier.fillMaxWidth().clip(Corner).background(paper).drawBehind { drawRect(fill, size = Size(size.width * share, size.height)) }
        .border(1.dp, if (choice.chosen) accent else colors.edge, Corner).then(if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Vote on YouTube", onClick = open))
        .heightIn(min = 44.dp).padding(horizontal = 13.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (choice.image.isNotEmpty()) Picture(choice.image, 160, Modifier.padding(end = 10.dp).size(56.dp), Corner)
        Label(choice.text, Modifier.weight(1f), 14, weight = if (choice.chosen) FontWeight.Bold else FontWeight.Normal)
        if (choice.share.isNotEmpty()) Label(choice.share, Modifier.padding(start = 8.dp), 13, weight = if (choice.chosen) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun Fact(glyph: Glyph, text: String, name: String, on: Boolean = false) = Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 8.dp).semantics(mergeDescendants = true) { if (name.isNotEmpty()) contentDescription = "$text $name" }, verticalAlignment = Alignment.CenterVertically) {
    Icon(glyph, color = if (on) onSurfaceAccent else muted, size = 18.dp)
    if (text.isNotEmpty()) Label(text, Modifier.padding(start = 6.dp), 13, if (on) onSurfaceAccent else muted)
}
