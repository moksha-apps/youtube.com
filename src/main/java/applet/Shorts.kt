package applet

import androidx.compose.ui.draw.alpha
import android.os.SystemClock
import androidx.compose.animation.*
import androidx.compose.animation.core.animate
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private val SOUND = Regex("/source/([a-zA-Z0-9_-]{11})/shorts")

/** What the website said about the open Short, once it is about this one. */
private val Player.told: JSONObject? get() = about.value?.takeIf { it.optString("id") == id }
/** The player names a Short a moment later than the page does. */
private val Player.name get() = title.ifEmpty { told?.optString("title").orEmpty() }
private val Player.sound get() = told?.optString("sound").orEmpty().takeIf(SOUND::matches).orEmpty()

/** One Short with its bar, its buttons and what it says about itself. */
@Composable
internal fun ShortsControls(desk: Desk, frame: Frame) {
    val player = desk.player
    val now = player.now
    val rest = Stand.place(player, frame)
    val ad = now.ad && now.id == player.id
    val waits = player.problem.isNotEmpty() || player.id.isNotEmpty() && now.state == "failed" && now.id == player.id && !player.preparing
    Box(Modifier.size(px(rest.width), px(rest.height))) {
        // Paused before its first moment, a Short has not drawn anything yet.
        val blank = player.shown && now.state == "paused" && now.time < .05
        AnimatedVisibility(!player.shown || player.veiled || waits || blank, enter = EnterTransition.None, exit = fadeOut(Motion.quick())) {
            Box(Modifier.fillMaxSize().background(Night.page), Alignment.Center) {
                if (!waits) { if (player.pictured && player.id.isNotEmpty() && player.gone != player.id) Picture("https://i.ytimg.com/vi/${player.id}/oardefault.jpg", 720, Modifier.fillMaxSize(), bed = Night.page); if (!blank && !player.preparing) Slow { Spinner(color = Night.ink, size = 44.dp) } }
            }
        }
        if (ad && !waits) return@Box
        val plain = player.id.isEmpty() || player.gone == player.id
        var fast by remember(player.id) { mutableStateOf(false) }
        if (!plain) {
            Spacer(Modifier.fillMaxSize().shortTouch(desk, rest) { fast = it })
            Box(Modifier.fillMaxSize().graphicsLayer { translationY = player.pull }) {
                if (!now.playing && !now.busy && !player.preparing && player.shown && !waits) Box(Modifier.align(Alignment.Center).size(72.dp).background(Shade, Corner), Alignment.Center) { Icon(Glyph.PLAY, color = Night.ink, size = 32.dp) }
                AnimatedVisibility(!player.bare, Modifier.align(Alignment.BottomCenter), fadeIn(Motion.quick()), fadeOut(Motion.quickOut())) { if (desk.following) CompositionLocalProvider(LocalGrip provides Grip.VIDEO) { Box(Modifier.inert(leaving)) { Beside(desk) } } }
            }
            Passed(player, Modifier.align(Alignment.BottomCenter))
        }
        ShortsBar(desk, frame, !plain)
        if (!plain && !waits) SoundOff(player, Modifier.align(Alignment.TopStart).padding(top = px(frame.top) + TopHeight, start = Gutter))
        Column(Modifier.padding(top = px(frame.top) + TopHeight)) { PlayerStuck(desk) }
        if (fast) Label("${desk.prefs.holdSpeed}× speed", Modifier.align(Alignment.TopCenter).padding(top = px(frame.top) + TopHeight).background(Shade, Corner).padding(horizontal = 12.dp, vertical = 8.dp), 13, Night.ink)
        // After a swipe the next one is often there at once, so only a longer wait is worth a word.
        if (player.preparing && !waits) { if (player.shown && player.gone.isEmpty()) Middle(player, Modifier.align(Alignment.Center)) else Slow { Middle(player, Modifier.align(Alignment.Center)) } }
        else if (now.busy && player.shown && !waits) Slow { Box(Modifier.align(Alignment.Center)) { Spinner(color = Night.ink, size = 44.dp) } }
        if (waits) Column(Modifier.align(Alignment.Center).padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Label(if (player.problem == "none") "No Shorts yet" else player.problem.ifEmpty { now.error.ifEmpty { "This Short cannot be played" } }, size = 17, color = Night.ink, weight = FontWeight.Bold, align = TextAlign.Center, lines = 4)
            Action(when (player.problem) { CALL -> "Play anyway"; AD -> "Play"; else -> "Try again" }, Modifier.padding(top = 14.dp), Tone.NIGHT) { if (player.problem == AD) player.play() else if (player.id.isEmpty()) player.consent { player.shorts() } else player.again() }
        }
    }
}

@Composable
private fun ShortsBar(desk: Desk, frame: Frame, menu: Boolean) =
    Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Night.page.copy(alpha = .6f), Color.Transparent))).padding(top = px(frame.top)).heightIn(min = TopHeight).padding(start = Gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (desk.shortsOrigin != null) IconButton(Glyph.BACK, "Back", color = Night.ink) { desk.back() }
        Label("Shorts", Modifier.weight(1f).semantics { heading() }, 24, Night.ink, FontWeight.Bold, 1)
        IconButton(Glyph.SEARCH, "Search", color = Night.ink) { desk.open(Place.Search()) }
        val player = desk.player
        if (player.sounding) Box(Modifier.size(48.dp).clip(Corner).clickable(role = Role.Button) { player.stop() }.semantics { contentDescription = if (player.preparing) "Cancel" else "Pause" }, Alignment.Center) { PressMark(if (player.preparing) Act.CANCEL else Act.PAUSE, Night.ink, 22.dp) }
        if (menu) IconButton(Glyph.MORE, "Short options", color = Night.ink) { desk.sheet = Sheets.ShortMenu }
    }

/** A tap pauses, two like, a long one plays faster, and a swipe goes to the next Short or back. */
@Composable
private fun Modifier.shortTouch(desk: Desk, rest: Box4, fast: (Boolean) -> Unit): Modifier {
    val player = desk.player
    val scope = rememberCoroutineScope()
    val hold = desk.prefs.holdSpeed.toDoubleOrNull() ?: 2.0
    // A touch means what the screen shows, and not what has come since.
    val control = player.control
    val shown by rememberUpdatedState(control)
    return semantics {
        contentDescription = "Short"
        onClick(control.press.said()) { player.act(control); true }
        customActions = listOf(CustomAccessibilityAction("Next Short") { player.nextShort(true); true }, CustomAccessibilityAction("Previous Short") { player.nextShort(false); true })
    }.pointerInput(player.id, hold) {
        val id = player.id
        var held = false
        detectTapGestures(
            onPress = {
                val before = player.now.rate
                try { tryAwaitRelease() } finally {
                    if (held && player.id == id) player.rate(before, keep = false)
                    held = false; fast(false)
                }
            },
            onLongPress = { if (hold > 0 && player.now.playing && !player.now.live) { held = true; fast(true); player.rate(hold, keep = false) } },
            onDoubleTap = {
                val value = player.told
                val vote = desk.vote(value)?.let { desk.actions.now("like ${player.id}", it, value?.optLong("at") ?: 0) }
                if (vote != null && vote != "like" && !desk.actions.busy) desk.actions.like(player.id, vote, "like", short = true)
            },
            onTap = { player.act(shown) })
    }.pointerInput(player, rest) {
        val speed = VelocityTracker()
        var moved = 0f
        detectVerticalDragGestures(onDragStart = { moved = 0f; speed.resetTracking() }, onDragCancel = { player.pull = 0f }, onDragEnd = {
            val y = speed.calculateVelocity().y
            val go = abs(moved) > size.height / 3 || abs(y) > 900 && y * moved > 0
            val from = moved
            scope.launch {
                val end = if (!go) 0f else if (from < 0) -size.height.toFloat() else size.height.toFloat()
                animate(from, end, y.takeIf { it * (end - from) > 0 } ?: 0f, Motion.settle()) { at, _ -> player.pull = at }
                if (go) player.swiped(from < 0)
                player.pull = 0f
            }
        }) { change, by -> change.consume(); speed.addPosition(change.uptimeMillis, change.position); moved += by; player.pull = moved }
    }
}

/** How much of the Short has passed. */
@Composable
private fun Passed(player: Player, modifier: Modifier) {
    var tick by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(player.now.playing) { while (player.now.playing) { tick = SystemClock.elapsedRealtime(); delay(100) } }
    Spacer(modifier.fillMaxWidth().height(2.dp).drawBehind {
        val now = player.now
        drawRect(Night.ink.copy(alpha = .25f))
        if (now.id == player.id && now.duration > 0) drawRect(Night.mark, size = Size((now.time(maxOf(tick, now.at)) / now.duration).toFloat().coerceIn(0f, 1f) * size.width, size.height))
    })
}

@Composable
private fun Beside(desk: Desk) = Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, .5f to Night.page.copy(alpha = .3f), 1f to Night.page.copy(alpha = .75f))).padding(start = Gutter, end = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
    About(desk, Modifier.weight(1f).padding(end = 8.dp))
    Rail(desk)
}

@Composable
private fun About(desk: Desk, modifier: Modifier) = Column(modifier) {
    val player = desk.player
    val value = player.told
    val owner = value?.optJSONObject("owner")
    val who = owner?.let(Read::owner)
    val name = who?.name.orEmpty().ifEmpty { player.by }
    if (name.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f, false).heightIn(min = 48.dp).clip(Corner).clickable(enabled = !who?.path.isNullOrEmpty(), role = Role.Button, onClickLabel = "Open the channel") { who?.let { desk.follow(it.path, it.name) } }, verticalAlignment = Alignment.CenterVertically) {
            if (who != null) Avatar(who.avatar, name, 34.dp, Modifier.padding(end = 10.dp))
            Label(name, size = 14, color = Night.ink, weight = FontWeight.Bold, lines = roomy(1))
        }
        if (who != null && who.id.isNotEmpty()) {
            val was = desk.follows(owner, desk.provenHere)
            val on = desk.actions.follows(who.id, was, value.optLong("at"))
            val pending = desk.actions.pending("subscribed ${who.id}")
            if (desk.following && !desk.live.person.privateViewing) Box(Modifier.padding(start = 4.dp).heightIn(min = 48.dp).clip(Corner).clickable(enabled = !pending, role = Role.Button) {
                if (on == false) desk.actions.subscribe(who.id, who.name, on, true) else desk.sheet = Sheets.Subscription(who.id, "", who.name, on, player.id)
            }.padding(horizontal = 6.dp), Alignment.Center) {
                Label(if (pending) (if (on == true) "Unsubscribing…" else "Subscribing…") else when (on) { true -> "Subscribed"; false -> "Subscribe"; null -> "Subscription" }, Modifier.clip(Corner).background(if (on == false) Night.ink else Night.ink.copy(alpha = .2f)).padding(horizontal = 14.dp, vertical = 9.dp), 13.5f, if (on == false) Night.page else Night.ink, FontWeight.Bold, 1)
            }
        }
    }
    if (player.name.isNotEmpty()) Label(player.name, Modifier.clip(Corner).clickable(role = Role.Button, onClickLabel = "Description") { desk.sheet = Sheets.ShortDetails }.padding(vertical = 5.dp), 15, Night.ink, lines = 2)
    val search = value?.optString("search").orEmpty()
    if (search.isNotEmpty()) Fine(Glyph.SEARCH, search, Night.mark, "Search for $search") { desk.follow(searchPath(search), search) }
    if (player.sound.isNotEmpty()) Fine(Glyph.MUSIC, soundName(player, name), Night.ink, "Open the sound") { desk.sound() }
}

/** The website names a sound only on its own page, but a Short that is its own source made it. */
private fun soundName(player: Player, by: String) =
    if (SOUND.find(player.sound)?.groupValues?.get(1) == player.id) listOf("Original sound", by).filter(String::isNotEmpty).joinToString(" · ") else "Sound used in this Short"

private fun Desk.sound() { val path = player.sound; sheet = null; if (path.isNotEmpty()) open(Place.Page(path, "Sound")) }

@Composable
private fun Fine(glyph: Glyph, text: String, tint: Color, name: String, press: () -> Unit) = Row(Modifier.heightIn(min = 36.dp).clip(Corner).clickable(role = Role.Button, onClickLabel = name, onClick = press), verticalAlignment = Alignment.CenterVertically) {
    Icon(glyph, Modifier.padding(end = 8.dp), tint, 16.dp)
    Label(text, size = 13.5f, color = tint, weight = if (tint == Night.mark) FontWeight.Bold else FontWeight.Medium, lines = 1)
}

@Composable
private fun Rail(desk: Desk) = Column(Modifier.width(64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    val player = desk.player
    val value = player.told
    val id = player.id
    fun current() = desk.following && player.stage == Stage.SHORTS && id == player.id && id != player.gone
    val told = desk.vote(value)
    val vote = if (told == null) "none" else desk.actions.now("like $id", told, value?.optLong("at") ?: 0)
    fun turn(to: String) {
        if (current() && told != null) desk.actions.like(id, vote, if (vote == to) "none" else to, short = true)
    }
    val pending = desk.actions.pending("like $id")
    val count = value?.optString("likes").orEmpty().takeIf { told == vote }.orEmpty()
    Side(Glyph.LIKE, if (pending) "Saving…" else count.ifEmpty { "Like" }, "Like", vote == "like", told != null && !pending) { turn("like") }
    Side(Glyph.DISLIKE, "Dislike", "Dislike", vote == "dislike", told != null && !pending) { turn("dislike") }
    Side(Glyph.COMMENT, value?.optString("commentCount").orEmpty().ifEmpty { "Comments" }, "Comments") { if (current()) desk.sheet = Sheets.Talk }
    Side(Glyph.SAVE, "Save", "Save") { if (current()) desk.actions.save(id, player.name, short = true) }
    Side(Glyph.SHARE, "Share", "Share") { if (current()) desk.sheet = Sheets.Share(id, player.name, short = true) }
    if (!desk.live.guest) Side(Glyph.REMIX, "Remix", "Remix") { desk.sheet = Sheets.Remix }
    if (player.sound.isNotEmpty()) Box(Modifier.size(48.dp).clip(Corner).clickable(role = Role.Button) { desk.sound() }.semantics { contentDescription = "Sound" }, Alignment.Center) {
        Box(Modifier.size(38.dp).clip(Corner).background(Night.ink), Alignment.Center) {
            Icon(Glyph.MUSIC, color = Night.page, size = 20.dp)
            value?.optString("soundImage")?.takeIf(String::isNotEmpty)?.let { Picture(it, 160, Modifier.fillMaxSize(), Corner, bed = Color.Transparent) }
        }
    }
}

@Composable
private fun Side(glyph: Glyph, text: String, name: String, on: Boolean = false, enabled: Boolean = true, press: () -> Unit) =
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).alpha(if (enabled) 1f else .5f).clip(Corner).clickable(enabled = enabled, role = Role.Button, onClick = press).semantics(true) { contentDescription = name; selected = on }, Arrangement.Center, Alignment.CenterHorizontally) {
        val tint = if (on) Night.mark else Night.ink
        Icon(glyph, Modifier.pop(on), tint, 25.dp, if (on) tint else Color.Transparent)
        // Seven buttons have to fit beside the picture, so their words grow only a little with the phone's text.
        Rolling(text, Modifier.padding(top = 3.dp), held(12f), tint, FontWeight.Bold)
    }

// ---- Sheets ----------------------------------------------------------------

@Composable
internal fun ColumnScope.ShortMenu(desk: Desk) {
    val player = desk.player
    fun leave() { desk.sheet = null }
    SheetTitle("This short")
    Line(Glyph.TEXT, "Description") { desk.sheet = Sheets.ShortDetails }
    val captions = player.captions
    val on = player.choices.track.isNotEmpty()
    Line(null, "Captions", if (captions.isEmpty()) "This Short has none" else "", on && captions.isNotEmpty(), enabled = captions.isNotEmpty()) { player.captions(if (on) "" else captions.first().id) }
    QualityOption(desk)
    Line(null, "Full screen", "Hides the buttons and the title", player.bare) { player.bare = !player.bare }
    Line(Glyph.SPEED, "Playback speed", value = speedName(player.now.rate), chevron = true) { desk.sheet = Sheets.Speed }
    if (player.sound.isNotEmpty()) Line(Glyph.MUSIC, "Sound", chevron = true) { desk.sound() }
    val original = "Opens the original page"
    if (!desk.live.guest) {
        Line(Glyph.HIDE, "Not interested", original) { leave(); desk.app.website(player.path, "Short") }
        Line(Glyph.PERSON_OFF, "Don't recommend this channel", original) { leave(); desk.app.website(player.path, "Short") }
        Line(Glyph.FLAG, "Report", "Opens YouTube, where you can report it", tint = colors.error) { leave(); desk.app.website(player.path, "Report") }
        Line(Glyph.CHAT, "Send feedback", original) { leave(); desk.visit(Destination.FEEDBACK) }
    } else Line(Glyph.WEB, "Open on YouTube") { leave(); desk.app.website(player.path, "Short") }
}

/** YouTube makes these in its own app. The page of the Short is the nearest place that a browser reaches. */
@Composable
internal fun ColumnScope.Remix(desk: Desk) {
    val player = desk.player
    fun original() { desk.sheet = null; desk.app.website(player.path, "Short") }
    SheetTitle("Remix this short", "YouTube makes these in its own app. Each choice opens the original page, where they may be missing.")
    Line(Glyph.MUSIC, "Use this sound") { original() }
    Line(Glyph.PICTURE, "Green screen", "Put it behind you") { original() }
    Line(Glyph.CUT, "Cut", "Use 1 to 5 seconds of it") { original() }
    Line(Glyph.GRID, "Collab", "Side by side") { original() }
}

@Composable
internal fun ColumnScope.ShortDetails(desk: Desk) {
    val player = desk.player
    val value = player.told
    val details = remember(player.id) { desk.around.info("description:${player.id}") }
    val words = Read.words(details.value ?: value?.optJSONObject("text"))
    SheetTitle("Description")
    Label(player.name, Modifier.padding(start = Gutter, end = Gutter, top = 14.dp).semantics { heading() }, 17, colors.title, FontWeight.Bold)
    Facts(value, Modifier.padding(horizontal = Gutter, vertical = 14.dp))
    if (words.text.isNotEmpty()) Linked(desk, words, Modifier.padding(horizontal = Gutter), 15, video = player.id)
    else Label("The channel wrote no description.", Modifier.padding(horizontal = Gutter), color = muted)
    val whole = value?.optString("whole").orEmpty()
    if (whole.isNotEmpty()) Action("Watch the full video", Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, top = 14.dp), icon = Glyph.PLAY) { desk.sheet = null; player.open("/watch?v=$whole") }
    Spacer(Modifier.height(16.dp))
}

/** Stands on the Shorts tab once the time the person allowed for today is used up. */
@Composable
internal fun ShortsLimit(desk: Desk, low: Dp) = Column(Modifier.fillMaxSize().background(Night.page).verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = px(LocalFrame.current.top) + 24.dp, bottom = low + 24.dp), Arrangement.Center) {
    val minutes = desk.prefs.limitMinutes.toIntOrNull() ?: 0
    val spoken = when { minutes == 60 -> "an hour"; minutes > 60 && minutes % 60 == 0 -> "${minutes / 60} hours"; else -> "$minutes minutes" }
    Label("DAILY LIMIT", size = 12, color = Night.mark, family = Mono, spacing = 1.2.sp)
    Label("That's $spoken of Shorts today", Modifier.padding(top = 12.dp).semantics { heading() }, 26, Night.ink, FontWeight.Bold)
    Label("You set this limit in Time management.", Modifier.padding(top = 8.dp, bottom = 16.dp), 15, Night.muted)
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Action("Leave Shorts", tone = Tone.GOLD) { desk.back() }
        Action("Ignore today", tone = Tone.NIGHT) { desk.player.ignoreLimit() }
    }
}
