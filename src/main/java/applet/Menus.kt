package applet

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** YouTube has no address for one row of a list. Its list may look different when it opens, so nobody is sent there to find the row again. */
private const val NO_LINK = "Not available here. YouTube has no link to this item in its list."

/** What can be done with a video in a list. Only what YouTube offers for that row can change its suggestions. */
@Composable
internal fun VideoMenu(desk: Desk, sheet: Sheets.VideoMenu) {
    val video = sheet.video
    val acts = remember(video) { if (sheet.from == null) emptySet() else video.acts.map { it.first }.toSet() }
    fun leave() { desk.sheet = null }
    SheetTitle(video.title, video.by.name)
    Line(Glyph.QUEUE, "Add to queue") { leave(); desk.enqueue(video.copy(queuedFrom = sheet.from)) }
    Line(Glyph.NEXT, "Play next") { leave(); desk.enqueue(video.copy(queuedFrom = sheet.from), next = true) }
    if (desk.player.queue.isNotEmpty()) Line(Glyph.LIST, "View queue") { leave(); desk.viewQueue() }
    val watchLater = sheet.from?.path == Actions.WATCH_LATER
    if (sheet.from != null && (watchLater || "later" in acts)) {
        val change = remember(video, watchLater) { desk.actions.laterChange(video, watchLater) }
        val pending = desk.actions.pending(change.key)
        val done = desk.actions.now(change.key, "", 0) == change.to
        val icon = if (watchLater) Glyph.DELETE else Glyph.CLOCK
        when {
            pending -> Line(icon, if (watchLater) "Removing…" else "Saving…", enabled = false) { }
            done && watchLater -> Line(Glyph.CHECK, "Removed from Watch later", enabled = false) { }
            done -> Line(Glyph.CHECK, "Saved to Watch later", "Manage playlists", enabled = desk.proven && !desk.actions.busy) {
                if (desk.sheet === sheet) desk.actions.save(video.id, video.title, card = sheet)
            }
            desk.actions.unsettled(change).isNotEmpty() -> Line(Glyph.CLOCK, "Check Watch later", "Earlier change not confirmed") {
                desk.sheet = Sheets.There(change.copy(path = Actions.WATCH_LATER, name = "Watch later"))
            }
            else -> Line(icon, change.title) { desk.actions.later(change, sheet.from) }
        }
    }
    if (!desk.live.guest) Line(Glyph.SAVE, "Save to playlist", enabled = desk.proven && !desk.actions.busy) {
        if (desk.sheet === sheet) desk.actions.save(video.id, video.title, card = sheet)
    }
    if (video.upcoming && !desk.live.person.privateViewing && scheduledMillis(video.id, video.startsAt) != null)
        Line(Glyph.BELL, "Add to calendar", "Choose a reminder in your calendar") { leave(); desk.calendar(video) }
    Line(Glyph.SHARE, "Share") {
        if (desk.sheet === sheet) desk.sheet = cardShare(video.id, video.title, video.image, false, sheet.from)
    }
    if (video.by.path.isNotEmpty()) Line(Glyph.PERSON, "Go to channel") { leave(); desk.follow(video.by.path, video.by.name) }
    if (!desk.live.guest && !desk.live.person.privateViewing && sheet.from?.recommendations == true) {
        if ("hide" in acts) FeedbackOption(desk, sheet, "hide")
        if ("block" in acts) FeedbackOption(desk, sheet, "block")
    }
    if (!watchLater && "take" in acts) {
        val change = sheet.from?.let { source -> removal(video, source) }
        when {
            change == null -> Line(Glyph.DELETE, "Remove from this playlist", NO_LINK, enabled = false) { }
            desk.actions.pending(change.key) -> Line(Glyph.DELETE, "Removing…", enabled = false) { }
            desk.actions.unsettled(change).isNotEmpty() -> Line(Glyph.CLOCK, "Check playlist", "Earlier change not confirmed") {
                desk.sheet = Sheets.There(change)
            }
            else -> Line(Glyph.DELETE, change.title, enabled = desk.proven && !desk.actions.busy) {
                if (desk.sheet === sheet) desk.actions.editList(change, sheet.from)
            }
        }
    }
    if ("forget" in acts && !desk.live.guest && !desk.live.person.privateViewing) FeedbackOption(desk, sheet, "forget")
    Line(Glyph.WEB, "Open original page") { leave(); desk.app.website(video.path, video.title) }
    if (!desk.live.guest) Line(Glyph.FLAG, "Report", "Opens YouTube, where you can report it", tint = colors.error) { leave(); desk.app.website(video.path, "Report") }
}

@Composable
internal fun PostMenu(desk: Desk, post: Post) {
    fun leave() { desk.sheet = null }
    SheetTitle("Post by ${post.by.name}")
    val discussion = post.discussion(desk.live.person.privateViewing)
    if (discussion != null) {
        Line(Glyph.COMMENT, "View comments") { leave(); desk.open(Place.Page(discussion.path, "Post")) }
        val link = "https://www.youtube.com${discussion.path}"
        Line(Glyph.SHARE, "Share") { leave(); desk.send(link, "Post by ${post.by.name}") }
        Line(Glyph.LINK, "Copy link") { leave(); desk.copy("Link", link, "Link copied") }
    }
    if (post.body.text.isNotBlank()) Line(Glyph.COPY, "Copy text") { leave(); desk.copy("Post", post.body.text, "Copied") }
    if (post.by.path.isNotEmpty()) Line(Glyph.PERSON, "Go to channel") { leave(); desk.follow(post.by.path, post.by.name) }
    if (discussion == null) return
    Line(Glyph.WEB, "Open original page") { leave(); desk.app.website(discussion.path, "Post") }
    if (!desk.live.guest) {
        Line(Glyph.HIDE, "Not interested", "Opens the original page, which may not offer it") { leave(); desk.app.website(discussion.path, "Post") }
        if (post.by.path.isNotEmpty()) Line(Glyph.PERSON_OFF, "Don't recommend this channel", "Opens the original page, which may not offer it") { leave(); desk.app.website(discussion.path, "Post") }
    }
    if (!desk.live.guest) Line(Glyph.FLAG, "Report", "Opens YouTube, where you can report it", tint = colors.error) { leave(); desk.app.website(discussion.path, "Report") }
}

@Composable
internal fun ChannelMenu(desk: Desk, sheet: Sheets.ChannelMenu) {
    val id = sheet.head.optString("id")
    val name = sheet.head.optString("title")
    fun leave() { desk.sheet = null }
    SheetTitle(name)
    if (id.isChannel) Line(Glyph.SHARE, "Share channel") { leave(); desk.send("https://www.youtube.com/channel/$id", name) }
    Line(Glyph.INFO, "About") { desk.sheet = Sheets.ChannelAbout(sheet.head) }
    Line(Glyph.WEB, "Open original page", "Membership and channel options are there") { leave(); desk.app.website(sheet.path, name) }
    if (!desk.live.guest) Line(Glyph.HIDE, "Hide channel from my comments", "Your own channel only. Opens the original page") { leave(); desk.app.website(sheet.path, name) }
    if (!desk.live.guest) Line(Glyph.FLAG, "Report channel", "Opens YouTube, where you can report it", tint = colors.error) { leave(); desk.app.website(sheet.path, "Report") }
}

@Composable
internal fun ChannelAbout(desk: Desk, head: JSONObject) {
    val id = head.optString("id")
    val name = head.optString("title")
    val handle = head.optString("handle")
    val token = head.optString("about")
    val more = remember(id) { desk.feeds.info("about:$id") }
    var waiting by remember(id) { mutableStateOf(token.isNotEmpty() && more.value == null) }
    LaunchedEffect(id) {
        if (!waiting) return@LaunchedEffect
        if (desk.feeds.tell("about", args("channel" to id, "token" to token))?.optBoolean("started") == true) withTimeoutOrNull(8_000) { snapshotFlow { more.value }.first { it != null } }
        if (more.value?.optBoolean("failed") != false) desk.app.tell("YouTube did not say more about this channel", open = true)
        waiting = false
    }
    val all = more.value?.takeIf { !it.optBoolean("failed") }
    SheetTitle("About $name")
    val words = all?.optString("text").orEmpty().ifEmpty { head.optString("text") }
    if (words.isNotEmpty()) Label(words.trim(), Modifier.padding(horizontal = Gutter, vertical = 14.dp), 15, colors.body)
    val links = all?.optJSONArray("links").objects()
    if (links.isNotEmpty()) {
        Heading("Links")
        for (one in links) {
            val shown = one.optString("shown")
            val title = one.optString("title").ifEmpty { shown }
            Line(Glyph.LINK, title, if (title == shown) "" else shown) { desk.sheet = null; desk.follow(one.optString("path"), title) }
        }
    }
    Heading("Details")
    if (handle.isNotEmpty()) Line(Glyph.WEB, "youtube.com/$handle") { desk.sheet = null; desk.send("https://www.youtube.com/$handle", name) }
    if (all == null) for (one in head.optJSONArray("lines").words()) Fact(if (one.contains("subscriber")) Glyph.PEOPLE else Glyph.PLAY, one)
    else {
        fun fact(name: String) = all.optString(name)
        if (fact("subscribers").isNotEmpty()) Fact(Glyph.PEOPLE, fact("subscribers"))
        val totals = listOf(fact("videos"), fact("views")).filter(String::isNotEmpty).joinToString(" · ")
        if (totals.isNotEmpty()) Fact(Glyph.PLAY, totals)
        if (fact("joined").isNotEmpty()) Fact(Glyph.INFO, fact("joined"))
        if (fact("country").isNotEmpty()) Fact(Glyph.PLACE, fact("country"))
    }
    if (waiting) LineBones(3)
}

/** A line that only says something. */
@Composable
internal fun Fact(glyph: Glyph, text: String) = Column(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = Gutter, vertical = 12.dp), Arrangement.spacedBy(14.dp), androidx.compose.ui.Alignment.CenterVertically) {
        Icon(glyph, color = muted, size = 21.dp)
        Label(text, Modifier.weight(1f), 15)
    }
    Divider()
}

/** Following a channel, once it is followed. YouTube's own page holds how often it may notify. */
@Composable
internal fun SubscriptionMenu(desk: Desk, sheet: Sheets.Subscription) {
    SheetTitle(sheet.name.ifEmpty { "Subscription" })
    val path = sheet.page.ifEmpty { if (sheet.channel.startsWith("@")) "/${sheet.channel}" else "/channel/${sheet.channel}" }
    Line(Glyph.BELL, "Notifications from this channel", "Opens the original page") { desk.sheet = null; desk.app.website(path, sheet.name.ifEmpty { "Channel" }) }
    var current by remember(sheet) { mutableStateOf(sheet.now) }
    var checking by remember(sheet) { mutableStateOf(sheet.now == null) }
    LaunchedEffect(sheet) {
        if (checking) {
            current = desk.actions.checkSubscription(sheet)
            checking = false
        }
    }
    when {
        checking -> Line(Glyph.PERSON, "Checking subscription…", enabled = false) { }
        current == true -> Line(Glyph.PERSON_OFF, "Unsubscribe", enabled = !desk.actions.busy, tint = colors.error) {
            if (desk.sheet === sheet && sheet.matches(desk.player.id)) desk.sheet = Sheets.Unsubscribe(sheet.copy(now = true))
        }
        current == false -> Line(Glyph.PERSON, "Subscribe", enabled = !desk.actions.busy) {
            if (desk.sheet === sheet && sheet.matches(desk.player.id)) {
                desk.sheet = null
                desk.actions.subscribe(sheet.channel, sheet.name, false, true, sheet.page)
            }
        }
        else -> Line(Glyph.PERSON, "Check your subscription", "YouTube did not say whether you follow this channel") {
            desk.sheet = null
            desk.app.website(path, sheet.name.ifEmpty { "Channel" })
        }
    }
}

/** What can be done with a playlist before it is opened. */
@Composable
internal fun ListMenu(desk: Desk, sheet: Sheets.ListMenu) {
    val list = sheet.list
    val path = "/playlist?list=${list.id}"
    SheetTitle(list.title)
    if (!list.mix) Line(Glyph.LIST, "Open playlist") { desk.sheet = null; desk.follow(path, list.title) }
    if (!list.mix && canSharePlaylist(list.id, sheet.privacy, false)) Line(Glyph.SHARE, "Share") { desk.sheet = null; desk.send("https://www.youtube.com$path", list.title) }
    Line(Glyph.WEB, "Open original page") { desk.sheet = null; desk.app.website(path, list.title) }
}

@Composable
internal fun PlaylistMenu(desk: Desk, sheet: Sheets.PlaylistMenu) {
    val path = sheet.page.path
    val mine = sheet.head.optBoolean("editable") && sheet.head.optString("id").length > 2 && !sheet.page.kept
    val head = sheet.head
    val id = head.optString("id")
    val name = head.optString("title")
    val videos = remember(sheet) { desk.feeds.list(path).rows.filterIsInstance<Video>().filter { !it.unavailable } }
    // Only a whole list can be counted, and only for the account that watched.
    val begun = remember(sheet, desk.proven) { desk.feeds.list(path).takeIf { desk.proven && it.known && !it.more && !it.full }?.rows?.count { it is Video && it.seen > 0 } }
    fun leave() { desk.sheet = null }
    SheetTitle(name)
    if (mine) Line(Glyph.EDIT, "Edit name and description", "Opens the original page") { leave(); desk.app.website(path, "Edit playlist") }
    if (mine) Line(Glyph.PEOPLE, "Collaborate", "Opens the original page") { leave(); desk.app.website(path, "Edit playlist") }
    if (sheet.page.path == "/playlist?list=WL") Line(Glyph.CHECK, "Remove watched videos", if (begun == null) "Opens the original page" else "$begun ${if (begun == 1) "video loaded here shows" else "videos loaded here show"} progress. YouTube decides what counts as watched. Opens the original page.") { leave(); desk.app.website(path, name) }
    if (mine || sheet.page.path == "/playlist?list=WL") Line(Glyph.ADD, "Add videos") { leave(); desk.open(Place.Search()) }
    if (sheet.page.kept) Line(Glyph.HIDE, "Hide unavailable videos", on = sheet.page.tidy) { sheet.page.tidy = !sheet.page.tidy }
    if (canSharePlaylist(id, head.optString("privacy"), head.optBoolean("keepable"))) Line(Glyph.SHARE, "Share") { leave(); desk.send("https://www.youtube.com/playlist?list=$id", name) }
    if (head.optBoolean("keepable")) {
        val now = when (head.optString("state")) { "on" -> true; "off" -> false; else -> null }
        if (now == null || !desk.proven) Line(Glyph.SAVE, "Save to your playlists", "YouTube does not say whether it is there", enabled = false) {}
        else {
            val on = desk.actions.now("kept $id", "$now", head.optLong("at")).toBooleanStrictOrNull()
            val pending = desk.actions.pending("kept $id")
            val title = when {
                pending -> if (on == true) "Removing…" else "Saving…"
                on == true -> "Remove from your playlists"
                on == false -> "Save to your playlists"
                else -> "Check this playlist"
            }
            Line(Glyph.SAVE, title, enabled = !desk.actions.busy) {
                if (on == null) {
                    val check = Change("kept", id, "", "", "Check this playlist", "Check your library on YouTube.",
                        path, name, listOf("/feed/library", "/feed/playlists"))
                    if (desk.actions.unsettled(check).isNotEmpty()) desk.sheet = Sheets.There(check)
                    else { leave(); desk.app.website(path, name) }
                } else desk.actions.keep(id, name, on, !on)
            }
        }
    }
    if (videos.isNotEmpty()) {
        Line(Glyph.QUEUE, "Add all to queue") {
            leave()
            val from = From(MAIN, path)
            desk.player.editQueue { addAll(videos.map { it.copy(queuedFrom = from) }) }
            desk.queued("${videos.size} added to queue")
        }
        Line(Glyph.DRAG, "Arrange playback", "Choose an order for this time only") { leave(); desk.open(Place.Arrange(videos)) }
    }
    Line(Glyph.WEB, "Open original page") { leave(); desk.app.website(path, name) }
    if (mine) Line(Glyph.DELETE, "Delete playlist", "Opens the original page", tint = colors.error) { leave(); desk.app.website(path, "Delete playlist") }
}

/** Hiding a row lasts until this list closes. YouTube manages account-level changes. */
@Composable
internal fun AlertMenu(desk: Desk, alert: Alert) {
    fun leave() { desk.sheet = null }
    SheetTitle(alert.text)
    if (alert.path.isNotEmpty()) Line(Glyph.OPEN, "Open") { leave(); desk.follow(alert.path) }
    val page = (desk.place as? Place.Page)?.takeIf { it.path == NOTICES }
    if (page != null) Line(Glyph.HIDE, "Hide for this visit", "Leaves your notifications unchanged on YouTube") {
        if (desk.proven && desk.place === page && desk.feeds.list(NOTICES).rows.any { it === alert }) {
            leave()
            page.hiddenNotices += alert.key
            desk.app.tell("Hidden for this visit", "Undo") {
                if (desk.proven && desk.place === page) page.hiddenNotices -= alert.key
            }
        } else leave()
    }
    Line(Glyph.WEB, "Manage on YouTube", "Open the bell there to hide or mute notifications") {
        leave()
        desk.visit(Destination.NOTIFICATIONS)
    }
    Line(Glyph.SETTINGS, "Notification settings", "Opens YouTube's settings") { leave(); desk.visit(Destination.SETTINGS, "Notification settings") }
}

/** Everything that changes the history itself happens on YouTube's page, which asks before it does. */
@Composable
internal fun HistoryMenu(desk: Desk) {
    SheetTitle("History")
    Line(Glyph.DELETE, "Clear all watch history", "Opens the original page") { desk.sheet = null; desk.visit(Destination.HISTORY) }
    Line(Glyph.PAUSE, "Pause watch history", "Opens the original page") { desk.sheet = null; desk.visit(Destination.HISTORY) }
    Line(Glyph.COMMENT, "Your comments", "Opens the original page") { desk.sheet = null; desk.visit(Destination.COMMENT_HISTORY) }
    Line(Glyph.EDIT, "Your posts", "Opens the original page") { desk.sheet = null; desk.visit(Destination.POST_HISTORY) }
    Line(Glyph.CHAT, "Your live chat messages", "Opens the original page") { desk.sheet = null; desk.visit(Destination.CHAT_HISTORY) }
    Line(Glyph.DATA, "Your data in YouTube", "Opens your Google Account") { desk.sheet = null; desk.visit(Destination.DATA) }
}

/** Whether this is asked in the middle of the window, not in a sheet from the bottom. */
internal fun Desk.asks(sheet: Sheets) = when (sheet) {
    is Sheets.Forget, is Sheets.Unsubscribe, Sheets.ClearQueue, Sheets.Microphone, Sheets.ClearSearches, Sheets.Break, Sheets.Bedtime, is Sheets.Mobile, is Sheets.Keep -> true
    Sheets.Private -> live.person.privateViewing
    else -> false
}

/** The short questions, each with a way out and one answer that acts. */
@Composable
internal fun AskOf(desk: Desk) {
    val asked = desk.showing?.takeIf { desk.asks(it.sheet) }
    // A tap beside a question, or Back, is about the one that was on the screen.
    Ask(asked, { if (asked != null && desk.showing === asked) desk.sheet = null }) { one ->
        // A question stays in sight for a moment after its answer. It cannot answer the next one, nor answer twice.
        fun answer(act: () -> Unit) { if (desk.showing === one) { desk.sheet = null; act() } }
        fun leave() = answer { }
        when (val ask = one.sheet) {
            is Sheets.Forget -> Question("Remove ${desk.named(ask.person).title}?", "Its lists, drafts and settings leave this phone, and it does not open here again. If this phone kept damaged versions of the lists that all accounts share, those are deleted too. ${if (desk.app.counted(ask.person)) "" else "${App.UNCOUNTED}. "}YouTube's site may stay signed in to it on this phone. You can end that in your Google Account under Your devices. The channel itself is not touched.", "Cancel", ::leave, "Remove", true) { answer { desk.app.remove(ask.person) } }
            is Sheets.Unsubscribe -> {
                val source = ask.source
                Question("Unsubscribe from ${source.name.ifEmpty { "this channel" }}?", "New videos will stop appearing in Subscriptions.", "Cancel", ::leave, "Unsubscribe", true) {
                    desk.deletes { answer {
                        if (source.matches(desk.player.id) && source.now == true) desk.actions.subscribe(source.channel, source.name, true, false, source.page)
                    } }
                }
            }
            is Sheets.Keep -> KeepDraft(desk, ask.place, ::answer)
            Sheets.ClearQueue -> Question("Clear the queue?", if (desk.player.stage == Stage.HIDDEN) "Remove all waiting videos?" else "The video that's playing keeps playing.", "Cancel", ::leave, "Clear", true) { desk.deletes { answer { desk.player.clearQueue() } } }
            Sheets.Microphone -> Question("Turn on the microphone", "Your phone’s speech app may not be allowed to use it. It is only used while you search by voice.", "Not now", ::leave, "Open settings") { answer { desk.app.showMicrophone() } }
            Sheets.ClearSearches -> Question("Clear search history?", "Recent searches on this phone are removed. Your YouTube history stays the same.", "Cancel", ::leave, "Clear", true) { desk.deletes { answer { desk.forgets(null) } } }
            Sheets.Private -> Question("Turn off incognito?", "This session closes now and cannot be opened again. Its browser data stays on this phone.", "Stay", ::leave, "Turn off") { answer { desk.app.leavePrivate() } }
            is Sheets.Mobile -> Question("Play on mobile data?", "This phone is not on Wi-Fi, and pages already use some mobile data. Data saver asks once each time you open the applet.", "Not now", ::leave, "Play") { ask.play() }
            Sheets.Break -> Question("Time for a break?", "You've been watching for ${desk.prefs.breakMinutes} minutes.", "Settings", { answer { desk.settings(Part.TIME) } }, "Keep watching") { answer { desk.player.play() } }
            Sheets.Bedtime -> Question("Time for bed?", "It's past the bedtime you set. Playback is paused.", "Settings", { answer { desk.settings(Part.TIME) } }, "Keep watching") { answer { desk.player.play() } }
            else -> Unit
        }
    }
}
