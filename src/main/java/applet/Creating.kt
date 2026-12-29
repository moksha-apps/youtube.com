package applet

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

private const val TITLE_MAX = 100
private const val WORDS_MAX = 5_000
/** More than this is no text that somebody means for YouTube, and every change of it would be written anew. */
private const val HELD_MAX = 50_000
private val SEEN = listOf("Public" to "Anyone can search for and watch it", "Unlisted" to "Anyone with the link", "Private" to "Only people you choose")

/** What the person prepares for YouTube. It is one draft of this account, encrypted like the drafts of comments. Nothing here sends it. */
@Stable
internal class Making(private val draft: Drafts.Draft) {
    private val fields by derivedStateOf { if (draft.text.isEmpty()) JSONObject() else runCatching { JSONObject(draft.text) }.getOrNull() }
    /** The draft is there but does not open. It is left as it is until the person discards it. */
    val shut get() = draft.shut || fields == null
    val ready get() = draft.ready
    val going get() = draft.going
    val failed get() = draft.failed
    val unkept get() = draft.unkept
    val any get() = shut || draft.text.isNotEmpty()
    operator fun get(name: String): String = fields?.optString(name).orEmpty()
    operator fun set(name: String, value: String) {
        val now = fields?.takeIf { !shut } ?: return
        val next = JSONObject()
        for (one in now.keys()) next.put(one, now.get(one))
        if (value.isEmpty()) next.remove(name) else next.put(name, value)
        draft.write(if (next.length() == 0) "" else next.toString())
    }
    fun save() = draft.save()
    /** Reads it once more. What is on the disk stays as it is, whether it opens now or not. */
    suspend fun again(): Boolean { draft.read(); return !shut }
    suspend fun store() = !shut && draft.store()
    suspend fun discard() = draft.discard()
}

internal fun Desk.making(place: Place.Make) = Making(drafts.own(if (place.post) "post" else "video"))

/** Goes back a step: from the questions to the details, and from there out, once it is said what happens to the draft. */
internal fun Desk.unmake(place: Place.Make): Boolean {
    if (place.audience) { place.audience = false; return true }
    if (!proven || !making(place).any) return false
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
        Label("$kept Open YouTube copies the title and the description. You choose the video there and set these answers again, because YouTube does not take them from here.", Modifier.padding(Gutter, 14.dp), 13, if (it.failed) colors.error else muted)
        return@Paper
    }
    @Composable fun words(name: String, title: String, hint: String, most: Int, lines: Int) = Column(Modifier.padding(start = Gutter, end = Gutter, top = 14.dp)) {
        val text = it[name]
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(title, Modifier.weight(1f), 13.5f, colors.title, FontWeight.Bold)
            Label("%,d/%,d".format(text.length, most), size = 13, color = if (text.length > most) colors.error else muted)
        }
        // More than YouTube takes stays visible, so that nothing somebody pasted is cut off unseen.
        Field(text, { next ->
            if (next.length > HELD_MAX) desk.app.tell("That is too long to keep here, so nothing was added. A draft holds up to %,d characters.".format(HELD_MAX), open = true) else it[name] = next
        }, hint, Modifier.fillMaxWidth(), title, enabled = !it.going, lines = lines, high = if (lines > 1) 104.dp else 46.dp, keys = KeyboardOptions(KeyboardCapitalization.Sentences))
        if (text.length > most) Label("This is too long. YouTube takes up to %,d characters.".format(most), Modifier.padding(top = 4.dp), 13, colors.error)
    }
    if (place.post) words("words", "Post", "What's on your mind?", WORDS_MAX, 12)
    else {
        words("title", "Title", "Give the video a title", TITLE_MAX, 1)
        words("words", "Description", "Tell viewers about the video. Use @ to mention a channel.", WORDS_MAX, 9)
        Spacer(Modifier.height(14.dp))
        val seen = it["seen"].ifEmpty { "Private" }
        Line(null, "Visibility", value = seen, chevron = true) { desk.sheet = Sheets.Option("Visibility", SEEN.map { one -> one.first to one.first }, seen, SEEN.toMap()) { next -> it["seen"] = next } }
    }
    Label(kept + if (place.post) " Open YouTube copies the text. You paste and post it there, and a post is visible to everyone." else " You choose the video itself on YouTube.", Modifier.padding(Gutter, 14.dp), 13, if (it.failed) colors.error else muted)
    if (it.failed) Action("Try to save again", Modifier.padding(horizontal = Gutter)) { it.save() }
} }

/** The way out of a draft. It is kept already, so closing the question loses nothing. */
@Composable
internal fun KeepDraft(desk: Desk, place: Place.Make, answer: (() -> Unit) -> Unit) {
    val it = remember(desk, place) { desk.making(place) }
    Question("Keep this draft?", "It stays on this phone, under Create.", "Discard", { answer {
        desk.scope.launch { if (it.discard()) desk.leave(place) else desk.app.tell("This phone could not discard the draft. Try again.", open = true) }
    } }, "Keep draft") { answer { desk.scope.launch {
        if (it.shut || it.store()) desk.leave(place) else desk.app.tell("This phone could not save the draft. Try again.", open = true)
    } } }
}
