package applet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.contracts.FailureCode
import computer.nirvana.moksha.runtime.Submission
import java.util.UUID
import kotlinx.coroutines.*
import org.json.JSONObject

enum class Outcome { DONE, FAILED, UNSURE }

/**
 * Everything that changes something on YouTube. The website does it with its own button, for the proven account only.
 * A toggle shows at once. A write whose answer was lost is never sent again: the person is told instead.
 */
class Actions(private val desk: Desk) {
    private class Wish(var to: String)
    private val wishes = HashMap<String, Wish>()
    /** What the person chose here, which is newer than what the lists say. */
    val chosen = mutableStateMapOf<String, String>()

    fun like(id: String, now: String, to: String) =
        wish("like $id", now, to, "setLike", { args("id" to id, "to" to it) }, "like") { able(id, "like") }

    /** Puts the open video in one of the person's playlists, or takes it out. */
    fun save(id: String, list: String, now: Boolean, on: Boolean) =
        wish("saved $id.$list", "$now", "$on", "setSaved", { args("id" to id, "list" to list, "on" to (it == "true")) }, "playlist", { inside(id, list) == it }) { playlists(id) }

    /** What YouTube last said about a playlist and the open video. */
    private fun inside(id: String, list: String) = desk.around.info("saves:$id").value?.optJSONArray("items").objects()
        .firstOrNull { it.optString("id") == list }?.optBoolean("on")?.toString()

    /** Opens the website's list of playlists for the open video, and waits until it is there. */
    suspend fun playlists(id: String) = withTimeoutOrNull(15_000) {
        while (desk.around.tell("saves", args("id" to id))?.optBoolean("ready") != true) delay(200)
    } != null

    /** With [page] the button of the channel's own page is used, and otherwise that of [video], which has to be the open one still. */
    fun subscribe(channel: String, now: Boolean, on: Boolean, page: String = "", video: String = desk.player.id) =
        wish("subscribed $channel", "$now", "$on", if (page.isEmpty()) "setSubscribed" else "setFollowing", { args("channel" to channel, "on" to (it == "true"), "path" to page, "id" to video) }, "subscription", null, if (page.isEmpty()) PLAYER else MAIN) { if (page.isEmpty()) able(video, "subscription") else meet(page) }

    /** Keeps somebody's playlist in the person's library. */
    fun keep(list: String, now: Boolean, on: Boolean, page: String) =
        wish("kept $list", "$now", "$on", "setKept", { args("list" to list, "on" to (it == "true"), "path" to page) }, "playlist", null, MAIN) { meet(page) }

    /** What YouTube offers for a video in a list, done in the menu of the website's own list. */
    fun choose(video: Video, from: From, act: String, text: String) {
        if (desk.live.guest) return desk.app.tell("Sign in to do this", "Sign in") { desk.app.add() }
        val target = "${video.key}.$act"
        val out = from.path to video.key
        if (wishes.containsKey(target)) return
        wishes[target] = Wish(act)
        if (act != "later") desk.gone[out] = Unit
        desk.scope.launch {
            val main = from.context == MAIN
            val feeds = if (main) desk.feeds else desk.around
            val proof = if (main) desk.live.main else desk.live.playing
            val arguments = args("path" to from.path, "id" to video.id, "text" to text, "act" to act, "entry" to video.entry, "list" to if (act == "later") "WL" else from.path.substringAfter("list=", ""))
            var result = Outcome.FAILED
            var twice = false
            val command = if (main) "setRow" else "setRelated"
            val submission = UUID.randomUUID().toString()
            try {
                val ready = withTimeoutOrNull(15_000) {
                    while (true) {
                        val said = feeds.tell("rowMenu", arguments)
                        if (said?.optBoolean("ready") == true) break
                        if (said?.optBoolean("twice") == true) { twice = true; return@withTimeoutOrNull null }
                        delay(250)
                    }
                    proof.take()
                }
                if (ready != null) result = submit(from.context, command, target, arguments, submission)
                if (result == Outcome.UNSURE && withTimeoutOrNull(8_000) { proof.take(); while (feeds.tell("carried", args("id" to submission))?.optBoolean("done") != true) delay(250) } != null) {
                    result = Outcome.DONE
                    desk.prefs.unsettled(from.context, command, target)?.let { review(it) }
                }
                feeds.tell("rowDone")
            } finally { wishes.remove(target) }
            if (result == Outcome.FAILED) desk.gone.remove(out)
            desk.app.tell(when {
                twice -> "This video is in the playlist more than once. Use the website to take one out"
                result == Outcome.FAILED -> "YouTube did not do this"
                result == Outcome.UNSURE -> "YouTube has not confirmed this"
                act == "later" -> "Saved to Watch later"
                act == "forget" -> "Removed from your history"
                act == "take" -> "Removed from the playlist"
                act == "block" -> "YouTube will stop suggesting this channel"
                else -> "YouTube will suggest less like this"
            })
            if (result != Outcome.FAILED) when (act) { "later" -> desk.changed("/playlist?list=WL"); "take" -> desk.changed(from.path); "forget" -> desk.changed("/feed/library") }
        }
    }

    /** A second tap while the first is on its way only changes what is wanted. */
    private fun wish(key: String, now: String, to: String, command: String, arguments: (String) -> JSONObject, word: String, seen: ((String) -> Boolean)? = null, context: String = PLAYER, ready: suspend () -> Boolean = { true }) {
        if (desk.live.guest) return desk.app.tell("Sign in to do this", "Sign in") { desk.app.add() }
        // What was settled here before is newer than the list the person looks at.
        val known = chosen[key] ?: now
        chosen[key] = to
        wishes[key]?.let { it.to = to; return }
        val wish = Wish(to).also { wishes[key] = it }
        desk.scope.launch {
            var held = known
            var result = Outcome.DONE
            try {
                while (wish.to != held) {
                    val next = wish.to
                    if (!ready()) { result = Outcome.FAILED; break }
                    result = submit(context, command, key.substringAfter(' '), arguments(next))
                    // The website moves its page while it answers, which ends the watch over this write.
                    // What it answered still counts, once the page is proven to be the same account's again.
                    if (result == Outcome.UNSURE && seen != null && withTimeoutOrNull(8_000) {
                            desk.live.playing.take(); while (!seen(next)) delay(200)
                        } != null) {
                        result = Outcome.DONE
                        desk.prefs.unsettled(context, command, key.substringAfter(' '))?.let { review(it) }
                    }
                    if (result != Outcome.DONE) break
                    held = next
                }
            } finally { wishes.remove(key) }
            // What was not confirmed is not shown as done.
            if (result != Outcome.DONE) { chosen[key] = held; desk.app.tell(if (result == Outcome.FAILED) "YouTube did not change this $word" else "YouTube has not confirmed this $word") }
            if (result != Outcome.FAILED) when (key.substringBefore(' ')) {
                "like" -> desk.changed("/playlist?list=LL")
                "subscribed" -> desk.changed("/feed/subscriptions", "/feed/channels")
                "saved" -> desk.changed("/playlist?list=${key.substringAfterLast('.')}", "/feed/library", "/feed/playlists")
                "kept" -> desk.changed("/feed/library", "/feed/playlists")
            }
        }
    }

    /** Waits until the website's own button is there. */
    private suspend fun able(id: String, what: String) = withTimeoutOrNull(12_000) {
        while (desk.around.tell("able", args("id" to id, "what" to what))?.optBoolean("ready") != true) delay(200)
        desk.live.playing.take()
    } != null

    /** Brings the page that browses to a channel or a playlist, and waits until it can be used there. */
    private suspend fun meet(path: String) = withTimeoutOrNull(12_000) {
        while (desk.feeds.tell("meet", args("path" to path))?.optBoolean("ready") != true) delay(200)
        desk.live.main.take()
    } != null

    /** Tells the host that a settled write is over, and forgets it only then. An unconfirmed one stays until the person presses again. */
    private suspend fun review(write: Submission): Boolean = try {
        // `conflict` here means that it never got as far as the press, or is over already.
        try { desk.live.session.markReviewed(write) } catch (failure: ClientFailure) { if (failure.code != FailureCode.conflict) throw failure }
        desk.prefs.settled(write)
        true
    } catch (_: ClientFailure) { false }

    /** Both pages have to be this account's now. The page that plays proves only itself. */
    private suspend fun mine(context: String): Boolean =
        listOf(desk.live.main, if (context == MAIN) desk.live.main else desk.live.playing).all { it.take()?.owner == desk.owner } && desk.app.desk === desk

    suspend fun submit(context: String, command: String, target: String, arguments: JSONObject, submission: String = UUID.randomUUID().toString()): Outcome {
        val session = desk.live.session
        val prefs = desk.prefs
        return try {
            // One that a restart cut off holds back every later one for the same thing. The person has seen
            // what YouTube shows now and pressed again, so the old one is over.
            prefs.unsettled(context, command, target)?.let { if (!review(it)) return Outcome.FAILED }
            if (!mine(context)) return Outcome.FAILED
            val before = session.actionRevision(context, command, target)
            val identity = Submission(context, command, target, submission, UUID.randomUUID().toString(), before)
            if (!prefs.sent(identity)) return Outcome.FAILED
            val receipt = session.perform(identity, arguments.put("owner", desk.me), Json).await()
            if (receipt.status != "uncertain") review(identity)
            when (receipt.status) { "confirmed" -> Outcome.DONE; "uncertain" -> Outcome.UNSURE; else -> Outcome.FAILED }
        } catch (failure: ClientFailure) {
            // The page or the account went away in between, so nobody can say whether it was done.
            if (failure.code in setOf(FailureCode.contextReplaced, FailureCode.ownerChanged, FailureCode.deadline)) Outcome.UNSURE else Outcome.FAILED
        }
    }
}
