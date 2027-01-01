package applet

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Relative paths stay on mobile YouTube. Studio and Google have separate sign-ins. */
internal enum class Destination(val title: String, val address: String, val detail: String = "") {
    SWITCH("Switch channel", "/feed/you", "Open the account menu on YouTube and choose Switch account"),
    CHANNEL("Your channel", "/feed/you", "Choose View channel on YouTube"),
    NOTIFICATIONS("Notifications", "/", "Open the bell on YouTube"),
    DOWNLOADS("Downloads", "/feed/downloads", "Check offline availability on YouTube"),
    SETTINGS("YouTube settings", "/select_site", "Check available privacy, notification and language settings"),
    HISTORY("Watch history", "/feed/history", "Manage your history on YouTube"),
    COMMENT_HISTORY("Comment history", "/feed/history/comment_history", "Find comments you posted on YouTube"),
    POST_HISTORY("Your posts", "/feed/history/community_history"),
    CHAT_HISTORY("Your live chat messages", "/feed/history/live_chat_history"),
    BILLING("Purchases and memberships", "/paid_memberships", "Review billing on YouTube"),
    PREMIUM("YouTube Premium", "/premium", "See what it offers on YouTube"),
    CONNECTED("Connected apps", "/account_sharing", "Review connections on YouTube"),
    REPORTS("Report history", "/reporthistory", "Open YouTube"),
    DATA("Your data in YouTube", "https://myaccount.google.com/yourdata/youtube", "Open Google Account separately"),
    GOOGLE("Google Account", "https://myaccount.google.com/", "Open Google Account separately"),
    ADVANCED("Advanced account settings", "https://www.youtube.com/account_advanced"),
    EXPORT("Export your data", "https://takeout.google.com/", "Choose YouTube in Google Takeout"),
    FAMILY("Family Center help", "https://support.google.com/youtube/answer/15252891", "See where family supervision is available"),
    FEEDBACK("YouTube's account page", "/feed/you", "Look for Send feedback in its menu"),
    POST("Community post", "/", "Choose Create, then Create post if available"),
    PLAYLIST("Create a playlist", "/feed/playlists", "Open your playlists on YouTube"),
    UPLOAD("Open upload page", "https://www.youtube.com/upload", "Check your channel in Studio"),
    LIVE("Go live", "https://www.youtube.com/livestreaming", "Check eligibility and streaming options in Studio"),
    STUDIO("Studio dashboard", "https://studio.youtube.com/"),
    VIDEOS("Your videos", "https://studio.youtube.com/channel/UC/videos", "Review visibility and edit video details"),
    ANALYTICS("Analytics", "https://studio.youtube.com/channel/UC/analytics"),
    CUSTOMIZE("Edit channel", "https://studio.youtube.com/channel/UC/editing"),
    COMMENTS("Manage comments", "https://studio.youtube.com/channel/UC/comments");

    val separate get() = address.startsWith("https://")
}

internal fun accountReady(person: Person, phase: String, owner: String, held: Held?): Boolean =
    !person.guest && phase == "ready" && owner.isNotBlank() && held?.owner == owner

private val channelHandle = Regex("@[\\p{L}\\p{M}\\p{N}_.-]{1,64}")

/** The account label can also be an email address. Only a channel handle can identify a public page. */
internal val Desk.ownHandle: String? get() = face.takeIf { proven && !it.guest && it.owner == owner }
    ?.detail?.takeIf(channelHandle::matches)

internal fun Desk.viewChannel(handle: String?, section: String = "", title: String = face.name) {
    if (!canVisit()) return
    if (handle == null) return visit(Destination.CHANNEL)
    if (handle != ownHandle) return app.tell("The channel changed. Open it again.", open = true)
    sheet = null
    open(Place.Page("/$handle$section", title))
}

internal fun Desk.canVisit(): Boolean {
    if (app.desk !== this || app.live !== live || app.checking || live.over || live.website || !app.foreground) return false
    if (accountReady(live.person, live.phase.value, owner, live.main.held.value)) return true
    if (live.person.privateViewing) app.tell("Leave Incognito to use your account", open = true)
    else if (live.person.guest) app.tell("Add an account to continue", "Sign in", open = true) { if (app.desk === this) app.add() }
    else app.tell("Wait for YouTube to verify this account and try again", open = true)
    return false
}

/** Opens one of YouTube's own pages for this account. */
internal fun Desk.visit(target: Destination, title: String = target.title) {
    if (!canVisit()) return
    if (target.separate) app.browse(target.address) else app.website(target.address, title)
}

@Composable
internal fun DestinationLine(desk: Desk, target: Destination, icon: Glyph = Glyph.WEB) = Line(icon, target.title, target.detail) { desk.visit(target) }

/** Opens what the person prepares for YouTube, over the page they were on. */
private fun Desk.make(place: Place.Make) { if (canVisit()) { sheet = null; if (player.stage == Stage.SHORTS) show(Tab.HOME); open(place) } }

@Composable
internal fun CreatorOptions(desk: Desk, create: Boolean) {
    if (create) {
        SheetTitle("Create", "You publish on YouTube's own pages.")
        val built = steps(6)
        // Room for a row that is not built yet, so that the sheet rises at nearly its full height.
        val room = with(LocalDensity.current) { 39.sp.toDp() } + 25.dp
        for (at in 0 until 6) if (at >= built) Spacer(Modifier.height(room)) else when (at) {
            0 -> Line(Glyph.UPLOAD, "Upload a video", if (desk.hasDraft(false)) "Go on with your draft" else "Write the details here, then open YouTube Studio") { desk.make(Place.Make(false)) }
            1 -> Line(Glyph.SHORTS, "Create a Short", if (desk.hasDraft(true)) "Go on with your draft" else "Write the details here, then upload an upright video in YouTube Studio") { desk.make(Place.Make(false, true)) }
            2 -> Line(Glyph.LIVE, "Go live", "Opens YouTube Studio") { desk.visit(Destination.LIVE) }
            3 -> Line(Glyph.EDIT, "Create a post", if (desk.hasPost()) "Go on with your draft" else "Write it here, then open YouTube") { desk.make(Place.Make(true)) }
            4 -> Line(Glyph.LIST, "New playlist", "Opens your playlists on YouTube") { desk.visit(Destination.PLAYLIST) }
            else -> Line(Glyph.LINK, "Copy upload link", "If no file can be picked there, open it in a full browser") {
                if (desk.canVisit()) desk.copy("YouTube upload", Destination.UPLOAD.address, "Upload link copied")
            }
        }
    } else {
        val handle = desk.ownHandle
        SheetTitle("Your videos", if (handle != null) "Browse your channel here. Use Studio for private videos and editing."
            else "Studio opens separately. Check the signed-in account and channel before making changes.")
        if (handle != null) {
            Line(Glyph.PLAY, "Videos", handle, chevron = true) { desk.viewChannel(handle, "/videos", "Videos") }
            Line(Glyph.SHORTS, "Shorts", handle, chevron = true) { desk.viewChannel(handle, "/shorts", "Shorts") }
            Line(Glyph.LIVE, "Live", handle, chevron = true) { desk.viewChannel(handle, "/streams", "Live") }
        }
        for (short in listOf(false, true)) if (desk.hasDraft(short)) Line(if (short) Glyph.SHORTS else Glyph.EDIT, if (short) "Your draft of a Short" else "Your draft of a video", "Only on this phone. YouTube does not have it yet.") { desk.make(Place.Make(false, short)) }
        Line(Glyph.WEB, "Manage videos in Studio", Destination.VIDEOS.detail) { desk.visit(Destination.VIDEOS) }
        DestinationLine(desk, Destination.ANALYTICS)
        DestinationLine(desk, Destination.CUSTOMIZE)
        DestinationLine(desk, Destination.COMMENTS)
        DestinationLine(desk, Destination.STUDIO)
    }
}

internal fun App.showAppInfo() {
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))
    leaves {
        try {
            activity.startActivity(details)
        } catch (_: android.content.ActivityNotFoundException) {
            tell("App info is unavailable on this device", open = true)
        } catch (_: SecurityException) {
            tell("This device could not open App info", open = true)
        }
    }
}

/** Where Android lets apps use the microphone. The speech app does the listening, so its permission counts and not the applet's. */
internal fun App.showMicrophone() {
    val places = listOf("android.settings.PRIVACY_SETTINGS", Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS, Settings.ACTION_SETTINGS)
    leaves { if (places.none { runCatching { activity.startActivity(Intent(it)) }.isSuccess }) tell("This device could not open its settings", open = true) }
}
