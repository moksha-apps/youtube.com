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
    Others(desk) { leave(); app.add() }
    if (app.people.all.isNotEmpty() || app.people.unfinished.isNotEmpty() || app.people.older.isNotEmpty()) Line(Glyph.SETTINGS, "Manage accounts") { leave(); desk.open(Place.People()) }
    if (!desk.live.person.privateViewing) Line(Glyph.HIDE, "Turn on Incognito") { desk.sheet = Sheets.Private }
    Label("Each account keeps its own sign-in, drafts and settings inside the YouTube applet.", Modifier.padding(horizontal = Gutter, vertical = 14.dp), 13, muted)
}

/** What comes after the accounts: a new one, and the profiles that are not accounts. */
@Composable
private fun Others(desk: Desk, add: () -> Unit) {
    val people = desk.app.people
    if (people.unread) Label("The accounts saved on this phone could not be read. They were left as they are, and no account can be added until they can be read again.", Modifier.padding(horizontal = Gutter, vertical = 14.dp), 14, colors.body)
    else if (people.unfinished.isEmpty()) Line(Glyph.ADD, "Add another account", press = add)
    // Google's page was open for it, so it may hold a sign-in. Only the person can say that it may go.
    for (one in people.unfinished) Line(Glyph.PERSON, "Continue an unfinished sign-in", "Google's page was open here before. Choose to go on or remove it") { desk.sheet = Sheets.PersonMenu(one) }
    for (one in people.older) when (one.past) {
        Past.REMOVED -> Line(Glyph.LEAVE, "Finish removing an account", "You removed it in an earlier version. Its sign-in may still be on this phone") { desk.sheet = Sheets.Forget(one.person) }
        Past.PRIVATE -> Line(Glyph.HIDE, "Finish closing Incognito", "What an earlier version left of it may still be on this phone") { desk.sheet = Sheets.Forget(one.person) }
        Past.UNSURE -> Line(Glyph.PERSON, "Profile from an earlier version", "It may be an account you removed, so it does not open again") { desk.sheet = Sheets.PersonMenu(one.person) }
        Past.BEGUN -> Line(Glyph.PERSON, "Sign-in from an earlier version", "Google's page never opened in it. Choose to go on or remove it") { desk.sheet = Sheets.PersonMenu(one.person) }
    }
}

/** What an earlier build said about this profile. Null for an account and for a sign-in of this one. */
internal fun Desk.past(person: Person): Past? = app.people.older.find { it.person.handle == person.handle }?.past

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
    Others(desk, app::add)
    Label("Each account keeps its own sign-in, lists and settings on this phone. Removing one does not change anything at Google.", Modifier.padding(horizontal = Gutter, vertical = 14.dp), 13, muted)
}

/** What can be done with one account. Pages at Google and YouTube open only for the one in use. */
@Composable
internal fun PersonMenu(desk: Desk, asked: Person) {
    val person = desk.named(asked)
    val app = desk.app
    val here = person.handle == desk.live.person.handle
    fun leave() { desk.sheet = null }
    val past = desk.past(person)
    if (past == Past.UNSURE) {
        SheetTitle("Profile from an earlier version", "It may be an account you removed. It does not open again.")
        Line(Glyph.ADD, "Sign in with Google", "Starts anew. Nothing of the old profile is used") { leave(); app.add() }
        Line(Glyph.LEAVE, "Remove from this phone", tint = colors.error) { desk.sheet = Sheets.Forget(person) }
        return
    }
    SheetTitle(person.title, person.detail)
    if (app.people.unfinished.any { it.handle == person.handle }) Line(Glyph.CHECK, "Continue the sign-in") { leave(); app.resume(person) }
    else if (past != null) { if (past == Past.BEGUN) Line(Glyph.CHECK, "Continue the sign-in") { leave(); app.resume(person) } }
    else if (!here) Line(Glyph.CHECK, "Use this channel") { leave(); app.switch(person) }
    else {
        Line(Glyph.BELL, "Notifications") { leave(); desk.open(Place.Page(NOTICES, "Notifications")) }
        Line(Glyph.SWAP, "Switch channel", "Opens the original page") { leave(); desk.visit(Destination.SWITCH) }
        Line(Glyph.STATS, "YouTube Studio", "Opens the original page") { leave(); desk.visit(Destination.STUDIO) }
        Line(Glyph.OPEN, "Google Account", "Opens the original page") { leave(); desk.visit(Destination.GOOGLE) }
    }
    Line(Glyph.LEAVE, "Remove from this phone", tint = colors.error) { desk.sheet = Sheets.Forget(person) }
}
