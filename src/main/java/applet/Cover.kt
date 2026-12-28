package applet

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import computer.nirvana.moksha.runtime.MokshaSettings
import kotlinx.coroutines.delay

/** How long the first page may take before the wait is explained. */
private const val SLOW = 12_000L

/** Lies over everything for as long as it is not proven whose page is open. */
@Composable
fun Cover(app: App) {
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
            is State.Opening -> Waiting(app, state.person)
            is State.SigningIn -> Middle("Sign in with Google",
                if (state.refused) "The sign-in page did not open. Try again or check Moksha Settings."
                else "Google's own page opens here. This applet never sees your password.") {
                if (app.live?.website != true) Action("Open again", tone = Tone.MAIN) { app.signInAgain() }
                Others(app, state.person)
            }
            is State.Expired -> Middle("Signed out", "YouTube asks ${state.person.name.ifEmpty { "this account" }} to sign in again.") {
                Action("Sign in again", tone = Tone.MAIN) { app.signInAgain() }
                Others(app, state.person)
            }
            is State.Broken -> Middle("YouTube didn't open", "YouTube didn't answer. Check your connection and try again.", Art.PEAK) {
                Action("Try again", tone = Tone.MAIN, icon = Glyph.REFRESH) { app.retry() }
                if (state.person == Person.GUEST) Action("Sign in") { app.add() }
                Others(app, state.person)
            }
            is State.Open -> Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner() }
        }
    }
}

/** The shape of the first page. A long wait says why, and the page opens by itself as soon as YouTube answers. */
@Composable
private fun ColumnScope.Waiting(app: App, person: Person) {
    var slow by remember(person) { mutableStateOf(false) }
    LaunchedEffect(person) { delay(SLOW); slow = true }
    val offline = app.reach.offline
    Notice(offline || slow, if (offline) "You're offline. YouTube opens when the connection is back." else "YouTube is taking a while. It opens here as soon as it answers.",
        if (offline) Glyph.OFFLINE else Glyph.CLOCK) {
        if (!offline) Action("Try again", tone = Tone.PLAIN, small = true) { slow = false; app.retry() }
        Others(app, person)
    }
    CardBones(3)
}

@Composable
private fun BrowserSettings(app: App) = IconButton(Glyph.SETTINGS, "Moksha Settings") { MokshaSettings.show(app.activity) }

@Composable
private fun Middle(title: String, detail: String, art: Art = Art.ARCH, actions: @Composable RowScope.() -> Unit) =
    Box(Modifier.fillMaxSize(), Alignment.CenterStart) { Blank(title, detail, art, actions = actions) }

@Composable
private fun Others(app: App, person: Person) {
    val next = app.people.all.firstOrNull { it.handle != person.handle } ?: Person.GUEST
    if (person.privateViewing) Action("Leave Incognito") { app.switch(app.people.current) }
    else if (!person.guest) Action(if (next.guest) "Use as guest" else "Use ${next.name}") { app.switch(next) }
}
