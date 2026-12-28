package applet

import computer.nirvana.moksha.runtime.MokshaSettings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(top = px(frame.top)).height(TopHeight).padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Glyph.BACK, "Back") { manager.clearFocus(); desk.back() }
            Row(Modifier.weight(1f).height(44.dp).background(surface, RoundedCornerShape(14.dp)).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (field.text.isEmpty()) Label(hint, color = muted)
                    BasicTextField(field, { field = it; place.text = it.text }, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint }, singleLine = true,
                        textStyle = TextStyle(color = ink, fontSize = 15.sp), cursorBrush = SolidColor(accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false), keyboardActions = KeyboardActions { go(field.text) })
                }
                if (field.text.isNotEmpty()) IconButton(Glyph.CLOSE, "Clear", color = muted, size = 20.dp, room = 44.dp) { field = TextFieldValue(""); place.text = ""; focus.requestFocus() }
            }
            IconButton(Glyph.MIC, "Voice search") { (desk.app.activity as MainActivity).listen(place) }
            IconButton(Glyph.SEARCH, "Search", enabled = field.text.isNotBlank()) { go(field.text) }
        }
        val told = remember { desk.feeds.info("suggest") }
        val typed = field.text.trim()
        LaunchedEffect(typed) { if (typed.isNotEmpty()) { delay(120); desk.feeds.tell("suggest", args("text" to typed)) } }
        val past = desk.prefs.searches.filter { field.text.isBlank() || it.contains(field.text.trim(), true) }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = room) {
            items(past, { "recent $it" }) { one ->
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { go(one) }.padding(start = Gutter), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Glyph.HISTORY, color = muted, size = 20.dp)
                    Label(one, Modifier.weight(1f).padding(horizontal = 16.dp), lines = 1)
                    IconButton(Glyph.CLOSE, "Forget $one", color = muted, size = 18.dp) { desk.prefs.unsearched(one) }
                }
            }
            // While the next answer is on its way, the last one still fits what is typed.
            val ideas = told.value?.takeIf { typed.isNotEmpty() && typed.startsWith(it.optString("text"), true) }?.optJSONArray("items")
            items(if (ideas == null) emptyList() else List(ideas.length(), ideas::getString).distinct().filter { it !in past && it.startsWith(typed, true) || it !in past && typed.equals(told.value?.optString("text"), true) }, { "idea $it" }) { one ->
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { go(one) }.padding(start = Gutter), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Glyph.SEARCH, color = muted, size = 20.dp)
                    Label(one, Modifier.weight(1f).padding(horizontal = 16.dp), lines = 1)
                    IconButton(Glyph.BACK, "Type $one", Modifier.rotate(45f), muted, 18.dp) { field = TextFieldValue("$one ", TextRange(one.length + 1)); place.text = field.text }
                }
            }
            if (past.isNotEmpty() && field.text.isBlank()) item { Action("Forget all searches", Modifier.padding(horizontal = 4.dp), Tone.PLAIN) { desk.sheet = Sheets.ClearSearches } }
        }
    }
}

@Composable
private fun Paper(room: PaddingValues, content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(room).padding(horizontal = Gutter, vertical = 8.dp), Arrangement.spacedBy(22.dp), content = content)
}

@Composable
fun SettingsScreen(desk: Desk, @Suppress("UNUSED_PARAMETER") place: Place.Settings, room: PaddingValues) = Paper(room) {
    val app = desk.app
    val prefs = desk.prefs
    Group("Appearance") {
        for (theme in Theme.entries) Pick(theme.title, app.theme == theme) { app.theme = theme }
    }
    Group("Playback") {
        if (android.os.Build.VERSION.SDK_INT >= 28) ChoiceLine(desk, "Muted Home previews", prefs.previews, listOf("Off", "Wi-Fi only", "Always"), "") { prefs.previews = it }
        ChoiceLine(desk, "Double-tap to seek", prefs.skip, listOf("5", "10", "15", "20", "30", "60"), " seconds") { prefs.skip = it }
        ChoiceLine(desk, "Hold speed", prefs.holdSpeed, listOf("0", "1.5", "2"), "×") { prefs.holdSpeed = it }
        ChoiceLine(desk, "Hide controls after", prefs.timeout, listOf("0", "3", "5", "10", "30"), " seconds") { prefs.timeout = it }
        Line(null, "Mini player", "Keep playing when you leave the watch page", prefs.mini) { prefs.mini = !prefs.mini }
        Line(null, "Play the next video", "Starts it five seconds after the end", prefs.autoplay) { prefs.autoplay = !prefs.autoplay }
        Line(null, "Picture in picture", "Keeps a video in a small window when you leave, if YouTube allows that for your account", prefs.picture) { prefs.picture = !prefs.picture }
        Line(null, "Captions", "Turns them on when a video has them", prefs.captions) { prefs.captions = !prefs.captions }
        CaptionStyle(desk)
        Line(null, "Quality on Wi-Fi", QUALITIES.find { it.first == prefs.quality }?.second ?: "Automatic") {
            desk.sheet = Sheets.Option("Quality on Wi-Fi", QUALITIES, prefs.quality) { prefs.quality = it }
        }
        Line(null, "Quality on mobile data", QUALITIES.find { it.first == prefs.mobileQuality }?.second ?: "Automatic", enabled = !prefs.dataSaver) {
            desk.sheet = Sheets.Option("Quality on mobile data", QUALITIES, prefs.mobileQuality) { prefs.mobileQuality = it }
        }
        Line(null, "Data saver", "Request 240p on mobile data when a video starts", prefs.dataSaver) { prefs.dataSaver = !prefs.dataSaver }
    }
    Group("Time management") {
        Label("Today on this profile · ${clock(prefs.todaySeconds.toDouble())} watched, including ${clock(prefs.shortsSeconds.toDouble())} of Shorts",
            Modifier.padding(Gutter, 12.dp), 14, muted)
        Line(Glyph.CLOCK, "Bedtime reminder", prefs.bedtime.ifEmpty { "Off" }) {
            val start = runCatching { java.time.LocalTime.parse(prefs.bedtime) }.getOrNull() ?: java.time.LocalTime.of(22, 0)
            android.app.TimePickerDialog(app.activity, { _, hour, minute ->
                if (app.desk === desk) prefs.bedtime = java.time.LocalTime.of(hour, minute).toString()
            }, start.hour, start.minute, android.text.format.DateFormat.is24HourFormat(app.activity)).show()
        }
        if (prefs.bedtime.isNotEmpty()) Line(null, "Turn off bedtime reminder") { prefs.bedtime = "" }
        ChoiceLine(desk, "Daily Shorts limit", prefs.limitMinutes, listOf("0", "5", "10", "15", "30", "45", "60", "90", "120"), " minutes") { prefs.limitMinutes = it }
        ChoiceLine(desk, "Remind me to take a break", prefs.breakMinutes, listOf("0", "15", "30", "45", "60", "90", "120"), " minutes") { prefs.breakMinutes = it }
    }
    Group("Accessibility") {
        Line(null, "Reduce motion", "Skip page, sheet and player transitions", prefs.reducedMotion) { prefs.reducedMotion = !prefs.reducedMotion }
        Line(Glyph.SETTINGS, "Moksha Settings", "Browser and diagnostics") { MokshaSettings.show(app.activity) }
    }
    Group("Shorts") {
        Line(null, "Show Shorts", "Off takes away the Shorts tab and every row of Shorts", prefs.shorts) { prefs.shorts = !prefs.shorts }
    }
    Group("Account") {
        Line(Glyph.PERSON, "Accounts on this phone") { desk.open(Place.People()) }
        if (!desk.live.guest) {
            Line(Glyph.HISTORY, "History and privacy", "On YouTube's own page") { app.website("/feed/history", "History") }
            Line(Glyph.WEB, "Notifications", "Manage alerts on YouTube") { app.website("/account_notifications", "Notifications") }
            Line(Glyph.WEB, "Privacy", "Subscriptions and playlists on YouTube") { app.website("/account_privacy", "Privacy") }
            Line(Glyph.WEB, "Connected apps", "Manage connections on YouTube") { app.website("/account_sharing", "Connected apps") }
            Line(Glyph.WEB, "Report history", "Open YouTube") { app.website("/reporthistory", "Report history") }
            Line(Glyph.WEB, "Your data in YouTube", "Open Google Account separately") { app.browse("https://myaccount.google.com/yourdata/youtube") }
            Line(Glyph.WEB, "All YouTube settings", "On YouTube's own page") { app.website("/select_site", "YouTube settings") }
        }
        Line(Glyph.REMOVE, "Forget searches on this phone") { desk.sheet = Sheets.ClearSearches }
    }
    Group("Help") {
        Line(Glyph.WEB, "YouTube Help", "Open the Help Center separately") { app.browse("https://support.google.com/youtube/") }
    }
    Label("An independent applet for Moksha. It is not made by YouTube or Google.", Modifier.padding(horizontal = 4.dp), 12, muted)
}

@Composable
private fun CaptionStyle(desk: Desk) {
    val prefs = desk.prefs
    ChoiceLine(desk, "Caption size", prefs.captionSize, listOf("Small", "Default", "Large", "Extra large"), "") {
        prefs.captionSize = it
        if (desk.player.id.isNotEmpty()) desk.player.styleCaptions()
    }
    Line(null, "High contrast captions", "White text on black", prefs.contrast) {
        prefs.contrast = !prefs.contrast
        if (desk.player.id.isNotEmpty()) desk.player.styleCaptions()
    }
}

@Composable
private fun ChoiceLine(desk: Desk, title: String, selected: String, options: List<String>, unit: String, choose: (String) -> Unit) {
    fun label(value: String) = if (value == "0") "Off" else value + unit
    Line(null, title, label(selected)) { desk.sheet = Sheets.Option(title, options.map { it to label(it) }, selected, choose) }
}

internal val QUALITIES = listOf("" to "Automatic", "hd2160" to "2160p", "hd1440" to "1440p", "hd1080" to "1080p", "hd720" to "720p", "large" to "480p", "medium" to "360p", "small" to "240p", "tiny" to "144p")

@Composable
internal fun Pick(text: String, on: Boolean, detail: String = "", enabled: Boolean = true, press: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.RadioButton, onClick = press).semantics { selected = on }.heightIn(min = 50.dp).padding(horizontal = Gutter, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Label(text, color = if (enabled) ink else colors.onDisabled, weight = if (on) FontWeight.Bold else FontWeight.Normal); if (detail.isNotEmpty()) Label(detail, size = 13, color = muted) }
    if (on) Icon(Glyph.CHECK, color = accent, size = 22.dp)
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
            if (here) Icon(Glyph.CHECK, color = accent, size = 22.dp)
            if (edit && !person.guest && app.people.all.size > 1) {
                val index = app.people.all.indexOf(person)
                IconButton(Glyph.PREVIOUS, "Move ${person.name} up", Modifier.rotate(90f), enabled = index > 0) {
                    if (!app.people.move(person, -1)) app.tell("Could not save account order")
                }
                IconButton(Glyph.NEXT, "Move ${person.name} down", Modifier.rotate(90f), enabled = index < app.people.all.lastIndex) {
                    if (!app.people.move(person, 1)) app.tell("Could not save account order")
                }
            }
            if (edit && !person.guest) IconButton(Glyph.REMOVE, "Remove ${person.name}", color = muted, size = 20.dp) { desk.sheet = Sheets.Forget(person) }
        }
    }
    Line(Glyph.ADD, "Add an account") { desk.sheet = null; app.add() }
}

/** Every menu. Each closes before what it chose begins. */
@Composable
fun SheetOf(desk: Desk) = Sheet(desk.sheet, { desk.sheet = null }, { if (desk.sheet == Sheets.Talk && desk.player.thread != null) desk.player.thread = null else desk.sheet = null }, { Said(desk.app, desk) }) { sheet ->
    val player = desk.player
    val close = { desk.sheet = null }
    when (sheet) {
        is Sheets.Option -> {
            SheetTitle(sheet.title)
            for ((value, label) in sheet.options) Pick(label, value == sheet.selected) { sheet.choose(value); close() }
        }
        Sheets.ClearQueue -> {
            SheetTitle("Clear the queue?", "This removes upcoming videos. The current video keeps playing.")
            Row(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(10.dp)) {
                Action("Cancel", Modifier.weight(1f)) { close() }
                Action("Clear", Modifier.weight(1f), Tone.MAIN) { player.editQueue { clear() }; close() }
            }
        }
        is Sheets.Share -> {
            SheetTitle("Share video", sheet.title)
            Line(Glyph.SHARE, "From the beginning") { close(); desk.share(sheet.videoId, sheet.title) }
            Line(Glyph.CLOCK, "Start at ${clock(sheet.seconds.toDouble())}") {
                close(); desk.send("https://youtu.be/${sheet.videoId}?t=${sheet.seconds}", sheet.title)
            }
        }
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
        Sheets.Break, Sheets.Limit, Sheets.Bedtime -> {
            val limited = sheet == Sheets.Limit
            SheetTitle(if (limited) "Daily Shorts limit reached" else if (sheet == Sheets.Bedtime) "Time for bed" else "Time for a break", if (limited) "Come back tomorrow or change the limit in Settings." else "Playback is paused.")
            Line(Glyph.HOME, "Back to Home") { close(); player.close(); desk.show(Tab.HOME) }
            if (limited) Line(Glyph.SETTINGS, "Time management") { close(); desk.open(Place.Settings()) }
            else Line(Glyph.PLAY, "Keep watching") { close(); player.play() }
        }
        is Sheets.ConfirmRow -> {
            val extra = when (sheet.action) {
                "forget" -> "Remove this video from your YouTube watch history?"
                "take" -> "Remove this entry from the playlist?"
                else -> "Change YouTube recommendations for this channel?"
            }
            SheetTitle(extra, sheet.video.title)
            Line(null, "Cancel") { close() }
            Line(null, sheet.title) {
                close()
                desk.actions.choose(sheet.video, sheet.from, sheet.action, sheet.title)
            }
        }
        is Sheets.VideoMenu -> {
            val video = sheet.video
            SheetTitle(video.title, video.by.name)
            Line(Glyph.QUEUE, "Play next") { close(); player.editQueue { add(0, video) }; desk.app.tell("Plays next") }
            Line(Glyph.ADD, "Add to the queue") { close(); player.editQueue { add(video) }; desk.app.tell("Added to the queue") }
            val from = sheet.from
            if (from != null) for ((act, text) in video.acts.distinctBy { it.first }) Line(when (act) { "later" -> Glyph.CLOCK; "hide" -> Glyph.HIDE; "block" -> Glyph.BLOCK; else -> Glyph.DELETE }, text) {
                when (act) {
                    "later" -> { close(); desk.actions.choose(video, from, act, text) }
                    "hide" -> { close(); desk.actions.hide(video, from, text) }
                    "take", "forget", "block" -> desk.sheet = Sheets.ConfirmRow(video, from, act, text)
                }
            }
            if (video.by.path.isNotEmpty()) Line(Glyph.PERSON, "Go to ${video.by.name.ifEmpty { "the channel" }}") { close(); desk.follow(video.by.path, video.by.name) }
            if (video.upcoming && !desk.live.person.privateViewing && scheduledMillis(video.id, video.startsAt) != null) {
                Line(Glyph.CLOCK, "Add to calendar", "Review the time and choose a reminder in your calendar") {
                    close()
                    desk.calendar(video)
                }
            }
            Line(Glyph.SHARE, "Share") { close(); desk.share(video.id, video.title) }
            if (!desk.live.guest) Line(Glyph.WEB, "Report options", "Review the video on YouTube") { close(); desk.app.website(video.path, "Report options") }
            Line(Glyph.WEB, "Open on the website") { close(); desk.app.website(video.path, video.title) }
        }
        Sheets.More -> {
            SheetTitle("Playback")
            Line(Glyph.SETTINGS, "Quality", player.choices.qualities.find { it.id == player.choices.quality }?.label.let { now -> if (player.selectedQuality.isNotEmpty()) now ?: "Automatic" else if (now == null || now == "Automatic") "Automatic" else "Automatic, now $now" }) { desk.sheet = Sheets.Quality }
            Line(Glyph.PLAY, "Speed", if (player.now.rate == 1.0) "Normal" else "${player.now.rate}×", enabled = !player.now.live) { desk.sheet = Sheets.Speed }
            Line(Glyph.CAPTIONS, "Captions", player.choices.tracks.find { it.id == player.choices.track }?.label ?: "Off", enabled = player.choices.tracks.isNotEmpty()) { desk.sheet = Sheets.Captions }
            val choices = player.choices
            if (choices.id == player.id && choices.audio.size > 1) Line(Glyph.PLAY, "Audio track", choices.audio.find { it.id == choices.active }?.label.orEmpty()) {
                desk.sheet = Sheets.Option("Audio track", choices.audio.map { it.id to it.label }, choices.active) { if (player.id == choices.id) player.audio(it) }
            }
            if (!player.now.live) Line(Glyph.REPLAY, "Loop this video", on = player.repeatVideo) { player.repeatVideo = !player.repeatVideo }
            Line(Glyph.CLOCK, "Sleep timer", when { player.sleep == 0L -> "Off"; player.sleep < 0 -> "At the end of the video"; else -> "On" }) { desk.sheet = Sheets.Sleep }
            Line(Glyph.PLAY, "Play the next video", on = desk.prefs.autoplay) { desk.prefs.autoplay = !desk.prefs.autoplay }
        }
        Sheets.Quality -> {
            SheetTitle("Quality", "For this video only. Set defaults for each network in Settings.")
            Pick("Automatic", player.selectedQuality.isEmpty()) { close(); player.quality("") }
            for (one in player.choices.qualities) Pick(one.label, player.selectedQuality == one.id, enabled = one.playable) { close(); player.quality(one.id) }
        }
        Sheets.Speed -> {
            SheetTitle("Speed")
            for (rate in player.choices.rates.ifEmpty { listOf(1.0) }) Pick(if (rate == 1.0) "Normal" else "$rate×", player.now.rate == rate) { close(); player.rate(rate) }
        }
        Sheets.Captions -> {
            SheetTitle("Captions")
            CaptionStyle(desk)
            Pick("Off", player.choices.track.isEmpty()) { close(); player.captions("") }
            for (track in player.captions) Pick(track.label, player.choices.track == track.id) { close(); player.captions(track.id) }
        }
        Sheets.Sleep -> {
            SheetTitle("Sleep timer")
            Pick("Off", player.sleep == 0L) { close(); player.sleepIn(0) }
            for (minutes in listOf(10, 20, 30, 45, 60)) Pick("$minutes minutes", false) { close(); player.sleepIn(minutes); desk.app.tell("The video pauses in $minutes minutes") }
            Pick("At the end of the video", player.sleep < 0) { close(); player.sleepIn(-1) }
        }
        Sheets.Create -> {
            SheetTitle("Create", "YouTube Studio opens separately. It checks your channel and what you can publish.")
            Line(Glyph.ADD, "Upload a video or Short", "Choose the file, audience and visibility in Studio") {
                close(); desk.app.browse("https://www.youtube.com/upload")
            }
            Line(Glyph.WEB, "Go live", "Check streaming eligibility in Studio") {
                close(); desk.app.browse("https://www.youtube.com/livestreaming")
            }
            Line(Glyph.WEB, "Community post", "Check post availability in your channel") {
                close(); desk.app.website("/feed/you", "Your channel")
            }
            Line(Glyph.LIST, "Create a playlist", "Open your playlists on YouTube") {
                close(); desk.app.website("/feed/playlists", "Playlists")
            }
        }
        Sheets.Private -> {
            if (desk.live.person.privateViewing) {
                SheetTitle("Leave Incognito?", "This closes the private session and returns to your previous profile.")
                Line(Glyph.PERSON, "Leave Incognito") { close(); desk.app.switch(desk.app.people.current) }
                Line(null, "Keep watching") { close() }
            } else {
                SheetTitle("Watch in Incognito", "Use a new signed-out profile. Searches and plays stay out of your account history. YouTube and your network can still see activity. Browser data is scheduled for removal on the next app start.")
                Line(Glyph.PERSON, "Start Incognito") { close(); desk.app.privateViewing() }
                Line(null, "Cancel") { close() }
            }
        }
        Sheets.Accounts -> {
            SheetTitle("Accounts")
            Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(12.dp)) {
                Everyone(desk, false)
                Group {
                    Line(Glyph.PERSON, "Turn on Incognito") { desk.sheet = Sheets.Private }
                    if (!desk.live.guest) Line(Glyph.PERSON, "Switch channel", "Choose between the channels of this account") { close(); desk.app.channels() }
                    Line(Glyph.SETTINGS, "Settings") { close(); desk.open(Place.Settings()) }
                }
            }
        }
        is Sheets.Leave -> {
            SheetTitle("Unsubscribe?", "New videos of this channel will not be in Subscriptions any more.")
            Row(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(10.dp)) {
                Action("Keep", Modifier.weight(1f)) { close() }
                Action("Unsubscribe", Modifier.weight(1f), Tone.MAIN) { close(); desk.actions.subscribe(sheet.channel, sheet.now, false, sheet.page, sheet.video) }
            }
        }
        Sheets.ClearSearches -> {
            SheetTitle("Clear recent searches?", "This removes searches for this profile on this phone. Your YouTube history stays the same.")
            Row(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(10.dp)) {
                Action("Cancel", Modifier.weight(1f)) { close() }
                Action("Clear", Modifier.weight(1f), Tone.MAIN) { desk.prefs.unsearched(null); close(); desk.app.tell("Recent searches cleared") }
            }
        }
        is Sheets.Forget -> {
            SheetTitle("Remove ${sheet.person.name}?", "Its session, lists, pictures and settings go from this phone. Nothing changes at Google.")
            Row(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(10.dp)) {
                Action("Keep", Modifier.weight(1f)) { close() }
                Action("Remove", Modifier.weight(1f), Tone.MAIN) { close(); desk.app.remove(sheet.person) }
            }
        }
        is Sheets.Save -> SaveSheet(desk, sheet.id)
        is Sheets.Explore -> {
            SheetTitle("Explore")
            for ((title, path) in sheet.links) Line(if (path.startsWith("/")) Glyph.EXPLORE else Glyph.WEB, title) { close(); desk.follow(path, title) }
        }
        is Sheets.CommentOptions -> CommentOptions(desk, sheet)
        is Sheets.Draft -> CommentDraft(desk, sheet)
        Sheets.Talk -> {
            DisposableEffect(Unit) { onDispose { player.thread = null } }
            if (player.thread == null) SheetTitle("Comments", player.about.value?.optString("commentCount").orEmpty())
            else Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) { IconButton(Glyph.BACK, "Back to the comments") { player.thread = null }; Label("Replies", Modifier.semantics { heading() }, 17, weight = FontWeight.Bold) }
            Box(Modifier.fillMaxWidth().height(520.dp)) { Comments(desk, player.about.value) }
        }
    }
}

@Composable
private fun CommentOptions(desk: Desk, options: Sheets.CommentOptions) {
    val comment = options.comment
    val video = options.video
    val path = commentPath(video, comment.key)
    val main by desk.live.main.held.collectAsState()
    val playing by desk.live.playing.held.collectAsState()
    fun current() = desk.app.desk === desk && !desk.app.checking && !desk.live.person.privateViewing &&
        video == desk.player.id && desk.live.main.held.value?.owner == desk.owner && desk.live.playing.held.value?.owner == desk.owner
    if (path == null || comment.key.isEmpty() || main?.owner != desk.owner || playing?.owner != desk.owner || !current()) {
        SheetTitle("Comment unavailable", "Return to this video to try again.")
        return
    }
    SheetTitle("Comment", comment.by.name)
    Line(Glyph.COMMENT, if (desk.live.guest) "Sign in to reply" else "Reply") {
        if (current()) {
            if (desk.live.guest) { desk.sheet = null; desk.app.add() }
            else desk.sheet = Sheets.Draft(video, comment.key, comment.by.name)
        }
    }
    val manage = comment.mine && !desk.live.guest
    Line(Glyph.WEB, if (manage) "Manage your comment on YouTube" else "Open comment on YouTube",
        if (manage) "Review edit and delete options there" else "See available rating and reporting options") {
        if (current()) { desk.sheet = null; desk.app.website(path, "Comment") }
    }
    Line(Glyph.SHARE, "Share comment link") {
        if (current()) { desk.sheet = null; desk.send("https://www.youtube.com$path", "YouTube comment") }
    }
}

/** An encrypted draft stays on this profile until edited or explicitly discarded.
 * The person chooses when to copy it and posts on YouTube's visible page. */
@Composable
private fun CommentDraft(desk: Desk, draft: Sheets.Draft) {
    val primary by desk.live.main.held.collectAsState()
    val playing by desk.live.playing.held.collectAsState()
    val path = commentPath(draft.video, draft.parent)
    if (desk.live.guest || path == null || primary?.owner != desk.owner || playing?.owner != desk.owner ||
        desk.app.checking || desk.player.id != draft.video || desk.app.desk !== desk) {
        SheetTitle("Draft unavailable", "Return to this video with the same account.")
        return
    }
    val key = remember(draft) { draftKey(draft.video, draft.parent) }
    var text by remember(key) { mutableStateOf(desk.prefs.draft(key)) }
    var dirty by remember(key) { mutableStateOf(false) }
    var failed by remember(key) { mutableStateOf(false) }
    var discard by remember(key) { mutableStateOf(false) }
    fun save() {
        if (dirty && desk.app.desk === desk) {
            failed = !desk.prefs.saveDraft(key, text)
            dirty = failed
        }
    }
    LaunchedEffect(key, text) { delay(350); save() }
    DisposableEffect(key) { onDispose { save() } }
    val reply = draft.parent.isNotEmpty()
    SheetTitle(if (reply) "Reply to ${draft.author}" else "Write a comment", desk.player.title)
    Column(Modifier.padding(horizontal = Gutter)) {
        BasicTextField(text, { if (it.length <= 10_000) { text = it; dirty = true; discard = false } },
            Modifier.fillMaxWidth().heightIn(min = 112.dp, max = 216.dp).background(surface, RoundedCornerShape(8.dp))
                .padding(12.dp).semantics { contentDescription = if (reply) "Reply draft" else "Comment draft" },
            textStyle = TextStyle(color = ink, fontSize = 16.sp), cursorBrush = SolidColor(accent))
        Label(if (failed) "Could not save this draft" else "Draft kept on this phone. Paste it on YouTube and review it before posting.",
            Modifier.padding(vertical = 10.dp), 13, if (failed) colors.error else muted)
        if (discard) {
            Label("Discard this draft?", weight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Keep") { discard = false }
                Action("Discard", tone = Tone.MAIN) { text = ""; dirty = true; save(); if (!failed) desk.sheet = null }
            }
        } else {
            Action("Copy draft and open YouTube", enabled = text.isNotBlank(), tone = Tone.MAIN) {
                if (desk.live.main.held.value?.owner != desk.owner || desk.live.playing.held.value?.owner != desk.owner ||
                    desk.player.id != draft.video || desk.app.desk !== desk || desk.app.checking) return@Action
                save()
                if (failed) return@Action
                val clipboard = desk.app.activity.getSystemService(android.content.ClipboardManager::class.java)
                val clip = android.content.ClipData.newPlainText("Draft", text)
                clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                if (clipboard == null || runCatching { clipboard.setPrimaryClip(clip) }.isFailure) {
                    desk.app.tell("Could not copy this draft")
                    return@Action
                }
                desk.sheet = null
                desk.app.website(path, if (reply) "Reply on YouTube" else "Comment on YouTube")
            }
            if (text.isNotEmpty()) Action("Discard draft", tone = Tone.PLAIN) { discard = true }
        }
    }
}

/** The person's playlists, as the website lists them for the open video. */
@Composable
private fun SaveSheet(desk: Desk, id: String) {
    val known = remember(id) { desk.around.info("saves:$id") }
    var late by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    var offered by remember { mutableStateOf(true) }
    LaunchedEffect(id, tries) { late = false; when (desk.actions.playlists(id)) { null -> late = true; false -> offered = false; true -> {} } }
    DisposableEffect(id) { onDispose { desk.scope.launch { desk.around.tell("savesDone") } } }
    SheetTitle("Save", desk.player.title)
    val lists = known.value?.optJSONArray("items").objects()
    for (one in lists) {
        val list = one.optString("id")
        val told = one.optBoolean("on")
        val on = desk.actions.chosen["saved $id.$list"]?.let { it == "true" } ?: told
        // The website takes a video out of such a list only on the page of that list.
        if (on && told && one.optBoolean("fixed")) { Line(Glyph.CHECK, one.optString("title"), "Saved. Open the playlist to take it out") { desk.sheet = null; desk.follow("/playlist?list=$list", one.optString("title")) }; continue }
        Line(Glyph.LIST, one.optString("title"), when (one.optString("privacy")) { "PRIVATE" -> "Private"; "UNLISTED" -> "Unlisted"; "PUBLIC" -> "Public"; else -> "" }, on) { desk.actions.save(id, list, told, !on) }
    }
    if (!offered) return Label("YouTube does not let this video be saved to a playlist. That is so for videos made for children, for example.", Modifier.padding(horizontal = Gutter, vertical = 12.dp), 14, muted)
    if (lists.isEmpty()) if (late) Line(Glyph.LIST, "Your playlists did not open", "Try again") { tries++ } else Box(Modifier.fillMaxWidth().height(96.dp), Alignment.Center) { Spinner() }
    Line(Glyph.WEB, "Make a playlist", "On YouTube's own page") { desk.sheet = null; desk.app.website("/watch?v=$id", desk.player.title) }
}
