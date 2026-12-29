package applet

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

internal val LocalGrip = staticCompositionLocalOf { Grip.FREE }

/** What the finger on the glass, or a key that is held, found when it came down. A screen reader's press has neither. */
class Touch(private val app: App) {
    private class Found(val desk: Desk?, val place: Place?, val showing: Showing?, val main: Held?, val video: String?, val playing: Held?)
    private var found: Found? = null
    private fun look() = app.desk.let { Found(it, it?.place, it?.showing, it?.live?.main?.now, it?.player?.id, it?.live?.playing?.now) }

    fun began() { found = look() }
    fun ended() { found = null }

    /** Whether the page and the proof are those the press began with. A proof that went and came back is another one. */
    internal fun holds(grip: Grip): Boolean {
        val was = found ?: return true
        if (grip == Grip.FREE) return true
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
    return { if (app == null || app.touch.holds(grip)) act() }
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
