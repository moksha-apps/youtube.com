package applet

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TITLE_MAX = 100
private const val WORDS_MAX = 5_000
/** More than this is no text that somebody means for YouTube, and every change of it would be written anew. */
private const val HELD_MAX = 50_000
private const val TAGS_MAX = 500
private const val CHOICE_MAX = 65
private const val SCHEDULE = "Schedule"
private val SEEN = listOf("Public" to "Anyone can search for and watch it", "Unlisted" to "Anyone with the link", "Private" to "Only people you choose", SCHEDULE to "Goes public on a date you pick")
private val LICENCES = listOf("Standard YouTube License", "Creative Commons, with attribution")
private val REMIXES = listOf("Video and audio", "Audio only", "Off")

/** What the person prepares for YouTube. It is one draft of this account, encrypted like the drafts of comments. Nothing here sends it. */
@Stable
internal class Making(private val draft: Drafts.Draft, private val open: () -> Boolean) {
    private val fields get() = draft.fields
    /** The draft is there but does not open. It is left as it is until the person discards it. */
    val shut get() = draft.shut || fields == null
    val ready get() = draft.ready
    val going get() = draft.going
    /** Whether the words may change now. An answer or a letter that comes late, after the page or the proof has gone, changes nothing. */
    val takes get() = !draft.going && open()
    val failed get() = draft.failed
    val unkept get() = draft.unkept
    val any get() = shut || draft.text.isNotEmpty()
    operator fun get(name: String): String = (fields?.get(name) as? String).orEmpty()
    operator fun set(name: String, value: String) {
        val now = fields?.takeIf { !shut && open() } ?: return
        draft.write(textOf(if (value.isEmpty()) now - name else now + (name to value)))
    }
    fun save() = draft.save()
    /** Reads it once more. What is on the disk stays as it is, whether it opens now or not. */
    suspend fun again(): Boolean { draft.read(); return !shut }
    suspend fun store() = !shut && draft.store()
    suspend fun discard() = draft.discard()
}

internal fun Desk.making(place: Place.Make) = Making(drafts.own(if (place.post) "post" else if (place.short) "short" else "video")) { proven && this.place === place }

/** Whether the details of a video, or of a Short, wait on this phone. */
internal fun Desk.hasDraft(short: Boolean) = proven && making(Place.Make(false, short)).any

internal fun Desk.hasPost() = proven && making(Place.Make(true)).any

/** Opens the drafts of the Create sheet one after another. The phone's key store takes a moment for each, and the sheet would wait for it. */
internal suspend fun Desk.readDrafts() {
    for (place in listOf(Place.Make(false), Place.Make(false, true), Place.Make(true))) if (proven) making(place).let { draft -> snapshotFlow { draft.ready }.first { it } }
}

/** Goes back a step: from the questions to the details, and from there out, once it is said what happens to the draft. */
internal fun Desk.unmake(place: Place.Make): Boolean {
    if (place.audience) { place.audience = false; return true }
    // While the account is not proven, nothing may say whether there is a draft, and leaving would not ask what happens to it.
    if (!proven) { app.tell("Wait for YouTube to verify this page and try again", open = true); return true }
    if (!making(place).let { it.any || it.unkept }) return false
    sheet = Sheets.Keep(place)
    return true
}

/** Copies the words once they are safe here and opens YouTube, only if everything still is as it was at the press. */
private fun Desk.finish(place: Place.Make) {
    val it = making(place)
    if (!canVisit()) return
    scope.launch {
        if (!it.store()) { app.tell("This phone could not save the draft. Try again.", open = true); return@launch }
        // Saving takes a moment, in which the person or the account may have gone.
        if (this@finish.place !== place || !proven || sheet != null || !canVisit()) return@launch
        val words = listOf(it["title"], it["words"]).filter(String::isNotBlank).joinToString("\n\n")
        if (words.isNotEmpty() && !copy(if (place.post) "Post" else "Video details", words, "")) return@launch
        visit(if (place.post) Destination.POST else Destination.UPLOAD)
    }
}

@Composable
internal fun RowScope.MakeActions(desk: Desk, place: Place.Make) {
    if (!desk.proven || desk.making(place).let { it.shut || !it.ready || it.going }) return
    val further = !place.post && !place.audience
    // Beside large text the whole name leaves no room for the title, so it stands below the page's words then.
    if (!further && large) return
    Action(if (further) "Next" else "Open YouTube", Modifier.padding(horizontal = 8.dp), Tone.MAIN, small = true) { if (further) place.audience = true else desk.finish(place) }
}

@Composable
internal fun MakeScreen(desk: Desk, place: Place.Make, room: PaddingValues) = key(place.audience) { Paper(room) {
    val it = remember(desk, place) { desk.making(place) }
    val scope = rememberCoroutineScope()
    if (!it.ready) return@Paper Slow { Box(Modifier.fillMaxWidth().padding(top = 60.dp), Alignment.Center) { Spinner() } }
    if (it.shut) return@Paper Blank("This draft could not be opened", if (it.failed) "It is still on this phone. Try again in a moment." else "It is still on this phone. Try again, or discard it to start a new one.", Art.STILL) {
        Action("Try again", tone = Tone.MAIN) { scope.launch { if (!it.again()) desk.app.tell("The draft still does not open. It stays on this phone as it is.", open = true) } }
        Action("Discard draft", tone = Tone.DANGER) { desk.sheet = Sheets.Keep(place) }
    }
    val kept = if (it.failed) "This phone could not save the last change. It stays here until it is saved." else if (it.unkept) "Saving…" else "Kept on this phone."
    if (place.audience) {
        Column(Modifier.padding(start = Gutter, end = Gutter, top = 14.dp, bottom = 6.dp)) {
            Label("Is this video made for children?", Modifier.semantics { heading() }, 19, colors.title, FontWeight.Bold)
            Label("You have to say, wherever you live. It changes ads, comments and notifications.", Modifier.padding(top = 2.dp), 14, muted)
        }
        Pick("Yes, it's made for children", it["children"] == "yes") { it["children"] = "yes" }
        Pick("No, it isn't", it["children"] == "no") { it["children"] = "no" }
        Group("AGE RESTRICTION") { Tick("Only viewers over 18", it["adults"] == "yes") { it["adults"] = if (it["adults"] == "yes") "" else "yes" } }
        Group("ALTERED CONTENT") {
            Pick("Nothing realistic was generated or altered", it["altered"] == "no") { it["altered"] = "no" }
            Pick("It includes altered or generated scenes", it["altered"] == "yes") { it["altered"] = "yes" }
        }
        Label("$kept Open YouTube copies the ${if (place.short) "caption" else "title and the description"}. You choose the video there and set these answers again, because YouTube does not take them from here.", Modifier.padding(Gutter, 14.dp), 13, if (it.failed) colors.error else muted)
        if (large) Action("Open YouTube", Modifier.fillMaxWidth().padding(horizontal = Gutter), Tone.MAIN) { desk.finish(place) }
        return@Paper
    }
    val proof = desk.live.main.now
    // While there is no proof the fields stay as they are, behind the shapes.
    val turn = remember { longArrayOf(0) }
    if (proof != null) turn[0] = proof.turn
    @Composable fun words(name: String, title: String, hint: String, most: Int, lines: Int, trail: @Composable RowScope.() -> Unit = {}) = Column(Modifier.padding(start = Gutter, end = Gutter, top = 14.dp)) {
        val text = it[name]
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(title, Modifier.weight(1f), 13.5f, colors.title, FontWeight.Bold)
            Label("%,d/%,d".format(text.length, most), size = 13, color = if (text.length > most) colors.error else muted)
        }
        // More than YouTube takes stays visible, so that nothing somebody pasted is cut off unseen. A field belongs to one
        // proof of the account. After the next proof it is a new one, so what the keyboard still sends for the old one is lost.
        key(turn[0]) { Field(text, { next ->
            if (desk.live.main.now != proof) Unit
            else if (next.length > HELD_MAX) desk.app.tell("That is too long to keep here, so nothing was added. A draft holds up to %,d characters.".format(HELD_MAX), open = true) else it[name] = next
        }, hint, Modifier.fillMaxWidth(), title, enabled = it.takes, lines = lines, high = if (lines > 1) 104.dp else 46.dp, keys = KeyboardOptions(KeyboardCapitalization.Sentences), trail = trail) }
        if (text.length > most) Label("This is too long. YouTube takes up to %,d characters.".format(most), Modifier.padding(top = 4.dp), 13, colors.error)
    }
    @Composable fun choice(name: String, title: String, all: List<String>) = it[name].ifEmpty { all.first() }.let { now ->
        Line(null, title, value = now, chevron = true, enabled = !it.going) { desk.sheet = Sheets.Option(title, all.map { one -> one to one }, now) { next -> it[name] = if (next == all.first()) "" else next } }
    }
    // The page starts to come in with its first part, and the rest follows while it moves.
    val built = steps(6)
    if (place.post) {
        Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Face(desk.face, size = 38.dp)
            Column(Modifier.weight(1f)) {
                Label(desk.face.title, size = 14.5f, color = colors.title, weight = FontWeight.Bold, lines = roomy(1))
                Label("Visible to everyone", size = 13, color = muted)
            }
        }
        if (built > 1) words("words", "Post", "What's on your mind?", WORDS_MAX, 12)
        if (built > 2) Asked(desk, it, built - 2, { desk.finish(place) }) { name, title, trail -> words(name, title, "Write a choice", CHOICE_MAX, 1, trail) }
    } else {
        if (place.short) words("title", "Caption", "Give the Short a caption", TITLE_MAX, 1)
        else {
            words("title", "Title", "Give the video a title", TITLE_MAX, 1)
            if (built > 1) words("words", "Description", "Tell viewers about the video. Use @ to mention a channel.", WORDS_MAX, 9)
        }
        if (built > 2) {
            Spacer(Modifier.height(14.dp))
            Line(null, "Visibility", value = seenAs(it), chevron = true, enabled = !it.going) { desk.sheet = Sheets.Seen(place) }
            choice("comments", "Comments", listOf("On", "Off"))
        }
        if (built > 3) if (place.short) {
            choice("remix", "Remixing", REMIXES)
            words("related", "Related video", "A video of yours that it leads to", TITLE_MAX, 1)
        }
        else {
            words("playlist", "Playlist", "The playlist it goes into", TITLE_MAX, 1)
            if (built > 4) words("location", "Location", "Where it was filmed", TITLE_MAX, 1)
            var more by rememberSaveable { mutableStateOf(false) }
            if (built > 5) Spacer(Modifier.height(14.dp))
            if (built > 5) Line(null, "More options", if (more) "" else "Tags, language and license", value = if (more) "Hide" else "Show") { more = !more }
            Column(Modifier.fillMaxWidth().animateContentSize(Motion.quick())) { if (more) {
                words("tags", "Tags", "Separate them with commas", TAGS_MAX, 3) { if (it["tags"].isNotBlank()) IconButton(Glyph.COPY, "Copy the tags", color = muted, size = 18.dp, room = 44.dp) { if (desk.canVisit()) desk.copy("Tags", it["tags"], "Tags copied") } }
                words("language", "Language", "The language people speak in it", TITLE_MAX, 1)
                Spacer(Modifier.height(14.dp))
                choice("licence", "License", LICENCES)
            } }
        }
    }
    if (built < 6) return@Paper
    Label(kept + if (place.post) " Open YouTube copies the text. You paste and post it there, and a post is visible to everyone." else " You choose the video itself on YouTube, and set these choices again there.", Modifier.padding(Gutter, 14.dp), 13, if (it.failed) colors.error else muted)
    if (it.failed) Action("Try to save again", Modifier.padding(horizontal = Gutter)) { it.save() }
    if (place.post && large) Action("Open YouTube", Modifier.fillMaxWidth().padding(horizontal = Gutter), Tone.MAIN) { desk.finish(place) }
} }

/** What can go with a post, of which [built] parts are there by now. A poll or a quiz in a post. YouTube takes every choice in a field of its own, so each can be copied by itself. */
@Composable
private fun Asked(desk: Desk, it: Making, built: Int, add: () -> Unit, field: @Composable (String, String, @Composable RowScope.() -> Unit) -> Unit) {
    val kind = it["kind"]
    val quiz = kind == "quiz"
    Spacer(Modifier.height(14.dp))
    Column(Modifier.fillMaxWidth().animateContentSize(Motion.quick())) { if (kind.isNotEmpty()) {
        val most = if (quiz) 4 else 5
        val shown = (it["choices"].toIntOrNull() ?: 2).coerceIn(2, most)
        for (at in 1..shown) field("choice$at", if (quiz && it["right"] == "$at") "Choice $at, the right answer" else "Choice $at") {
            if (quiz) IconButton(Glyph.CHECK, if (it["right"] == "$at") "Choice $at is the right answer" else "Make choice $at the right answer", Modifier.semantics { selected = it["right"] == "$at" }, if (it["right"] == "$at") onSurfaceAccent else muted, 18.dp, 44.dp) { it["right"] = "$at" }
            if (it["choice$at"].isNotBlank()) IconButton(Glyph.COPY, "Copy choice $at", color = muted, size = 18.dp, room = 44.dp) { if (desk.canVisit()) desk.copy("Choice", it["choice$at"], "Choice $at copied") }
        }
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            if (shown < most) Action("Add a choice", tone = Tone.PLAIN, icon = Glyph.ADD) { it["choices"] = "${shown + 1}" }
            // The words of a choice that goes out of sight stay in the draft, so adding it again brings them back.
            if (shown > 2) Action("Remove choice $shown", tone = Tone.PLAIN) { it["choices"] = "${shown - 1}"; if (it["right"] == "$shown") it["right"] = "" }
        }
    } }
    if (built > 1) Group("ADD TO POST") {
        Line(Glyph.PICTURE, "Image", "Opens YouTube with your text copied", enabled = !it.going) { add() }
        Line(Glyph.POLL, "Poll", "Up to five choices", on = kind == "poll", enabled = !it.going) { it["kind"] = if (kind == "poll") "" else "poll" }
        if (built > 2) Line(Glyph.CHECK, "Quiz", "Up to four choices, one of them right", on = quiz, enabled = !it.going) { it["kind"] = if (quiz) "" else "quiz" }
        if (built > 2) Line(Glyph.VIDEO, "Video", "Opens YouTube with your text copied", enabled = !it.going) { add() }
    }
}

private fun seenAs(it: Making): String = it["seen"].ifEmpty { "Private" }.let { seen -> if (seen != SCHEDULE) seen else dayOf(it["day"])?.format(DAY) ?: "Pick a date" }
private val DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
private fun dayOf(text: String) = runCatching { LocalDate.parse(text) }.getOrNull()

@Composable
internal fun SeenSheet(desk: Desk, place: Place.Make) {
    val it = remember(desk, place) { desk.making(place) }
    val seen = it["seen"].ifEmpty { "Private" }
    SheetTitle("Visibility")
    for ((name, detail) in SEEN) Pick(name, seen == name, detail, !it.going) { it["seen"] = name; if (name != SCHEDULE) desk.sheet = null }
    if (seen == SCHEDULE) {
        Days(dayOf(it["day"])) { day -> it["day"] = "$day"; desk.sheet = null }
        Label("This is a note for you. YouTube Studio asks for the date and the time again.", Modifier.padding(Gutter, 10.dp), 13, muted)
    }
}

/** One month to pick a day from. Days that are over cannot be picked. */
@Composable
private fun Days(picked: LocalDate?, pick: (LocalDate) -> Unit) {
    val today = remember { LocalDate.now() }
    var month by remember { mutableStateOf(YearMonth.from(picked?.takeIf { !it.isBefore(today) } ?: today)) }
    val first = remember { WeekFields.of(Locale.getDefault()).firstDayOfWeek }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(month.format(MONTH), Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }, 15, colors.title, FontWeight.Bold)
            IconButton(Glyph.FORWARD, "Previous month", Modifier.graphicsLayer { rotationZ = 180f }, size = 18.dp, enabled = month > YearMonth.from(today)) { month = month.minusMonths(1) }
            IconButton(Glyph.FORWARD, "Next month", size = 18.dp, enabled = month < YearMonth.from(today).plusYears(2)) { month = month.plusMonths(1) }
        }
        Row(Modifier.clearAndSetSemantics { }) { for (at in 0L..6L) Label(first.plus(at).getDisplayName(TextStyle.NARROW, Locale.ENGLISH), Modifier.weight(1f).wrapContentWidth(), 12, muted) }
        val before = Math.floorMod(month.atDay(1).dayOfWeek.value - first.value, 7)
        // Always six weeks, so the sheet keeps its height from month to month.
        for (week in 0..5) Row(Modifier.height(44.dp)) {
            for (at in 0..6) {
                val number = week * 7 + at - before + 1
                if (number !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f))
                else {
                    val day = month.atDay(number)
                    val on = day == picked
                    val open = !day.isBefore(today)
                    Box(Modifier.weight(1f).fillMaxHeight().padding(2.dp).clip(Corner).background(if (on) accent else Color.Transparent)
                        .clickable(enabled = open, role = Role.RadioButton) { pick(day) }.semantics(true) { contentDescription = day.format(DAY); selected = on }, Alignment.Center) {
                        Label("$number", Modifier.clearAndSetSemantics { }, 14, if (on) onAccent else if (open) ink else colors.onDisabled, if (on) FontWeight.Bold else FontWeight.Medium, 1)
                    }
                }
            }
        }
    }
}
private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

/** The way out of a draft. The question stays until the phone has done what was answered, and says so when it could not. */
@Composable
internal fun KeepDraft(desk: Desk, place: Place.Make, answer: (() -> Unit) -> Unit) {
    val it = remember(desk, place) { desk.making(place) }
    var busy by remember(place) { mutableStateOf(false) }
    var said by remember(place) { mutableStateOf("") }
    fun end(refusal: String, act: suspend () -> Boolean) {
        if (busy || desk.place !== place) return
        busy = true; said = ""
        desk.scope.launch {
            val done = try { act() } finally { busy = false }
            if (done) answer { desk.leave(place) } else said = refusal
        }
    }
    val where = if (place.post) "under Create" else "under Create and Your videos"
    Question("Keep this draft?", said.ifEmpty { if (busy) "One moment…" else "It can stay on this phone, $where." },
        "Discard", { desk.deletes { end("This phone could not discard the draft. Try again.", it::discard) } }, "Keep draft", loses = true) {
        end("This phone could not save the draft. It is still open here. Try again.") { it.shut || it.store() && !it.unkept }
    }
}
