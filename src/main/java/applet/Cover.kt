package applet

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** How long the first page may take before the wait is explained. */
private const val SLOW = 12_000L

/** Lies over everything for as long as it is not proven whose page is open. */
@Composable
fun Cover(app: App) = Box(Modifier.fillMaxSize()) {
    Closed(app)
    // The page of what is covered, or of somebody whose things are closed already, is not confirmed to be silent yet.
    app.sounding?.let { StopChip(it, Modifier.align(Alignment.TopCenter).padding(top = px(LocalFrame.current.top) + 6.dp)) }
}

@Composable
private fun Closed(app: App) {
    val state = app.state
    if (state == State.Welcome) {
        Welcome({ app.chooseEntry(true) }, { app.chooseEntry(false) }) { BrowserSettings(app) }
        return
    }
    val frame = LocalFrame.current
    Column(Modifier.fillMaxSize().background(paper).pointerInput(Unit) { detectTapGestures { } }.padding(top = px(frame.top), bottom = px(frame.bottom))) {
        PageBar("YouTube") {
            if ((app.state as? State.Opening)?.person == Person.GUEST && app.live != null) Action("Sign in", Modifier.padding(horizontal = 6.dp), Tone.PLAIN, small = true) { app.add() }
            BrowserSettings(app)
        }
        when (state) {
            State.Welcome -> Unit
            is State.Choosing -> Middle("Who is watching?", state.note.ifEmpty { if (app.people.stale) App.STALE else if (app.people.frozen) app.stuck else if (app.people.asks) App.RETURNED else "Choose an account or watch as a guest. Nothing opens before that." }.let { if (app.returns) "${it.trimEnd('.')}. ${App.RETURNS}." else it }) {
                Action("Use as guest", tone = Tone.MAIN) { app.switch(Person.GUEST) }
                Accounts(app)
                if (app.returns) Action(App.RETURN) { app.goBack() }
                if (app.people.unread || app.people.fixed) Action("Try again") { app.reread() }
                if (!app.people.frozen) Action("Sign in") { app.add() }
                if (app.unerased) {
                    Action(App.FINISH) { app.finishRemoving() }
                    Label("${app.left}.", Modifier.fillMaxWidth(), 13, muted)
                }
            }
            is State.Found -> if (state.person.guest) Middle("The guest browser is signed in", "You chose to watch as a guest, but somebody is signed in to YouTube there. Nothing of that account is shown" + if (app.allowed(state)) " unless you open it." else ", and it can't be opened while something saved about an account on this phone doesn't fit together.") {
                Accounts(app)
                if (!app.people.frozen) Action("Sign in") { app.add() }
                if (app.allowed(state)) Action("Open that account") { app.allow(state) }
            } else Middle("A different channel is open here", "This account was used with another YouTube channel on this phone before. Nothing of the channel that is open now is shown" + if (app.allowed(state)) " unless you open it." else ", and it can't be opened while something saved about an account on this phone doesn't fit together.") {
                if (app.allowed(state)) Action("Open this channel") { app.allow(state) }
                Action("Use as guest") { app.switch(Person.GUEST) }
                if (app.people.all.size > 1) Accounts(app)
            }
            is State.Opening -> Waiting(app, state.person)
            is State.SigningIn -> Middle("Sign in with Google",
                if (state.refused) "The sign-in page did not open. Try again or check Moksha Settings."
                else "Google's own page opens here. This applet never sees your password.") {
                if (app.live?.website != true) Action("Open again", tone = Tone.MAIN) { app.signInAgain() }
                Others(app, state.person)
            }
            is State.Broken -> Middle(if (state.unkept) "This account couldn't be kept" else if (state.loud) "The page can't be silenced" else "YouTube didn't open",
                if (state.unkept) "This phone couldn't write it down. Its sign-in is still here. ${if (app.returns) "What was saved about the accounts is damaged. ${App.RETURNS}." else if (app.people.failed) "${App.FAILED}." else "Free some space and try again."}" else if (state.loud) App.LOUD else "YouTube didn't answer. Check your connection and try again.", Art.PEAK) {
                Action("Try again", tone = Tone.MAIN, icon = Glyph.REFRESH) { app.retry() }
                if (state.unkept && app.returns) Action(App.RETURN) { app.goBack() }
                if (state.person == Person.GUEST) Action("Sign in") { app.add() }
                Others(app, state.person)
            }
            is State.Open -> Waiting(app, app.attempt.person)
        }
    }
}

/** The shape of the first page. A long wait says why, and the page opens by itself as soon as YouTube answers. */
@Composable
private fun ColumnScope.Waiting(app: App, person: Person) {
    val attempt = app.attempt
    var slow by remember(attempt) { mutableStateOf(false) }
    LaunchedEffect(attempt) { delay(SLOW); slow = true }
    val offline = app.reach.offline
    Notice(offline || slow, if (offline) "You're offline. YouTube opens when the connection is back." else "YouTube is taking a while. It opens here as soon as it answers.",
        if (offline) Glyph.OFFLINE else Glyph.CLOCK) {
        Action("Try again", tone = Tone.PLAIN, small = true) { slow = false; app.retry() }
        Others(app, person)
    }
    // The page below shows the same shapes, and either goes on where the other was.
    CardBones(3, remember { (app.desk?.place as? Place.Page)?.shapes ?: app.shapes })
}

@Composable
private fun BrowserSettings(app: App) = IconButton(Glyph.SETTINGS, "Moksha Settings") { app.mokshaSettings() }

@Composable
private fun Middle(title: String, detail: String, art: Art = Art.ARCH, actions: @Composable RowScope.() -> Unit) =
    // With long words or large text the buttons lie below the screen, so the page can be moved.
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Alignment.CenterStart) { Blank(title, detail, art, actions = actions) }

@Composable
internal fun Others(app: App, person: Person) {
    val before = app.before.takeIf { app.attempt.adding && app.attempt.person.handle == person.handle && it?.handle != person.handle }
    // Nobody is proven here, so no account is named.
    when {
        person.privateViewing -> Action("Leave Incognito", small = true) { app.leavePrivate() }
        before != null -> Action("Go back", small = true) { app.switch(before) }
        !person.guest -> Action("Use as guest", small = true) { app.switch(Person.GUEST) }
        else -> Accounts(app)
    }
}

/** The accounts of this phone by their place in the list, since nobody is proven here. */
@Composable
private fun Accounts(app: App) = app.people.all.let { all -> all.forEachIndexed { at, one -> Action(if (all.size == 1) "Use your account" else "Use account ${at + 1}", small = true) { app.switch(one) } } }
