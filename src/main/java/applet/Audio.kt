package applet

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The sound of the page that plays. This is the only place that may ask the browser for it, and everything about it is
 * one [state]:
 *
 *     NONE -> UNSURE -> SILENT -> ASKED -> HEARD
 *                          ^        |        |
 *                          +---- HUSHING <---+
 *
 * Only a page whose silence is confirmed may be asked for sound. Any end leads through HUSHING, and only the browser's
 * own yes leads out of it. Everything here runs on the main thread, and the browser does what it is told in that order.
 * [tell] passes a request on and says whether the browser confirmed it. [stuck] is called when it never does.
 */
@Stable
class Audio(private val scope: CoroutineScope, private val tell: suspend (muted: Boolean) -> Boolean, private val stuck: suspend () -> Unit) {
    enum class State { NONE, UNSURE, SILENT, ASKED, HEARD, HUSHING }
    var state by mutableStateOf(State.NONE)
        private set
    /** Something may be heard: the browser was asked for sound and has not confirmed since that there is none. */
    val may get() = state == State.ASKED || state == State.HEARD || state == State.HUSHING
    val quiet get() = state == State.SILENT || state == State.NONE

    private val main = Handler(Looper.getMainLooper())
    private var asking: Job? = null
    /** The request that counts. One that was taken back says nothing any more. */
    private var asked: Any? = null
    private var hushing: Job? = null

    /** A new page has its sound until the browser says otherwise. */
    fun mounted() { state = State.UNSURE }
    /** The page is gone, and its sound with it. */
    fun gone() { asked = null; asking?.cancel(); state = State.NONE }

    /**
     * Asks for sound for as long as [lasts] says yes. It is asked again as the very last thing before the browser gets
     * the request, and once more after its answer. [silence] takes a request back that the browser has not read yet.
     */
    fun release(lasts: () -> Boolean, heard: () -> Unit, refused: () -> Unit) {
        if (state != State.SILENT || !lasts()) return
        state = State.ASKED
        val own = Any()
        asked = own
        asking = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // The request waits behind whatever the main thread still has to do. This stands right before it in that line.
            main.post { if (asked === own && !lasts()) silence() }
            val done = tell(false)
            if (asked !== own) return@launch
            if (done && lasts()) { state = State.HEARD; heard() }
            else { silence(); if (!done) refused() }
        }
    }

    /** Ends the sound in this very call, also one that was only asked for. */
    fun silence() {
        // A request that still waits in the line is dropped. One that was carried out is undone by the next lines.
        asked = null
        asking?.cancel()
        if (quiet || hushing?.isActive == true && !(state == State.ASKED || state == State.HEARD)) return
        if (may) state = State.HUSHING
        hushing?.cancel()
        hushing = scope.launch(start = CoroutineStart.UNDISPATCHED) { if (!silent() && state != State.NONE) stuck() }
    }

    /** Whether the browser confirms that the page is silent. Nothing is asked to start before it has. */
    suspend fun silent(): Boolean {
        if (state == State.ASKED || state == State.HEARD) silence()
        repeat(4) { turn ->
            if (turn > 0) delay(300)
            if (state == State.SILENT) return true
            if (state == State.NONE) return false
            // Sound is only asked for once it is silent. So somebody else had the yes this waited for, and a new request stands.
            if (state == State.ASKED || state == State.HEARD) return true
            if (tell(true) && state != State.NONE) {
                if (state == State.UNSURE || state == State.HUSHING) state = State.SILENT
                return true
            }
        }
        return state == State.SILENT
    }
}
