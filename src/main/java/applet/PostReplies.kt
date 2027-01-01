package applet

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** A refreshed post has a new run, so its old discussion cannot answer a new request. */
data class PostThread(val run: String, val parent: String) {
    val key = "postReplies:$run:$parent"
}

private val postCommentId = Regex("[a-zA-Z0-9._-]{1,256}")

@Composable
internal fun PostComment(desk: Desk, page: Place.Page, list: Listing, comment: Comment, child: Boolean = false) {
    fun current() = desk.proven && desk.sees(page) && comment in list.rows
    val replies = page.postThread == null && comment.key.matches(postCommentId) && list.run.isNotEmpty()
    CommentRow(desk, comment, child = child, whole = page.postThread != null, current = ::current,
        menu = { desk.sheet = Sheets.PostCommentMenu(page, comment, list) },
        open = if (!replies) null else ({
            if (current()) desk.open(Place.Page(page.path, "Replies", PostThread(list.run, comment.key)))
        }))
}

@Composable
internal fun PostCommentMenu(desk: Desk, options: Sheets.PostCommentMenu) {
    val comment = options.comment
    fun available() = desk.proven && comment in options.list.rows
    if (!available()) return SheetTitle("This comment is no longer available")
    fun act(action: () -> Unit) {
        if (desk.sheet === options && desk.sees(options.page) && available()) { desk.sheet = null; action() }
    }
    SheetTitle("Comment by ${comment.by.name}")
    if (comment.body.text.isNotBlank()) Line(Glyph.COPY, "Copy text") { act { desk.copy("Comment", comment.body.text, "Copied") } }
    if (comment.by.path.isNotEmpty()) Line(Glyph.PERSON, "Go to channel") { act { desk.follow(comment.by.path, comment.by.name) } }
    if (!desk.live.person.privateViewing) Line(Glyph.WEB, "Open post on YouTube", "Reply or rate the comment there") {
        act { desk.app.website(options.page.path, "Post") }
    }
}

@Composable
internal fun PostReplies(desk: Desk, page: Place.Page, thread: PostThread, post: Listing, room: PaddingValues) {
    val parent = post.rows.firstOrNull { it.key == thread.parent } as? Comment
    if (parent == null || thread.run != post.run) return Blank("This discussion has changed", "Open the replies again from the post.", Art.STILL) {
        Action("Back to post") { desk.leave(page) }
    }
    val list = remember(desk, thread) { desk.feeds.list(thread.key) }
    val active = desk.proven && desk.sees(page)
    fun current() = desk.proven && desk.sees(page) && thread.run == post.run && parent in post.rows
    fun load() {
        if (current()) desk.feeds.ask(list, "morePostReplies", args("path" to page.path, "key" to thread.key,
            "parent" to thread.parent, "run" to thread.run, "owner" to desk.me))
    }
    fun original() { if (current()) desk.app.website(page.path, "Post") }
    LaunchedEffect(active, list) { if (active && !list.known && list.problem.isEmpty()) load() }
    Veil(!desk.proven, grid = page.list) {
        LazyVerticalGrid(GridCells.Fixed(1), Modifier.fillMaxSize(), state = page.list, contentPadding = room) {
            item("parent") {
                Column {
                    PostComment(desk, page, post, parent)
                    Divider(Modifier.padding(top = 4.dp))
                }
            }
            items(list.rows, key = { "reply ${it.key}" }) { reply ->
                if (reply is Comment) PostComment(desk, page, list, reply, child = true)
            }
            when {
                list.problem.isNotEmpty() -> item("problem") {
                    Problem(desk, page, list.problem, false, if (desk.live.person.privateViewing) null else ::original, ::load)
                }
                list.loading || !list.known -> item("loading") { Box(Modifier.fillMaxWidth().height(56.dp), Alignment.Center) { Spinner() } }
                list.more -> item("more") { Action("Show more replies", Modifier.padding(start = 48.dp), Tone.PLAIN, icon = Glyph.DOWN, action = ::load) }
                list.full && !desk.live.person.privateViewing -> item("full") { Full(list, ::original) }
            }
        }
    }
}
