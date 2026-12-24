package applet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import computer.nirvana.moksha.client.ClientFailure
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
        wish("like $id", now, to, "setLike", { args("id" to id, "to" to it) }, "like")

    /** With [page] the button of the channel's own page is used, and otherwise that of the open video. */
    fun subscribe(channel: String, now: Boolean, on: Boolean, page: String = "") =
        wish("subscribed $channel", "$now", "$on", if (page.isEmpty()) "setSubscribed" else "setFollowing", { args("channel" to channel, "on" to (it == "true"), "path" to page) }, "subscription", if (page.isEmpty()) PLAYER else MAIN)

    /** A second tap while the first is on its way only changes what is wanted. */
    private fun wish(key: String, now: String, to: String, command: String, arguments: (String) -> JSONObject, word: String, context: String = PLAYER) {
        if (desk.live.guest) return desk.app.tell("Sign in to do this", "Sign in") { desk.app.add() }
        chosen[key] = to
        wishes[key]?.let { it.to = to; return }
        val wish = Wish(to).also { wishes[key] = it }
        desk.scope.launch {
            var held = now
            var result = Outcome.DONE
            try {
                while (wish.to != held) {
                    val next = wish.to
                    if (context == MAIN && !meet(arguments(next).optString("path"))) { result = Outcome.FAILED; break }
                    result = submit(context, command, key.substringAfter(' '), arguments(next))
                    if (result != Outcome.DONE) break
                    held = next
                }
            } finally { wishes.remove(key) }
            if (result == Outcome.FAILED) { chosen[key] = held; desk.app.tell("YouTube did not change this $word") }
            else if (result == Outcome.UNSURE) desk.app.tell("YouTube has not confirmed this $word")
        }
    }

    /** Brings the page that browses to a channel, and waits until it can be used there. */
    private suspend fun meet(path: String) = withTimeoutOrNull(12_000) {
        while (desk.feeds.tell("meet", args("path" to path))?.optBoolean("ready") != true) delay(200)
        desk.live.main.take()
    } != null

    suspend fun submit(context: String, command: String, target: String, arguments: JSONObject): Outcome {
        val session = desk.live.session
        return try {
            val before = session.actionRevision(context, command, target)
            val identity = Submission(context, command, target, UUID.randomUUID().toString(), UUID.randomUUID().toString(), before)
            val receipt = session.perform(identity, arguments.put("owner", desk.me), Json).await()
            if (receipt.status == "uncertain") session.markReviewed(identity)
            when (receipt.status) { "confirmed" -> Outcome.DONE; "uncertain" -> Outcome.UNSURE; else -> Outcome.FAILED }
        } catch (failure: ClientFailure) {
            Outcome.FAILED
        }
    }
}
