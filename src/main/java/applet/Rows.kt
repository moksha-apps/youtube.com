package applet

import androidx.compose.runtime.Immutable
import computer.nirvana.moksha.client.Codec
import org.json.JSONArray
import org.json.JSONObject

object Json : Codec<JSONObject> {
    override fun encode(value: JSONObject) = value.toString()
    override fun decode(json: String) = JSONObject(json)
}

internal fun args(vararg pairs: Pair<String, Any?>) = JSONObject().apply { for ((name, value) in pairs) put(name, value) }
internal fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)
internal fun JSONArray?.words(): List<String> = if (this == null) emptyList() else (0 until length()).map(::optString)

/** Text with the places in it that lead somewhere: start, length and address. */
@Immutable data class Words(val text: String, val links: List<Triple<Int, Int, String>> = emptyList()) {
    fun containsLink(start: Int, length: Int) = start >= 0 && length > 0 && length <= text.length - start
}

/** One row of a list, as the website sent it. */
@Immutable sealed interface Entry { val key: String }

@Immutable data class Who(val name: String, val path: String, val avatar: String, val id: String = "", val verified: Boolean = false)

@Immutable data class Video(
    override val key: String, val id: String, val title: String, val image: String, val by: Who, val length: String, val views: String, val age: String,
    val meta: String, val live: Boolean, val upcoming: Boolean, val startsAt: Long, val seen: Int, val unavailable: Boolean, val note: String,
    /** The playlist it was chosen in. */ val set: String,
    /** Its own place in the playlist, which tells the same video twice apart. */ val entry: String,
    /** What YouTube offers for it in this list, as what it does and the name of the menu entry. */
    val acts: List<Pair<String, String>> = emptyList(),
    val preview: String = "",
    val publishedAtMs: Long = 0,
    /** Where to recheck the original video menu when saving a queued item. Never persisted. */
    val queuedFrom: From? = null,
) : Entry {
    val path get() = "/watch?v=$id"
    val facts get() = meta.ifEmpty { listOf(views, age).filter(String::isNotEmpty).joinToString(" · ") }
}

@Immutable data class Segment(override val key: String, val seconds: Double, val words: String) : Entry
@Immutable data class ShortVideo(override val key: String, val id: String, val title: String, val views: String, val image: String, val by: Who? = null) : Entry
@Immutable data class Playlist(override val key: String, val id: String, val title: String, val image: String, val count: String, val lines: List<String>, val first: String, val mix: Boolean) : Entry
/** [subscribed] is null while YouTube has not said it. */
@Immutable data class Channel(override val key: String, val who: Who, val handle: String, val subscribers: String, val subscribed: Boolean?) : Entry
@Immutable data class Choice(val text: String, val share: String, val chosen: Boolean, val image: String)
@Immutable data class Post(override val key: String, val by: Who, val body: Words, val age: String, val likes: String, val vote: String, val images: List<String>,
                           val poll: List<Choice>, val total: String, val video: Video?, val comments: String, val members: Boolean, val id: String,
                           /** The website said that everybody may read it. */
                           val open: Boolean = false) : Entry
@Immutable data class Comment(override val key: String, val by: Who, val body: Words, val age: String, val likes: String, val vote: String, val replies: Int,
                              val owner: Boolean, val pinned: String, val hearted: Boolean, val mine: Boolean, val voteAt: Long = 0, val canRate: Boolean = false) : Entry
/** Something YouTube told this account about. [path] is what it leads to, and [fresh] says it was not opened yet. */
@Immutable data class Alert(override val key: String, val text: String, val age: String, val avatar: String, val image: String, val path: String, val fresh: Boolean) : Entry
/** The title of the rows that follow. */
@Immutable data class Title(override val key: String, val title: String, val path: String) : Entry
/** Rows that scroll sideways. */
@Immutable data class Strip(override val key: String, val title: String, val path: String, val shorts: Boolean, val items: List<Entry>) : Entry
/** Something YouTube says in a list. [unclear] when it has a button that does not say what it does. */
@Immutable data class Remark(override val key: String, val title: String, val text: String, val unclear: Boolean = false) : Entry

object Read {
    fun rows(items: List<Pair<String, JSONObject>>): List<Entry> = items.mapNotNull { (key, item) -> row(key, item.optJSONObject("value") ?: item) }

    private fun row(key: String, item: JSONObject): Entry? = runCatching { entry(key, item.getString("kind"), item.getJSONObject("data")) }.getOrNull()

    fun words(it: JSONObject?): Words = if (it == null) Words("") else Words(it.optString("text"),
        it.optJSONArray("links").let { all -> if (all == null) emptyList() else (0 until all.length()).mapNotNull { at -> all.optJSONArray(at)?.let { one -> Triple(one.optInt(0), one.optInt(1), one.optString(2)) } } })

    private fun who(it: JSONObject, name: String = "by", verified: Boolean = it.optBoolean("verified")): Who {
        val id = it.optString("channel")
        return Who(it.optString(name), it.optString("handle").ifEmpty { if (id.isEmpty()) "" else "/channel/$id" }, it.optString("avatar"), id, verified)
    }

    fun owner(it: JSONObject): Who = who(it, "name")

    fun video(key: String, it: JSONObject) = Video(key, it.getString("id"), it.optString("title"), it.optString("image"), who(it), it.optString("length"), it.optString("views"),
        it.optString("age"), it.optString("meta"), it.optBoolean("live"), it.optBoolean("upcoming"), it.optLong("startsAt"), it.optInt("seen"), it.optBoolean("unavailable"),
        it.optString("note"), "", it.optString("entry"), it.optJSONArray("acts").let { all -> if (all == null) emptyList() else (0 until all.length()).mapNotNull { at -> all.optJSONArray(at)?.let { one -> one.optString(0) to one.optString(1) } } }, it.optString("preview"), it.optLong("publishedAtMs"))

    private fun entry(key: String, kind: String, it: JSONObject): Entry? = when (kind) {
        "video" -> video(key, it)
        "segment" -> Segment(key, it.getDouble("seconds"), it.getString("words"))
        "short" -> ShortVideo(key, it.getString("id"), it.optString("title"), it.optString("views"), it.optString("image"), who(it))
        "playlist" -> Playlist(key, it.getString("id"), it.optString("title"), it.optString("image"), it.optString("count"), it.optJSONArray("lines").words(), it.optString("first"), it.optBoolean("mix"))
        "channel" -> Channel(key, Who(it.optString("name"), it.optString("path"), it.optString("avatar"), it.optString("id"), it.optBoolean("verified")), it.optString("handle"), it.optString("subscribers"), when (it.optString("state")) {
            "on" -> true
            "off" -> false
            else -> it.opt("subscribed") as? Boolean
        })
        "post" -> Post(key, who(it), words(it.optJSONObject("body")), it.optString("age"), it.optString("likes"), it.optString("vote").lowercase(), it.optJSONArray("images").words(),
            it.optJSONObject("poll")?.optJSONArray("choices").objects().map { one -> Choice(one.optString("text"), one.optString("share"), one.optBoolean("chosen"), one.optString("image")) },
            it.optJSONObject("poll")?.optString("total").orEmpty(), it.optJSONObject("video")?.let { one -> video(one.optString("id"), one) }, it.optString("comments"), it.optBoolean("members"), it.optString("id"), it.optBoolean("open") && !it.optBoolean("members"))
        // Older cached comments inferred "verified" from a substring anywhere in a badge.
        "comment" -> Comment(key, who(it, verified = it.optBoolean("verifiedAuthor")), words(it.optJSONObject("body")), it.optString("age"), it.optString("likes"), it.optString("vote"), it.optInt("replies"),
            it.optBoolean("owner"), it.optString("pinned"), it.optBoolean("hearted"), it.optBoolean("mine"), it.optLong("voteAt"), it.optBoolean("canRate"))
        "notice" -> Alert(key, it.getString("text"), it.optString("age"), it.optString("avatar"), it.optString("image"), it.optString("path"), it.optBoolean("fresh"))
        "head" -> Title(key, it.optString("title"), it.optString("path"))
        "shorts", "strip" -> Strip(key, it.optString("title"), it.optString("path"), kind == "shorts",
            it.optJSONArray("items").objects().mapIndexedNotNull { at, one -> runCatching { entry("$at", one.getString("kind"), one) }.getOrNull() })
        "note" -> Remark(key, it.optString("title"), it.optString("text"), it.optBoolean("unclear"))
        else -> null
    }
}
