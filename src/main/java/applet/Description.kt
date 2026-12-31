package applet

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import org.json.JSONObject

// What the maker wrote about the open video, and the ways through it: its chapters and its words.

/** "412,066 views" as the number and what it counts, and "Mar 8, 2027" as the day and its year. */
internal fun splitFact(text: String, name: String): Pair<String, String> {
    Regex("^(.*\\D\\d{1,2}),? (\\d{4})$").find(text)?.let { return it.groupValues[1] to it.groupValues[2] }
    Regex("^(\\d{1,2} \\D+) (\\d{4})$").find(text)?.let { return it.groupValues[1] to it.groupValues[2] }
    Regex("^([\\d.,]+\\s?[KMB]?) (.+)$").find(text)?.let { return it.groupValues[1] to it.groupValues[2].replaceFirstChar(Char::uppercase) }
    return text to name
}

/** A link in the description, with what the maker wrote beside it on the same line. */
private fun Words.beside(start: Int, length: Int): String {
    val from = text.lastIndexOf('\n', (start - 1).coerceAtLeast(0)).let { if (start == 0) 0 else it + 1 }
    val to = text.indexOf('\n', start + length).let { if (it < 0) text.length else it }
    return (text.substring(from.coerceAtMost(start), start) + " " + text.substring(start + length, to)).trim(' ', ':', '-', '–', '—', '|', '•', '►', '▶').take(80)
}

/** Likes, views and the day, each with its name below. */
@Composable
internal fun Facts(value: JSONObject?, modifier: Modifier) {
    val facts = remember(value) { listOf("likes" to "Likes", "views" to "Views", "date" to "Published").mapNotNull { (key, name) -> value?.optString(key)?.takeIf(String::isNotEmpty)?.let { splitFact(it, name) } } }
    if (facts.isNotEmpty()) Row(Modifier.fillMaxWidth().then(modifier)) {
        for ((big, small) in facts) Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
            Label(big, size = 16, color = colors.title, weight = FontWeight.Bold, lines = roomy(1))
            Label(small, size = 12, color = muted, lines = roomy(1))
        }
    } else Spacer(Modifier.height(14.dp))
}

@Composable
internal fun ColumnScope.AboutSheet(desk: Desk) {
    val player = desk.player
    val video = player.id
    val value = player.about.value
    SheetTitle("Description")
    if (value == null) return Box(Modifier.fillMaxWidth().height(96.dp), Alignment.Center) { Spinner() }
    val words = remember(value) { Read.words(value.optJSONObject("text")) }
    Label(value.optString("title").ifEmpty { player.title }, Modifier.padding(start = Gutter, end = Gutter, top = 14.dp).semantics { heading() }, 17, colors.title, FontWeight.Bold)
    Facts(value, Modifier.padding(horizontal = Gutter, vertical = 14.dp))
    if (words.text.isEmpty()) Label("The channel wrote no description.", Modifier.padding(horizontal = Gutter), color = muted)
    else SelectionContainer { Linked(desk, words, Modifier.padding(horizontal = Gutter), 15, video = video) }
    val named = remember(words) { words.links.mapNotNull { (start, length, to) -> if (!words.containsLink(start, length)) null else Triple(words.text.substring(start, start + length), to, words.beside(start, length)) }.distinctBy { it.second } }
    val tags = named.filter { it.first.startsWith("#") && !it.second.startsWith("#") }
    if (tags.isNotEmpty()) FlowRow(Modifier.padding(horizontal = Gutter, vertical = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        for ((name, to) in tags.take(8)) Chip(name, false, role = Role.Button) { desk.sheet = null; desk.follow(to, name) }
    }
    val chapters = value.optJSONArray("chapters").objects()
    if (chapters.isNotEmpty()) {
        Divider(Modifier.padding(top = 14.dp))
        TitleRow("Chapters") { desk.sheet = Sheets.Chapters }
        LazyRow(contentPadding = PaddingValues(start = Gutter, end = Gutter, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(chapters) { one ->
                Column(Modifier.width(134.dp).clip(Corner).clickable(enabled = !player.now.ad, role = Role.Button) { desk.jumpTo(video, one.optDouble("at"), chapter = true) }) {
                    Picture(one.optString("image"), 384, Modifier.fillMaxWidth().aspectRatio(16f / 9f), Corner)
                    Label(one.optString("title"), Modifier.padding(top = 7.dp), 13.5f, colors.title, FontWeight.Bold, roomy(1))
                    Label(one.optString("time"), size = 12, color = colors.error)
                }
            }
        }
    }
    Divider()
    if (value.optBoolean("transcript")) Line(Glyph.TEXT, "Show transcript") { desk.sheet = null; player.panel = Panel.TRANSCRIPT }
    val outside = named.filter { it.second.startsWith("http") }
    if (outside.isNotEmpty()) {
        Heading("Links")
        Divider()
        for ((name, to, note) in outside.take(12)) Line(Glyph.LINK, name.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/'), note) { desk.sheet = null; desk.follow(to) }
    }
    val people = named.filter { it.second.startsWith("/@") || it.second.startsWith("/channel/") }
    if (people.isNotEmpty()) {
        Heading("Mentioned channels")
        Divider()
        for ((name, to) in people.take(8)) Line(Glyph.PERSON, name.trim(), chevron = true) { desk.sheet = null; desk.follow(to, name.trim()) }
    }
    Line(Glyph.WEB, "More about this video", "Music, products and how it was made are on the original page") { desk.sheet = null; desk.app.website(player.path, player.title) }
}

@Composable
internal fun ChaptersSheet(desk: Desk) {
    val player = desk.player
    val video = player.id
    val all = player.about.value?.optJSONArray("chapters").objects()
    val now by remember(all) { derivedStateOf { all.indexOfLast { it.optDouble("at") <= player.now.time() } } }
    // The first rows show the chapter that plays when it is among them. Further down half a row above it says that there are more.
    val half = with(LocalDensity.current) { 38.dp.roundToPx() }
    val state = rememberLazyListState(if (now < 4) 0 else now - 2, if (now < 4) 0 else half)
    SheetTitle("Chapters")
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp), state) {
        itemsIndexed(all) { at, one ->
            val title = one.optString("title")
            Row(Modifier.fillMaxWidth().background(if (at == now) surface else Color.Transparent).clickable(enabled = !player.now.ad, onClickLabel = "Play from here", role = Role.Button) { desk.jumpTo(video, one.optDouble("at"), chapter = true) }
                .semantics { selected = at == now }.padding(start = Gutter, top = 9.dp, bottom = 9.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Picture(one.optString("image"), 256, Modifier.width(96.dp).aspectRatio(16f / 9f), Corner)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Label(title, size = 15, color = colors.title, weight = FontWeight.Medium, lines = roomy(2))
                    Label(one.optString("time"), size = 13, color = muted)
                }
                IconButton(Glyph.SHARE, "Share from $title", color = muted, size = 20.dp) { desk.send("https://youtu.be/${player.id}?t=${one.optDouble("at").toLong()}", "${player.title} · $title") }
            }
            Divider()
        }
    }
}

/** The last caption that started at or before the playhead, including simultaneous cues. */
internal fun List<Segment>.currentSegment(time: Double): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) / 2
        if (this[middle].seconds <= time) low = middle + 1 else high = middle
    }
    return low - 1
}

@Composable
internal fun Transcript(desk: Desk) {
    val player = desk.player
    val id = player.id
    val list = remember(id) { desk.around.list("transcript:$id") }
    val cues = remember(list.rows) { list.rows.filterIsInstance<Segment>() }
    val state = remember(id) { LazyListState() }
    val still = LocalReducedMotion.current
    var asked by remember(id) { mutableStateOf("") }
    val shown = remember(cues, asked) { if (asked.isBlank()) cues else cues.filter { it.words.contains(asked.trim(), true) } }
    // It follows the video until a finger moves the text.
    var follow by remember(id) { mutableStateOf(true) }
    val dragged by state.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) follow = false }
    val current by remember(id, cues) { derivedStateOf { if (player.now.id == id && !player.now.ad) cues.currentSegment(player.now.time()) else -1 } }
    fun load() = desk.around.ask(list, "transcript", args("id" to id))
    LaunchedEffect(id) { if (!list.known) load() }
    LaunchedEffect(current, follow, asked) {
        if (!follow || current < 0 || asked.isNotBlank()) return@LaunchedEffect
        val to = (current - 2).coerceAtLeast(0)
        if (still || kotlin.math.abs(state.firstVisibleItemIndex - to) > 12) state.scrollToItem(to) else state.animateScrollToItem(to)
    }
    Column(Modifier.fillMaxSize()) {
        PanelHead("Transcript") { player.panel = Panel.NONE }
        when {
            list.problem.isNotEmpty() -> Blank("The transcript didn't load", "YouTube did not return it. Try again, or read it on the original page.", Art.PEAK) {
                Action("Try again", tone = Tone.MAIN, icon = Glyph.REFRESH) { load() }
                Action("Open original page") { desk.app.website(player.path, player.title) }
            }
            !list.known -> LineBones(8)
            cues.isEmpty() -> Blank("No transcript", "This video has no words to read along with.", Art.STILL)
            else -> {
                Field(asked, { asked = it }, "Search in this video", Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 10.dp), icon = Glyph.SEARCH, high = 44.dp) {
                    if (asked.isNotEmpty()) IconButton(Glyph.CLOSE, "Clear", color = muted, size = 18.dp, room = 44.dp) { asked = "" }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state) {
                    if (shown.isEmpty()) item("none") { Label("Nobody says “${asked.trim()}” in this video.", Modifier.padding(Gutter), color = muted) }
                    items(shown, { it.key }) { cue ->
                        val on = cues.getOrNull(current) === cue
                        Row(Modifier.fillMaxWidth().background(if (on) surface else Color.Transparent)
                            .clickable(enabled = !player.now.ad, role = Role.Button) { player.seek(cue.seconds); follow = true }.semantics { selected = on }
                            .heightIn(min = 44.dp).padding(horizontal = Gutter, vertical = 9.dp)) {
                            Label(clock(cue.seconds), Modifier.widthIn(min = 56.dp).padding(end = 10.dp, top = 1.dp), 13, colors.error, family = Mono)
                            Label(cue.words, size = 15, color = if (on) colors.title else ink, weight = if (on) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
                Divider()
                Row(Modifier.fillMaxWidth().background(card).padding(start = 4.dp, end = 4.dp, bottom = px(LocalFrame.current.bottom)).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    val choices = player.choices
                    Box(Modifier.weight(1f)) {
                        if (choices.tracks.isNotEmpty()) Action(choices.tracks.find { it.id == choices.track }?.label ?: "Captions are off", tone = Tone.PLAIN, icon = Glyph.TRANSLATE) { desk.sheet = Sheets.Captions }
                    }
                    if (!follow && asked.isBlank()) Action("Follow", tone = Tone.PLAIN, small = true) { follow = true }
                    IconButton(Glyph.COPY, "Copy the transcript") { desk.copy("Transcript", cues.joinToString("\n") { "${clock(it.seconds)} ${it.words}" }, "Transcript copied") }
                }
            }
        }
    }
}
