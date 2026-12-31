package applet

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.sdk.Session
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Whose page it is, by the opaque name the host gives. [turn] is new each time, so readers know to start again. */
data class Held(val owner: String, val turn: Long)

/**
 * Whether one page of the website is proven to be somebody's right now. The host ends the proof whenever that page
 * moves, and each page is proven by itself.
 */
class Proof(private val session: Session, private val context: String, private val scope: CoroutineScope) {
    private val current = MutableStateFlow<Held?>(null)
    val held: StateFlow<Held?> = current.asStateFlow()
    /** The same for the screens. It changes in the moment the proof does, so nothing is drawn once more without it. */
    var now by mutableStateOf<Held?>(null)
        internal set
    private val taking = Mutex()
    /** How often it was proven. It only rises, so a reader can tell the next proof from one that came and went. */
    var turns = 0L
        private set
    /** Rises whenever the proof ends. An answer to a question from before that says nothing about now. */
    private var ends = 0L

    /** Nothing is proven while the applet is hidden or the person uses the website. */
    var resting = false
        set(value) { field = value; if (value) end() }

    /** The host only proves a page that is on screen. Until then a question waits instead of asking again and again. */
    val seen = MutableStateFlow(true)

    private fun end() { ends++; put(null) }
    private fun put(held: Held?) { now = held; current.value = held }

    private var asking: Job? = null

    /** The question from before would not be believed any more, so only one is ever open. */
    fun lost() {
        end()
        asking?.cancel()
        if (!resting) asking = scope.launch { take(Long.MAX_VALUE) }
    }

    suspend fun take(within: Long = 20_000): Held? = withTimeoutOrNull(within) {
        taking.withLock {
            current.value?.let { return@withTimeoutOrNull it }
            // A page that does not answer soon is asked less and less often, but never given up.
            val since = SystemClock.elapsedRealtime()
            var pause = 100L
            while (!resting) {
                if (!seen.value) { seen.first { it }; continue }
                val asked = ends
                val owner = try { session.accountScope(context) } catch (_: ClientFailure) { null }
                if (asked != ends) continue
                if (owner != null) return@withTimeoutOrNull Held(owner, ++turns).also(::put)
                delay(pause)
                pause = (pause * 3 / 2).coerceAtMost(if (SystemClock.elapsedRealtime() - since < 60_000) 1_000 else 4_000)
            }
            null
        }
    }
}
