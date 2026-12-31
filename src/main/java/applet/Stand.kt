package applet

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.View
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.runtime.PagePlace
import computer.nirvana.moksha.runtime.SiteOptions
import computer.nirvana.moksha.sdk.Session
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The window in pixels, and what the system draws over it. */
@Immutable data class Frame(val width: Int = 0, val height: Int = 0, val top: Int = 0, val bottom: Int = 0, val density: Float = 1f, val keyboard: Int = 0, val fontScale: Float = 1f, val said: Int = 0) {
    val phone get() = min(width, height) < 600 * density
    val wide get() = width > height
    val tabs get() = (56 * density).roundToInt()
    /** The room for the app's own button beside an ad. */
    val beside get() = (56 * density).roundToInt()
    /** The picture of the small bar. */
    val mini get() = (60 * density).roundToInt()
    /** Large text has no room beside that picture, so all of the title and the channel stand above it, as high as they are ([said]). */
    val title get() = if (fontScale >= LARGE) said.coerceIn((58 * density).roundToInt(), maxOf((58 * density).roundToInt(), height / 3)) else 0
    val bar get() = mini + title
}
@Immutable data class Box4(val x: Float, val y: Float, val width: Int, val height: Int)
@Immutable data class Move(val rest: Box4, val scale: Float, val x: Float, val y: Float)

/**
 * The window's views. From the bottom: the applet's pages over the website that browses, the website that plays, the
 * controls over the picture, and a cover for every moment when nobody is proven. The page that plays never moves to
 * another parent, because its picture would stop.
 */
class Stand(private val activity: Activity, private val scope: CoroutineScope) : FrameLayout(activity) {
    lateinit var app: App
    var frame by mutableStateOf(Frame())
        private set
    private var clip: FrameLayout? = null
    private var page: FrameLayout? = null
    private var over: View? = null
    private var chat: FrameLayout? = null
    private var base: View? = null
    private var pages: View? = null
    /** Lies over the page that plays while nobody is proven. It is part of the picture, so it also covers the small window. */
    private var shade: View? = null
    private var shaded = false
    val playerHeld get() = page != null
    /** What the window shows where nothing else does. */
    var paper = Color.BLACK
        set(value) { if (field != value) { field = value; pages?.setBackgroundColor(value); back() } }
    /** The applet's pages fill the window, so painting the window under them would only cost the graphics chip time. */
    private var bare = false
        set(value) { if (field != value) { field = value; back() } }
    private fun back() = activity.window.setBackgroundDrawable(if (bare) null else ColorDrawable(paper))
    /** What a cover that is away would show keeps no frames going. */
    private var covered by mutableStateOf(true)
    private val cover by lazy { compose { if (covered) Cover(app) } }

    fun start() {
        addView(cover)
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets -> measured(insets); insets }
        scope.launch { snapshotFlow { arrange() }.collect(::draw) }
        // Moving the video should only move its layer. Layout, proof, accessibility and
        // orientation have separate inputs and must remain responsive while a gesture runs.
        scope.launch { snapshotFlow { motion() }.collect { position ->
            clip?.apply {
                scaleX = position.scale
                scaleY = position.scale
                translationX = position.x
                translationY = position.y
                alpha = position.alpha
            }
        } }
        // Home does not use this font, so the first other tab would read its file while it slides in.
        scope.launch(Dispatchers.IO) { runCatching { ResourcesCompat.getFont(activity, applet.android.R.font.ibm_plex_mono) } }
    }

    private fun measured(insets: WindowInsetsCompat? = ViewCompat.getRootWindowInsets(this)) {
        val bars = insets?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        if (width > 0) frame = Frame(width, height, bars?.top ?: 0, bars?.bottom ?: 0, resources.displayMetrics.density, insets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0, resources.configuration.fontScale, frame.said)
    }
    /** How high the words above the picture of the small bar came out. */
    fun titled(high: Int) { if (frame.said != high) frame = frame.copy(said = high) }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); measured() }

    private fun compose(content: @Composable () -> Unit) = ComposeView(activity).apply {
        // Mounting moves this view. What it shows must survive that.
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent { Themed(app.palette) { CompositionLocalProvider(LocalReducedMotion provides (app.desk?.still ?: app.still), LocalImages provides app.desk?.images, LocalAlbum provides app::album, LocalFrame provides frame, LocalStop provides app, content = content) } }
    }

    /** New views for a new session. Those of the last one are gone by now. */
    suspend fun hold(live: Live) {
        val slot = FrameLayout(activity)
        // Its own opaque background is the only one that is painted.
        val screen = compose { Shell(app) }.apply { setBackgroundColor(app.palette.paper.toArgb()) }
        pages = screen
        val picture = FrameLayout(activity).apply { setBackgroundColor(Color.BLACK); visibility = GONE; reach(false) }
        // It takes the finger as well, so nothing unseen is pressed.
        shade = View(activity).apply { setBackgroundColor(Color.BLACK); isClickable = true; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; visibility = GONE }
        picture.addView(shade, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val controls = compose { Controls(app) }
        base = slot; clip = picture; over = controls
        addView(slot, 0); addView(picture, 1); addView(controls, 2)
        live.session.mount(MAIN, slot, screen, app.palette.paper.toArgb()) { android.util.Log.w("applet", "website: $it") }
        // It has sound only while the person looks at it. See App.seen.
        try { live.session.setAudioMuted(MAIN, true) } catch (_: ClientFailure) { }
    }

    suspend fun holdPlayer(live: Live) {
        val slot = FrameLayout(activity)
        val into = clip ?: return
        page = slot
        slot.speak(!shaded)
        into.addView(slot, 0, LayoutParams(LayoutParams.MATCH_PARENT, app.desk?.player?.let { page(it, frame) } ?: LayoutParams.MATCH_PARENT))
        // A page with no size does not lay out, so it has one before it is seen.
        var attached = false
        try {
            live.session.mount(PLAYER, slot, View(activity).apply { setBackgroundColor(Color.BLACK) }, Color.BLACK, SiteOptions(autoplay = true)) { android.util.Log.w("applet", "player: $it") }
            attached = true
        } finally {
            if (!attached) {
                into.removeView(slot)
                if (page === slot) page = null
            }
        }
    }

    fun dropPlayer() { page?.let { it.removeAllViews(); clip?.removeView(it) }; page = null }

    /** YouTube's own chat page, for as long as the person visits it. Until it is shown it lies under the applet's own pages. */
    suspend fun holdChat(live: Live) {
        val slot = FrameLayout(activity)
        chat = slot
        var attached = false
        try { under(live.session, slot); attached = true } finally { if (!attached) dropChat() }
    }

    fun dropChat() { chat?.let(::drop); chat = null }

    /** The page public chats are read from, in a session of its own. Nothing can reach it under the applet's own pages. */
    suspend fun holdReader(session: Session): FrameLayout {
        val slot = FrameLayout(activity)
        var attached = false
        try { under(session, slot); attached = true } finally { if (!attached) drop(slot) }
        return slot
    }

    fun drop(slot: FrameLayout) { slot.removeAllViews(); removeView(slot) }

    private suspend fun under(session: Session, slot: FrameLayout) {
        rest(slot, true)
        addView(slot, if (base == null) 0 else 1)
        session.mount(CHAT, slot, View(activity).apply { setBackgroundColor(app.palette.paper.toArgb()) }, app.palette.paper.toArgb()) { android.util.Log.w("applet", "chat: $it") }
        session.place(CHAT, PagePlace.COVERED)
    }

    /** One pixel under the applet's own page, where the runtime lets a page finish its frames. */
    private fun rest(slot: FrameLayout, on: Boolean) {
        slot.translationZ = if (on) -1f else 1f
        slot.clipBounds = if (on) Rect(0, 0, 1, 1) else null
        slot.reach(!on)
    }

    fun clear() {
        bare = false
        (pages as? ComposeView)?.disposeComposition()
        listOfNotNull(base, chat, clip, over).forEach { view -> (view as? FrameLayout)?.removeAllViews(); (view as? ComposeView)?.disposeComposition(); removeView(view) }
        base = null; chat = null; clip = null; shade = null; over = null; page = null; pages = null
    }

    fun paint(color: androidx.compose.ui.graphics.Color) = color.toArgb()

    private data class Arranged(val desk: Desk?, val page: Int, val shown: Boolean, val covered: Boolean, val controls: Boolean, val rest: Box4, val full: Boolean, val asked: Boolean, val tall: Boolean, val picture: Boolean, val chat: Boolean, val veiled: Boolean)

    private data class Position(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f, val alpha: Float = 1f)

    private fun away(player: Player?) = app.state !is State.Broken && (player?.away == true || app.live?.website == true)

    private fun motion(): Position {
        val player = app.desk?.player ?: return Position()
        if (away(player)) return Position()
        val at = move(player, frame)
        return Position(at.scale, at.x, at.y, 1f - player.dropped.value)
    }

    /** Everything here is read in a snapshot, so any change of it draws again. */
    private fun arrange(): Arranged {
        val player = app.desk?.player
        val stage = player?.stage ?: Stage.HIDDEN
        val full = player != null && filling(player, frame)
        val away = away(player)
        val open = app.state is State.Open && !app.checking
        return Arranged(app.desk, if (player == null || away) frame.height else page(player, frame), stage != Stage.HIDDEN && app.live?.website != true, !open && !away, open && !away && player?.picture != true,
            if (player?.away == true) Box4(0f, 0f, frame.width, frame.height) else place(player, frame), full, player?.full == true, player?.tall == true, player?.picture == true, app.live?.website == true && app.desk?.chat?.visiting == true, player?.veiled == true)
    }

    private fun draw(it: Arranged) {
        covered = it.covered
        cover.visibility = if (it.covered) VISIBLE else GONE
        bare = !it.covered && base != null
        chat?.let { slot -> rest(slot, !it.chat) }
        over?.visibility = if (it.controls) VISIBLE else GONE
        shade?.visibility = if (it.veiled) VISIBLE else GONE
        shaded = it.veiled
        page?.speak(!shaded)
        clip?.apply {
            // A page in a hidden view keeps asking for frames that nobody can draw. At rest it lies under the
            // applet's own page instead, one pixel large, where the runtime lets it finish.
            visibility = VISIBLE
            translationZ = if (it.shown) 0f else -1f
            clipBounds = if (it.shown) null else Rect(0, 0, 1, 1)
            reach(it.shown)
            app.live?.playing?.seen?.value = it.shown
            if (layoutParams.width != it.rest.width || layoutParams.height != it.rest.height) layoutParams = LayoutParams(it.rest.width, it.rest.height)
            this@Stand.page?.apply { if (layoutParams.height != it.page) layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, it.page) }
            pivotX = 0f; pivotY = 0f
        }
        fill(it.full, it.asked, it.tall)
    }

    /** At rest the player takes neither the focus from what someone types in nor a screen reader's attention. */
    private fun FrameLayout.reach(on: Boolean) {
        descendantFocusability = if (on) FOCUS_BEFORE_DESCENDANTS else FOCUS_BLOCK_DESCENDANTS
        speak(on)
    }

    /** Whether a screen reader finds what is in it. A cover only keeps it from the eyes. */
    private fun FrameLayout.speak(on: Boolean) {
        importantForAccessibility = if (on) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    /** Whether the app is in front. Only then is the way the phone is held of any interest. */
    var front = false
        set(on) { field = on; sense() }
    /** The full screen the person pressed for is there. */
    private var pressed = false
    /** Whether the app was wide before that press. Android leaves a phone that lies flat the way it was turned last, so the app goes back to this by itself. */
    private var before: Boolean? = null
    private var matching = false
    private var listens = false
    /** The sensor has said something since it was asked, also when that names no direction. */
    private var speaks = false
    private val sensors by lazy { activity.getSystemService(SensorManager::class.java) }
    private val sensor by lazy { sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) }
    /** Android's own listener for this keeps silent about a phone that lies flat, just as it does about a sensor that gives nothing. */
    private val held = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) = leans(event.values[0], event.values[1], event.values[2])
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
    /** The phone is held the way the app stands, so from here on Android turns the app as it always does. */
    private val free = Runnable { before = null; sense(); turn(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) }

    private fun turn(to: Int) { if (activity.requestedOrientation != to) activity.requestedOrientation = to }

    private fun sense() {
        val on = front && !pressed && before != null
        if (on == listens) return
        removeCallbacks(free)
        matching = false
        listens = on
        if (!on) return sensors?.unregisterListener(held) ?: Unit
        speaks = false
        sensors?.registerListener(held, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        // A sensor that gives nothing at all would keep the app the same way for good.
        postDelayed(free, SPEECHLESS)
    }

    /** What pulls the phone down, along its width, its height and through its glass. */
    private fun leans(x: Float, y: Float, z: Float) {
        if (!listens) return
        if (!speaks) { speaks = true; removeCallbacks(free) }
        // Lying flat it points nowhere.
        turned(if ((x * x + y * y) * 4 < z * z) -1 else Math.floorMod(Math.toDegrees(atan2(-x, y).toDouble()).roundToInt(), 360))
    }

    /** How the phone is held, in [degrees] from its own upright, or less than nothing when it lies flat. */
    private fun turned(degrees: Int) {
        val wide = before ?: return
        val own = display?.mode?.let { it.physicalWidth > it.physicalHeight } == true
        val off = (degrees + if (wide == own) 0 else 90) % 180
        val matches = degrees >= 0 && (off <= 20 || off >= 160)
        if (matches == matching) return
        matching = matches
        // Android looks at it for a moment as well. Let go too early it would turn the app once more.
        if (matches) postDelayed(free, 1_000) else removeCallbacks(free)
    }

    private var filled = false
    private fun fill(on: Boolean, asked: Boolean, tall: Boolean) {
        if (asked != pressed) {
            pressed = asked
            if (asked) before = before ?: (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            else if (sensor == null) before = null
            sense()
        }
        turn(when {
            asked -> if (tall) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> when (before) { null -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; true -> ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE; false -> ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT }
        })
        if (on == filled) return
        filled = on
        val bars = WindowCompat.getInsetsController(activity.window, this)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) bars.hide(WindowInsetsCompat.Type.systemBars()) else bars.show(WindowInsetsCompat.Type.systemBars())
        activity.window.let { if (on) it.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else it.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    companion object {
        /** How long the sensor may be silent after it was asked. */
        private const val SPEECHLESS = 3_000L
        /** A phone on its side shows the video alone, since no room is left for its page. */
        fun filling(player: Player, frame: Frame) = player.picture || player.full && player.stage == Stage.WATCH || player.stage == Stage.WATCH && frame.wide && frame.phone

        /** Where the picture rests when it is not the small one. */
        fun place(player: Player?, frame: Frame): Box4 {
            // An ad has buttons of its own anywhere in its picture, so the app's own lie beside it.
            val beside = if (player?.advert == true) frame.beside else 0
            if (player != null && filling(player, frame)) return if (frame.wide) Box4(0f, 0f, frame.width - beside, frame.height) else Box4(0f, 0f, frame.width, frame.height - beside - if (beside > 0) frame.bottom else 0)
            if (player?.stage == Stage.SHORTS) return Box4(0f, 0f, frame.width, frame.height - frame.bottom - frame.tabs - beside)
            val width = if (frame.phone) min(frame.width, frame.height) else frame.width
            val height = if (player?.tall == true) min(width * 1.25f, frame.height * .6f) else min(width * 9f / 16f, frame.height * .5f)
            return Box4(0f, frame.top.toFloat(), width, height.roundToInt().coerceAtLeast(1))
        }

        /** Where the button beside an ad is, outside of its picture. Null while the picture is not in its place. */
        fun beside(player: Player, frame: Frame): Box4? {
            if (!player.advert || player.stage != Stage.SHORTS && !player.spread) return null
            val rest = place(player, frame)
            return if (filling(player, frame) && frame.wide) Box4(rest.width.toFloat(), 0f, frame.beside, frame.height) else Box4(0f, rest.y + rest.height, frame.width, frame.beside)
        }

        /**
         * How tall the page that plays is. It has the window's size and the picture is cut out of its top. YouTube
         * takes a page much smaller than the screen for picture-in-picture and pauses it. In a real
         * picture-in-picture window the page is as small as that window, so YouTube still decides there.
         */
        fun page(player: Player, frame: Frame) = if (player.stage == Stage.SHORTS || filling(player, frame)) place(player, frame).height else frame.height

        /** Where the picture is while it goes between its place and the small bar. */
        fun move(player: Player, frame: Frame): Move {
            val rest = place(player, frame)
            val t = if (player.stage == Stage.SHORTS || filling(player, frame)) 0f else player.folded.value
            val from = player.origin
            if (from != null && t > 0f) {
                // Out of the thumbnail that was tapped.
                val wide = from.box.width / rest.width.coerceAtLeast(1)
                return Move(rest, 1f + (wide - 1f) * t, rest.x + (from.box.left - rest.x) * t, rest.y + (from.box.top - rest.y) * t)
            }
            val end = min(frame.mini / rest.height.coerceAtLeast(1).toFloat(), frame.mini * 16f / 9f / rest.width.coerceAtLeast(1))
            val low = (frame.height - frame.bottom - frame.tabs - frame.mini).toFloat()
            val scale = 1f + (end - 1f) * t
            return Move(rest, scale, rest.x * (1 - t), rest.y + (low - rest.y) * t + if (player.stage == Stage.SHORTS) player.pull else player.dropped.value * frame.bar)
        }
    }
}

internal val LocalFrame = compositionLocalOf { Frame() }
