package applet

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Every menu. Each closes before what it chose begins. */
@Composable
fun SheetOf(desk: Desk) = Sheet(desk.sheet?.takeIf { !desk.asks(it) }, { desk.sheet = null }, { if (desk.sheet == Sheets.Talk && desk.player.thread != null) desk.player.thread = null else desk.sheet = null }, { Said(desk.app, desk) }) { sheet ->
    val player = desk.player
    val close = { desk.sheet = null }
    when (sheet) {
        is Sheets.Option -> {
            SheetTitle(sheet.title)
            for ((value, label) in sheet.options) Pick(label, value == sheet.selected, sheet.details[value].orEmpty()) { close(); sheet.choose(value) }
        }
        is Sheets.Share -> ShareOptions(desk, sheet)
        Sheets.ShortDetails -> ShortDetails(desk)
        Sheets.ShortMenu -> ShortMenu(desk)
        is Sheets.VideoMenu -> VideoMenu(desk, sheet)
        is Sheets.PostMenu -> PostMenu(desk, sheet.post)
        is Sheets.ChannelMenu -> ChannelMenu(desk, sheet)
        is Sheets.ChannelAbout -> ChannelAbout(desk, sheet.head)
        is Sheets.Subscription -> SubscriptionMenu(desk, sheet)
        is Sheets.ListMenu -> ListMenu(desk, sheet)
        is Sheets.PlaylistMenu -> PlaylistMenu(desk, sheet)
        Sheets.History -> HistoryMenu(desk)
        Sheets.About -> AboutSheet(desk)
        Sheets.Chapters -> ChaptersSheet(desk)
        Sheets.Queue -> QueueSheet(desk)
        Sheets.More -> PlayerSettings(desk)
        Sheets.Quality -> QualitySheet(desk)
        Sheets.Speed -> SpeedSheet(desk)
        Sheets.Captions -> CaptionsSheet(desk)
        Sheets.Audio -> AudioSheet(desk)
        Sheets.Sleep -> SleepSheet(desk)
        Sheets.Chat -> ChatSheet(desk)
        Sheets.Create -> CreatorOptions(desk, create = true)
        Sheets.Studio -> CreatorOptions(desk, create = false)
        Sheets.Private -> {
            SheetTitle("Watch in Incognito", "Use a new signed-out profile. Searches and plays stay out of your account history. YouTube and your network can still see activity. Browser data is scheduled for removal on the next app start.")
            Line(Glyph.PERSON, "Start Incognito") { close(); desk.app.privateViewing() }
            Line(null, "Cancel") { close() }
        }
        is Sheets.Licence -> LicenceSheet(desk, sheet)
        Sheets.Accounts -> AccountsSheet(desk)
        is Sheets.PersonMenu -> PersonMenu(desk, sheet.person)
        is Sheets.Save -> SaveSheet(desk, sheet.id)
        is Sheets.Sifting -> SiftSheet(desk, sheet.page, close)
        is Sheets.Explore -> {
            SheetTitle("Explore")
            for ((title, path) in sheet.links) Line(if (path.startsWith("/")) Glyph.EXPLORE else Glyph.WEB, title) { close(); desk.follow(path, title) }
        }
        // Asked in the middle of the window, in [AskOf].
        is Sheets.Leave, is Sheets.Forget, Sheets.ClearQueue, Sheets.ClearSearches, Sheets.Break, Sheets.Bedtime, is Sheets.Mobile -> Unit
        is Sheets.CommentOptions -> CommentOptions(desk, sheet)
        is Sheets.Draft -> CommentDraft(desk, sheet)
        Sheets.Talk -> {
            DisposableEffect(Unit) { onDispose { if (player.stage == Stage.SHORTS) player.thread = null } }
            Comments(desk, Modifier.fillMaxWidth().height(540.dp), close)
        }
    }
}
