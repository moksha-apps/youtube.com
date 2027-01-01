package applet

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.flow.first

/** Where the picture of a video was when it was tapped, in the window, and the width it was read at. */
class Tapped(val box: Rect, val width: Int)

/** Remembers where a thumbnail lies, so that its video can open out of it. */
class Spotting {
    private var at: LayoutCoordinates? = null
    private var width = 0
    fun on(width: Int) = Modifier.onPlaced { at = it }.also { this.width = width }
    fun now(): Tapped? = at?.takeIf { it.isAttached }?.let { Tapped(Rect(it.positionInWindow(), it.size.toSize()), width) }
}

/** The first letter of a name, for when a picture is missing. */
private fun initial(name: String): String = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "@"

/**
 * A channel or person's picture, with a letter on the brand colour when there is none.
 * Channels are rounded squares and people are round, as the design language asks.
 */
@Composable
fun Avatar(url: String, name: String, size: Dp, modifier: Modifier = Modifier, people: Boolean = false, label: String = "") {
    val shape = if (people) CircleShape else Corner
    if (url.isNotEmpty()) Picture(url, with(LocalDensity.current) { size.roundToPx() }, modifier.size(size), shape, label)
    else Box(modifier.size(size).clip(shape).background(accent).semantics { if (label.isNotEmpty()) contentDescription = label }, Alignment.Center) {
        Label(initial(name), size = (size.value * .42f).toInt().coerceAtLeast(10), color = onAccent, weight = FontWeight.Bold, lines = 1)
    }
}

internal fun allowPreview(mode: String, unmeteredWifi: Boolean, dataSaver: Boolean, reducedMotion: Boolean): Boolean =
    !reducedMotion && !dataSaver && (mode == "Always" || mode == "Wi-Fi only" && unmeteredWifi)

/** Whether Home is in front and may move its pictures. */
private fun Desk.previews() = (place as? Place.Page)?.path == "/" && player.stage == Stage.HIDDEN && sheet == null && app.foreground && !live.website &&
    proven && !live.person.privateViewing && prefs.previews != "Off" && !still

/** The same with the network of this moment. It is asked before every request, since all of it can change while one waits. */
internal fun Desk.mayPreview(): Boolean {
    val manager = app.activity.getSystemService(android.net.ConnectivityManager::class.java)
    val network = manager?.getNetworkCapabilities(manager.activeNetwork)
    val wifi = network?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true &&
        network.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    return previews() && allowPreview(prefs.previews, wifi, prefs.dataSaver && prefs.saverPreviews && !wifi, still)
}

/** Null while this card may not move. Otherwise it says whether it still may, which is asked before every request. */
@Composable
private fun centered(desk: Desk, video: Video): (() -> Boolean)? {
    val page = desk.place as? Place.Page ?: return null
    if (LocalFrom.current?.path != "/" || !desk.previews()) return null
    val centered by remember(page, video.key) { derivedStateOf {
        // The layout changes with every frame of a scroll, so it is only looked at once the list rests.
        !page.list.isScrollInProgress && page.list.layoutInfo.let { info ->
            val middle = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.firstOrNull { middle >= it.offset.y && middle < it.offset.y + it.size.height }?.key == video.key
        }
    } }
    if (!centered) return null
    val mode = desk.prefs.previews
    var ready by remember(video.key, mode) { mutableStateOf(false) }
    LaunchedEffect(video.key, mode) {
        kotlinx.coroutines.delay(1_000)
        ready = desk.mayPreview()
    }
    return if (ready) ({ centered && desk.place === page && desk.mayPreview() }) else null
}

@androidx.annotation.RequiresApi(28)
@Composable
private fun AnimatedPreview(url: String, modifier: Modifier, may: () -> Boolean) {
    val images = LocalImages.current ?: return
    var image by remember(url, images) { mutableStateOf<android.graphics.drawable.AnimatedImageDrawable?>(null) }
    LaunchedEffect(url, images) { image = images.preview(url, may) }
    val animated = image ?: return
    key(animated) {
        androidx.compose.ui.viewinterop.AndroidView(factory = { context ->
            android.widget.ImageView(context).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setImageDrawable(animated)
            }
        }, modifier = modifier)
        DisposableEffect(animated) {
            animated.start()
            onDispose { animated.stop() }
        }
    }
}

/** The picture of a video with its length and how much was watched. */
@Composable
fun Thumb(video: Video, modifier: Modifier, corner: Shape = Corner, width: Int = 480, preview: (() -> Boolean)? = null, spot: Spotting? = null) = Box((if (spot == null) modifier else modifier.then(spot.on(width))).aspectRatio(16f / 9f)) {
    Picture(video.image, width, Modifier.fillMaxSize(), corner)
    if (preview != null && android.os.Build.VERSION.SDK_INT >= 28) AnimatedPreview(video.preview, Modifier.fillMaxSize().clip(corner), preview)
    val badge = when { video.live -> "LIVE"; video.upcoming -> "UPCOMING"; else -> video.length }
    if (badge.isNotEmpty()) Badge(badge, Modifier.align(Alignment.BottomEnd).padding(6.dp))
    if (video.seen > 0 && LocalProven.current) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color(0x99FFFFFF))) { Spacer(Modifier.fillMaxHeight().fillMaxWidth(video.seen / 100f).background(colors.error)) }
}

@Composable
internal fun Badge(text: String, modifier: Modifier = Modifier) =
    Label(text, modifier.background(Color(0xD61E1419), Corner).padding(horizontal = 5.dp, vertical = 1.dp), 11.5f, Color.White, FontWeight.Bold, 1)

/** The dots beside something, for everything else that can be done with it. */
@Composable
private fun More(name: String, press: () -> Unit) = IconButton(Glyph.MORE, "More about $name", color = muted, size = 20.dp, action = press)

/** The name and facts under a video, in one line where they fit. */
private fun Video.line() = listOf(by.name, facts).filter(String::isNotEmpty).joinToString(" · ")

@Composable
fun VideoCard(desk: Desk, video: Video) {
    val spot = remember { Spotting() }
    val from = LocalFrom.current
    val menu = { desk.sheet = Sheets.VideoMenu(video, from) }
    val quick = from?.context == MAIN && from.path == "/" && !video.unavailable
    Column(Modifier.fillMaxWidth().pressing("Play", menu) { desk.play(video, from, spot.now()) }.padding(bottom = if (quick) 4.dp else 16.dp)) {
        val preview = android.os.Build.VERSION.SDK_INT >= 28 && video.preview.isNotEmpty() && !video.live &&
            !video.upcoming && !video.unavailable
        Thumb(video, Modifier.fillMaxWidth(), corner = RectangleShape, width = 720, preview = if (preview) centered(desk, video) else null, spot = spot)
        Row(Modifier.padding(start = Gutter, top = 12.dp, end = if (quick) Gutter else 0.dp)) {
            Avatar(video.by.avatar, video.by.name, 40.dp, Modifier.padding(end = 12.dp).clickable(role = Role.Button) { desk.follow(video.by.path, video.by.name) }, label = "Open ${video.by.name}")
            Column(Modifier.weight(1f)) {
                Label(video.title, size = 15, color = colors.title, weight = FontWeight.Bold, lines = roomy(2))
                Label(video.line(), Modifier.padding(top = 3.dp), 13, muted, lines = roomy(2))
                if (video.note.isNotEmpty()) Label(video.note, Modifier.padding(top = 2.dp), 12, link, lines = roomy(1))
            }
            if (!quick) More(video.title, menu)
        }
        // Keep every button clear of Create, even when the viewer stops partway through a card.
        if (quick) Row(
            Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter * 2 + FabSize),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            IconButton(Glyph.COMMENT, "Comments on ${video.title}", color = muted, size = 20.dp) {
                desk.play(video, from, spot.now(), comments = true)
            }
            IconButton(Glyph.SAVE, "Save ${video.title} to playlist", color = muted, size = 20.dp,
                enabled = desk.live.guest || desk.proven && !desk.actions.busy) {
                desk.actions.save(video.id, video.title, card = Sheets.VideoMenu(video, from))
            }
            IconButton(Glyph.SHARE, "Share ${video.title}", color = muted, size = 20.dp) {
                desk.sheet = cardShare(video.id, video.title, video.image, false, from)
            }
            More(video.title, menu)
        }
    }
}

/** Words beside a picture, with something to press at the end. Large text goes below the picture, over the whole width. */
@Composable
internal fun Beside(modifier: Modifier, picture: @Composable () -> Unit, end: @Composable () -> Unit, middle: Boolean = false, words: @Composable ColumnScope.() -> Unit) {
    if (large) Column(modifier) {
        Row(Modifier.fillMaxWidth()) { picture(); Spacer(Modifier.weight(1f)); end() }
        Column(Modifier.fillMaxWidth().padding(end = Gutter, top = 8.dp), content = words)
    } else Row(modifier, verticalAlignment = if (middle) Alignment.CenterVertically else Alignment.Top) {
        picture()
        Column(Modifier.weight(1f).padding(start = 12.dp), content = words)
        end()
    }
}

/** A video beside its picture. [end] replaces the dots, such as the cross of a history row. */
@Composable
fun VideoRow(desk: Desk, video: Video, on: Boolean = false, tap: (() -> Unit)? = null) {
    val spot = remember { Spotting() }
    val from = LocalFrom.current
    val menu = { desk.sheet = Sheets.VideoMenu(video, from) }
    Beside(Modifier.fillMaxWidth().background(if (on) surface else Color.Transparent).pressing("Play", menu, tap ?: { desk.play(video, from, spot.now()) }).padding(start = Gutter, top = 8.dp, bottom = 8.dp),
        { Thumb(video, Modifier.width(150.dp), width = 384, spot = spot) }, { More(video.title, menu) }) {
            Label(video.title.ifEmpty { "Unavailable video" }, size = 14, color = colors.title, weight = FontWeight.Bold, lines = roomy(2))
            if (video.by.name.isNotEmpty()) Label(video.by.name, Modifier.padding(top = 3.dp), 12.5f, muted, lines = roomy(1))
            if (video.facts.isNotEmpty()) Label(video.facts, size = 12.5f, color = muted, lines = roomy(1))
    }
}

@Composable
fun ShortCard(desk: Desk, short: ShortVideo, modifier: Modifier) {
    val from = LocalFrom.current
    val share = { desk.sheet = cardShare(short.id, short.title, short.image, true, from) }
    Column(modifier.clip(Corner).pressing("Play Short", share) { desk.follow("/shorts/${short.id}") }) {
        Picture(short.image, 360, Modifier.fillMaxWidth().aspectRatio(2f / 3f), Corner)
        Label(short.title, Modifier.padding(top = 8.dp), 13.5f, colors.title, FontWeight.Bold, roomy(2))
        if (short.views.isNotEmpty()) Label(short.views, Modifier.padding(top = 1.dp), 12, muted, lines = roomy(1))
    }
}

private fun Desk.show(list: Playlist) = if (list.mix && list.first.isNotEmpty()) player.open("/watch?v=${list.first}&list=${list.id}") else follow("/playlist?list=${list.id}", list.title)

/** The picture of a playlist, with a dark strip that tells it from a video. */
@Composable
private fun Cover(list: Playlist, modifier: Modifier, width: Int, corner: Shape = Corner) = Box(modifier.aspectRatio(16f / 9f).clip(corner)) {
    Picture(list.image, width, Modifier.fillMaxSize())
    Column(Modifier.align(Alignment.CenterEnd).fillMaxHeight().widthIn(min = 34.dp).background(Color(0xD61E1419)).padding(horizontal = 6.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(when (list.id) { "WL" -> Glyph.CLOCK; "LL" -> Glyph.LIKE; else -> if (list.count.contains("episode", true)) Glyph.PODCAST else Glyph.LIST }, color = Color.White, size = 18.dp)
    }
}

/** Who can see it, when YouTube says so among the other lines. */
private val Playlist.privacy get() = lines.flatMap { it.split(" · ") }.map(String::lowercase).firstOrNull { it == "private" || it == "unlisted" || it == "public" }.orEmpty()
private fun Playlist.facts(): List<String> {
    val shown = lines.take(2).flatMap { it.split(" · ") }.filterNot { it.equals(privacy, true) }
    return (listOf(privacy.replaceFirstChar(Char::uppercase), count.ifEmpty { if (mix) "Mix" else "" }) + shown).filter(String::isNotEmpty).distinct()
}

/** A playlist between the large videos of Home, as large as they are. */
@Composable
internal fun PlaylistCard(desk: Desk, list: Playlist) = Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { desk.show(list) }.padding(bottom = 16.dp)) {
    Cover(list, Modifier.fillMaxWidth(), 720, RectangleShape)
    Label(list.title, Modifier.padding(horizontal = Gutter).padding(top = 12.dp), 15, colors.title, FontWeight.Bold, roomy(2))
    Label(list.facts().joinToString(" · "), Modifier.padding(horizontal = Gutter).padding(top = 3.dp), 13, muted, lines = roomy(2))
}

@Composable
fun PlaylistRow(desk: Desk, list: Playlist) = Column(Modifier.fillMaxWidth()) {
    val open = LocalFrom.current?.path.orEmpty()
    val menu = { desk.sheet = Sheets.ListMenu(list, list.privacy.ifEmpty { if (open.startsWith("/feed/")) "" else "public" }) }
    Beside(Modifier.fillMaxWidth().pressing("Open", menu) { desk.show(list) }.padding(start = Gutter, top = 11.dp, bottom = 11.dp), { Cover(list, Modifier.width(96.dp), 384) }, { More(list.title, menu) }, true) {
            Label(list.title, size = 15, color = colors.title, weight = FontWeight.Medium, lines = roomy(2))
            Label(list.facts().joinToString(" · "), Modifier.padding(top = 2.dp), 13.5f, muted, lines = roomy(2))
    }
    Divider()
}

@Composable
fun ChannelRow(desk: Desk, channel: Channel) = Column(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { desk.follow(channel.who.path, channel.who.name) }.padding(horizontal = Gutter, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(channel.who.avatar, channel.who.name, 44.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Label(channel.who.name, size = 15, weight = FontWeight.Medium, lines = roomy(1))
            val facts = listOf(channel.handle, channel.subscribers).filter(String::isNotEmpty).joinToString(" · ")
            if (facts.isNotEmpty()) Label(facts, Modifier.padding(top = 1.dp), 13, muted, lines = roomy(1))
        }
        if (LocalFrom.current?.path?.startsWith("/results?") == true && channel.who.id.isNotEmpty()) Follow(desk, channel.who.id, if (desk.live.guest) false else channel.subscribed.takeIf { desk.proven }, desk.feeds.info("page:${LocalFrom.current?.path}").value?.optLong("at") ?: 0, Modifier.padding(start = 12.dp), channel.who.path, channel.who.name)
        else if (LocalFrom.current?.path == "/feed/channels" && channel.who.id.isNotEmpty() && channel.subscribed != false) {
            val id = channel.who.id
            val at = desk.feeds.info("page:/feed/channels").value?.optLong("at") ?: 0L
            val on = desk.actions.follows(id, channel.subscribed, at)
            IconButton(Glyph.BELL, "Subscription options for ${channel.who.name}", enabled = desk.proven && !desk.actions.pending("subscribed $id")) {
                desk.sheet = Sheets.Subscription(id, channel.who.path, channel.who.name, on)
            }
        } else Icon(Glyph.FORWARD, color = muted, size = 18.dp)
    }
    Divider()
}

/** What stands above rows that belong together, with a way to the rest of them. */
@Composable
internal fun TitleRow(title: String, more: String = "See all", list: (() -> Unit)? = null, open: (() -> Unit)? = null) = Row(Modifier.fillMaxWidth().padding(start = Gutter, top = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Label(title, Modifier.weight(1f).then(if (list == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "See all", onClick = list)).padding(vertical = 10.dp).semantics { heading() }, 18, colors.title, FontWeight.Bold)
    if (open != null) Box(Modifier.heightIn(min = 44.dp).clip(Corner).clickable(role = Role.Button, onClickLabel = title, onClick = open).padding(horizontal = 12.dp), Alignment.Center) { Label(more, size = 14, color = link, weight = FontWeight.Bold) }
}

@Composable
internal fun StripRow(desk: Desk, strip: Strip, more: String = "See all") = Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
    if (strip.title.isNotEmpty()) TitleRow(strip.title, more, open = if (strip.path.isNotEmpty()) ({ desk.follow(strip.path, strip.title) }) else if (strip.shorts && desk.prefs.shorts) ({ desk.show(Tab.SHORTS) }) else null)
    val from = LocalFrom.current
    LazyRow(contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(strip.items, { it.key }, { it::class }) { one ->
            when (one) {
                is ShortVideo -> ShortCard(desk, one, Modifier.width(150.dp))
                is Video -> { val spot = remember { Spotting() }; Column(Modifier.width(200.dp).pressing("Play", { desk.sheet = Sheets.VideoMenu(one, from) }) { desk.play(one, from, spot.now()) }) {
                    Thumb(one, Modifier.fillMaxWidth(), width = 480, spot = spot)
                    Label(one.title, Modifier.padding(top = 8.dp), 13.5f, colors.title, FontWeight.Bold, roomy(2))
                    Label(one.line(), Modifier.padding(top = 2.dp), 12, muted, lines = roomy(1))
                } }
                is Playlist -> Column(Modifier.width(180.dp).clickable(role = Role.Button) { desk.show(one) }) {
                    Cover(one, Modifier.fillMaxWidth(), 384)
                    Label(one.title, Modifier.padding(top = 8.dp), 13.5f, colors.title, FontWeight.Bold, roomy(2))
                    one.facts().firstOrNull()?.let { Label(it, size = 12, color = muted, lines = roomy(1)) }
                }
                is Channel -> ChannelTile(one.who) { desk.follow(one.who.path, one.who.name) }
                is Post -> Box(Modifier.width(300.dp)) { PostCard(desk, one) }
                else -> Unit
            }
        }
    }
}

/** A channel as a square with its name below, and a point when it has something new. */
@Composable
internal fun ChannelTile(who: Who, fresh: Boolean = false, press: () -> Unit) = Column(Modifier.width(if (large) 132.dp else 76.dp).clip(Corner).clickable(role = Role.Button, onClick = press).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Box {
        Avatar(who.avatar, who.name, 50.dp)
        if (fresh) Box(Modifier.align(Alignment.TopEnd).offset(5.dp, (-5).dp).size(14.dp).background(paper, CircleShape).semantics { contentDescription = "New videos" }, Alignment.Center) { Fresh(Modifier.size(10.dp)) }
    }
    Label(who.name, Modifier.padding(top = 6.dp).padding(horizontal = 3.dp), 11.5f, colors.body, lines = roomy(1), align = androidx.compose.ui.text.style.TextAlign.Center)
}

/** One notification. A new one lies on a warmer ground, and its words and time stand out. */
@Composable
private fun AlertRow(desk: Desk, alert: Alert) = Column(Modifier.fillMaxWidth().background(if (alert.fresh) surface else paper)) {
    Row(Modifier.fillMaxWidth().clickable(enabled = alert.path.isNotEmpty(), role = Role.Button) { desk.follow(alert.path) }
        .semantics { if (alert.fresh) stateDescription = "New" }.padding(start = Gutter, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp)) {
        Avatar(alert.avatar, alert.text, 40.dp)
        Column(Modifier.weight(1f)) {
            Label(alert.text, size = 15, color = colors.title, weight = if (alert.fresh) FontWeight.Bold else FontWeight.Normal, lines = roomy(4))
            if (alert.age.isNotEmpty()) Label(alert.age, Modifier.padding(top = 3.dp), 13, if (alert.fresh) colors.error else muted, lines = 1)
            if (large && alert.image.isNotEmpty()) Picture(alert.image, 256, Modifier.padding(top = 8.dp).size(150.dp, 84.dp), Corner)
        }
        if (!large && alert.image.isNotEmpty()) Picture(alert.image, 256, Modifier.size(86.dp, 48.dp), Corner)
        IconButton(Glyph.MORE, "Options for ${alert.text}", color = muted, size = 20.dp) { desk.sheet = Sheets.AlertMenu(alert) }
    }
    Divider()
}

@Composable
fun Row(desk: Desk, row: Entry, compact: Boolean) = when (row) {
    is Video -> {
        val feedback = desk.actions.feedback(LocalFrom.current, row.id)
        if (feedback != null) FeedbackNotice(feedback)
        else if (compact) VideoRow(desk, row) else VideoCard(desk, row)
    }
    is ShortVideo -> ShortCard(desk, row, Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 10.dp).fillMaxWidth())
    is Playlist -> PlaylistRow(desk, row)
    is Channel -> ChannelRow(desk, row)
    is Post -> PostCard(desk, row)
    is Segment -> Label(row.words)
    is Comment -> CommentRow(desk, row)
    is Title -> TitleRow(row.title, open = if (row.path.isEmpty()) null else ({ desk.follow(row.path, row.title) }))
    is Strip -> StripRow(desk, row)
    is Remark -> Blank(row.title, row.text)
    is Alert -> AlertRow(desk, row)
}
