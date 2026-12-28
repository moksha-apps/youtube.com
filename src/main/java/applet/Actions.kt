package applet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.contracts.FailureCode
import computer.nirvana.moksha.runtime.Submission
import java.util.UUID
import kotlinx.coroutines.*
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** [EARLIER] means that the same write was sent before and nobody knows yet what became of it, so nothing was sent now. */
enum class Outcome { DONE, FAILED, UNSURE, EARLIER }

/**
 * Everything that changes something on YouTube. The website does it with its own button, for the proven account only.
 * A toggle shows at once. A write whose answer was lost is never sent again: the person is told instead.
 */
class Actions(private val desk: Desk) {
    /** [visit] is the last visit to the website before the tap. What the person did there is newer than the tap. */
    private class Wish(var to: String, var visit: Int)
    private val wishes = HashMap<String, Wish>()
    /** What a menu of a list is changing now. It goes by the same names as the wishes, so no two buttons work on one thing at once. */
    private val running = HashSet<String>()
    /** Something that was tapped has not reached its end yet. */
    val busy get() = wishes.isNotEmpty() || running.isNotEmpty()
    /** A page of the website shows one menu at a time, so what needs one waits for its turn. */
    private val menus = mapOf(MAIN to Mutex(), PLAYER to Mutex())
    /** What the person chose here, and what the page said until then. It is newer than that, and older than anything else the page says later. */
    private data class Picked(val to: String, val over: String)
    private val chosen = mutableStateMapOf<String, Picked>()
    /** How something is now, when [told] is what the page last said about it. */
    fun now(key: String, told: String) = chosen[key]?.takeIf { it.over == told }?.to ?: told

    fun like(id: String, now: String, to: String) =
        wish("like $id", now, to, "setLike", { args("id" to id, "to" to it) }, "like") { able(id) }

    /** Puts the open video in one of the person's playlists, or takes it out. */
    fun save(id: String, list: String, now: Boolean, on: Boolean) =
        wish("saved $id.$list", "$now", "$on", "setSaved", { args("id" to id, "list" to list, "on" to (it == "true")) }, "playlist") { playlists(id) == true }

    /** Opens the website's list of playlists for the open video, and waits until it is there. False means that YouTube offers none for it, and null that it did not open. */
    suspend fun playlists(id: String): Boolean? = menus.getValue(PLAYER).withLock { withTimeoutOrNull(15_000) {
        while (true) {
            val said = desk.around.tell("saves", args("id" to id))
            if (said?.optBoolean("ready") == true) return@withTimeoutOrNull true
            if (said?.optBoolean("none") == true) return@withTimeoutOrNull false
            delay(200)
        }
        null
    } }

    /** Closes the website's list of playlists, once nothing waits for it any more and unless the person opened it again. */
    fun putAway(id: String) { desk.scope.launch {
        while (wishes.keys.any { it.startsWith("saved $id.") }) delay(200)
        menus.getValue(PLAYER).withLock {
            // A list that was just asked for may still be on its way.
            for (turn in 1..20) {
                if ((desk.sheet as? Sheets.Save)?.id == id || desk.around.tell("savesDone")?.optBoolean("done") != false) break
                delay(250)
            }
        }
    } }

    /** With [page] the button of the channel's own page is used, and otherwise that of [video], which has to be the open one still. */
    fun subscribe(channel: String, now: Boolean, page: String = "", video: String = desk.player.id) =
        wish("subscribed $channel", "$now", "true", if (page.isEmpty()) "setSubscribed" else "setFollowing", { args("channel" to channel, "on" to (it == "true"), "path" to page, "id" to video) }, "subscription", if (page.isEmpty()) PLAYER else MAIN) { if (page.isEmpty()) able(video, channel) else meet(page, channel) }

    /** Whether the person follows the channel, as far as is known. [told] is what the page said when it was read. */
    fun follows(channel: String, told: Boolean?): Boolean? = if (told == null) null else now("subscribed $channel", "$told").toBooleanStrictOrNull()

    /** YouTube asks before it leaves a channel, and only its own page says for certain which one. What becomes of it is read again afterwards. */
    fun leave(channel: String, name: String) =
        desk.app.website(if (channel.startsWith("@")) "/$channel" else "/channel/$channel", name.ifEmpty { "Channel" }) { chosen["subscribed $channel"] = Picked("", "true") }

    /** Back from the website, where a channel may have been left. Until YouTube says so, nothing is claimed about it. */
    fun returned() {
        for (key in chosen.filterValues { it.to.isEmpty() }.keys) desk.scope.launch {
            val turn = UUID.randomUUID().toString()
            val on = withTimeoutOrNull(20_000) {
                var said: Boolean? = null
                while (said == null) { said = desk.feeds.tell("follows", args("channel" to key.substringAfter(' '), "turn" to turn))?.opt("on") as? Boolean; if (said == null) delay(300) }
                said
            }
            val asked = chosen[key]
            if (on != null && asked?.to == "") { chosen[key] = asked.copy(to = "$on"); desk.changed("/feed/subscriptions", "/feed/channels") }
        }
    }

    /** Keeps somebody's playlist in the person's library. */
    fun keep(list: String, now: Boolean, on: Boolean, page: String) =
        wish("kept $list", "$now", "$on", "setKept", { args("list" to list, "on" to (it == "true"), "path" to page) }, "playlist", MAIN) { meet(page) }

    /** Takes a video out of a list. YouTube is told after a moment for Undo. Once it was sent, only YouTube can confirm the change. */
    fun remove(video: Video, from: From, act: String, text: String) {
        if (desk.live.guest) return desk.app.tell("Sign in to do this", "Sign in", open = true) { desk.app.add() }
        val target = from.path to video.key
        if (target in desk.gone) return
        val visit = desk.live.visits
        var undone = false
        val waiting = Cleared(video.key, when (act) { "block" -> "Hiding ${video.by.name.ifEmpty { "this channel" }}"; "hide" -> "Hiding this video"; else -> "Removing this video" }, "YouTube is told in a few seconds.") {
            undone = true
            desk.gone.remove(target)
        }
        desk.gone[target] = waiting
        val proof = desk.live.main.held.value
        fun active(): Boolean {
            val current = if (from.context == PLAYER) "related:${desk.player.id}" else (desk.place as? Place.Page)?.path
            val visible = if (from.context == PLAYER) desk.player.stage == Stage.WATCH else desk.player.stage != Stage.WATCH
            return desk.gone[target] === waiting && visible && current == from.path && desk.live.visits == visit &&
                !desk.app.checking && !desk.live.website && desk.app.desk === desk
        }
        desk.scope.launch {
            val left = withTimeoutOrNull(5_000) { snapshotFlow { active() }.first { !it } } != null
            if (undone) return@launch
            if (left || !active() || proof?.owner != desk.owner || desk.live.main.held.value !== proof) {
                desk.gone.remove(target)
                tell("Nothing was changed. Stay on the page for a moment after you remove something")
                return@launch
            }
            choose(video, from, act, text)
        }
    }

    /** What YouTube offers for a video in a list, done in the menu of the website's own list. */
    fun choose(video: Video, from: From, act: String, text: String) {
        if (desk.live.guest) return desk.app.tell("Sign in to do this", "Sign in", open = true) { desk.app.add() }
        val target = "${video.key}.$act"
        val out = from.path to video.key
        val list = if (act == "later") "WL" else from.path.substringAfter("list=", "").substringBefore('&')
        // Every other place that can change the same thing calls it by the same name.
        val effect = when (act) { "later", "take" -> "saved ${video.id}.$list"; "block" -> "block ${video.by.id.ifEmpty { video.by.path }.ifEmpty { video.id }}"; "hide" -> "hide ${video.id}"; else -> "$act $target" }
        if (effect in running || wishes.containsKey(effect)) { desk.gone.remove(out); return tell("YouTube is still working on your last change to this") }
        running += effect
        val visit = desk.live.visits
        if (act != "later") desk.gone[out] = Cleared(video.key, if (act == "block") "Hiding ${video.by.name.ifEmpty { "this channel" }}" else "Removing this video", "Waiting for YouTube.")
        desk.scope.launch {
            val main = from.context == MAIN
            val feeds = if (main) desk.feeds else desk.around
            val arguments = args("path" to from.path, "id" to video.id, "text" to text, "act" to act, "entry" to video.entry, "list" to list)
            var result = Outcome.FAILED
            var twice = false
            val command = if (main) "setRow" else "setRelated"
            val submission = UUID.randomUUID().toString()
            try { menus.getValue(from.context).withLock {
                val ready = withTimeoutOrNull(15_000) {
                    while (true) {
                        val said = feeds.tell("rowMenu", arguments)
                        if (said?.optBoolean("ready") == true) break
                        if (said?.optBoolean("twice") == true || said?.optBoolean("unsaid") == true) { twice = true; return@withTimeoutOrNull null }
                        delay(250)
                    }
                }
                if (ready != null) result = submit(effect, from.context, command, target, arguments, submission) { visit == desk.live.visits }
                if (result == Outcome.UNSURE && carried(effect, from.context, submission)) result = Outcome.DONE
                feeds.tell("rowDone")
            } } finally { running -= effect }
            // What was not confirmed is not shown as done.
            if (result != Outcome.DONE) desk.gone.remove(out)
            if (result == Outcome.EARLIER) return@launch earlier(effect, from.context, command, target) { choose(video, from, act, text) }
            // The card in the list says what became of these two. A row that left a list of the person's own leaves no card.
            if (result == Outcome.DONE && act != "later") {
                desk.gone[out] = when (act) {
                    "hide" -> Cleared(video.key, "Video removed", "We'll show less like this.")
                    "block" -> Cleared(video.key, "${video.by.name.ifEmpty { "This channel" }} won't be recommended", "You can still find the channel in search.")
                    else -> Cleared(video.key, "")
                }
            } else if (result == Outcome.DONE) tell("Saved to Watch later", "View") { desk.open(Place.Page("/playlist?list=WL", "Watch later")) }
            else if (twice) {
                // The item itself is where its menu can be opened by hand.
                val path = if (act == "later") video.path else if (main) from.path else "/watch?v=${from.path.substringAfter(':')}"
                tell("YouTube does not say what this would change, so it is yours to press there", "Open YouTube") { desk.app.website(path, video.title) }
            } else tell(when {
                result == Outcome.FAILED -> "YouTube did not do this"
                else -> "YouTube has not confirmed this"
            })
            if (result != Outcome.FAILED) when (act) { "later" -> desk.changed("/playlist?list=WL"); "take" -> desk.changed(from.path); "forget" -> desk.changed("/feed/library") }
        }
    }

    /** A second tap while the first is on its way only changes what is wanted. */
    private fun wish(key: String, now: String, to: String, command: String, arguments: (String) -> JSONObject, word: String, context: String = PLAYER, ready: suspend () -> Boolean = { true }) {
        if (desk.live.guest) return desk.app.tell("Sign in to do this", "Sign in", open = true) { desk.app.add() }
        if (key in running) return tell("YouTube is still working on your last change to this")
        // What was settled here before is newer than the list the person looks at.
        val known = now(key, now).ifEmpty { now }
        chosen[key] = Picked(to, now)
        wishes[key]?.let { it.to = to; it.visit = desk.live.visits; return }
        val wish = Wish(to, desk.live.visits).also { wishes[key] = it }
        val target = key.substringAfter(' ')
        desk.scope.launch {
            var held = known
            var result = Outcome.DONE
            try {
                while (wish.to != held) {
                    val next = wish.to
                    val visit = wish.visit
                    // A later tap replaces this one, also when it came after a visit to the website that this one did not survive.
                    val latest = { wish.to == next && wish.visit == visit }
                    result = Outcome.DONE
                    if (!ready()) { if (!latest()) continue; result = Outcome.FAILED; break }
                    val submission = UUID.randomUUID().toString()
                    result = submit(key, context, command, target, arguments(next), submission) { latest() && visit == desk.live.visits }
                    if (result == Outcome.UNSURE && carried(key, context, submission)) result = Outcome.DONE
                    if (result == Outcome.FAILED && !latest()) { result = Outcome.DONE; continue }
                    if (result != Outcome.DONE) break
                    held = next
                }
            } finally { wishes.remove(key) }
            // Its own sheet may be long gone.
            if (command == "setSaved") putAway(target.substringBefore('.'))
            // What was not confirmed is not shown as done.
            // The website's list of playlists says itself how each one is now, and a video can also leave a playlist elsewhere.
            if (command == "setSaved") chosen.remove(key) else if (result != Outcome.DONE) chosen[key] = Picked(held, now)
            if (result == Outcome.EARLIER) { val next = wish.to; return@launch earlier(key, context, command, target) { wish(key, held, next, command, arguments, word, context, ready) } }
            if (result != Outcome.DONE) tell(if (result == Outcome.FAILED) "YouTube did not change this $word" else "YouTube has not confirmed this $word")
            else if (key.startsWith("subscribed ") && held == "true") tell("Subscribed. You'll get some notifications.", "Change") { changeSubscription(target) }
            if (result != Outcome.FAILED) when (key.substringBefore(' ')) {
                "like" -> desk.changed("/playlist?list=LL")
                "subscribed" -> desk.changed("/feed/subscriptions", "/feed/channels")
                "saved" -> desk.changed("/playlist?list=${key.substringAfterLast('.')}", "/feed/library", "/feed/playlists")
                "kept" -> desk.changed("/feed/library", "/feed/playlists")
            }
        }
    }

    private fun changeSubscription(channel: String) { desk.sheet = Sheets.Subscription(channel, "", "") }

    /** Waits until the website's own button is there. */
    private suspend fun able(id: String, channel: String = "") = withTimeoutOrNull(12_000) {
        while (desk.around.tell("able", args("id" to id, "channel" to channel))?.optBoolean("ready") != true) delay(200)
        desk.live.playing.take()
    } != null

    /** Brings the page that browses to a channel or a playlist, and waits until it can be used there. */
    private suspend fun meet(path: String, channel: String = "") = withTimeoutOrNull(12_000) {
        while (desk.feeds.tell("meet", args("path" to path, "channel" to channel))?.optBoolean("ready") != true) delay(200)
        desk.live.main.take()
    } != null

    private fun tell(text: String, action: String = "", run: () -> Unit = {}) { if (desk.app.desk === desk) desk.app.tell(text, action, run = run) }

    /** Tells the host that a settled write is over, and forgets it only then. */
    private suspend fun review(effect: String, write: Submission): Boolean = try {
        desk.live.session.markReviewed(write)
        desk.prefs.settled(effect, write)
        true
    } catch (_: ClientFailure) { past(effect, write) == null }

    /** What became of a write that was sent before: null when it is over, and otherwise why nothing new can be sent. */
    private suspend fun past(effect: String, write: Submission): Outcome? {
        val status = try { desk.live.session.lookup(write)?.status } catch (failure: ClientFailure) {
            // `conflict` means that it was reviewed already. Any other fault says nothing about it.
            if (failure.code != FailureCode.conflict) return Outcome.FAILED
            null
        }
        when (status) {
            // The host never heard of it, so the app stopped before the press.
            null -> desk.prefs.settled(effect, write)
            "uncertain" -> return Outcome.EARLIER
            "dispatched" -> return Outcome.FAILED
            else -> { try { desk.live.session.markReviewed(write) } catch (_: ClientFailure) { return Outcome.FAILED }; desk.prefs.settled(effect, write) }
        }
        return null
    }

    /** Writes nobody knows the end of yet, whichever button sent them. The last three are how an earlier version kept them. */
    private fun waiting(effect: String, context: String, command: String, target: String) = listOfNotNull(desk.prefs.unsettled(effect), desk.prefs.unsettled(context, command, target), when (command) {
        "setSubscribed" -> desk.prefs.unsettled(MAIN, "setFollowing", target)
        "setFollowing" -> desk.prefs.unsettled(PLAYER, "setSubscribed", target)
        else -> null
    }).distinctBy { it.submissionId }

    /** Nobody knows whether the last try was done. The person looks at it and decides about that very try, and only then is it sent again. */
    private fun earlier(effect: String, context: String, command: String, target: String, again: () -> Unit) {
        val shown = waiting(effect, context, command, target)
        tell("YouTube never confirmed the last try. Look at it on the website first, or send it again", "Send again") {
            desk.scope.launch {
                val known = shown.map { it.submissionId }
                if (waiting(effect, context, command, target).all { it.submissionId in known } && shown.all { review(effect, it) }) again() else tell("This cannot be sent yet")
            }
        }
    }

    /**
     * The website moves its page while it answers, which ends the watch over a write. What it answered still counts,
     * once the page is proven to be the same account's again.
     */
    private suspend fun carried(effect: String, context: String, submission: String): Boolean {
        val main = context == MAIN
        val done = withTimeoutOrNull(8_000) {
            if ((if (main) desk.live.main else desk.live.playing).take()?.owner != desk.owner) return@withTimeoutOrNull false
            while ((if (main) desk.feeds else desk.around).tell("carried", args("id" to submission))?.optBoolean("done") != true) delay(250)
            true
        } == true
        if (done) desk.prefs.unsettled(effect)?.takeIf { it.submissionId == submission }?.let { review(effect, it) }
        return done
    }

    /** Both pages have to be this account's now. The page that plays proves only itself. */
    private suspend fun mine(context: String): Map<Proof, Held>? {
        val proofs = setOf(desk.live.main, if (context == MAIN) desk.live.main else desk.live.playing)
        return proofs.associateWith { proof -> proof.take()?.takeIf { it.owner == desk.owner } ?: return null }
    }

    /** Whether nothing has ended those proofs since, and the person is not using the website. */
    private fun still(proofs: Map<Proof, Held>) = desk.app.desk === desk && !desk.app.checking && !desk.live.website && !desk.player.away && proofs.all { (proof, held) -> proof.held.value == held }

    private suspend fun submit(effect: String, context: String, command: String, target: String, arguments: JSONObject, submission: String, meant: () -> Boolean): Outcome {
        val session = desk.live.session
        val prefs = desk.prefs
        return try {
            // One that a restart cut off holds back every later one for the same thing.
            for (old in waiting(effect, context, command, target)) past(effect, old)?.let { return it }
            val proofs = mine(context) ?: return Outcome.FAILED
            val before = session.actionRevision(context, command, target)
            val identity = Submission(context, command, target, submission, UUID.randomUUID().toString(), before)
            if (!prefs.sent(effect, identity)) return Outcome.FAILED
            // Writing that down took a moment, in which either page may have become somebody else's.
            if (!meant() || !still(proofs)) { prefs.settled(effect, identity); return Outcome.FAILED }
            val receipt = session.perform(identity, arguments.put("owner", desk.me), Json).await()
            if (receipt.status != "uncertain") review(effect, identity)
            when (receipt.status) { "confirmed" -> Outcome.DONE; "uncertain" -> Outcome.UNSURE; else -> Outcome.FAILED }
        } catch (failure: ClientFailure) {
            // The page or the account went away in between, so nobody can say whether it was done.
            if (failure.code in setOf(FailureCode.contextReplaced, FailureCode.ownerChanged, FailureCode.deadline)) Outcome.UNSURE else Outcome.FAILED
        }
    }
}
