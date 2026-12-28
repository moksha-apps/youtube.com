package applet

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import java.net.URLEncoder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun searchPath(asked: String, channel: String = ""): String {
    val encoded = URLEncoder.encode(asked, "UTF-8")
    return when {
        channel.isNotEmpty() -> "$channel/search?query=$encoded"
        asked.startsWith('#') && asked.length > 1 && asked.none(Char::isWhitespace) -> "/hashtag/${URLEncoder.encode(asked.drop(1), "UTF-8")}"
        else -> "/results?search_query=$encoded"
    }
}

@Composable
fun SearchScreen(desk: Desk, place: Place.Search, room: PaddingValues) {
    val frame = LocalFrame.current
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    var field by remember(place) { mutableStateOf(TextFieldValue(place.text, TextRange(place.text.length))) }
    fun go(text: String) {
        val asked = text.trim()
        if (asked.isEmpty()) return
        manager.clearFocus()
        place.text = asked
        if (!desk.live.person.privateViewing) desk.prefs.searched(asked)
        desk.open(Place.Page(searchPath(asked, place.channel), asked))
    }
    LaunchedEffect(place.spoken) {
        place.spoken?.let {
            place.text = it
            field = TextFieldValue(it, TextRange(it.length))
            place.spoken = null
        }
        focus.requestFocus()
    }
    val hint = if (place.channel.isEmpty()) "Search YouTube" else "Search this channel"
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(top = px(frame.top)).height(TopHeight).padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Glyph.BACK, "Back") { manager.clearFocus(); desk.back() }
            Row(Modifier.weight(1f).height(44.dp).background(surface, Corner)
                .border(1.dp, if (focused) onSurfaceAccent else line, Corner).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Glyph.SEARCH, color = muted, size = 20.dp)
                Box(Modifier.weight(1f).padding(start = 10.dp)) {
                    if (field.text.isEmpty()) Label(hint, color = muted)
                    BasicTextField(field, { field = it; place.text = it.text }, Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = hint }, singleLine = true,
                        textStyle = TextStyle(color = ink, fontSize = 15.sp, fontFamily = Sans), cursorBrush = SolidColor(onSurfaceAccent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false), keyboardActions = KeyboardActions { go(field.text) })
                }
                if (field.text.isNotEmpty()) IconButton(Glyph.CLOSE, "Clear", color = muted, size = 20.dp, room = 44.dp) { field = TextFieldValue(""); place.text = ""; focus.requestFocus() }
            }
            IconButton(Glyph.MIC, "Voice search") { (desk.app.activity as MainActivity).listen(place) }
            if (field.text.isNotBlank()) IconButton(Glyph.SEARCH, "Search") { go(field.text) }
        }
        Divider()
        val told = remember { desk.feeds.info("suggest") }
        val typed = field.text.trim()
        LaunchedEffect(typed) { if (typed.isNotEmpty()) { delay(120); desk.feeds.tell("suggest", args("text" to typed)) } }
        val past = desk.prefs.searches.filter { field.text.isBlank() || it.contains(field.text.trim(), true) }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = room) {
            if (past.isNotEmpty() && field.text.isBlank()) item("recent-header") {
                Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 4.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("RECENT", Modifier.weight(1f).semantics { heading() }, 11, colors.error, FontWeight.Medium, family = Mono, spacing = 1.sp)
                    Action("Clear all", tone = Tone.PLAIN) { desk.sheet = Sheets.ClearSearches }
                }
            }
            itemsIndexed(past, { _, it -> "recent $it" }) { i, one ->
                Column {
                    if (i > 0) Divider()
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { go(one) }.padding(start = Gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Glyph.CLOCK, color = muted, size = 20.dp)
                        Label(one, Modifier.weight(1f).padding(horizontal = 16.dp), lines = 1)
                        IconButton(Glyph.CLOSE, "Forget $one", color = muted, size = 18.dp) { desk.prefs.unsearched(one) }
                    }
                }
            }
            // While the next answer is on its way, the last one still fits what is typed.
            val ideas = told.value?.takeIf { typed.isNotEmpty() && typed.startsWith(it.optString("text"), true) }?.optJSONArray("items")
            items(if (ideas == null) emptyList() else List(ideas.length(), ideas::getString).distinct().filter { it !in past && it.startsWith(typed, true) || it !in past && typed.equals(told.value?.optString("text"), true) }, { "idea $it" }) { one ->
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { go(one) }.padding(start = Gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Glyph.SEARCH, color = muted, size = 20.dp)
                    Label(one, Modifier.weight(1f).padding(horizontal = 16.dp), lines = 1)
                    IconButton(Glyph.BACK, "Type $one", Modifier.rotate(45f), muted, 18.dp) { field = TextFieldValue("$one ", TextRange(one.length + 1)); place.text = field.text }
                }
            }
        }
    }
}

@Composable
fun PeopleScreen(desk: Desk, @Suppress("UNUSED_PARAMETER") place: Place.People, room: PaddingValues) = Paper(room) {
    Everyone(desk, true)
    Label("Each account has its own browser profile, lists, settings and pictures on this phone. Removing one does not change anything at Google.", Modifier.padding(horizontal = 4.dp), 13, muted)
}

@Composable
private fun Everyone(desk: Desk, edit: Boolean) = Group {
    val app = desk.app
    for (person in app.people.all + Person.GUEST) {
        val here = person.handle == desk.live.person.handle
        Row(Modifier.fillMaxWidth().clickable(enabled = !here, role = Role.Button) { desk.sheet = null; app.switch(person) }.semantics { selected = here }.heightIn(min = 60.dp).padding(start = Gutter, end = if (edit) 4.dp else Gutter), verticalAlignment = Alignment.CenterVertically) {
            Face(person, size = 40.dp)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Label(person.name.ifEmpty { "Google account" }, weight = if (here) FontWeight.Bold else FontWeight.Normal, lines = 1); Label(person.detail.ifEmpty { if (person.guest) "Without an account" else "" }, size = 13, color = muted, lines = 1) }
            if (here) Icon(Glyph.CHECK, color = onSurfaceAccent, size = 22.dp)
            if (edit && !person.guest && app.people.all.size > 1) {
                val index = app.people.all.indexOf(person)
                IconButton(Glyph.PREVIOUS, "Move ${person.name} up", Modifier.rotate(90f), enabled = index > 0) {
                    if (!app.people.move(person, -1)) app.tell("Could not save account order")
                }
                IconButton(Glyph.NEXT, "Move ${person.name} down", Modifier.rotate(90f), enabled = index < app.people.all.lastIndex) {
                    if (!app.people.move(person, 1)) app.tell("Could not save account order")
                }
            }
            if (edit && !person.guest) IconButton(Glyph.DELETE, "Remove ${person.name}", color = muted, size = 20.dp) { desk.sheet = Sheets.Forget(person) }
        }
    }
    Line(Glyph.ADD, "Add an account") { desk.sheet = null; app.add() }
}

/** Every menu. Each closes before what it chose begins. */
@Composable
fun SheetOf(desk: Desk) = Sheet(desk.sheet?.takeIf { !desk.asks(it) }, { desk.sheet = null }, { if (desk.sheet == Sheets.Talk && desk.player.thread != null) desk.player.thread = null else desk.sheet = null }, { Said(desk.app, desk) }) { sheet ->
    val player = desk.player
    val close = { desk.sheet = null }
    when (sheet) {
        is Sheets.Option -> {
            SheetTitle(sheet.title)
            for ((value, label) in sheet.options) Pick(label, value == sheet.selected, sheet.details[value].orEmpty()) { close(); sheet.choose(value) }
        }
        is Sheets.Share -> ShareOptions(desk, sheet)
        Sheets.ShortDetails -> {
            val value = player.about.value
            SheetTitle(player.title, player.by)
            val details = remember(player.id) { desk.around.info("description:${player.id}") }
            val words = Read.words(details.value ?: value?.optJSONObject("text"))
            if (words.text.isNotEmpty()) Linked(desk, words, Modifier.padding(Gutter), 15)
            Line(Glyph.WEB, "Open Short on YouTube") { close(); desk.app.website(player.path, "Short") }
        }
        Sheets.ShortMenu -> {
            SheetTitle("Short", player.title)
            Line(Glyph.LIST, "Description") { desk.sheet = Sheets.ShortDetails }
            Line(Glyph.PLAY, "Speed") { desk.sheet = Sheets.Speed }
            if (player.choices.tracks.isNotEmpty()) Line(Glyph.CAPTIONS, "Captions") { desk.sheet = Sheets.Captions }
            val current = player.id
            val sound = player.about.value?.takeIf { it.optString("id") == current }?.optString("sound").orEmpty()
            if (sound.matches(Regex("/source/[a-zA-Z0-9_-]{11}/shorts"))) {
                if (!desk.live.person.privateViewing) Line(Glyph.WEB, "Explore this sound", "View Shorts using it on YouTube") {
                    close()
                    if (player.id == current) desk.app.website(sound, "Sound")
                }
                Line(Glyph.SHARE, "Share sound") {
                    close()
                    if (player.id == current) desk.send("https://www.youtube.com$sound", "YouTube sound")
                }
            }
            Line(Glyph.WEB, "Open on YouTube", "Check sound, remix and reporting options") { close(); desk.app.website(player.path, "Short") }
        }
        Sheets.Limit -> {
            SheetTitle("That's ${desk.prefs.limitMinutes} minutes of Shorts today", "Come back tomorrow, or change the limit in Settings.")
            Line(Glyph.HOME, "Leave Shorts") { close(); player.close(); desk.show(Tab.HOME) }
            Line(Glyph.SETTINGS, "Time management") { desk.settings(Part.TIME) }
        }
        is Sheets.VideoMenu -> VideoMenu(desk, sheet)
        is Sheets.PostMenu -> PostMenu(desk, sheet.post)
        is Sheets.ChannelMenu -> ChannelMenu(desk, sheet)
        is Sheets.ChannelAbout -> ChannelAbout(desk, sheet.head)
        is Sheets.Subscription -> SubscriptionMenu(desk, sheet)
        is Sheets.PlaylistMenu -> PlaylistMenu(desk, sheet)
        Sheets.History -> HistoryMenu(desk)
        Sheets.About -> AboutSheet(desk)
        Sheets.Chapters -> ChaptersSheet(desk)
        Sheets.Queue -> QueueSheet(desk)
        Sheets.More -> PlayerSettings(desk)
        Sheets.Quality -> QualitySheet(desk)
        Sheets.Speed -> SpeedSheet(desk)
        Sheets.Captions -> CaptionsSheet(desk)
        Sheets.Audio -> AudioSheet(desk)
        Sheets.Sleep -> SleepSheet(desk)
        Sheets.Create -> CreatorOptions(desk, create = true)
        Sheets.Studio -> CreatorOptions(desk, create = false)
        Sheets.Private -> {
            SheetTitle("Watch in Incognito", "Use a new signed-out profile. Searches and plays stay out of your account history. YouTube and your network can still see activity. Browser data is scheduled for removal on the next app start.")
            Line(Glyph.PERSON, "Start Incognito") { close(); desk.app.privateViewing() }
            Line(null, "Cancel") { close() }
        }
        is Sheets.Licence -> LicenceSheet(desk, sheet)
        Sheets.Accounts -> {
            SheetTitle("Accounts")
            Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(12.dp)) {
                Everyone(desk, false)
                Group {
                    Line(Glyph.PERSON, "Turn on Incognito") { desk.sheet = Sheets.Private }
                    if (!desk.live.guest) DestinationLine(desk, Destination.SWITCH, Glyph.PERSON)
                    Line(Glyph.SETTINGS, "Settings") { desk.settings() }
                }
            }
        }
        is Sheets.Save -> SaveSheet(desk, sheet.id)
        is Sheets.Explore -> {
            SheetTitle("Explore")
            for ((title, path) in sheet.links) Line(if (path.startsWith("/")) Glyph.EXPLORE else Glyph.WEB, title) { close(); desk.follow(path, title) }
        }
        // Asked in the middle of the window, in [AskOf].
        is Sheets.Leave, is Sheets.Forget, Sheets.ClearQueue, Sheets.ClearSearches, Sheets.Break, Sheets.Bedtime, is Sheets.Mobile -> Unit
        is Sheets.CommentOptions -> CommentOptions(desk, sheet)
        is Sheets.Draft -> CommentDraft(desk, sheet)
        Sheets.Talk -> {
            DisposableEffect(Unit) { onDispose { if (player.stage == Stage.SHORTS) player.thread = null } }
            Comments(desk, Modifier.fillMaxWidth().height(540.dp), close)
        }
    }
}
