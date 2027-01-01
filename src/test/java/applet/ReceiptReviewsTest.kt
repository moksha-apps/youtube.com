package applet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import computer.nirvana.moksha.runtime.Submission
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class ReceiptReviewsTest {
    private val account = "current"
    private val write = Submission(PLAYER, "setLike", "AAAAAAAAAAA", "submission", "attempt", "7")
    private var main by mutableStateOf<Held?>(Held(account, 1))
    private var playing by mutableStateOf<Held?>(Held(account, 2))
    private var stored: Submission? = write
    private val recorded = mutableListOf<Pair<Submission, Outcome>>()
    private val acknowledged = mutableListOf<Submission>()
    private var saving: () -> Unit = {}
    private var reviewing: () -> Boolean = { true }

    private val reviews = ReceiptReviews(
        proof = { reviewProof(account, it, main, playing) },
        pending = { stored == it },
        record = { identity, result -> recorded.add(identity to result); saving(); true },
        acknowledge = { identity -> acknowledged.add(identity); reviewing() },
        forget = { identity -> assertEquals(stored, identity); stored = null },
    )

    @Test fun proofRestorationWakesTheReviewerWithoutAnotherButtonPress() = runBlocking {
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) { reviews.resume() }
        try {
            main = null
            assertFalse(reviews.finish(write, Outcome.DONE))
            Snapshot.sendApplyNotifications()
            yield()
            main = Held("other", 3)
            Snapshot.sendApplyNotifications()
            yield()
            assertTrue(acknowledged.isEmpty())
            main = Held(account, 4)
            Snapshot.sendApplyNotifications()
            withTimeout(2_000) { while (stored != null) yield() }
            assertEquals(listOf(write), acknowledged)
        } finally { watcher.cancelAndJoin() }
    }

    @Test fun proofChangingDuringHostAcknowledgementKeepsTheExactAttempt() = runBlocking {
        reviewing = { playing = null; true }
        assertFalse(reviews.finish(write, Outcome.DONE))
        assertEquals(write, stored)
        assertNull(reviews.ready())
        playing = Held(account, 3)
        reviewing = { true }
        val (identity, result) = reviews.ready()!!
        assertTrue(reviews.finish(identity, result))
        assertEquals(listOf(write, write), acknowledged)
        assertNull(stored)
    }

    @Test fun anInterruptedSaveWaitsForTheOriginalAccountInBothContexts() = runBlocking {
        saving = { playing = null }
        assertFalse(reviews.finish(write, Outcome.DONE))
        assertTrue(acknowledged.isEmpty())
        assertNull(reviews.ready())
        playing = Held("other", 3)
        assertNull(reviews.ready())
        playing = Held(account, 4)
        main = Held("other", 5)
        assertNull(reviews.ready())
        main = Held(account, 6)
        saving = {}
        val (identity, result) = reviews.ready()!!
        assertEquals(write, identity)
        assertEquals(Outcome.DONE, result)
        assertTrue(reviews.finish(identity, result))
        assertEquals(listOf(write), acknowledged)
        assertEquals(listOf(write to Outcome.DONE, write to Outcome.DONE), recorded)
        assertNull(stored)
        assertNull(reviews.ready())
    }

    @Test fun aLostReviewResponseCanOnlyRepeatTheReviewOnFreshProof() = runBlocking {
        reviewing = { false }
        assertFalse(reviews.finish(write, Outcome.FAILED))
        assertEquals(write, stored)
        assertNull(reviews.ready())
        playing = Held(account, 3)
        val (identity, result) = reviews.ready()!!
        assertEquals(Outcome.FAILED, result)
        reviewing = { true }
        assertTrue(reviews.finish(identity, result))
        assertEquals(listOf(write, write), acknowledged)
        assertNull(stored)
        assertNull(reviews.ready())
    }

    @Test fun aNewAttemptForTheSameTargetCannotBeCleared() = runBlocking {
        main = null
        assertFalse(reviews.finish(write, Outcome.DONE))
        assertTrue(recorded.isEmpty())
        val replacement = write.copy(attemptId = "different")
        stored = replacement
        main = Held(account, 3)
        val (identity, result) = reviews.ready()!!
        assertFalse(reviews.finish(identity, result))
        assertEquals(replacement, stored)
        assertTrue(recorded.isEmpty())
        assertTrue(acknowledged.isEmpty())
        assertNull(reviews.ready())
    }

    @Test fun anUnknownOutcomeCannotAcknowledgeAndABrowseReceiptNeedsOnlyMainProof() = runBlocking {
        playing = null
        val browse = write.copy(context = MAIN, command = "setRow")
        stored = browse
        assertFalse(reviews.finish(browse, Outcome.UNSURE))
        assertTrue(recorded.isEmpty())
        assertTrue(acknowledged.isEmpty())
        assertNull(reviews.ready())
        assertTrue(reviews.finish(browse, Outcome.DONE))
        assertEquals(listOf(browse), acknowledged)
        assertNull(stored)
    }
}
