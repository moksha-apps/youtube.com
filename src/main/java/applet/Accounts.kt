package applet

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

// Who is signed in on this phone: the short list to change between them, and the page that puts them in order.

/** The accounts of this phone, one tap from any start page. */
@Composable
internal fun AccountsSheet(desk: Desk) {
    val app = desk.app
    fun leave() { desk.sheet = null }
    SheetTitle("Accounts")
    for (one in app.people.all + Person.GUEST) {
        val here = one.handle == desk.live.person.handle
        val person = desk.named(one)
        PersonRow(person, person.about(), Modifier.clickable(enabled = !here, role = Role.Button) { leave(); app.switch(person) }.semantics { selected = here }) {
            if (here) Icon(Glyph.CHECK, Modifier.padding(end = 12.dp), onSurfaceAccent, 22.dp)
        }
    }
    if (app.people.unfinished.isEmpty()) Line(Glyph.ADD, "Add another account") { leave(); app.add() }
    for (one in app.people.unfinished) Unfinished(desk, one)
    for (one in app.people.older) Older(desk, one)
    if (app.people.all.isNotEmpty() || app.people.unfinished.isNotEmpty() || app.people.older.isNotEmpty()) Line(Glyph.SETTINGS, "Manage accounts") { leave(); desk.open(Place.People()) }
    if (!desk.live.person.privateViewing) Line(Glyph.HIDE, "Turn on Incognito") { desk.sheet = Sheets.Private }
    Label("Each account keeps its own sign-in, drafts and settings inside the YouTube applet.", Modifier.padding(horizontal = Gutter, vertical = 14.dp), 13, muted)
}

/** Google's page was open for it, so it may hold a sign-in. Only the person can say that it may go. */
@Composable
private fun Unfinished(desk: Desk, person: Person) = Line(Glyph.PERSON, "Continue an unfinished sign-in", "Google's page was open here before. Choose to go on or remove it") { desk.sheet = Sheets.PersonMenu(person) }

/** A browser profile that an earlier version of the app marked. It may be a sign-in or something that was meant to go. */
@Composable
private fun Older(desk: Desk, person: Person) = Line(Glyph.PERSON, "Sign-in from an earlier version", "It is kept until you choose to open it or remove it") { desk.sheet = Sheets.PersonMenu(person) }

private fun Person.about() = detail.ifEmpty { if (guest) "Without an account" else "" }

@Composable
private fun PersonRow(person: Person, detail: String, modifier: Modifier, end: @Composable () -> Unit) = Column(modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = Gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Face(person, size = 40.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 11.dp)) {
            Label(person.title, size = 15, weight = FontWeight.Medium, lines = roomy(1))
            if (detail.isNotEmpty()) Label(detail, Modifier.padding(top = 1.dp), 13.5f, muted, lines = roomy(1))
        }
        end()
    }
    Divider()
}

/** Every account, in the order of the short list. The handle beside a name moves one up or down. */
@Composable
fun PeopleScreen(desk: Desk, @Suppress("UNUSED_PARAMETER") place: Place.People, room: PaddingValues) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(room)) {
    val app = desk.app
    val all = app.people.all
    var order by remember(all) { mutableStateOf(all) }
    var held by remember { mutableStateOf<String?>(null) }
    var shift by remember { mutableFloatStateOf(0f) }
    var high by remember { mutableIntStateOf(0) }
    val haptics = LocalHapticFeedback.current
    fun move(person: Person, to: Int): Boolean {
        val by = to - app.people.all.indexOfFirst { it.handle == person.handle }
        if (by != 0 && !app.people.move(person, by)) { order = app.people.all; app.tell("Could not save account order", open = true) }
        return true
    }
    Heading("On this phone")
    order.forEachIndexed { at, one -> key(one.handle) {
        val person = desk.named(one)
        val here = person.handle == desk.live.person.handle
        val mine = held == person.handle
        val lifted by animateFloatAsState(if (mine) 1f else 0f, Motion.quick(), label = "lifted")
        // The others slide to their new place from the old one.
        val from = animateFloatAsState(at.toFloat(), if (mine) androidx.compose.animation.core.snap() else Motion.settle(), label = "place")
        PersonRow(person, listOf(person.about(), if (here) "in use" else "").filter(String::isNotEmpty).joinToString(" · "),
            Modifier.zIndex(if (mine) 1f else 0f).onSizeChanged { high = it.height }.graphicsLayer {
                translationY = if (mine) shift else (from.value - at) * high
                scaleX = 1f + lifted * .02f; scaleY = scaleX
            }.background(if (mine) surface else paper).clickable(role = Role.Button, onClickLabel = "Options") { desk.sheet = Sheets.PersonMenu(person) },
            end = {
                if (order.size > 1) Box(Modifier.size(48.dp, 64.dp).semantics {
                    contentDescription = "Move ${person.title}"
                    customActions = listOfNotNull(if (at > 0) CustomAccessibilityAction("Move up") { move(person, at - 1) } else null, if (at < order.lastIndex) CustomAccessibilityAction("Move down") { move(person, at + 1) } else null)
                }.pointerInput(person.handle, all) {
                    detectDragGestures(
                        onDragStart = { shift = 0f; held = person.handle; haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                        onDragCancel = { held = null; order = all },
                        onDragEnd = { held = null; move(person, order.indexOfFirst { it.handle == person.handle }) },
                    ) { change, by ->
                        change.consume()
                        shift += by.y
                        val now = order.indexOfFirst { it.handle == person.handle }
                        val to = when { shift > high / 2f && now < order.lastIndex -> now + 1; shift < -high / 2f && now > 0 -> now - 1; else -> now }
                        if (to != now && high > 0) { order = order.toMutableList().apply { add(to, removeAt(now)) }; shift += (now - to) * high }
                    }
                }, Alignment.Center) { Icon(Glyph.DRAG, color = muted, size = 20.dp) }
                IconButton(Glyph.MORE, "Options for ${person.title}", color = muted, size = 20.dp) { desk.sheet = Sheets.PersonMenu(person) }
            })
    } }
    if (app.people.unfinished.isEmpty()) Line(Glyph.ADD, "Add another account") { app.add() }
    for (one in app.people.unfinished) Unfinished(desk, one)
    for (one in app.people.older) Older(desk, one)
    Label("Each account keeps its own sign-in, lists and settings on this phone. Removing one does not change anything at Google.", Modifier.padding(horizontal = Gutter, vertical = 14.dp), 13, muted)
}

/** What can be done with one account. Pages at Google and YouTube open only for the one in use. */
@Composable
internal fun PersonMenu(desk: Desk, asked: Person) {
    val person = desk.named(asked)
    val app = desk.app
    val here = person.handle == desk.live.person.handle
    fun leave() { desk.sheet = null }
    SheetTitle(person.title, person.detail)
    if (app.people.unfinished.any { it.handle == person.handle }) Line(Glyph.CHECK, "Continue the sign-in") { leave(); app.resume(person) }
    else if (app.people.older.any { it.handle == person.handle }) Line(Glyph.CHECK, "Open it", "Google asks you to sign in if nobody is") { leave(); app.resume(person) }
    else if (!here) Line(Glyph.CHECK, "Use this channel") { leave(); app.switch(person) }
    else {
        Line(Glyph.BELL, "Notifications") { leave(); desk.open(Place.Page(NOTICES, "Notifications")) }
        Line(Glyph.SWAP, "Switch channel", "Opens the original page") { leave(); desk.visit(Destination.SWITCH) }
        Line(Glyph.STATS, "YouTube Studio", "Opens the original page") { leave(); desk.visit(Destination.STUDIO) }
        Line(Glyph.OPEN, "Google Account", "Opens the original page") { leave(); desk.visit(Destination.GOOGLE) }
    }
    Line(Glyph.LEAVE, "Remove from this phone", tint = colors.error) { desk.sheet = Sheets.Forget(person) }
}
