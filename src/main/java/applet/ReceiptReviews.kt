package applet

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import computer.nirvana.moksha.runtime.Submission
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class ReviewProof(val main: Held, val playing: Held?)

internal fun reviewProof(owner: String, context: String, main: Held?, playing: Held?): ReviewProof? {
    if (owner.isBlank() || main?.owner != owner) return null
    return when (context) {
        MAIN -> ReviewProof(main, null)
        PLAYER -> if (playing?.owner == owner) ReviewProof(main, playing) else null
        else -> null
    }
}

/** A receipt can outlive the page that confirmed it. This queue has no way to send website input. */
internal class ReceiptReviews(
    private val proof: (String) -> ReviewProof?,
    private val pending: (Submission) -> Boolean,
    private val record: suspend (Submission, Outcome) -> Boolean,
    private val acknowledge: suspend (Submission) -> Boolean,
    private val forget: (Submission) -> Unit,
) {
    private data class Waiting(val result: Outcome, val previous: ReviewProof?)
    private val waiting = mutableStateMapOf<Submission, Waiting>()
    private val serial = Mutex()

    /** A failed review waits for a fresh proof. Do not spin on a refused or interrupted call. */
    internal fun ready(): Pair<Submission, Outcome>? {
        for ((write, review) in waiting) {
            val held = proof(write.context) ?: continue
            if (held != review.previous) return write to review.result
        }
        return null
    }

    suspend fun resume() {
        while (true) {
            val (write, result) = snapshotFlow { ready() }.filterNotNull().first()
            finish(write, result)
        }
    }

    suspend fun finish(write: Submission, result: Outcome): Boolean = serial.withLock {
        if (result != Outcome.DONE && result != Outcome.FAILED) return@withLock false
        if (waiting[write]?.let { it.result != result } == true) return@withLock false
        if (!pending(write)) {
            waiting.remove(write)
            return@withLock false
        }
        val held = proof(write.context)
        fun waitForProof(): Boolean {
            waiting[write] = Waiting(result, held)
            return false
        }
        if (held == null) return@withLock waitForProof()
        if (!record(write, result)) {
            waiting.remove(write)
            return@withLock false
        }
        // Recording the result waits for disk. The page or this exact attempt can change in the meantime.
        if (proof(write.context) != held) return@withLock waitForProof()
        if (!pending(write)) {
            waiting.remove(write)
            return@withLock false
        }
        if (!acknowledge(write) || proof(write.context) != held) return@withLock waitForProof()
        waiting.remove(write)
        if (!pending(write)) return@withLock false
        forget(write)
        true
    }
}
