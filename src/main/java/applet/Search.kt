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
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import java.net.URLEncoder
import java.util.UUID
import computer.nirvana.moksha.sdk.reconcileLatest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first

internal fun searchPath(asked: String, channel: String = "", sift: Sift = Sift()): String {
    val encoded = URLEncoder.encode(asked, "UTF-8")
    return when {
        channel.isNotEmpty() -> "$channel/search?query=$encoded"
        asked.startsWith('#') && asked.length > 1 && asked.none(Char::isWhitespace) -> "/hashtag/${URLEncoder.encode(asked.drop(1), "UTF-8")}"
        else -> "/results?search_query=$encoded" + sift.code.let { if (it.isEmpty()) "" else "&sp=" + URLEncoder.encode(URLEncoder.encode(it, "UTF-8"), "UTF-8") }
    }
}

@Composable
fun SearchScreen(desk: Desk, place: Place.Search, room: PaddingValues) {
    val frame = LocalFrame.current
    val manager = LocalFocusManager.current
    var field by remember(place) { mutableStateOf(TextFieldValue(place.text, TextRange(place.text.length))) }
    fun go(text: String) {
        val asked = text.trim()
        if (asked.isEmpty() || !desk.proven || !desk.sees(place)) return
        manager.clearFocus()
        place.text = asked
        if (!desk.live.person.privateViewing && desk.proven) desk.prefs.searched(asked)
        desk.open(Place.Page(searchPath(asked, place.channel), asked))
    }
    LaunchedEffect(place.spoken) {
        place.spoken?.let {
            place.text = it
            field = TextFieldValue(it, TextRange(it.length))
            place.spoken = null
            place.wish.ask()
        }
    }
    val proven = desk.proven
    val hint = if (place.channel.isEmpty()) "Search YouTube" else "Search this channel"
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(top = px(frame.top)).height(TopHeight).padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Glyph.BACK, "Back") { manager.clearFocus(); desk.back() }
            Row(Modifier.weight(1f).height(44.dp).background(card, Corner)
                .border(1.dp, if (focused) onSurfaceAccent else line, Corner).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Glyph.SEARCH, color = muted, size = 20.dp)
                Box(Modifier.weight(1f).padding(start = 10.dp)) {
                    if (field.text.isEmpty()) Label(hint, color = muted)
                    // The words stay for when the account is proven again. Until then nobody can read or change them.
                    Veil(!proven && field.text.isNotEmpty()) { BasicTextField(field, { if (desk.proven) { field = it; place.text = it.text } }, Modifier.fillMaxWidth().wished(place.wish, proven).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = hint }, readOnly = !proven, singleLine = true,
                        textStyle = TextStyle(color = ink, fontSize = 15.sp, fontFamily = Sans), cursorBrush = SolidColor(onSurfaceAccent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false), keyboardActions = KeyboardActions { if (desk.proven) go(field.text) }) }
                }
                if (proven && field.text.isNotEmpty()) IconButton(Glyph.CLOSE, "Clear", color = muted, size = 20.dp, room = 44.dp) { field = TextFieldValue(""); place.text = ""; place.wish.ask() }
            }
            if (field.text.isEmpty()) IconButton(Glyph.MIC, "Voice search") { (desk.app.activity as MainActivity).listen(place) }
        }
        Divider()
        val told = remember { desk.feeds.info("suggest") }
        val typed = field.text.trim()
        val proof = desk.live.main.now
        val active = desk.sees(place) && proven
        // A second visit or a second spelling of the same words must not reuse the last answer.
        val request = remember(place, typed, active, proof) {
            if (active && typed.length in 1..200) UUID.randomUUID().toString() else null
        }
        val latest by rememberUpdatedState(typed to request)
        var suggestions by remember(request) { mutableStateOf<org.json.JSONObject?>(null) }
        var missed by remember(request) { mutableStateOf(false) }
        val response by rememberUpdatedState<(org.json.JSONObject?) -> Unit> { answer ->
            suggestions = answer
            missed = answer == null
        }
        LaunchedEffect(desk, place, proof, active) {
            if (!active || proof == null) return@LaunchedEffect
            snapshotFlow { latest }.reconcileLatest(
                quietMs = 120,
                wanted = { (words, id) ->
                    id != null && id == latest.second && desk.sees(place) && desk.proven &&
                        desk.live.main.now == proof && place.text.trim() == words
                },
                read = { (words, id), current ->
                    val started = desk.feeds.tell("suggest", args("text" to words, "request" to id))
                    if (!current() || started?.optBoolean("started") != true) null
                    else withTimeoutOrNull(5_000) {
                        snapshotFlow { told.value }.first {
                            it != null && it.optString("request") == id && it.optString("text") == words
                        }
                    }
                },
                failed = { _, _ -> response(null) },
                publish = { _, answer -> response(answer) }
            )
        }
        val past = desk.prefs.searches.filter { field.text.isBlank() || it.contains(field.text.trim(), true) }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = room) {
            if ((past.isNotEmpty() || desk.prefs.unread) && field.text.isBlank()) item("recent-header") {
                Veil(!desk.proven) { Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 4.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("RECENT", Modifier.weight(1f).semantics { heading() }, 11, colors.error, FontWeight.Medium, family = Mono, spacing = 1.sp)
                    if (!desk.prefs.lost && !desk.prefs.fixed) Action("Clear all", tone = Tone.PLAIN) { desk.sheet = Sheets.ClearSearches }
                } }
            }
            if (desk.prefs.unread && field.text.isBlank()) item("recent-unread") {
                Veil(!desk.proven) { Label("Your earlier searches could not be opened. They stay on this phone, and new ones are not saved. " + if (desk.prefs.lost) "Settings can try to read them again." else "“Clear all” deletes them and starts anew.", Modifier.padding(horizontal = Gutter, vertical = 8.dp), 13, muted) }
            }
            itemsIndexed(past, { _, it -> "recent $it" }) { i, one ->
                Veil(!desk.proven) { Column {
                    if (i > 0) Divider()
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { go(one) }.padding(start = Gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Glyph.CLOCK, color = muted, size = 20.dp)
                        Label(one, Modifier.weight(1f).padding(horizontal = 16.dp), 15, weight = FontWeight.Medium, lines = roomy(1))
                        IconButton(Glyph.CLOSE, "Forget $one", color = muted, size = 18.dp) { desk.deletes { desk.forgets(one) } }
                    }
                } }
            }
            if (missed && request != null) item("suggestion-failure") {
                Label("Suggestions unavailable. Press Search to see results.", Modifier.padding(Gutter), 13, muted)
            }
            // Only the answer for exactly these words names a channel.
            val channel = suggestions?.takeIf { place.channel.isEmpty() }?.optJSONObject("channel")
            if (channel != null) item("channel") {
                val name = channel.optString("name")
                Veil(!desk.proven) { Column {
                    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button) { manager.clearFocus(); desk.follow(channel.optString("path"), name) }.padding(horizontal = Gutter), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(channel.optString("image"), name, 36.dp)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Label(name, size = 15, weight = FontWeight.Medium, lines = roomy(1))
                            Label(listOf("Channel", channel.optString("handle")).filter(String::isNotEmpty).joinToString(" · "), size = 13, color = muted, lines = roomy(1))
                        }
                    }
                    Divider()
                } }
            }
            val ideas = suggestions?.optJSONArray("items")
            items(if (ideas == null) emptyList() else List(ideas.length(), ideas::getString).distinct().filterNot { it in past }, { "idea $it" }) { one ->
                Veil(!desk.proven) { Column { Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { go(one) }.padding(start = Gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Glyph.SEARCH, color = muted, size = 20.dp)
                    Label(one, Modifier.weight(1f).padding(horizontal = 16.dp), 15, weight = FontWeight.Medium, lines = roomy(1))
                    IconButton(Glyph.TO_TOP, "Put $one in the search box", color = muted, size = 19.dp) { field = TextFieldValue("$one ", TextRange(one.length + 1)); place.text = field.text; place.wish.ask() }
                }; Divider() } }
            }
        }
    }
}
