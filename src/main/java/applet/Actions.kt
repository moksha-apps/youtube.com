package applet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.contracts.FailureCode
import computer.nirvana.moksha.runtime.Submission
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class Outcome { DONE, FAILED, UNSURE }

/**
 * One change on YouTube: [effect] on [id], from [now] to [to]. [path] is where YouTube itself shows that very thing, and
 * [title] and [how] tell the person what to do there. [lists] show something else afterwards.
 */
data class Change(val effect: String, val id: String, val now: String, val to: String, val title: String, val how: String, val path: String, val name: String, val lists: List<String> = emptyList()) {
    val key get() = "$effect $id"
}

/**
 * Everything that changes something on YouTube. An effect is sent from here only when it stands in [SENT]. For every
 * other one YouTube's own page opens at that thing and the person does it there, because nobody has seen yet how the
 * website says which thing its button would change.
 */
class Actions(private val desk: Desk) {
    /** The page and the command each effect goes through. An effect comes in once its button was seen on the website with its target and its change on it. */
    private val SENT = emptyMap<String, Pair<String, String>>()

    private val running = HashSet<String>()
    /** Something that was sent has not reached its end yet. */
    val busy get() = running.isNotEmpty()

    /** What YouTube said at [at], when it was asked again. Empty when the person was on the website and YouTube has not said since. */
    private data class Picked(val to: String, val at: Long)
    private val chosen = mutableStateMapOf<String, Picked>()
    /** How something is now, when the page said [told] at [at]. The newer one counts. Empty when that is not known. */
    fun now(key: String, told: String, at: Long) = chosen[key]?.takeIf { it.at >= at }?.to ?: told
    /** When the person last went to the website to change what they follow. */
    private var followed by mutableLongStateOf(0L)
    /** Whether the person follows the channel, as far as is known. Only its id says which channel it is. A handle can move. */
    fun follows(channel: String, told: Boolean?, at: Long): Boolean? = when {
        told == null -> null
        channel.startsWith("@") -> told.takeIf { at > followed }
        else -> now("subscribed $channel", "$told", at).toBooleanStrictOrNull()
    }

    /** What the person is on the website for. */
    private val visiting = HashMap<String, Change>()

    fun like(id: String, now: String, to: String, short: Boolean = false) {
        val kind = if (short) "Short" else "video"
        press(Change("like", id, now, to, when (to) { "like" -> "Like this $kind"; "dislike" -> "Dislike this $kind"; else -> "Take back your rating" },
            "YouTube opens at this $kind. Press ${if (to == "dislike" || to == "none" && now == "dislike") "Dislike" else "Like"} there.", if (short) "/shorts/$id" else "/watch?v=$id", desk.player.title, listOf("/playlist?list=LL")))
    }

    fun save(id: String, title: String, short: Boolean = false) = press(Change("saved", id, "", "", "Save to a playlist",
        "YouTube opens at this ${if (short) "Short" else "video"}. Press Save there and choose your playlists.", if (short) "/shorts/$id" else "/watch?v=$id", title, SAVED))

    fun subscribe(channel: String, name: String, now: Boolean, to: Boolean) = press(Change("subscribed", channel, "$now", "$to", if (to) "Subscribe to ${name.ifEmpty { "this channel" }}" else "Unsubscribe from ${name.ifEmpty { "this channel" }}",
        if (to) "YouTube opens at this channel. Press Subscribe there." else "YouTube opens at this channel, where you can unsubscribe.", if (channel.startsWith("@")) "/$channel" else "/channel/$channel", name.ifEmpty { "Channel" }, FOLLOWED))

    fun keep(list: String, name: String, now: Boolean, to: Boolean) = press(Change("kept", list, "$now", "$to", if (to) "Save “$name”" else "Remove “$name”",
        "YouTube opens at this playlist. Its own button ${if (to) "saves it" else "takes it out of your library"}.", "/playlist?list=$list", name, listOf("/feed/library", "/feed/playlists")))

    /** What YouTube's menu of a video in a list offers. */
    fun row(video: Video, from: From, act: String) {
        // YouTube has no address for one row, so the page with the list is as near as it gets.
        val list = if (from.context == PLAYER) "/watch?v=${from.path.substringAfter(':')}" else from.path
        val where = "“${video.title}”"
        press(when (act) {
            "later" -> Change("later", video.id, "", "", "Save to Watch later", "YouTube opens at $where. Press Save there and choose Watch later.", video.path, video.title, SAVED)
            "take" -> Change("take", video.key, "", "", "Remove from this playlist", "YouTube opens this playlist. Open the menu of $where there and remove it.", list, "Playlist", listOf(from.path, "/feed/library", "/feed/playlists"))
            "forget" -> Change("forget", video.key, "", "", "Remove from history", "YouTube opens your history. Open the menu of $where there and remove it.", list, "History", listOf(from.path, "/feed/library"))
            "block" -> Change("block", video.id, "", "", "Don't recommend ${video.by.name.ifEmpty { "this channel" }}", "$SUGGESTS Open the menu of $where there, if it is shown.", list, "YouTube")
            else -> Change("hide", video.id, "", "", "Not interested", "$SUGGESTS Open the menu of $where there, if it is shown.", list, "YouTube")
        })
    }

    private fun press(change: Change) {
        if (desk.live.guest) return desk.app.tell("Sign in to do this", "Sign in", open = true) { desk.app.add() }
        val through = SENT[change.effect]
        if (through == null) desk.sheet = Sheets.There(change) else send(change, through.first, through.second)
    }

    /**
     * Opens YouTube at the thing itself. Once that page is in front, what was known about the thing may be over. Having
     * been there says nothing about an earlier try.
     */
    fun visit(change: Change) {
        desk.sheet = null
        desk.app.website(change.path, change.name, shown = {
            visiting[change.key] = change
            val now = System.currentTimeMillis()
            if (change.effect == "subscribed") followed = now
            if (change.effect in READ) chosen[change.key] = Picked("", now)
        })
    }

    /** Back from the website, with the same account. Until YouTube says how something is now, nothing is claimed about it. */
    fun returned() {
        val back = visiting.values.toList()
        visiting.clear()
        for (change in back) if (change.lists.isNotEmpty()) desk.changed(*change.lists.toTypedArray())
        for ((key, asked) in chosen.filter { it.value.to.isEmpty() && !it.key.startsWith("subscribed @") }) desk.scope.launch {
            val question = args("effect" to key.substringBefore(' '), "id" to key.substringAfter(' '), "turn" to UUID.randomUUID().toString())
            val said = withTimeoutOrNull(20_000) {
                var said = ""
                while (said.isEmpty()) { said = desk.feeds.tell("look", question)?.optString("said").orEmpty(); if (said.isEmpty()) delay(300) }
                said
            } ?: return@launch
            // Another visit since then makes this answer an old one.
            if (chosen[key] == asked) chosen[key] = Picked(said, System.currentTimeMillis())
        }
    }

    /** Tries about the same thing that were sent, by this version or an earlier one, and that YouTube never confirmed. */
    fun unsettled(change: Change): List<Submission> = desk.prefs.unsettled().filter { write ->
        // An earlier version named a playlist after the video, and what a menu did after its row.
        val (effect, id) = when (write.command) {
            "setLike" -> "like" to write.target
            "setSubscribed", "setFollowing" -> "subscribed" to write.target
            "setSaved" -> "saved" to write.target.substringBefore('.')
            "setKept" -> "kept" to write.target
            else -> write.target.substringAfterLast('.') to write.target.substringBeforeLast('.')
        }
        effect == change.effect && (id == change.id || id.substringBefore(' ') == change.id)
    }
    /** The person wants to hear no more of this very try. It stays unconfirmed, and nothing about it is sent again. */
    fun hide(attempt: Submission) = desk.prefs.hide(attempt)

    /** Tells the host that a write is over, and forgets it only then. */
    private suspend fun settled(write: Submission): Boolean {
        try { desk.live.session.markReviewed(write) } catch (failure: ClientFailure) {
            // `conflict` means that it was reviewed already, or that the host never heard of it.
            if (failure.code != FailureCode.conflict) return false
        }
        desk.prefs.settled(write)
        return true
    }

    private fun tell(text: String) { if (desk.app.desk === desk) desk.app.tell(text) }

    /** Sends one change once. While an earlier try about the same thing is open, the person looks at that first. */
    private fun send(change: Change, context: String, command: String) {
        if (unsettled(change).isNotEmpty()) { desk.sheet = Sheets.There(change); return }
        if (!running.add(change.key)) return tell("YouTube is still working on your last change to this")
        desk.scope.launch {
            val result = try { submit(change, context, command) } finally { running -= change.key }
            // Only what YouTube confirmed is shown as done.
            if (result == Outcome.DONE) chosen[change.key] = Picked(change.to, System.currentTimeMillis())
            if (result != Outcome.FAILED) desk.changed(*change.lists.toTypedArray())
            if (result == Outcome.FAILED) tell("YouTube did not change this")
            if (result == Outcome.UNSURE && desk.app.desk === desk) desk.sheet = Sheets.There(change)
        }
    }

    private suspend fun submit(change: Change, context: String, command: String): Outcome {
        val session = desk.live.session
        return try {
            // Both pages have to be this account's now. The page that plays proves only itself.
            val proofs = setOf(desk.live.main, if (context == MAIN) desk.live.main else desk.live.playing)
                .associateWith { proof -> proof.take()?.takeIf { it.owner == desk.owner } ?: return Outcome.FAILED }
            val visit = desk.live.visits
            val write = Submission(context, command, change.id, UUID.randomUUID().toString(), UUID.randomUUID().toString(), session.actionRevision(context, command, change.id))
            if (!desk.prefs.sent(change.key, write)) return Outcome.FAILED
            // Writing that down took a moment, in which either page may have become somebody else's.
            if (desk.app.desk !== desk || desk.app.checking || desk.live.website || desk.live.visits != visit || desk.player.away || proofs.any { (proof, held) -> proof.held.value != held }) {
                desk.prefs.settled(write)
                return Outcome.FAILED
            }
            val receipt = session.perform(write, args("effect" to change.effect, "id" to change.id, "now" to change.now, "to" to change.to, "owner" to desk.me), Json).await()
            when (receipt.status) {
                "confirmed" -> { settled(write); Outcome.DONE }
                "uncertain" -> if (carried(write)) Outcome.DONE else Outcome.UNSURE
                else -> { settled(write); Outcome.FAILED }
            }
        } catch (failure: ClientFailure) {
            // The page or the account went away in between, so nobody can say whether it was done.
            if (failure.code in setOf(FailureCode.contextReplaced, FailureCode.ownerChanged, FailureCode.deadline)) Outcome.UNSURE else Outcome.FAILED
        }
    }

    /**
     * The website moves its page while it answers, which ends the watch over a write. What it answered still counts,
     * once the page is proven to be the same account's again.
     */
    private suspend fun carried(write: Submission): Boolean = withTimeoutOrNull(8_000) {
        val main = write.context == MAIN
        if ((if (main) desk.live.main else desk.live.playing).take()?.owner != desk.owner) return@withTimeoutOrNull false
        while ((if (main) desk.feeds else desk.around).tell("carried", args("id" to write.submissionId))?.optBoolean("done") != true) delay(250)
        settled(write)
    } == true

    private companion object {
        /** What YouTube can be asked about again. */
        val READ = setOf("like", "subscribed", "kept")
        val SAVED = listOf("/playlist?list=WL", "/feed/library", "/feed/playlists")
        val FOLLOWED = listOf("/feed/subscriptions", "/feed/channels")
        const val SUGGESTS = "YouTube chooses its suggestions anew each time."
    }
}
