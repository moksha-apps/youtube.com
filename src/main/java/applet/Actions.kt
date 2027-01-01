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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class Outcome { DONE, FAILED, UNSURE, WEBSITE, CHANNEL }

/** A missing receipt, a dispatch in progress or conflicting evidence cannot authorize another send. */
internal fun receiptResult(status: String?, page: String? = null): Outcome = when (status) {
    "confirmed" -> Outcome.DONE
    "rejected", "cancelled" -> Outcome.FAILED
    "uncertain", null -> when (page) {
        "confirmed" -> Outcome.DONE
        "rejected" -> Outcome.FAILED
        else -> Outcome.UNSURE
    }
    else -> Outcome.UNSURE
}

/**
 * One change on YouTube: [effect] on [id], from [now] to [to]. [path] is where YouTube itself shows that very thing, and
 * [title] and [how] tell the person what to do there. [lists] show something else afterwards.
 */
data class Change(val effect: String, val id: String, val now: String, val to: String, val title: String, val how: String, val path: String, val name: String, val lists: List<String> = emptyList(), val entry: String = "", val list: String = "", val channel: String = "") {
    val editsList get() = effect == "later" || effect == "playlist"
    val feedback get() = effect == "hide" || effect == "block" || effect == "forget"
    val key get() = when (effect) {
        "playlist" -> "playlist $id/$list"
        "block" -> "block $channel"
        else -> "$effect $id"
    }
    val target get() = when {
        effect == "hide" -> "$id.hide"
        effect == "forget" -> "$id.forget"
        effect == "block" -> "$id.block.$channel"
        effect == "playlist" -> "$id/$list/$entry"
        entry.isNotEmpty() -> "$id $entry"
        else -> id
    }
}

/** Serialize changes so each observed answer belongs to just one pending press. */
class Actions(private val desk: Desk) {
    internal val directory = PlaylistDirectory()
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

    fun save(id: String, title: String, short: Boolean = false, card: Sheets.VideoMenu? = null) {
        if (desk.live.guest) return desk.app.tell("Sign in to save videos", "Sign in", open = true) { desk.app.add() }
        if (!desk.proven || busy || card == null && (!desk.provenHere || desk.player.id != id)) return
        val source = if (card != null) card.from else desk.watchSource?.takeIf { it.first.id == id }?.second
        desk.sheet = Sheets.SaveVideo(id, title, short, source, card == null)
    }

    fun saveOnSite(sheet: Sheets.SaveVideo) = visit(Change("saved", sheet.id, "", "", "Save to a playlist",
        "Press Save on the original page and choose your playlists.", sheet.path, sheet.title, SAVED))

    fun editList(change: Change, source: From?) {
        if (!change.editsList || change.target.length > 256 || source == null ||
            change.to == "false" && (change.entry.isBlank() || change.entry.length > 220 || source.context != MAIN || source.path != change.path)) {
            desk.sheet = Sheets.There(change)
            return
        }
        press(change, source.path, source.context)
    }

    fun subscribe(channel: String, name: String, now: Boolean, to: Boolean, page: String = "") = press(Change("subscribed", channel, "$now", "$to", if (to) "Subscribe to ${name.ifEmpty { "this channel" }}" else "Unsubscribe from ${name.ifEmpty { "this channel" }}",
        if (to) "YouTube opens at this channel. Press Subscribe there." else "YouTube opens at this channel, where you can unsubscribe.", if (channel.startsWith("@")) "/$channel" else "/channel/$channel", name.ifEmpty { "Channel" }, FOLLOWED), page = page)

    fun keep(list: String, name: String, now: Boolean, to: Boolean) = press(Change("kept", list, "$now", "$to", if (to) "Save “$name”" else "Remove “$name”",
        "YouTube opens at this playlist. Its own button ${if (to) "saves it" else "takes it out of your library"}.", "/playlist?list=$list", name, listOf("/feed/library", "/feed/playlists")), page = "/playlist?list=$list")

    fun laterChange(video: Video, remove: Boolean) = if (remove)
        Change("later", video.id, "true", "false", "Remove from Watch later",
            "Find this video in Watch later and check the entry before removing it.", WATCH_LATER, "Watch later", SAVED, video.entry)
    else Change("later", video.id, "false", "true", "Save to Watch later",
        "YouTube opens at “${video.title}”. Press Save there and choose Watch later.", video.path, video.title, SAVED)

    fun later(change: Change, from: From) {
        if (chosen[change.key]?.to == change.to) return
        editList(change, from)
    }

    fun feedbackSent(change: Change): Boolean {
        // A new visit to the same video can show up on a later read of History.
        val at = if (change.effect == "forget") desk.feeds.info("page:/feed/history").value?.optLong("at") ?: 0L else 0L
        return now(change.key, "", at) == "sent"
    }

    fun confirmFeedback(sheet: Sheets.Feedback) {
        if (desk.sheet !== sheet || !desk.proven || !desk.inSight || busy || !sheet.change.feedback ||
            !sheet.current(desk) || feedbackSent(sheet.change)) return
        press(sheet.change, sheet.from.path, sheet.from.context)
    }

    /** Only the card that received a confirmed response changes. Keep the rest of the list and scroll position. */
    private val responses = mutableStateMapOf<Pair<String, String>, String>()
    fun feedback(from: From?, id: String) = from?.takeIf { it.recommendations }?.let { responses[it.path to id] }

    private fun press(change: Change, page: String = "", context: String = if (page.isEmpty()) PLAYER else MAIN) {
        if (desk.live.guest) return desk.app.tell("Sign in to do this", "Sign in", open = true) { desk.app.add() }
        val command = when {
            change.effect == "like" -> "setLike"
            change.effect == "commentVote" -> "setCommentVote"
            change.effect == "subscribed" -> if (context == PLAYER) "setSubscribed" else "setFollowing"
            change.effect == "forget" -> "removeHistory"
            change.feedback -> if (context == PLAYER) "sendRelatedRecommendation" else "sendRecommendation"
            change.editsList -> if (context == PLAYER) "setRelated" else "setRow"
            change.effect == "kept" -> "setKept"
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
        chosen.keys.filter { it.startsWith("later ") || it.startsWith("playlist ") }.forEach(chosen::remove)
        val affected = back.flatMap { it.lists }.toMutableSet()
        if (!desk.live.guest) affected.add(WATCH_LATER)
        if (affected.isNotEmpty()) desk.changed(*affected.toTypedArray())
        for ((key, asked) in chosen.filter { it.value.to.isEmpty() && !it.key.startsWith("subscribed @") }) refresh(key, asked)
    }

    private fun refresh(key: String, asked: Picked) {
        desk.scope.launch {
            val main = desk.live.main.now ?: return@launch
            val visit = desk.live.visits
            fun present() = desk.proven && desk.live.main.now === main && desk.live.visits == visit && chosen[key] == asked
            val question = args("effect" to key.substringBefore(' '), "id" to key.substringAfter(' '), "turn" to UUID.randomUUID().toString())
            val said = withTimeoutOrNull(20_000) {
                var said = ""
                while (said.isEmpty() && present()) { said = desk.feeds.tell("look", question)?.optString("said").orEmpty(); if (said.isEmpty()) delay(300) }
                said
            } ?: return@launch
            // Another visit since then makes this answer an old one.
            if (said.isNotEmpty() && present()) chosen[key] = Picked(said, System.currentTimeMillis())
        }
    }

    /** Tries about the same thing that were sent, by this version or an earlier one, and that YouTube never confirmed. */
    fun unsettled(change: Change, writes: List<Submission> = desk.prefs.unsettled()): List<Submission> = writes.filter { write ->
        if (change.effect == "forget") return@filter write.target == change.target && write.command in setOf("removeHistory", "setRow")
        if (change.feedback && write.command in setOf("sendRecommendation", "sendRelatedRecommendation", "setRow", "setRelated")) {
            return@filter if (change.effect == "hide") write.target == change.target
                else write.target.endsWith(".block.${change.channel}") || write.target.endsWith(".block")
        }
        if (change.editsList) {
            if (write.command == "setSaved" && write.target.substringBefore('.') == change.id) return@filter true
            if (write.command == "setRelated" || write.command == "setRow") {
                if (change.effect == "playlist" && write.target.startsWith("${change.id}/${change.list}/")) return@filter true
                if (write.target == "${change.id}.take") return@filter true
            }
        }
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

    /** Open action sheets also refresh when a deferred review finishes without a new press. */
    internal var receiptRevision by mutableLongStateOf(0L)
        private set
    private val reviews = ReceiptReviews(
        proof = { context ->
            if (desk.proven && !desk.live.guest) reviewProof(desk.owner, context, desk.live.main.now, desk.live.playing.now) else null
        },
        pending = { it in desk.prefs.unsettled() },
        record = desk.prefs::reviewing,
        acknowledge = ::acknowledge,
        forget = { desk.prefs.settled(it); receiptRevision++ },
    )

    init {
        desk.scope.launch {
            // A previous window can have closed after recording the result but before the host replied.
            val recorded = withContext(Dispatchers.IO) {
                try {
                    desk.prefs.unsettled().mapNotNull { write -> desk.prefs.reviewed(write)?.let { write to it } }
                } catch (_: IllegalArgumentException) { emptyList() }
            }
            for ((write, result) in recorded) reviews.finish(write, result)
            reviews.resume()
        }
    }

    /** Only the same attempt whose final outcome is already durable may release the host receipt. */
    private suspend fun acknowledge(write: Submission): Boolean = try {
        val reply = desk.live.session.markReviewed(write)
        reply?.submissionId == write.submissionId && reply.attemptId == write.attemptId && reply.status != "dispatched"
    } catch (failure: ClientFailure) {
        // The host can have consumed the receipt before its earlier answer was lost.
        failure.code == FailureCode.conflict
    }

    // Closing a sheet cancels its reader. A final receipt belongs to the account until review completes.
    private suspend fun settled(write: Submission, result: Outcome = Outcome.DONE) =
        desk.scope.async { reviews.finish(write, result) }.await()

    private fun tell(text: String) { if (desk.app.desk === desk) desk.app.tell(text) }

    /** Sends one change once. While an earlier try about the same thing is open, the person looks at that first. */
    private fun send(change: Change, context: String, command: String, page: String) {
        if (busy) return tell("Finishing your last change…")
        if (unsettled(change).isNotEmpty()) { desk.sheet = Sheets.There(change); return }
        val video = desk.player.id
        val suggestion = desk.sheet as? Sheets.Feedback
        val picker = desk.sheet as? Sheets.SaveVideo
        val fromWatch = change.editsList && (picker?.fromPlayer == true || desk.sheet == null && change.id == video)
        val spot = desk.spot
        val sheet = desk.showing
        val visit = desk.live.visits
        val owner = desk.me
        fun current() = desk.proven && desk.inSight && desk.live.visits == visit && desk.me == owner &&
            desk.spot == spot && desk.showing === sheet && (suggestion == null || suggestion.current(desk)) &&
            (picker == null || desk.queuedForSave(picker)) &&
            (!fromWatch || desk.provenHere && !desk.player.away && desk.player.id == video) && (context == MAIN || desk.provenHere && !desk.player.away && desk.player.id == video)
        if (!current()) return tell("Wait for YouTube to finish loading")
        val arguments = args("effect" to change.effect, "id" to change.id, "now" to change.now, "to" to change.to,
            "owner" to owner, "video" to video, "page" to page, "entry" to change.entry, "list" to change.list, "channel" to change.channel)
        running = change.key
        desk.scope.launch {
            val result = try { submit(change, context, command, arguments, ::current) } finally { running = null }
            if (desk.app.desk !== desk) return@launch
            when (result) {
                Outcome.DONE -> {
                    chosen[change.key] = Picked(change.to, System.currentTimeMillis())
                    if (change.effect == "forget") {
                        if (current()) desk.sheet = null
                        tell("Removed from watch history")
                    } else if (change.feedback) {
                        responses[page to change.id] = change.effect
                        if (current()) desk.sheet = null
                        tell("YouTube received your feedback")
                    }
                    if (change.effect == "subscribed") {
                        if (current()) desk.sheet = null
                        tell(if (change.to == "true") "Subscribed" else "Unsubscribed")
                    }
                    if (change.editsList || change.effect == "kept") {
                        if (current()) desk.dismiss()
                        val label = when (change.effect) {
                            "later" -> "Watch later"
                            "kept" -> "your playlists"
                            else -> "playlist"
                        }
                        tell(if (change.to == "true") "Saved to $label" else "Removed from $label")
                    }
                }
                Outcome.UNSURE -> {
                    if (change.effect in READ) chosen[change.key] = Picked("", System.currentTimeMillis())
                    if (current()) desk.sheet = Sheets.There(change) else tell("YouTube hasn’t confirmed your change")
                }
                Outcome.WEBSITE, Outcome.CHANNEL -> if (current()) {
                    if (change.feedback) {
                        desk.sheet = null
                        tell(if (change.effect == "forget") "Couldn’t verify that history entry. Nothing was removed."
                            else "YouTube couldn’t identify that recommendation. No feedback sent.")
                    } else desk.sheet = Sheets.There(change)
                }
                Outcome.FAILED -> tell("Couldn’t make this change. Refresh and try again.")
            }
            if (result == Outcome.DONE || result == Outcome.UNSURE) {
                if (change.effect == "playlist" || change.effect == "kept") directory.invalidate()
                desk.changed(*change.lists.toTypedArray())
            }
        }
    }

    private val replied = mutableStateMapOf<String, Boolean>()
    fun replied(video: String, parent: String) = replied["$video/$parent"] == true

    /** The durable record contains only the destination. The words stay in the encrypted draft until confirmation. */
    fun comment(draft: Sheets.Draft) = Change("comment", "${draft.video}/${draft.parent}", "", "", "Comment",
        "Check the discussion on YouTube.", commentPath(draft.video, draft.parent).orEmpty(), "Comments")

    /** Read the original attempt without a second press. A matching current state alone proves nothing. */
    private suspend fun previous(write: Submission): String? {
        val source = if (write.context == MAIN) desk.feeds else desk.around
        return source.tell("previous", args("id" to write.submissionId, "attempt" to write.attemptId,
            "target" to write.target, "owner" to desk.me))?.optString("status")
    }

    suspend fun checkEarlier(change: Change): Outcome {
        val write = unsettled(change).singleOrNull() ?: return Outcome.UNSURE
        val main = desk.live.main.now ?: return Outcome.UNSURE
        val playing = desk.live.playing.now
        val sheet = desk.showing ?: return Outcome.UNSURE
        val visit = desk.live.visits
        val post = change.effect == "comment"
        fun current() = !busy && desk.inSight && desk.proven && !desk.live.guest && desk.live.main.now === main &&
            desk.showing === sheet && desk.live.visits == visit && (write.context == MAIN ||
            write.context == PLAYER && desk.provenHere && desk.live.playing.now === playing)
        if (!current()) return Outcome.UNSURE
        val result = desk.prefs.reviewed(write) ?: try {
            withTimeoutOrNull(8_000) {
                val reply = desk.live.session.lookup(write)
                if (!current() || reply != null && (reply.submissionId != write.submissionId || reply.attemptId != write.attemptId))
                    return@withTimeoutOrNull Outcome.UNSURE
                val status = reply?.status
                val page = if (status == null || status == "uncertain") previous(write) else null
                receiptResult(status, page)
            } ?: Outcome.UNSURE
        } catch (_: ClientFailure) { Outcome.UNSURE }
        if (!current() || result == Outcome.UNSURE || unsettled(change).singleOrNull() != write) return Outcome.UNSURE
        // The draft must outlive the receipt until the viewer discards that saved copy.
        if (post && result == Outcome.DONE) {
            confirmedPosts[change.key] = write
            return result
        }
        if (!settled(write, result) || !current()) return Outcome.UNSURE
        if (change.feedback && result == Outcome.DONE && change.target == write.target)
            chosen[change.key] = Picked("sent", System.currentTimeMillis())
        // The button used to check may now point in the opposite direction. Read the current state separately.
        if (change.effect in READ) {
            val unknown = Picked("", System.currentTimeMillis())
            chosen[change.key] = unknown
            refresh(change.key, unknown)
        }
        if (!post) desk.changed(*change.lists.toTypedArray())
        return result
    }

    // A draft can take time to discard. Never look up a replacement attempt by destination alone.
    private val confirmedPosts = mutableMapOf<String, Submission>()
    suspend fun finishPost(change: Change) {
        val write = confirmedPosts.remove(change.key) ?: return
        if (unsettled(change).singleOrNull() == write) settled(write)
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
                val arguments = args("owner" to owner, "id" to change.id, "video" to draft.video, "parent" to draft.parent,
                    "thread" to draft.thread, "text" to text)
                val outcome = submit(change, PLAYER, "postComment", arguments, ::current)
                if (desk.app.desk !== desk) return@launch
                if (outcome == Outcome.DONE) {
                    val removed = words.text == text && words.discard()
                    if (draft.parent.isNotEmpty()) replied["${draft.video}/${draft.thread}"] = true
                    if (removed) finishPost(change)
                    if (desk.showing === sheet) {
                        if (!removed) report(Outcome.DONE)
                        else {
                            desk.returnToDiscussion(draft.video)
                            if (draft.parent.isNotEmpty() && desk.provenHere && desk.player.id == draft.video &&
                                (desk.sheet == Sheets.Talk || desk.player.panel == Panel.COMMENTS)) {
                                val thread = desk.around.list("comments:${draft.video}").rows
                                    .singleOrNull { it is Comment && it.key == draft.thread } as? Comment
                                if (thread != null) desk.player.thread = thread
                            }
                        }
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
        var opened = !change.editsList && !change.feedback
        val adding = change.editsList && change.to == "true"
        var chooser = false
        repeat(32) { turn ->
            if (proof.take(800)?.owner != desk.owner || !current()) return false
            if (!opened) {
                val menu = feed.tell("showVideoMenu", arguments)
                // A lost response might mean the menu opened. Never press the button again in that case.
                opened = menu == null || menu.optBoolean("opened")
            }
            if (opened && proof.take(800)?.owner == desk.owner && current() &&
                feed.tell("readyChange", arguments)?.optBoolean("ready") == true) return true
            if (adding && opened && !chooser && current()) {
                // Stop early on a menu with no exact edit or read-only selector. Never repeat a lost press.
                val result = feed.tell("showPlaylistChoices", arguments)
                chooser = result == null || result.optBoolean("opened")
                if (!chooser && turn >= 7) return false
            }
            delay(if (turn < 5) 80 else 160)
        }
        return false
    }

    private suspend fun submit(change: Change, context: String, command: String, arguments: org.json.JSONObject, current: () -> Boolean): Outcome {
        val session = desk.live.session
        var sent = false
        return try {
            val list = change.editsList || change.feedback || command == "setFollowing" || command == "setKept"
            if (change.editsList && change.to == "true") {
                val proof = desk.live.main.now ?: return Outcome.FAILED
                if (!current()) return Outcome.FAILED
                val existing = withTimeoutOrNull(8_000) { desk.feeds.tell("membership", arguments) }
                if (!current() || proof !== desk.live.main.now) return Outcome.FAILED
                // A partial list cannot rule out a second copy of this video.
                if (existing?.has("selected") != true) return Outcome.WEBSITE
                if (existing.optBoolean("selected")) return Outcome.DONE
                if (!existing.optBoolean("editable")) return Outcome.WEBSITE
            }
            if (list && withTimeoutOrNull(8_000) { prepareList(change, context, arguments, current) } != true) return Outcome.WEBSITE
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
            val status = try {
                val reply = session.perform(write, arguments, Json).await()
                if (reply.submissionId != write.submissionId || reply.attemptId != write.attemptId) return Outcome.UNSURE
                reply.status
            } catch (_: ClientFailure) { "uncertain" }
            if (status == "uncertain" && change.editsList && verifyList(write, arguments)) return Outcome.DONE
            val result = when (status) {
                "confirmed" -> { if (!post) settled(write); Outcome.DONE }
                "uncertain" -> if (carried(write)) Outcome.DONE else Outcome.UNSURE
                "rejected", "cancelled" -> { settled(write, Outcome.FAILED); Outcome.FAILED }
                else -> Outcome.UNSURE
            }
            if (post && result == Outcome.DONE) confirmedPosts[change.key] = write
            result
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
        while (true) {
            when (previous(write)) {
                "confirmed" -> break
                "rejected" -> return@withTimeoutOrNull false
                else -> delay(250)
            }
        }
        write.command == "postComment" || settled(write)
    } == true

    /** A menu can close and interrupt the receipt. Check the original list once, never press again. */
    private suspend fun verifyList(write: Submission, arguments: org.json.JSONObject): Boolean = withTimeoutOrNull(5_000) {
        val proof = desk.live.main.take() ?: return@withTimeoutOrNull false
        if (proof.owner != desk.owner || desk.me != arguments.optString("owner")) return@withTimeoutOrNull false
        val field = if (arguments.optString("entry").isEmpty()) "selected" else "removed"
        val matched = desk.feeds.tell("membership", arguments)?.optBoolean(field) == true
        matched && desk.proven && proof === desk.live.main.now && desk.me == arguments.optString("owner") && settled(write)
    } == true

    companion object {
        const val WATCH_LATER = "/playlist?list=WL"
        /** What YouTube can be asked about again. */
        private val READ = setOf("like", "subscribed", "kept")
        private val SAVED = listOf(WATCH_LATER, "/feed/library", "/feed/playlists")
        private val FOLLOWED = listOf("/feed/subscriptions", "/feed/channels")
    }
}
