package applet

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.unit.sp

private const val ORIGINAL = "Opens the original page"

@Composable
internal fun Paper(room: PaddingValues, content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(room), content = content)
}

@Composable
fun SettingsScreen(desk: Desk, place: Place.Settings, room: PaddingValues) = Paper(room) {
    when (place.part) {
        Part.MAIN -> AllSettings(desk)
        Part.ACCOUNT -> AccountSettings(desk)
        Part.TIME -> Veil(!desk.proven, lines = true) { Column { TimeSettings(desk) } }
        Part.PLAYBACK -> PlaybackSettings(desk)
        Part.QUALITY -> QualitySettings(desk.prefs)
        Part.DATA -> DataSettings(desk.prefs)
        Part.ACCESS -> AccessSettings(desk)
        Part.CAPTIONS -> CaptionSettings(desk)
        Part.HELP -> HelpSettings(desk)
        Part.ABOUT -> AboutSettings(desk)
    }
}

@Composable
private fun PartLine(desk: Desk, part: Part, glyph: Glyph) = Line(glyph, part.title) { desk.settings(part) }

/** A setting that Google keeps, under the name people look for here. */
@Composable
private fun OriginalLine(desk: Desk, target: Destination, glyph: Glyph?, title: String = target.title) = Line(glyph, title, ORIGINAL) { desk.visit(target, title) }

@Composable
private fun <T> ChoiceLine(desk: Desk, title: String, selected: T, options: List<Pair<T, String>>, glyph: Glyph? = null, enabled: Boolean = true, choose: (T) -> Unit) =
    Line(glyph, title, enabled = enabled, value = options.find { it.first == selected }?.second ?: selected.toString(), chevron = true) {
        desk.sheet = Sheets.Option(title, options.map { it.first.toString() to it.second }, selected.toString()) { picked -> options.find { it.first.toString() == picked }?.let { choose(it.first) } }
    }

@Composable
private fun AllSettings(desk: Desk) {
    val person = desk.face
    if (desk.prefs.lost) {
        Label("The settings, searches and drafts saved here can't be read. They were left as they are. What you change now lasts until the applet closes.", Modifier.padding(horizontal = Gutter, vertical = 14.dp), 14, colors.body)
        Line(Glyph.REFRESH, "Try again") { desk.app.reread() }
    } else if (desk.prefs.fixed) {
        Label("Part of what is saved here is damaged. All of it was left as it is, and what can be read is shown. What you change now lasts until the applet closes.", Modifier.padding(horizontal = Gutter, vertical = 14.dp), 14, colors.body)
        if (desk.prefs.back) Line(Glyph.CLOCK, App.RETURN, App.RETURNS) { desk.app.goBack() }
        Line(Glyph.REFRESH, "Try again") { desk.app.reread() }
    }
    Veil(!desk.proven) { Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { desk.sheet = Sheets.Accounts }.padding(Gutter, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Face(person, size = 40.dp)
        Column(Modifier.weight(1f)) {
            Label(if (person.guest) "Not signed in" else person.title, size = 15, weight = FontWeight.Medium, lines = roomy(1))
            Label(if (person.guest) "Sign in or change account" else "Change account", size = 13, color = muted)
        }
        Icon(Glyph.FORWARD, color = muted, size = 20.dp)
    } }
    Divider()
    if (desk.app.unerased) Line(Glyph.LEAVE, App.FINISH, desk.app.left) { desk.app.finishRemoving() }
    Group("Account") {
        if (!desk.live.guest) PartLine(desk, Part.ACCOUNT, Glyph.PERSON)
        PartLine(desk, Part.TIME, Glyph.CLOCK)
        if (!desk.live.guest) {
            OriginalLine(desk, Destination.SETTINGS, Glyph.BELL, "Notifications")
            OriginalLine(desk, Destination.SETTINGS, Glyph.LOCK, "Privacy")
            OriginalLine(desk, Destination.CONNECTED, Glyph.LINK)
            OriginalLine(desk, Destination.BILLING, Glyph.CARD, "Billing and payments")
            OriginalLine(desk, Destination.FAMILY, Glyph.PEOPLE)
        }
    }
    Group("This phone") {
        ChoiceLine(desk, "Appearance", desk.app.theme, Theme.entries.map { it to it.title }, Glyph.MOON) { desk.app.theme = it }
        PartLine(desk, Part.PLAYBACK, Glyph.PLAY)
        PartLine(desk, Part.QUALITY, Glyph.SLIDERS)
        if (!desk.live.guest) OriginalLine(desk, Destination.DOWNLOADS, Glyph.DOWNLOAD)
        PartLine(desk, Part.DATA, Glyph.DATA)
        PartLine(desk, Part.ACCESS, Glyph.ACCESS)
        if (!desk.live.guest) OriginalLine(desk, Destination.SETTINGS, Glyph.WEB, "Language and location")
        Line(Glyph.DELETE, "Clear recent searches") { desk.sheet = Sheets.ClearSearches }
    }
    Group("Other") {
        if (!desk.live.guest) {
            OriginalLine(desk, Destination.DATA, Glyph.DATA)
            OriginalLine(desk, Destination.REPORTS, Glyph.FLAG)
        }
        PartLine(desk, Part.HELP, Glyph.HELP)
        PartLine(desk, Part.ABOUT, Glyph.INFO)
    }
}

@Composable
private fun AccountSettings(desk: Desk) {
    val handle = desk.ownHandle
    Line(null, "Channel", handle ?: ORIGINAL, value = if (desk.proven) desk.face.name else "", chevron = true) { desk.viewChannel(handle) }
    Line(null, "Google Account", ORIGINAL, chevron = true) { desk.visit(Destination.GOOGLE) }
    Line(null, "Membership", ORIGINAL, chevron = true) { desk.visit(Destination.BILLING) }
    Line(null, "Get Premium", ORIGINAL, chevron = true) { desk.visit(Destination.PREMIUM) }
    Line(null, "Add or manage channels", ORIGINAL, chevron = true) { desk.visit(Destination.SWITCH) }
    Line(null, "Accounts on this phone", chevron = true) { desk.open(Place.People()) }
    Group("Activity") {
        Line(Glyph.CLOCK, "Watch history", chevron = true) {
            if (desk.canVisit()) desk.open(Place.Page("/feed/history", "History"))
        }
        OriginalLine(desk, Destination.COMMENT_HISTORY, Glyph.COMMENT)
        OriginalLine(desk, Destination.EXPORT, Glyph.DOWNLOAD)
    }
    Group("Advanced") { Line(Glyph.SWAP, "User ID, moving and deleting", ORIGINAL) { desk.visit(Destination.ADVANCED) } }
}

private val SHORTS_LIMITS = listOf("0" to "Off", "15" to "15 minutes", "30" to "30 minutes", "45" to "45 minutes", "60" to "1 hour", "120" to "2 hours")
private val BREAKS = listOf("15" to "15 minutes", "30" to "30 minutes", "45" to "45 minutes", "60" to "1 hour", "90" to "1 hour 30 minutes", "120" to "2 hours")

/** [kept] also names a value from an older version that is no longer offered. */
private fun minutes(kept: String, offered: List<Pair<String, String>>) = offered.find { it.first == kept }?.second ?: "$kept minutes"

@Composable
private fun TimeSettings(desk: Desk) {
    val prefs = desk.prefs
    // Android's own clock is a window above all this, so it is taken away by hand.
    val clock = remember { mutableStateOf<android.app.Dialog?>(null) }
    LaunchedEffect(desk.proven) { if (!desk.proven) clock.value?.dismiss() }
    // It is one that still waits to open, too.
    val here = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) { onDispose { here[0] = false; clock.value?.dismiss() } }
    Week(prefs)
    ChoiceLine(desk, "Daily limit for Shorts", prefs.limitMinutes, SHORTS_LIMITS.let { all -> if (all.any { it.first == prefs.limitMinutes }) all else all + (prefs.limitMinutes to minutes(prefs.limitMinutes, all)) }) { prefs.limitMinutes = it }
    val resting = prefs.breakMinutes != "0"
    Line(null, "Remind me to take a break", if (resting) "Every ${minutes(prefs.breakMinutes, BREAKS)}" else "", resting) { prefs.breakMinutes = if (resting) "0" else "45" }
    if (resting) ChoiceLine(desk, "Time between breaks", prefs.breakMinutes, BREAKS) { prefs.breakMinutes = it }
    val start = runCatching { LocalTime.parse(prefs.bedtime) }.getOrNull()
    val end = runCatching { LocalTime.parse(prefs.bedtimeEnd) }.getOrNull()?.takeIf { it != start }
    val pattern = if (DateFormat.is24HourFormat(desk.app.activity)) "HH:mm" else "h:mm a"
    fun LocalTime?.shown() = this?.format(java.time.format.DateTimeFormatter.ofPattern(pattern)).orEmpty()
    Line(null, "Remind me when it's bedtime", if (start == null) "" else if (end == null) "From ${start.shown()}" else "${start.shown()} to ${end.shown()}", start != null) { if (start != null) prefs.bedtime = "" else { if (end == null || prefs.bedtimeEnd == "23:00") prefs.bedtimeEnd = "06:00"; prefs.bedtime = "23:00" } }
    fun ask(from: LocalTime, set: (String) -> Unit) {
        clock.value?.dismiss()
        val begin = prefs.bedtime
        val finish = prefs.bedtimeEnd
        // The clock answers for the times it was opened with.
        desk.app.leaves({ here[0] && desk.proven && prefs.bedtime == begin && prefs.bedtimeEnd == finish }) {
            clock.value = android.app.TimePickerDialog(desk.app.activity, { _, hour, minute ->
                if (desk.proven && prefs.bedtime == begin && prefs.bedtimeEnd == finish) set(LocalTime.of(hour, minute).toString())
            }, from.hour, from.minute, DateFormat.is24HourFormat(desk.app.activity)).also { it.show() }
        }
    }
    fun unlike(other: LocalTime?, set: (String) -> Unit) = { chosen: String ->
        if (chosen == other?.toString()) desk.app.tell("Bedtime can't start and end at the same time", open = true) else set(chosen)
    }
    if (start != null) {
        Line(null, "Bedtime starts", value = start.shown(), chevron = true) { ask(start, unlike(end) { prefs.bedtime = it }) }
        Line(null, "Bedtime ends", value = if (end == null) "At midnight" else end.shown(), chevron = true) { ask(end ?: LocalTime.of(6, 0), unlike(start) { prefs.bedtimeEnd = it }) }
    }
}

/** Seconds as people say them. */
private fun spoken(seconds: Int): String {
    val all = seconds / 60
    return if (all >= 60) "${all / 60} h ${all % 60} min" else "$all min"
}

/** What was watched here in the seven days that end today, against the seven before them. Other phones and computers are not in it, and it says so. */
@Composable
private fun Week(prefs: Prefs) {
    val today = LocalDate.now()
    val days = remember(today, prefs.todaySeconds / 60) { prefs.days() }
    val week = List(7) { today.minusDays(6L - it) }
    val total = week.sumOf { days[it] ?: 0 }
    val before = List(7) { today.minusDays(7L + it) }.mapNotNull { days[it] }
    val change = (total - before.sum()) / 7f / 60
    val most = week.maxOf { days[it] ?: 0 }.coerceAtLeast(1)
    Column(Modifier.padding(Gutter).fillMaxWidth().background(card, Corner).border(1.dp, line, Corner).padding(Gutter)) {
        Label("THIS WEEK", size = 11, color = colors.error, weight = FontWeight.Medium, family = Mono, spacing = 1.sp)
        Label(spoken(total), Modifier.padding(top = 4.dp), 24, colors.title, FontWeight.Bold)
        fun minutes(all: Float) = if (all < 1) "less than a minute" else all.roundToInt().let { if (it == 1) "1 minute" else "$it minutes" }
        Label((if (total == 0) "Nothing watched in this applet yet." else "${minutes(total / 7f / 60).replaceFirstChar(Char::uppercase)} a day in this applet.") + when {
            before.isEmpty() || total == 0 -> ""
            abs(change) < 1 -> " About the same as last week."
            else -> " ${minutes(abs(change))} ${if (change < 0) "less" else "more"} than last week."
        }, Modifier.padding(top = 2.dp), 13.5f, muted)
        if (prefs.shortsSeconds >= 60) Label("${spoken(prefs.shortsSeconds)} of Shorts today.", size = 13.5f, color = muted)
        Row(Modifier.fillMaxWidth().padding(top = 14.dp).clearAndSetSemantics {
            contentDescription = week.joinToString { "${it.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${spoken(days[it] ?: 0)}" }
        }, Arrangement.spacedBy(8.dp), Alignment.Bottom) {
            for (day in week) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                val share = (days[day] ?: 0).toFloat() / most
                Spacer(Modifier.fillMaxWidth().height((64 * share).dp.coerceAtLeast(2.dp)).clip(Corner)
                    .background(if (day == today) colors.error else if (colors.brand) Night.mark else colors.edge))
                Label(day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), Modifier.padding(top = 6.dp), 11, muted, align = TextAlign.Center, family = Mono)
            }
        }
    }
}

@Composable
private fun PlaybackSettings(desk: Desk) {
    val prefs = desk.prefs
    Line(null, "Autoplay next video", on = prefs.autoplay) { prefs.autoplay = !prefs.autoplay }
    if (android.os.Build.VERSION.SDK_INT >= 28) ChoiceLine(desk, "Previews in feeds, muted", prefs.previews, listOf("Off" to "Off", "Wi-Fi only" to "On Wi-Fi only", "Always" to "Always")) { prefs.previews = it }
    ChoiceLine(desk, "Double-tap to skip", prefs.skip, listOf("5", "10", "15", "20", "30", "60").map { it to "$it seconds" }) { prefs.skip = it }
    val held = prefs.holdSpeed != "0"
    Line(null, "Hold for 2× speed", on = held) { prefs.holdSpeed = if (held) "0" else "2" }
    Line(null, "Mini player when I leave a video", on = prefs.mini) { prefs.mini = !prefs.mini }
    Line(null, "Picture in picture", "If YouTube allows it for your account", prefs.picture) { prefs.picture = !prefs.picture }
    Line(null, "Show Shorts", "Off takes away the Shorts tab and every row of Shorts", prefs.shorts) { prefs.shorts = !prefs.shorts }
    Group("In the video") {
        Line(null, "Ambient colour behind the player", "Use a soft tint from the video thumbnail when available", prefs.ambient) {
            prefs.ambient = !prefs.ambient
        }
    }
}

internal val QUALITIES = listOf("" to "Automatic", "hd2160" to "2160p", "hd1440" to "1440p", "hd1080" to "1080p", "hd720" to "720p", "large" to "480p", "medium" to "360p", "small" to "240p", "tiny" to "144p")
private val PLANS = listOf("" to "Auto", "high" to "Higher picture quality", "low" to "Data saver")

@Composable
private fun Plans(chosen: String, enabled: Boolean = true, choose: (String) -> Unit) {
    for ((plan, name) in PLANS) Pick(name, plan == chosen, enabled = enabled) { choose(plan) }
    // A size chosen in an earlier version still holds until another choice is made.
    QUALITIES.find { it.first == chosen && chosen.isNotEmpty() }?.let { Pick("Always ${it.second}", true, enabled = enabled) {} }
}

@Composable
private fun QualitySettings(prefs: Prefs) {
    Group("On Wi-Fi") { Plans(prefs.quality) { prefs.quality = it } }
    Group("On mobile data") {
        val saved = prefs.dataSaver && prefs.saverQuality
        Plans(if (saved) "low" else prefs.mobileQuality, !saved) { prefs.mobileQuality = it }
        if (saved) Label("Data saver sets this while it is on.", Modifier.padding(Gutter, 12.dp), 13.5f, muted)
    }
}

@Composable
private fun DataSettings(prefs: Prefs) {
    val on = prefs.dataSaver
    Line(null, "Data saver", on = on) { prefs.dataSaver = !on }
    Group("What it changes") {
        Line(null, "Lower quality on mobile data", on = prefs.saverQuality, enabled = on) { prefs.saverQuality = !prefs.saverQuality }
        Line(null, "Previews on Wi-Fi only", on = prefs.saverPreviews, enabled = on) { prefs.saverPreviews = !prefs.saverPreviews }
        Line(null, "Ask before streaming on mobile data", on = prefs.saverAsks, enabled = on) { prefs.saverAsks = !prefs.saverAsks }
    }
}

@Composable
private fun AccessSettings(desk: Desk) {
    val prefs = desk.prefs
    val long = prefs.timeout == "10" || prefs.timeout == "30"
    Line(null, "Keep player controls on screen", if (long) "Hide after ${prefs.timeout} seconds" else "", long) { prefs.timeout = if (long) "3" else "10" }
    PartLine(desk, Part.CAPTIONS, Glyph.TEXT)
    Line(null, "Show captions whenever they exist", on = prefs.captions) { prefs.captions = !prefs.captions }
    Line(null, "Reduce motion", on = prefs.reducedMotion) { prefs.reducedMotion = !prefs.reducedMotion }
}

@Composable
private fun HelpSettings(desk: Desk) {
    var asked by remember { mutableStateOf("") }
    Field(asked, { asked = it }, "Search help", Modifier.padding(Gutter), icon = Glyph.SEARCH, high = 44.dp, keys = KeyboardOptions(imeAction = ImeAction.Search), done = KeyboardActions {
        if (asked.isNotBlank()) desk.app.browse("https://support.google.com/youtube/search?q=${URLEncoder.encode(asked.trim(), "UTF-8")}")
    })
    Divider()
    Line(Glyph.HELP, "YouTube Help", "Opens in your browser") { desk.app.browse("https://support.google.com/youtube/") }
    if (!desk.live.guest) Line(Glyph.CHAT, "Send feedback", "Opens YouTube's account page. Look for Send feedback in its menu.") { desk.visit(Destination.FEEDBACK) }
    Line(Glyph.OPEN, "Show the original page", if (desk.live.guest) "youtube.com" else "youtube.com, with your sign-in") { desk.app.website("/", "YouTube") }
    Line(Glyph.SETTINGS, "Moksha Settings", "Browser and diagnostics") { desk.app.mokshaSettings(desk) }
}

@Composable
private fun AboutSettings(desk: Desk) {
    val app = desk.app
    val version = remember { runCatching { app.activity.packageManager.getPackageInfo(app.activity.packageName, 0).versionName }.getOrNull().orEmpty() }
    Line(null, "Applet version", value = version, chevron = true) { app.showAppInfo() }
    Line(Glyph.OPEN, "YouTube terms") { app.browse("https://www.youtube.com/t/terms") }
    Line(Glyph.OPEN, "Privacy policy") { app.browse("https://policies.google.com/privacy") }
    Group("Open source licences") {
        Line(null, "Zen Maru Gothic", "SIL Open Font License", chevron = true) { desk.sheet = Sheets.Licence("Zen Maru Gothic", "zenmarugothic-OFL.txt") }
        Line(null, "IBM Plex Mono", "SIL Open Font License", chevron = true) { desk.sheet = Sheets.Licence("IBM Plex Mono", "ibmplexmono-OFL.txt") }
        Line(Glyph.OPEN, "Kotlin and AndroidX", "Apache License 2.0") { app.browse("https://www.apache.org/licenses/LICENSE-2.0") }
    }
    Label("An independent applet for Moksha. It is not made by YouTube or Google.", Modifier.padding(Gutter, 20.dp), 13, muted)
}

@Composable
internal fun LicenceSheet(desk: Desk, sheet: Sheets.Licence) {
    SheetTitle(sheet.title)
    val text = remember(sheet) { runCatching { desk.app.activity.assets.open("licenses/${sheet.file}").bufferedReader().use { it.readText() } }.getOrDefault("This licence could not be read.") }
    Label(text, Modifier.padding(Gutter), 13)
}
