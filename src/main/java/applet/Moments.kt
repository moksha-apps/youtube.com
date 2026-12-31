package applet

private val timeField = Regex("[0-9]{1,8}s?")
private val videoField = Regex("[A-Za-z0-9_-]{11}")

/** A link with its own playlist or discussion still needs normal navigation. */
internal fun linkedMoment(path: String, video: String, playlist: String = ""): Double? {
    if (!videoField.matches(video)) return null
    if (path.startsWith("#")) return path.drop(1).takeIf(timeField::matches)?.removeSuffix("s")?.toDouble()
    if (!path.startsWith("/watch?") || '#' in path) return null
    val fields = path.substringAfter('?').split('&')
    if (fields.any { it.substringBefore('=') !in setOf("v", "t", "list") }) return null
    if (fields.filter { it.startsWith("v=") }.singleOrNull() != "v=$video") return null
    val lists = fields.filter { it.startsWith("list=") }
    if (lists.isNotEmpty() && (playlist.isBlank() || lists.singleOrNull() != "list=$playlist")) return null
    val time = fields.filter { it.startsWith("t=") }.singleOrNull()?.removePrefix("t=") ?: return null
    return time.takeIf(timeField::matches)?.removeSuffix("s")?.toDouble()
}

internal fun Now.hasMoment(video: String, at: Double): Boolean =
    id == video && videoField.matches(video) && !ad && !live && duration.isFinite() && at >= 0 && at < duration

/** Check the video again on tap. Stale text must never move the next video's playhead. */
internal fun Desk.jumpTo(video: String, at: Double, chapter: Boolean = false) {
    if (app.desk !== this || !inSight || !following || player.id != video) return
    if (player.stage != Stage.WATCH && player.stage != Stage.SHORTS) return
    if (sheet != null && sheet != Sheets.Chapters && sheet != Sheets.About && sheet != Sheets.ShortDetails && sheet != Sheets.Talk) return
    if (!player.now.hasMoment(video, at)) return app.tell("That time isn't available in this video right now")
    if (sheet != Sheets.Talk) sheet = null
    if (chapter) player.playFrom(at) else player.seek(at)
}

internal fun Desk.followText(video: String, path: String) {
    if (app.desk !== this || !inSight || !live.guest && !proven) return
    if (video.isNotEmpty()) {
        if (!following || video != player.id || player.stage != Stage.WATCH && player.stage != Stage.SHORTS) return
        if (sheet != null && sheet != Sheets.About && sheet != Sheets.ShortDetails && sheet != Sheets.Talk) return
        linkedMoment(path, video, playlistId(player.path))?.let { return jumpTo(video, it) }
        sheet = null
    }
    if (!path.startsWith("#")) follow(path)
}
