package applet

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** Whose library this is, and the ways to be someone else. */
@Composable
internal fun YouHead(desk: Desk, head: JSONObject?) = Column(Modifier.fillMaxWidth()) {
    val person = desk.face
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { if (person.detail.startsWith("@")) desk.open(Place.Page("/${person.detail}", person.name)) else desk.visit(Destination.CHANNEL) }.padding(horizontal = Gutter, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Face(person, size = 56.dp)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Label(person.name.ifEmpty { head?.optString("title").orEmpty() }, Modifier.semantics { heading() }, 20, colors.title, FontWeight.Bold, roomy(1))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(listOf(person.detail, "View channel").filter(String::isNotEmpty).joinToString(" · "), Modifier.weight(1f, false), 13.5f, muted, lines = roomy(1))
                Icon(Glyph.FORWARD, color = muted, size = 14.dp)
            }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Gutter), Arrangement.spacedBy(8.dp)) {
        Chip("Switch account", false, icon = Glyph.SWAP, role = Role.Button) { desk.sheet = Sheets.Accounts }
        Chip("Google Account", false, icon = Glyph.PERSON, role = Role.Button) { desk.visit(Destination.GOOGLE) }
        Chip("Incognito", false, icon = Glyph.HIDE, role = Role.Button) { desk.sheet = Sheets.Private }
    }
}

/** What the library does not list itself. Lists YouTube left out of the page above stay one tap away. */
@Composable
internal fun YouFoot(desk: Desk, rows: List<Entry>) = Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
    fun listed(path: String) = rows.any { it is Strip && it.path == path || it is Title && it.path == path }
    fun playlist(id: String) = rows.any { it is Playlist && it.id == id || it is Strip && it.items.any { one -> one is Playlist && one.id == id } }
    Divider()
    if (!listed("/feed/history")) Line(Glyph.CLOCK, "History", chevron = true) { desk.open(Place.Page("/feed/history", "History")) }
    if (!listed("/feed/playlists")) Line(Glyph.LIST, "Playlists", chevron = true) { desk.open(Place.Page("/feed/playlists", "Playlists")) }
    if (!playlist("WL")) Line(Glyph.CLOCK, "Watch later", chevron = true) { desk.open(Place.Page("/playlist?list=WL", "Watch later")) }
    if (!playlist("LL")) Line(Glyph.LIKE, "Liked videos", chevron = true) { desk.open(Place.Page("/playlist?list=LL", "Liked videos")) }
    Line(Glyph.PLAY, "Your videos", if (desk.hasDraft(false) || desk.hasDraft(true)) "Your draft, and YouTube Studio" else "Opens YouTube Studio", chevron = true) { desk.sheet = Sheets.Studio }
    Line(Glyph.DOWNLOAD, "Downloads", "Opens the original page", chevron = true) { desk.visit(Destination.DOWNLOADS) }
    Line(Glyph.CARD, "Courses and movies", "Opens the original page", chevron = true) { desk.visit(Destination.BILLING) }
    Line(Glyph.SETTINGS, "Settings", chevron = true) { desk.open(Place.Settings()) }
    Line(Glyph.HELP, "Help and feedback", "Opens the original page", chevron = true) { desk.visit(Destination.FEEDBACK) }
}

internal fun canSharePlaylist(id: String, visibility: String, canSave: Boolean): Boolean {
    if (!id.matches(Regex("[A-Za-z0-9_-]{3,}"))) return false
    return visibility == "public" || visibility == "unlisted" || (visibility.isEmpty() && canSave)
}

private val CHANNEL = Regex("[a-zA-Z0-9_-]+")
internal val String.isChannel get() = matches(CHANNEL)

@Composable
internal fun PageHead(desk: Desk, page: Place.Page, head: JSONObject, rows: List<Entry>) = when (head.optString("kind")) {
    "search" -> Corrected(desk, head)
    "playlist" -> PlaylistHead(desk, page, head, rows)
    "sound" -> SoundHead(desk, head)
    else -> ChannelHead(desk, page, head)
}

@Composable
private fun SoundHead(desk: Desk, head: JSONObject) = Column(Modifier.fillMaxWidth()) { Row(Modifier.fillMaxWidth().padding(Gutter), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    Picture(head.optString("image"), 480, Modifier.size(96.dp), Corner)
    Column(Modifier.weight(1f)) {
        Label(head.optString("title"), Modifier.semantics { heading() }, 20, colors.title, FontWeight.Bold, roomy(3))
        val by = head.optString("by")
        val maker = head.optString("handle").ifEmpty { by.takeIf { it.matches(Regex("@[^/?#\\s]+")) }?.let { "/$it" }.orEmpty() }
        if (by.isNotEmpty()) Label(by, (if (maker.isEmpty()) Modifier else Modifier.clip(Corner).clickable(role = Role.Button) { desk.follow(maker, by) }).padding(vertical = 5.dp), 14, weight = FontWeight.Medium, lines = roomy(1))
        Label(head.optString("count"), size = 13, color = muted, lines = roomy(1))
    }
}
    if (!desk.live.guest) (desk.place as? Place.Page)?.let { place ->
        Action("Use sound", Modifier.fillMaxWidth().padding(horizontal = Gutter), icon = Glyph.MUSIC) { desk.app.website(place.path, "Sound") }
        Label("YouTube makes Shorts in its own app. This opens the original page, where the button may be missing.", Modifier.padding(start = Gutter, end = Gutter, top = 8.dp, bottom = 12.dp), 13, muted)
    }
}

@Composable
private fun PlaylistHead(desk: Desk, page: Place.Page, head: JSONObject, rows: List<Entry>) = Column(Modifier.fillMaxWidth()) {
    val videos = rows.filterIsInstance<Video>()
    // Watch later and Liked have their name and count in the bar, so only the buttons are left to show.
    if (page.kept) return@Column PlayAll(desk, page, head, videos)
    val image = head.optString("image").ifEmpty { videos.firstOrNull()?.image.orEmpty() }
    val by = head.optString("by")
    val maker = head.optString("handle").ifEmpty { head.optString("channel").let { if (it.isEmpty()) "" else "/channel/$it" } }
    Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 10.dp), Arrangement.spacedBy(16.dp)) {
        if (image.isNotEmpty()) Picture(image, 480, Modifier.size(128.dp), Corner)
        Column(Modifier.weight(1f)) {
            Label(head.optString("title"), Modifier.semantics { heading() }, 22, colors.title, FontWeight.Bold, roomy(4))
            if (by.isNotEmpty()) Label(by, (if (maker.isEmpty()) Modifier else Modifier.clip(Corner).clickable(role = Role.Button) { desk.follow(maker, by) }).padding(vertical = 5.dp), 14, weight = FontWeight.Medium, lines = roomy(1))
            Label(listOf(head.optString("privacy").replaceFirstChar(Char::uppercase), head.optString("count"), desk.feeds.list(page.path).playtime()).filter(String::isNotEmpty).joinToString(" · "), size = 13, color = muted)
        }
    }
    if (head.optString("text").isNotEmpty()) Label(head.optString("text"), Modifier.padding(start = Gutter, end = Gutter, bottom = 8.dp), 14, muted, lines = 3)
    PlayAll(desk, page, head, videos)
}

@Composable
private fun PlayAll(desk: Desk, page: Place.Page, head: JSONObject, videos: List<Video>) {
    if (videos.any { !it.unavailable }) Row(Modifier.padding(horizontal = Gutter, vertical = if (page.kept) 12.dp else 6.dp), Arrangement.spacedBy(10.dp)) {
        // The list may change while the person is asked about mobile data.
        val listed = rememberUpdatedState(videos)
        val list = desk.feeds.list(page.path)
        val info = desk.feeds.info("page:${page.path}")
        val id = page.playbackList(head.optString("id"))
        // The page can turn into another list with the same first videos, so its name and address count too.
        fun JSONObject.named() = optString("kind") to optString("title")
        val same = { info.value?.optJSONObject("head")?.let { it.named() == head.named() && it.optString("id") == head.optString("id") && page.playbackList(it.optString("id")) == id } == true &&
            listed.value.map { it.key } == videos.map { it.key } && page.filtered(list.rows, System.currentTimeMillis()).keeps(videos) }
        Action(if (id.isEmpty()) "Play shown" else "Play all", Modifier.weight(1f), Tone.MAIN, icon = Glyph.PLAY) { desk.playAll(videos, id, same) }
        Action("Shuffle", Modifier.weight(1f), icon = Glyph.SHUFFLE) { desk.playAll(videos.shuffled(), "", same) }
    }
    Divider(Modifier.padding(top = if (page.kept) 0.dp else 8.dp))
}

/** Whether this is the channel of the account in use. */
private fun Desk.owns(head: JSONObject) = !live.guest && proven && face.detail.startsWith("@") && head.optString("handle").equals(face.detail, true)

@Composable
private fun ChannelHead(desk: Desk, page: Place.Page, head: JSONObject) = Column(Modifier.fillMaxWidth()) {
    val name = head.optString("title")
    if (head.optString("banner").isNotEmpty()) Picture(head.optString("banner"), 1080, Modifier.fillMaxWidth().aspectRatio(if (LocalFrame.current.wide) 8f else 4f), androidx.compose.ui.graphics.RectangleShape)
    Row(Modifier.padding(start = Gutter, end = Gutter, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(head.optString("avatar"), name, 66.dp, Modifier.padding(end = 13.dp), people = desk.owns(head))
        Column(Modifier.weight(1f)) {
            Label(name, Modifier.semantics { heading() }, 21, colors.title, FontWeight.Bold, roomy(2))
            val facts = listOf(head.optString("handle")) + head.optJSONArray("lines").words()
            Label(facts.filter(String::isNotEmpty).joinToString(" · "), Modifier.padding(top = 3.dp), 13, muted, lines = roomy(2))
        }
    }
    val words = head.optString("text").trim().lineSequence().firstOrNull().orEmpty()
    val links = listOf(head.optString("link"), head.optString("links")).filter(String::isNotEmpty).joinToString(" ")
    if (words.isNotEmpty() || links.isNotEmpty()) Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "About this channel") { desk.sheet = Sheets.ChannelAbout(head) }.padding(horizontal = Gutter, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (words.isNotEmpty()) Label(words, size = 14, color = colors.body, lines = if (links.isEmpty()) 2 else 1)
            if (links.isNotEmpty()) Label(links, size = 14, color = colors.body, lines = roomy(1))
        }
        Icon(Glyph.FORWARD, Modifier.padding(start = 12.dp), muted, 16.dp)
    }
    val channel = head.optString("id")
    // A guest gets no button from YouTube. This one says what signing in is for.
    val follows = channel.isNotEmpty() && (head.optBoolean("subscribable") || desk.live.guest && !desk.live.person.privateViewing)
    if (desk.owns(head)) Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
        // A draft on this phone is not in YouTube Studio, so with one there is a choice.
        Action("Manage videos", Modifier.weight(1f)) { if (desk.hasDraft(false) || desk.hasDraft(true)) desk.sheet = Sheets.Studio else desk.visit(Destination.VIDEOS) }
        Action("Edit channel", Modifier.weight(1f)) { desk.visit(Destination.CUSTOMIZE) }
    } else if (follows || head.optBoolean("join")) Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
        if (follows) Follow(desk, channel, desk.follows(head, desk.proven), head.optLong("at"), Modifier.weight(if (large) 1.7f else 1f), page.path, name)
        if (head.optBoolean("join")) Action("Join", Modifier.weight(1f)) { desk.app.website(page.path, "Membership") }
    }
}

/** Subscribe, or what can be changed once subscribed. It waits while [now] is not known. It was said at [at]. [page] is the channel's page, when that is what is open. */
@Composable
fun Follow(desk: Desk, channel: String, now: Boolean?, at: Long, modifier: Modifier = Modifier, page: String = "", name: String = "") {
    val on = desk.actions.follows(channel, now, at)
    val enabled = !desk.live.person.privateViewing && if (page.isEmpty()) desk.following else desk.proven
    // After a visit to the website it is not known until YouTube says so, and what can be done stays within reach.
    val pending = desk.actions.pending("subscribed $channel")
    val label = if (pending) (if (on == true) "Unsubscribing…" else "Subscribing…") else when (on) {
        true -> "Subscribed"
        false -> "Subscribe"
        null -> "Subscription"
    }
    Action(label, modifier, if (on == false) Tone.MAIN else Tone.SOFT, icon = if (on == true) Glyph.BELL else null, enabled = enabled && !pending) {
        if (on == false) desk.actions.subscribe(channel, name, on, true, page)
        else desk.sheet = Sheets.Subscription(channel, page, name, on, if (page.isEmpty()) desk.player.id else "")
    }
}

/** YouTube looked for something else than was typed, or thinks it should have. */
@Composable
private fun Corrected(desk: Desk, head: JSONObject) = Veil(!desk.proven) { Column(Modifier.fillMaxWidth()) {
    val guess = head.optString("guess")
    val typed = head.optString("typed")
    if (typed.isNotEmpty()) {
        Label("Showing results for “$guess”", Modifier.padding(start = Gutter, top = 10.dp), 15, weight = FontWeight.Medium)
        Action("Search for “$typed” instead", tone = Tone.PLAIN, small = true) { desk.open(Place.Page(head.optString("path"), typed)) }
    } else if (guess.isNotEmpty()) Action("Did you mean “$guess”?", tone = Tone.PLAIN, small = true) { desk.open(Place.Page(searchPath(guess), guess)) }
} }
