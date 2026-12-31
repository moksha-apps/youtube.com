package applet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.contracts.FailureCode
import computer.nirvana.moksha.runtime.Submission
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class Outcome { DONE, FAILED, UNSURE, WEBSITE, CHANNEL }

/**
 * One change on YouTube: [effect] on [id], from [now] to [to]. [path] is where YouTube itself shows that very thing, and
 * [title] and [how] tell the person what to do there. [lists] show something else afterwards.
 */
data class Change(val effect: String, val id: String, val now: String, val to: String, val title: String, val how: String, val path: String, val name: String, val lists: List<String> = emptyList(), val entry: String = "") {
    val key get() = "$effect $id"
    val target get() = if (entry.isEmpty()) id else "$id $entry"
}

/** Serialize changes so each observed answer belongs to just one pending press. */
class Actions(private val desk: Desk) {
    private var running by mutableStateOf<String?>(null)
    val busy get() = running != null
    fun pending(key: String) = running == key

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

    /** Resolve an unknown state only while the same menu and proofs are still present. */
    suspend fun checkSubscription(sheet: Sheets.Subscription): Boolean? {
        val main = desk.live.main.now ?: return null
        val playing = desk.live.playing.now
        val owner = desk.me
        val visit = desk.live.visits
        fun current() = desk.proven && desk.inSight && !desk.live.guest && desk.sheet === sheet &&
            desk.live.main.now === main && desk.me == owner && desk.live.visits == visit && sheet.matches(desk.player.id) &&
            (!sheet.fromPlayer || desk.provenHere && desk.live.playing.now === playing)
        if (!current() || busy) return null
        val result = withTimeoutOrNull(8_000) {
            desk.feeds.tell("checkSubscription", args("owner" to owner, "id" to sheet.channel))
        }?.optString("state")?.toBooleanStrictOrNull() ?: return null
        if (!current() || busy) return null
        chosen["subscribed ${sheet.channel}"] = Picked(result.toString(), System.currentTimeMillis())
        return result
    }

    /** What the person is on the website for. */
    private val visiting = HashMap<String, Change>()

    fun like(id: String, now: String, to: String, short: Boolean = false) {
        val kind = if (short) "Short" else "video"
        press(Change("like", id, now, to, when (to) { "like" -> "Like this $kind"; "dislike" -> "Dislike this $kind"; else -> "Take back your rating" },
            "YouTube opens at this $kind. Press ${if (to == "dislike" || to == "none" && now == "dislike") "Dislike" else "Like"} there.", if (short) "/shorts/$id" else "/watch?v=$id", desk.player.title, listOf("/playlist?list=LL")))
    }

    fun rateComment(video: String, id: String, now: String, choice: String) {
        if (video != desk.player.id || !desk.provenHere || busy) return
        val path = commentPath(video, id) ?: return
        val to = if (choice == now) "none" else choice
        press(Change("commentVote", "$video/$id", now, to, "Rate this comment",
            "Check the rating on the original comment.", path, "Comment"))
    }

    fun save(id: String, title: String, short: Boolean = false) = press(Change("saved", id, "", "", "Save to a playlist",
        "YouTube opens at this ${if (short) "Short" else "video"}. Press Save there and choose your playlists.", if (short) "/shorts/$id" else "/watch?v=$id", title, SAVED))

    fun subscribe(channel: String, name: String, now: Boolean, to: Boolean, page: String = "") = press(Change("subscribed", channel, "$now", "$to", if (to) "Subscribe to ${name.ifEmpty { "this channel" }}" else "Unsubscribe from ${name.ifEmpty { "this channel" }}",
        if (to) "YouTube opens at this channel. Press Subscribe there." else "YouTube opens at this channel, where you can unsubscribe.", if (channel.startsWith("@")) "/$channel" else "/channel/$channel", name.ifEmpty { "Channel" }, FOLLOWED), page = page)

    fun keep(list: String, name: String, now: Boolean, to: Boolean) = press(Change("kept", list, "$now", "$to", if (to) "Save “$name”" else "Remove “$name”",
        "YouTube opens at this playlist. Its own button ${if (to) "saves it" else "takes it out of your library"}.", "/playlist?list=$list", name, listOf("/feed/library", "/feed/playlists")))

    fun laterChange(video: Video, remove: Boolean) = if (remove)
        Change("later", video.id, "true", "false", "Remove from Watch later",
            "Find this video in Watch later and check the entry before removing it.", WATCH_LATER, "Watch later", SAVED, video.entry)
    else Change("later", video.id, "false", "true", "Save to Watch later",
        "YouTube opens at “${video.title}”. Press Save there and choose Watch later.", video.path, video.title, SAVED)

    fun later(change: Change, from: From) {
        if (change.to == "false" && (change.entry.isBlank() || change.entry.length > 220 || from.context != MAIN || from.path != WATCH_LATER)) {
            desk.sheet = Sheets.There(change)
            return
        }
        if (chosen[change.key]?.to == change.to) return
        press(change, from.path, from.context)
    }

    private fun press(change: Change, page: String = "", context: String = if (page.isEmpty()) PLAYER else MAIN) {
        if (desk.live.guest) return desk.app.tell("Sign in to do this", "Sign in", open = true) { desk.app.add() }
        val command = when {
            change.effect == "like" -> "setLike"
            change.effect == "commentVote" -> "setCommentVote"
            change.effect == "subscribed" -> if (context == PLAYER) "setSubscribed" else "setFollowing"
            change.effect == "later" -> if (context == PLAYER) "setRelated" else "setRow"
            else -> null
        }
        if (command == null) desk.sheet = Sheets.There(change) else send(change, context, command, page)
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
        // The original playlist also opens directly from its menu. It can change during any visit.
        chosen.keys.filter { it.startsWith("later ") }.forEach(chosen::remove)
        val affected = back.flatMap { it.lists }.toMutableSet()
        if (!desk.live.guest) affected.add(WATCH_LATER)
        if (affected.isNotEmpty()) desk.changed(*affected.toTypedArray())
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
            "postComment" -> "comment" to write.target
            "setCommentVote" -> "commentVote" to write.target
            "setLike" -> "like" to write.target
            "setSubscribed", "setFollowing" -> "subscribed" to write.target
            "setSaved" -> "saved" to write.target.substringBefore('.')
            "setRelated", "setRow" -> if ('.' !in write.target.substringBefore(' ')) "later" to write.target else write.target.substringAfterLast('.') to write.target.substringBeforeLast('.')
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
    private fun send(change: Change, context: String, command: String, page: String) {
        if (busy) return tell("Finishing your last change…")
        if (unsettled(change).isNotEmpty()) { desk.sheet = Sheets.There(change); return }
        val video = desk.player.id
        val fromWatch = change.effect == "later" && change.id == video && desk.sheet == null
        val spot = desk.spot
        val sheet = desk.showing
        val visit = desk.live.visits
        val owner = desk.me
        fun current() = desk.proven && desk.inSight && desk.live.visits == visit && desk.me == owner &&
            desk.spot == spot && desk.showing === sheet && (!fromWatch || desk.provenHere && !desk.player.away && desk.player.id == video) && (context == MAIN || desk.provenHere && !desk.player.away && desk.player.id == video)
        if (!current()) return tell("Wait for YouTube to finish loading")
        val arguments = args("effect" to change.effect, "id" to change.id, "now" to change.now, "to" to change.to,
            "owner" to owner, "video" to video, "page" to page, "entry" to change.entry)
        running = change.key
        desk.scope.launch {
            val result = try { submit(change, context, command, arguments, ::current) } finally { running = null }
            if (desk.app.desk !== desk) return@launch
            when (result) {
                Outcome.DONE -> {
                    chosen[change.key] = Picked(change.to, System.currentTimeMillis())
                    if (change.effect == "subscribed") {
                        if (current()) desk.sheet = null
                        tell(if (change.to == "true") "Subscribed" else "Unsubscribed")
                    }
                    if (change.effect == "later") {
                        if (!fromWatch && current()) desk.sheet = null
                        tell(if (change.to == "true") "Saved to Watch later" else "Removed from Watch later")
                    }
                }
                Outcome.UNSURE -> {
                    if (change.effect in READ) chosen[change.key] = Picked("", System.currentTimeMillis())
                    if (current()) desk.sheet = Sheets.There(change) else tell("YouTube hasn’t confirmed your change")
                }
                Outcome.WEBSITE, Outcome.CHANNEL -> if (current()) desk.sheet = Sheets.There(change)
                Outcome.FAILED -> tell("Couldn’t make this change. Refresh and try again.")
            }
            if (result == Outcome.DONE || result == Outcome.UNSURE) desk.changed(*change.lists.toTypedArray())
        }
    }

    /** The durable record contains only the destination. The words stay in the encrypted draft until confirmation. */
    fun comment(draft: Sheets.Draft) = Change("comment", "${draft.video}/${draft.parent}", "", "", "Comment",
        "Check the discussion on YouTube.", commentPath(draft.video, draft.parent).orEmpty(), "Comments")

    /** Read the original receipt without submitting or using matching text as evidence. */
    suspend fun checkPost(change: Change): Outcome {
        if (!desk.provenHere || busy) return Outcome.UNSURE
        val write = unsettled(change).singleOrNull() ?: return Outcome.UNSURE
        return try {
            val status = desk.live.session.lookup(write)?.status
            if (!desk.provenHere) return Outcome.UNSURE
            when (status) {
                "confirmed" -> Outcome.DONE
                "cancelled", "rejected" -> if (settled(write)) Outcome.FAILED else Outcome.UNSURE
                else -> if (desk.around.tell("carried", args("id" to write.submissionId))?.optBoolean("done") == true) Outcome.DONE else Outcome.UNSURE
            }
        } catch (_: ClientFailure) { Outcome.UNSURE }
    }

    suspend fun finishPost(change: Change) {
        if (desk.provenHere) unsettled(change).singleOrNull()?.let { settled(it) }
    }

    fun post(draft: Sheets.Draft, text: String, report: (Outcome) -> Unit) {
        val change = comment(draft)
        if (busy || text.isBlank() || change.path.isEmpty() || desk.live.guest || desk.live.person.privateViewing) return
        if (unsettled(change).isNotEmpty()) return report(Outcome.UNSURE)
        val sheet = desk.showing ?: return
        val main = desk.live.main.now
        val playing = desk.live.playing.now
        val visit = desk.live.visits
        val owner = desk.me
        val words = desk.drafts.of(draft.video, draft.parent)
        fun current() = desk.provenHere && desk.inSight && desk.showing === sheet && sheet.sheet === draft &&
            desk.live.main.now === main && desk.live.playing.now === playing && desk.live.visits == visit &&
            !desk.player.away && desk.player.id == draft.video && desk.me == owner && words.text == text && !words.going
        if (!current()) return
        running = change.key
        desk.scope.launch {
            try {
                if (!current() || !words.store() || !current()) return@launch
                val arguments = args("owner" to owner, "id" to change.id, "video" to draft.video, "parent" to draft.parent, "text" to text)
                val outcome = submit(change, PLAYER, "postComment", arguments, ::current)
                if (desk.app.desk !== desk) return@launch
                if (outcome == Outcome.DONE) {
                    val removed = words.text == text && words.discard()
                    if (removed) finishPost(change)
                    if (desk.showing === sheet) {
                        if (removed) desk.sheet = null else report(Outcome.DONE)
                    }
                    tell(when {
                        !removed -> "Posted. Couldn’t clear the saved draft."
                        draft.parent.isEmpty() -> "Comment posted"
                        else -> "Reply posted"
                    })
                } else if (desk.showing === sheet) report(outcome)
                else if (outcome == Outcome.UNSURE) tell("Posting wasn’t confirmed. Check the discussion before posting again.")
            } finally { running = null }
        }
    }

    /** Cached feeds come from HTML. Bring the underlying page to the same route before asking for its menu.
     * Route and sheet changes can end a proof. Take the final proof only after that preparation has finished. */
    private suspend fun prepareList(change: Change, context: String, arguments: org.json.JSONObject, current: () -> Boolean): Boolean {
        val feed = if (context == MAIN) desk.feeds else desk.around
        val proof = if (context == MAIN) desk.live.main else desk.live.playing
        if (!current()) return false
        if (context == MAIN) {
            val result = feed.tell("showActionPage", arguments)
            // A same-document move can interrupt the response. The next read still requires the exact route.
            if (result != null && !result.optBoolean("available")) return false
        }
        var opened = change.effect != "later"
        repeat(32) { turn ->
            if (proof.take(800)?.owner != desk.owner || !current()) return false
            if (!opened) {
                val menu = feed.tell("showVideoMenu", arguments)
                // A lost response might mean the menu opened. Never press the button again in that case.
                opened = menu == null || menu.optBoolean("opened")
            }
            if (opened && proof.take(800)?.owner == desk.owner && current() &&
                feed.tell("readyChange", arguments)?.optBoolean("ready") == true) return true
            delay(if (turn < 5) 80 else 160)
        }
        return false
    }

    private suspend fun submit(change: Change, context: String, command: String, arguments: org.json.JSONObject, current: () -> Boolean): Outcome {
        val session = desk.live.session
        var sent = false
        return try {
            val list = change.effect == "later" || command == "setFollowing"
            if (change.effect == "later" && change.to == "true") {
                if (!current() || desk.live.main.take()?.owner != desk.owner) return Outcome.FAILED
                // The same card can still say Add when the video was saved on another visit.
                val existing = desk.feeds.tell("verifyLater", arguments)
                if (!current()) return Outcome.FAILED
                if (existing?.optBoolean("matched") == true) return Outcome.DONE
            }
            if (list && !prepareList(change, context, arguments, current)) return Outcome.WEBSITE
            val proofs = setOf(desk.live.main, if (context == MAIN) desk.live.main else desk.live.playing)
                .associateWith { proof -> proof.take()?.takeIf { it.owner == desk.owner } ?: return Outcome.FAILED }
            fun valid() = current() && proofs.all { (proof, held) -> proof.held.value == held }
            if (!valid()) return Outcome.FAILED
            val feed = if (context == MAIN) desk.feeds else desk.around
            val post = command == "postComment"
            val ready = feed.tell(if (post) "preparePost" else "readyChange", if (post) org.json.JSONObject(arguments.toString()).apply { remove("text") } else arguments)
            if (post && ready?.optBoolean("channel") == true) return Outcome.CHANNEL
            if (ready?.optBoolean("ready") != true) return Outcome.WEBSITE
            if (!valid()) return Outcome.FAILED
            val write = Submission(context, command, change.target, UUID.randomUUID().toString(), UUID.randomUUID().toString(), session.actionRevision(context, command, change.target))
            if (!desk.prefs.sent(change.key, write)) return Outcome.FAILED
            if (!valid()) {
                desk.prefs.settled(write)
                return Outcome.FAILED
            }
            sent = true
            val status = try { session.perform(write, arguments, Json).await().status } catch (_: ClientFailure) { "uncertain" }
            if (status != "confirmed" && change.effect == "later" && verifyLater(write, arguments)) return Outcome.DONE
            when (status) {
                "confirmed" -> { if (!post) settled(write); Outcome.DONE }
                "uncertain" -> if (carried(write)) Outcome.DONE else Outcome.UNSURE
                "rejected", "cancelled" -> { settled(write); Outcome.FAILED }
                else -> Outcome.UNSURE
            }
        } catch (failure: ClientFailure) {
            if (sent) Outcome.UNSURE else Outcome.FAILED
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
        write.command == "postComment" || settled(write)
    } == true

    /** A menu can close and interrupt the receipt. Check the original list once, never press again. */
    private suspend fun verifyLater(write: Submission, arguments: org.json.JSONObject): Boolean = withTimeoutOrNull(5_000) {
        if (desk.live.main.take()?.owner != desk.owner || desk.me != arguments.optString("owner")) return@withTimeoutOrNull false
        val matched = desk.feeds.tell("verifyLater", arguments)?.optBoolean("matched") == true
        matched && desk.proven && desk.me == arguments.optString("owner") && settled(write)
    } == true

    companion object {
        const val WATCH_LATER = "/playlist?list=WL"
        /** What YouTube can be asked about again. */
        private val READ = setOf("like", "subscribed", "kept")
        private val SAVED = listOf(WATCH_LATER, "/feed/library", "/feed/playlists")
        private val FOLLOWED = listOf("/feed/subscriptions", "/feed/channels")
    }
}
