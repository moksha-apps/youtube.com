package applet

import android.app.PendingIntent
import android.speech.RecognizerIntent
import androidx.activity.result.contract.ActivityResultContracts
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Rational
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.AndroidUiDispatcher
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import computer.nirvana.moksha.runtime.DebugControls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** The applet's one window. It passes on what the system says, and App does the rest. */
class MainActivity : ComponentActivity() {
    /** The speed the phone is set to for animations. Off means every change is immediate. */
    private val pace = object : MotionDurationScale { override var scaleFactor = 1f }
    private val scope = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.Main + pace)
    private lateinit var app: App
    private val speed = object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(self: Boolean) = readPace() }
    private fun readPace() {
        pace.scaleFactor = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        app.still = pace.scaleFactor == 0f
    }
    private lateinit var stand: Stand

    private var voiceTarget: Place.Search? = null
    private val recognition = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val search = voiceTarget ?: return@registerForActivityResult
        voiceTarget = null
        if (app.desk?.place !== search) return@registerForActivityResult
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (result.resultCode == RESULT_OK && !text.isNullOrBlank()) search.spoken = text
        // The speech app says so when it got no sound. When it only closed, it does not say why.
        else if (result.resultCode == RecognizerIntent.RESULT_AUDIO_ERROR) app.desk?.sheet = Sheets.Microphone
        else app.tell("No speech received. Type your search instead.", "Microphone", open = true) { app.desk?.takeIf { it.place === search }?.sheet = Sheets.Microphone }
    }

    fun listen(search: Place.Search) {
        if (voiceTarget != null) return
        val words = search.text
        app.leaves({ app.desk?.place === search && search.text == words && voiceTarget == null }) { speak(search) }
    }

    private fun speak(search: Place.Search) {
        voiceTarget = search
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Search YouTube")
        runCatching { recognition.launch(intent) }.onFailure {
            voiceTarget = null
            app.tell("Voice search is unavailable. Type your search instead.", open = true)
        }
    }

    private val pressed = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) {
        // It stops whatever may be heard at that moment, so it can't come too late.
        if (intent.getStringExtra("press") == STOP) { app.sounding?.stop(); return }
        val press = Act.entries.find { it.name == intent.getStringExtra("press") } ?: return
        val desk = app.desk ?: return
        val shown = Control(press, intent.getLongExtra("since", -1), intent.getStringExtra("video") ?: return)
        // A press can arrive late or twice. Stopping does no harm then. A Play counts once, and only while the window still offers that very one.
        if (press == Act.PLAY) {
            val held = pass ?: return
            if (held.number != intent.getLongExtra("pass", -1) || held.desk !== desk || held.control != shown || desk.player.control != shown) return
            pass = null
        }
        desk.player.act(shown)
        if (pass == null) small(wants())
    } }
    /** The button that the small window shows now. The next one has another number. */
    private class Pass(val number: Long, val desk: Desk, val control: Control)
    private var pass: Pass? = null
    private var passes = android.os.SystemClock.elapsedRealtimeNanos()

    /**
     * The sound moves to the phone's own speaker, because headphones or a Bluetooth speaker went away. The video is
     * paused, and it stays so when they come back. The browser holds the audio focus itself. It pauses the video when
     * another app takes that, and the page treats this pause as final.
     */
    private val unplugged = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) { if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) app.quiet() } }
    /** A phone call begins, or rings. */
    private val calls: AudioManager.OnModeChangedListener? = if (Build.VERSION.SDK_INT < 31) null else
        AudioManager.OnModeChangedListener { if (it != AudioManager.MODE_NORMAL) app.quiet() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DebugControls.install(this)
        stand = Stand(this, scope)
        app = App(this, scope) { stand }
        stand.app = app
        setContentView(stand)
        scope.launch {
            snapshotFlow {
                val player = app.desk?.player
                val shorts = player?.stage == Stage.SHORTS
                val dark = shorts || app.desk?.dark == true || app.desk?.tab == Tab.SHORTS ||
                    player?.stage == Stage.WATCH && player.folded.value < .5f && !player.untold
                Triple(app.palette, dark, shorts)
            }.collect { (palette, dark, shorts) -> paint(palette, dark, shorts) }
        }
        contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, speed)
        stand.start()
        ContextCompat.registerReceiver(this, pressed, IntentFilter(TOGGLE), ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(this, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        if (Build.VERSION.SDK_INT >= 31) calls?.let { getSystemService(AudioManager::class.java)?.addOnModeChangedListener(mainExecutor, it) }
        scope.launch { snapshotFlow { wants() }.collect(::small) }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            private var held: Player? = null
            override fun handleOnBackStarted(event: BackEventCompat) { held = app.desk?.takeIf { it.sheet == null && !app.checking }?.player?.takeIf { it.folds } }
            override fun handleOnBackProgressed(event: BackEventCompat) {
                val desk = app.desk ?: return
                val player = held
                when {
                    // Behind the cover nothing moves.
                    app.checking -> { desk.leaving = null; player?.rest(); held = null }
                    desk.sheet != null -> Unit
                    player != null -> player.lean(event.progress * .3f)
                    desk.player.stage == Stage.HIDDEN || desk.player.stage == Stage.MINI -> desk.leaving = event.progress
                }
            }
            override fun handleOnBackCancelled() { app.desk?.leaving = null; held?.rest(); held = null }
            override fun handleOnBackPressed() { app.desk?.leaving = null; if (app.checking) held?.rest(); held = null; if (!back()) finish() }
        })
        app.begin()
    }

    private fun back(): Boolean {
        // A gesture need not begin with a touch here. What was about to open belongs to the page it was pressed on.
        app.stays()
        val desk = app.desk ?: return false
        if (app.uncover()) return true
        // Its own window hears Back as soon as it is in front. Until it has been seen Back says nothing about it, unless it never comes.
        desk.showing?.let { if (app.asked === it || !desk.shows(it.sheet)) desk.sheet = null; return true }
        if (desk.player.back() || desk.back()) return true
        if (desk.player.stage == Stage.MINI) { desk.player.dismiss(); return true }
        return false
    }

    private var bars: Pair<Boolean, Boolean>? = null

    /** Set up the window once. Moving the player changes icon contrast, never the layout. */
    private fun paint(palette: Palette, dark: Boolean, shorts: Boolean) {
        val status = palette.dark || dark
        val navigation = palette.dark || shorts
        val before = bars
        if (before == null) {
            fun style(onDark: Boolean) = if (onDark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
            enableEdgeToEdge(style(status), style(navigation))
        } else if (status != before.first || navigation != before.second) {
            val controller = WindowCompat.getInsetsController(window, stand)
            if (status != before.first) controller.isAppearanceLightStatusBars = !status
            if (navigation != before.second) controller.isAppearanceLightNavigationBars = !navigation
        }
        bars = status to navigation
        stand.paper = palette.paper.toArgb()
    }

    /** What the small window needs to know. Without an open account it is wanted by nobody. */
    private data class Small(val wanted: Boolean = false, val control: Control = Control(Act.PLAY, 0, ""), val tall: Boolean = false, val ends: Boolean = false)
    /** [Small.ends]: nothing asks for sound any more, and the browser has not confirmed yet that there is none. */
    private fun wants() = app.desk?.let { Small(it.player.floats, it.player.control, it.player.tall, it.player.hushing) } ?: Small(ends = app.retiring != null)

    /** Leaving the app while a video plays keeps its picture, when the person wants that. */
    private fun small(it: Small) {
        if (packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) runCatching { setPictureInPictureParams(shape(it)) }
    }

    private fun shape(it: Small): PictureInPictureParams {
        val number = ++passes
        pass = app.desk?.let { desk -> Pass(number, desk, it.control) }
        // The button names its video and what it does. A new one takes the last one's power away, so an old Pause cannot start what came after.
        val press = PendingIntent.getBroadcast(this, 1, Intent(TOGGLE).setPackage(packageName).putExtra("video", it.control.video).putExtra("press", if (it.ends) STOP else it.control.press.name).putExtra("since", it.control.since).putExtra("pass", number), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
        val name = if (it.ends) "Stop the sound" else if (it.control.press == Act.CANCEL) "Preparing. Cancel" else it.control.press.said()
        val icon = Icon.createWithResource(this, if (it.ends) android.R.drawable.ic_menu_close_clear_cancel else when (it.control.press) { Act.PAUSE -> android.R.drawable.ic_media_pause; Act.PLAY -> android.R.drawable.ic_media_play; Act.CANCEL -> android.R.drawable.ic_menu_close_clear_cancel })
        return PictureInPictureParams.Builder().setAspectRatio(if (it.tall) Rational(9, 16) else Rational(16, 9)).setActions(if (it.control.video.isEmpty() && !it.ends) emptyList() else listOf(RemoteAction(icon, name, name, press)))
            .apply { if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(it.wanted) }.build()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val desk = app.desk ?: return
        if (Build.VERSION.SDK_INT < 31 && desk.player.floats) runCatching { enterPictureInPictureMode(shape(wants().copy(wanted = true))) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        app.desk?.player?.picture = isInPictureInPictureMode
    }

    /** A press acts while its last event is passed on, and what it began on is known until then. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) app.touch.began()
        try { return app.touch.during(0) { super.dispatchTouchEvent(event) } }
        finally { if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) app.touch.ended() }
    }

    // Every activity may override this. The lint rule means a method of the library with the same name.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code !in PRESSING) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) app.touch.began(code = code)
        try { return app.touch.during(code) { super.dispatchKeyEvent(event) } } finally { if (event.action == KeyEvent.ACTION_UP) app.touch.ended(code = code) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) app.touch.left()
    }

    override fun onStart() {
        super.onStart()
        readPace()
        stand.front = true
        app.visible(true)
    }

    override fun onStop() {
        app.visible(false)
        stand.front = false
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) app.desk?.images?.trim()
    }

    override fun onDestroy() {
        contentResolver.unregisterContentObserver(speed)
        unregisterReceiver(pressed)
        unregisterReceiver(unplugged)
        if (Build.VERSION.SDK_INT >= 31) calls?.let { getSystemService(AudioManager::class.java)?.removeOnModeChangedListener(it) }
        app.end()
        scope.cancel()
        super.onDestroy()
    }

    private companion object { const val TOGGLE = "applet.TOGGLE"; const val STOP = "STOP" }
}
