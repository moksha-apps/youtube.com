package applet

import android.view.KeyEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable as clicks
import androidx.compose.foundation.combinedClickable as holds
import androidx.compose.foundation.selection.toggleable as toggles

// A press begins on one thing and acts a moment later. What it acts on must still be what the finger came down on, so
// the presses of the applet's own pages go through here. Without an import, these are the ones every screen uses.

/** What a press belongs to. FREE is for what may always act, such as the buttons that stop the sound, and the tabs. */
internal enum class Grip { FREE, PAGE, VIDEO }

/** The keys that press something. No other one, such as those for the volume, is any part of a press. */
internal val PRESSING = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE)

internal val LocalGrip = staticCompositionLocalOf { Grip.FREE }

/**
 * What the finger on the glass, and each key that is held, found when it came down. They are kept apart, so none of them
 * can take away what another one found. A screen reader's press has neither, and counts as it is.
 */
class Touch(private val app: App) {
    private class Found(val desk: Desk?, val place: Place?, val showing: Showing?, val main: Held?, val video: String?, val playing: Held?)
    /** A finger or a key in one window. The finger has no [code]. */
    private data class Hold(val window: Any, val code: Int)
    private val found = HashMap<Hold, Found>()
    /** The one whose own event is being passed on. */
    private var acting: Hold? = null
    private fun look() = app.desk.let { Found(it, it?.place, it?.showing, it?.live?.main?.now, it?.player?.id, it?.live?.playing?.now) }

    fun began(window: Any = this, code: Int = 0) { app.stays(); found[Hold(window, code)] = look() }
    fun ended(window: Any = this, code: Int = 0) { found -= Hold(window, code) }
    /** The window goes or loses the keys, so the end of what is held there may never come. */
    fun left(window: Any = this) { found.keys.removeAll { it.window === window && (it.code != 0 || window !== this) } }
    /** A press by touch or by a key acts while its last event is passed on. */
    fun <T> during(code: Int, pass: () -> T): T { acting = Hold(this, code); try { return pass() } finally { acting = null } }

    /** Whether the page and the proof are those the press began with. A proof that went and came back is another one. */
    internal fun holds(grip: Grip): Boolean {
        if (grip == Grip.FREE) return true
        val by = acting
        // A long press acts by itself, between two events. With several things held nobody can say whose it is.
        val was = if (by != null) found[by] ?: return false else if (found.size > 1) return false else found.values.firstOrNull() ?: return true
        val now = look()
        fun kept(was: Held?, now: Held?) = was == null || was == now
        return was.desk === now.desk && was.place === now.place && was.showing === now.showing && kept(was.main, now.main) &&
            (grip == Grip.PAGE || was.video == now.video && kept(was.playing, now.playing))
    }
}

/** [act], but only when what the press began on is still there. */
@Composable
private fun held(act: () -> Unit): () -> Unit {
    val app = LocalStop.current
    val grip = LocalGrip.current
    return { if (app == null || app.touch.holds(grip)) { app?.stays(); act() } }
}

@Composable
internal fun Modifier.clickable(enabled: Boolean = true, onClickLabel: String? = null, role: Role? = null, onClick: () -> Unit) =
    clicks(enabled, onClickLabel, role, onClick = held(onClick))

@Composable
internal fun Modifier.clickable(source: MutableInteractionSource?, indication: Indication?, enabled: Boolean = true, onClickLabel: String? = null, role: Role? = null, onClick: () -> Unit) =
    clicks(source, indication, enabled, onClickLabel, role, held(onClick))

@Composable
internal fun Modifier.toggleable(value: Boolean, role: Role? = null, change: () -> Unit): Modifier {
    val act = held(change)
    return toggles(value, role = role) { act() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.pressing(label: String, hold: () -> Unit, tap: () -> Unit) =
    holds(onClickLabel = label, onLongClickLabel = "More", onLongClick = held(hold), onClick = held(tap))
