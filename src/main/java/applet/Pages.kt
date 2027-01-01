package applet

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Every menu. Each closes before what it chose begins. */
@Composable
fun SheetOf(desk: Desk) = Sheet(desk.showing?.takeIf { !desk.asks(it.sheet) }, { desk.sheet = null }, desk::dismiss, { if (desk.sheet == Sheets.Talk && desk.player.thread != null) desk.player.thread = null else desk.dismiss() }, { Said(desk.app, desk) }) { sheet ->
    val player = desk.player
    val close = { desk.sheet = null }
    when (sheet) {
        is Sheets.Option -> {
            SheetTitle(sheet.title)
            for ((value, label) in sheet.options) Pick(label, value == sheet.selected, sheet.details[value].orEmpty()) { close(); sheet.choose(value) }
        }
        is Sheets.Share -> {
            val hidden = !desk.canShare(sheet)
            if (hidden) Label("Sharing comes back once YouTube says whose page this is.", Modifier.padding(Gutter), 14, muted)
            Veil(hidden, Modifier.fillMaxWidth(), lines = true) { Column { ShareOptions(desk, sheet) } }
        }
        Sheets.ShortDetails -> ShortDetails(desk)
        Sheets.ShortMenu -> ShortMenu(desk)
        Sheets.Remix -> Remix(desk)
        is Sheets.VideoMenu -> VideoMenu(desk, sheet)
        is Sheets.Feedback -> FeedbackSheet(desk, sheet)
        is Sheets.SaveVideo -> SaveVideo(desk, sheet)
        is Sheets.PostMenu -> PostMenu(desk, sheet.post)
        is Sheets.PostCommentMenu -> PostCommentMenu(desk, sheet)
        is Sheets.ChannelMenu -> ChannelMenu(desk, sheet)
        is Sheets.ChannelAbout -> ChannelAbout(desk, sheet.head)
        is Sheets.Subscription -> SubscriptionMenu(desk, sheet)
        is Sheets.ListMenu -> ListMenu(desk, sheet)
        is Sheets.PlaylistMenu -> PlaylistMenu(desk, sheet)
        is Sheets.AlertMenu -> AlertMenu(desk, sheet.alert)
        Sheets.History -> HistoryMenu(desk)
        Sheets.About -> AboutSheet(desk)
        Sheets.Chapters -> ChaptersSheet(desk)
        Sheets.Cast -> CastSheet(desk)
        Sheets.Queue -> QueueSheet(desk)
        Sheets.QueueOptions -> QueueOptions(desk)
        Sheets.More -> PlayerSettings(desk)
        Sheets.Quality -> QualitySheet(desk)
        Sheets.Speed -> SpeedSheet(desk)
        Sheets.Captions -> CaptionsSheet(desk)
        Sheets.Translate -> TranslateSheet(desk)
        Sheets.Audio -> AudioSheet(desk)
        Sheets.Sleep -> SleepSheet(desk)
        Sheets.Chat -> ChatSheet(desk)
        is Sheets.Seen -> SeenSheet(desk, sheet.place)
        Sheets.Create -> CreatorOptions(desk, create = true)
        Sheets.Studio -> CreatorOptions(desk, create = false)
        Sheets.Private -> {
            SheetTitle("Watch in Incognito", "Use a new signed-out profile. Searches and plays stay out of your account history. YouTube and your network can still see activity. Its browser data stays on this phone.")
            Line(Glyph.PERSON, "Start Incognito") { close(); desk.app.privateViewing() }
            Line(null, "Cancel") { close() }
        }
        is Sheets.Licence -> LicenceSheet(desk, sheet)
        Sheets.Accounts -> AccountsSheet(desk)
        Sheets.TemporaryChoice -> {
            SheetTitle("This account choice is temporary", if (desk.app.people.failed)
                "The phone couldn't confirm the save. When you restart, the previous account might open. Free some space, then force stop the app in Android settings and reopen it."
                else App.UNPICKED)
            if (desk.prefs.lost || desk.prefs.fixed) {
                Label(if (desk.prefs.lost) "The saved settings for this account couldn't be read. They were left untouched."
                    else "Some settings for this account are damaged. You can see the readable ones, but changes won't be saved.",
                    Modifier.padding(Gutter), 14, colors.body)
                if (desk.prefs.back && !desk.prefs.lost) Line(Glyph.SETTINGS, "Review settings") { close(); desk.settings() }
                else Line(Glyph.REFRESH, "Read settings again") { close(); desk.app.reread() }
            }
            Line(Glyph.CHECK, "Continue for now") { close() }
        }
        is Sheets.PersonMenu -> PersonMenu(desk, sheet.person)
        is Sheets.There -> There(desk, sheet.change)
        is Sheets.Sifting -> SiftSheet(desk, sheet.page, close)
        is Sheets.Explore -> {
            SheetTitle("Explore")
            for ((title, path) in sheet.links) Line(if (path.startsWith("/")) Glyph.EXPLORE else Glyph.WEB, title) { close(); desk.follow(path, title) }
        }
        // Asked in the middle of the window, in [AskOf].
        is Sheets.Forget, is Sheets.Unsubscribe, Sheets.ClearQueue, Sheets.Microphone, Sheets.ClearSearches, Sheets.Break, Sheets.Bedtime, is Sheets.Mobile, is Sheets.Keep -> Unit
        is Sheets.CommentOptions -> CommentOptions(desk, sheet)
        is Sheets.Draft -> CommentDraft(desk, sheet)
        Sheets.Talk -> {
            DisposableEffect(Unit) { onDispose { if (player.stage == Stage.SHORTS) player.thread = null } }
            Comments(desk, Modifier.fillMaxWidth().height(540.dp), close)
        }
    }
}
