package applet

import android.os.SystemClock
import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.*
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.runtime.PagePlace
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import kotlin.math.abs

/** Keep duplicate videos as separate queue entries. Rotate the skipped prefix only when repeating. */
internal fun <T : Any> MutableList<T>.consumeThrough(at: Int, current: T?, repeatQueue: Boolean) {
    if (at !in indices) return
    val skipped = if (repeatQueue) take(at) else emptyList()
    subList(0, at + 1).clear()
    if (repeatQueue) {
        if (current != null) add(current)
        addAll(skipped)
    }
}

private val playlistParameter = Regex("[?&]list=([a-zA-Z0-9_-]+)(?:&|$)")
internal fun playlistId(path: String) = playlistParameter.find(path)?.groupValues?.get(1).orEmpty()

/** Only a unique comment on the named video can open a highlighted discussion. */
internal fun linkedComment(path: String, video: String): String? {
    if (!path.startsWith("/watch?")) return null
    val fields = path.substringAfter('?').substringBefore('#').split('&')
    if (fields.filter { it.startsWith("v=") }.singleOrNull() != "v=$video") return null
    val comment = fields.filter { it.startsWith("lc=") }.singleOrNull()?.removePrefix("lc=") ?: return null
    return comment.takeIf { it.isNotBlank() && commentPath(video, it) != null }
}

internal class CommentLink(val video: String, val comment: String) { var placed = false }

/** Where the picture is. MINI is the bar above the tabs. */
enum class Stage { HIDDEN, WATCH, MINI, SHORTS }

/** A partially dragged video can still return to Watch. Wait for the final position before resuming list work. */
internal fun Stage.browsing(folded: Float) = this == Stage.HIDDEN || this == Stage.MINI && folded == 1f
/** What covers the list below the picture. */
enum class Panel { NONE, COMMENTS, TRANSCRIPT, CHAT }

@Immutable data class Broadcast(val status: String, val startsAt: Long = 0)

internal fun JSONObject.broadcast(): Broadcast? = when (val status = optString("status")) {
    "ended", "live", "waiting" -> Broadcast(status, optLong("startsAt"))
    else -> null
}

/** What the website's player last said. [at] is this phone's clock, to count on from there. */
@Immutable
data class Now(val id: String = "", val state: String = "idle", val time: Double = 0.0, val duration: Double = 0.0, val buffered: Double = 0.0, val live: Boolean = false,
               val start: Double = 0.0, val end: Double = 0.0, val head: Boolean = false, val ad: Boolean = false, val rate: Double = 1.0, val quality: String = "", val muted: Boolean = false,
               val width: Int = 0, val height: Int = 0, val title: String = "", val by: String = "", val error: String = "",
               /** YouTube lets this account play the video on while its page is small or out of sight. */
               val floats: Boolean = false, val at: Long = 0, val short: Boolean = false, val broadcast: Broadcast? = null,
               /** The last start the page agreed to, by the name [Player] gave it. */
               val request: String = "",
               /** The website went to this video by itself, away from the one that was asked for. */
               val strayed: String = "",
               /** The person has muted YouTube's own player, so the app does not give it sound. */
               val quiet: Boolean = false) {
    val playing get() = state == "playing"
    val busy get() = state == "buffering" || state == "opening"
    fun time(clock: Long = SystemClock.elapsedRealtime()) = if (playing && !ad) (time + (clock - at) / 1000.0 * rate).coerceAtMost(if (live) end.coerceAtLeast(time) else duration.coerceAtLeast(time)) else time
}

@Immutable data class Offer(val id: String, val label: String, val playable: Boolean = true)
@Immutable class Choices(val id: String = "", val quality: String = "", val rate: Double = 1.0, val qualities: List<Offer> = emptyList(), val rates: List<Double> = emptyList(), val tracks: List<Offer> = emptyList(), val track: String = "", val background: Boolean = false,
    val audio: List<Offer> = emptyList(), val active: String = "",
    /** The languages the captions can be translated into, and the one they are in. */
    val languages: List<String> = emptyList(), val into: String = "") {
    fun of(track: String, into: String = "") = Choices(id, quality, rate, qualities, rates, tracks, track, background, audio, active, languages, into)
}

private const val COUNT = 5
private const val LATE = "This video is taking long to load"
private const val FAR = "YouTube could not be reached"
private const val UNPROVEN = "This stopped until YouTube says whose page is open"
internal const val OVER = "This video has ended"
internal const val PAUSED = "The video is paused"
private const val STOPPED = "Stopped before it started"
private const val MUTE = "This phone's browser did not confirm that it can silence a video. An update of Android System WebView may help"
internal const val CALL = "You're in a call, so the video waits"
internal const val AD = "YouTube's ad was still on when the time for this start was over. Press Play to go on"
private const val SOUND = "This phone's browser did not turn the sound on. Press Play to try again"
/** How old a word of the page may be to give it sound, in milliseconds. */
private const val NEWS = 3_000
private const val ROLE = "moksha=player"
/** How often one start is asked for, each time under a new proof. */
private const val TIMES = 4
/** How long a press of Play may take, with everything that is tried for it. */
private const val PATIENCE = 30_000L
/** How long the page may be silent while it has sound, before its sound is taken away and before it is given up. */
private const val HUSHED = 4_000L
private const val HUNG = 10_000L

/** What the button of the player does. It never does anything but what it shows. */
enum class Act { PLAY, PAUSE, CANCEL }
/** That button as it was shown: the press it belongs to, by its time, and the video. */
@Immutable data class Control(val press: Act, val since: Long, val video: String)

/** Why the page keeps a video silent, in its own words. */
private val DOUBTS = setOf("ad", "other", "unknown", "alike", "none")

/**
 * The one video that is open. The website's own player plays it, in a page of its own, and this only says what to do.
 * It starts a video when the person chose one, when the queue they started moves on, or when they swipe to a Short.
 */
/** How far from its open place the picture is when the buttons over it are gone. */
internal const val NEAR = .2f

@Stable
class Player(private val desk: Desk) {
    private val live = desk.live
    var stage by mutableStateOf(Stage.HIDDEN)
        private set
    /** 0 is the open page, 1 the small bar. A finger moves it, so it is not the same as [stage]. */
    val folded = Animatable(1f).apply { updateBounds(0f, 1f) }
    /** The thumbnail this video was opened from, for as long as the picture is on its way out of it. */
    var origin by mutableStateOf<Tapped?>(null)
        private set
    /** How far the small bar has been pulled away, 0 to 1. */
    val dropped = Animatable(0f).apply { updateBounds(0f, 1f) }
    /** The video's page fills the window, so what belongs to it can be used. On its way there or back it is only a picture. */
    val spread by derivedStateOf { stage == Stage.WATCH && folded.value <= .05f }
    /** The buttons over the picture can be seen, also for the first and last bit of its way. What can be seen can be pressed. */
    val near by derivedStateOf { stage == Stage.WATCH && folded.value < NEAR }
    /** The small bar is in its place. */
    val docked by derivedStateOf { stage == Stage.MINI && folded.value >= .95f && dropped.value <= .05f }
    val browsing by derivedStateOf { stage.browsing(folded.value) }
    /** The page and the tabs behind the video cannot be used, also where they shine through. */
    val behind by derivedStateOf { stage == Stage.WATCH || stage == Stage.MINI && folded.value < .95f }
    /** What the small bar showed when it was closed. The video itself is over by then, and only this picture moves away. */
    internal class Parting(val title: String, val by: String, val image: String, val ran: Boolean)
    internal var parting by mutableStateOf<Parting?>(null)
        private set
    private var leaving: Job? = null
    /** Whatever comes next has the place to itself at once. */
    private fun parted() { leaving?.cancel(); parting = null }
    /** Asked for by hand. A phone on its side fills the window in any case. */
    var full by mutableStateOf(false)
    /** A Short without its buttons and title. */
    var bare by mutableStateOf(false)
    /** The Short the daily limit stopped, empty when none had begun. Null while the limit is not reached. */
    var limited by mutableStateOf<String?>(null)
        private set
    var crop by mutableStateOf(false)
    /** The controls are over the picture, so its captions make room for them. */
    var raised by mutableStateOf(false)
    var fills by mutableStateOf(false)
    var panel by mutableStateOf(Panel.NONE)
    /** The comment whose replies are open. */
    var thread by mutableStateOf<Comment?>(null)
    internal var commentLink by mutableStateOf<CommentLink?>(null)
        private set
    /** How far a finger has moved a Short, in pixels. */
    var pull by mutableFloatStateOf(0f)
    var picture by mutableStateOf(false)
    var id by mutableStateOf("")
        private set
    var path by mutableStateOf("")
        private set
    /** What the row said, until the player knows more. */
    var seed by mutableStateOf<Video?>(null)
        private set
    var now by mutableStateOf(Now())
        private set
    /** The video that this visit has seen live or waiting to begin. */
    private var met by mutableStateOf("")
    val broadcast get() = broadcastFor(id, now, seed, id.isNotEmpty() && met == id)
    var choices by mutableStateOf(Choices())
        private set
    var problem by mutableStateOf("")
        private set
    /** The website's own page of the player is in front. */
    var away by mutableStateOf(false)
        private set
    private var visit: Job? = null
    /**
     * While the website's page is in front, a finger on its picture is the person's own Play. The page believes that only
     * for as long as it hears of the visit. Back from there the video is paused, and the next Play is the person's.
     */
    fun visited(shown: Boolean) {
        away = shown
        visit?.cancel()
        if (shown) {
            visit = desk.scope.launch { while (true) { if (!asleep) desk.around.tell("visit", args("on" to true, "owner" to desk.me)); delay(1_000) } }
            return
        }
        aloud(null)
        tell("visit", "on" to false, "order" to order())
        if (stage == Stage.HIDDEN) return
        pause()
        if (now.id != id && problem.isEmpty()) problem = PAUSED
    }

    /** Every start and every stop takes the next number, so what was meant for an earlier one can tell that it is over. */
    private var turn by mutableIntStateOf(0)
    /** Whether the person wants something to play. Only [begins] says yes. What still starts without it is paused again. */
    private var runs by mutableStateOf(false)
    /** What one word of the page is about: the press, the document, the video and the piece of it that runs, and the proof whose it is. */
    private data class Piece(val turn: Int, val document: String, val request: String, val away: Boolean, val id: String, val media: String, val ad: Boolean, val proof: Any?)
    /** Where the picture was when the page first said that it plays this piece. */
    private class Sample(val of: Piece, val clock: Double, val sent: Long)
    private var sample: Sample? = null
    /** The piece whose picture is known to move on. Before that nothing counts as playing and nothing has sound. */
    private var sure: Piece? = null
    /** The piece that may have sound, as the page said last, and when it said so. */
    private var voice: Piece? = null
    private var voiceAt = 0L
    /** Whether two words of the page about the same thing show that its picture moves on, and by no more than the time between them. */
    private fun advances(word: JSONObject, of: Piece): Boolean {
        if (sure == of && !(away && now.state == "paused")) return true
        sure = null
        val clock = word.optDouble("clock")
        if (now.state != "playing" || clock.isNaN() || !word.has("media") || !ready) { if (now.state != "buffering") sample = null; return false }
        val next = Sample(of, clock, word.optLong("sentAt"))
        val before = sample
        val went = next.clock - (before?.clock ?: 0.0)
        val took = (next.sent - (before?.sent ?: 0L)) / 1000.0
        if (before == null || before.of != next.of || took < 0 || went < 0 || went > took * now.rate.coerceAtLeast(1.0) + .5) { sample = next; return false }
        if (went < .04 || !word.optBoolean("heard")) return false
        sure = of
        return true
    }
    /** What was asked to start has not run for a moment yet, so the page may still be working on it. */
    private var fresh by mutableStateOf(false)
    /** The browser has confirmed the sound of what this press asked for. A picture that moves is not enough. */
    private var released by mutableStateOf(false)
    /** What came between since the sound of this press was first there. Then nothing follows by itself after this video. */
    private var broken by mutableStateOf("")
    /** From the press until that. All of it has the time of the one press, whatever else happens on the way. */
    val preparing by derivedStateOf { runs && !released }
    /** The start that is a preview. It plays without sound, and nothing follows it. */
    private var previewed = -1
    private var landed = 0L
    /** YouTube's ad has played for the person, so from then on it is theirs to pause and to play, until it is over. */
    private var given by mutableStateOf(false)
    /** The open video was paused or has ended. Until it plays again only the person's own Play starts it. */
    private var rested = false
    /**
     * What the page was told to start, for as long as its [turn] stands, and the [proof] it was told under. [again] asks
     * for the very same thing under a later proof, or when the page refused or never answered. All of that counts as [times].
     */
    private class Start(val turn: Int, var proof: Any?, var times: Int = 0, var agreed: Boolean = false, val again: suspend () -> Boolean)
    private var start: Start? = null
    private val born = SystemClock.elapsedRealtimeNanos()
    /** The name of the press that counts now. The page gives it back with everything it says, and never starts anything under a name that has ended. */
    private val request get() = "$born-$turn"
    private var orders = 0
    /** Every command has the next number, so one that arrives late cannot undo a later one. */
    private fun order() = "$born-${++orders}"
    /** When the person pressed, or when the app went on by itself as they had set it. Everything tried for it shares this one time. */
    private var pressedAt by mutableLongStateOf(0L)
    private val left get() = pressedAt + PATIENCE - SystemClock.elapsedRealtime()
    /** Whose page, which video, which press and until when. The page does nothing when one of them is not what it has. */
    private fun named(video: String, vararg more: Pair<String, Any?>) =
        args("owner" to desk.me, "id" to video, "request" to request, "order" to order(), "until" to System.currentTimeMillis() + left, *more)
    /** [since] is the press this belongs to, when it is another try for the same one. */
    private fun begins(since: Long = SystemClock.elapsedRealtime()) { uncounts("another start"); desk.app.stays(); turn++; pressedAt = since; runs = true; fresh = true; released = false; broken = ""; sample = null; sure = null; landed = 0; start = null; rested = false; given = false; aloud(null); starting?.cancel(); counting?.cancel(); pausing?.cancel(); countdown = null; proposed = null }
    /** Nothing asks for the last start any more. What plays goes on, and what does not is left to the person. */
    private fun settled() { fresh = false; start = null; starting?.cancel() }
    private fun ends(why: String = "stopped") { uncounts(why); turn++; listed = false; sample = null; sure = null; runs = false; fresh = false; start = null; aloud(null); counting?.cancel(); countdown = null; proposed = null }
    /** The page has ended the press, by a pause or because its time was up. Nothing but the person's next Play goes on. */
    private fun rests() {
        val waited = preparing && now.ad && now.id == id && left <= 1_000
        ends("page rested")
        starting?.cancel(); pausing?.cancel()
        rested = true
        if (waited) problem = AD
        if (now.playing) now = now.copy(time = now.time(), state = "paused")
        if (problem.isEmpty() && (now.id != id || now.busy)) problem = LATE
    }
    /** Why nothing is heard although the time of the press is over. */
    private fun tardy() = if (id.isEmpty()) "none" else if (now.id != id) LATE else if (now.ad) AD else if (now.state == "failed") "" else LATE
    /** Nothing new started. What [ran] before goes on once the page says so under the new name, and otherwise it stops. */
    private fun keeps(ran: Boolean) {
        start = null
        previewed = -1
        if (!ran) return ends()
        val mine = turn
        desk.scope.launch {
            delay(3_000)
            if (turn != mine || !fresh) return@launch
            if (released && now.playing && now.request == request) settled() else { ends(); hush() }
        }
    }

    /** The browser's sound for the page that plays. Nothing else in the applet asks for it. It outlives the account's things, so silence is still asked for after those are closed. */
    internal val audio = Audio(desk.app.scope, { muted -> try { live.session.setAudioMuted(PLAYER, muted) } catch (_: ClientFailure) { false } }) {
        // The browser did not confirm that it took the sound away. It is asked again, and a page that still may have sound is ended.
        if (runs) halt(MUTE)
        endless()
    }
    private suspend fun endless() { while (mountedState && !audio.quiet && !drop()) { delay(1_000); if (audio.silent()) break } }
    /** From a press until the browser confirms silence. All that time a button that stops it is on the screen. */
    val sounding by derivedStateOf { audio.may || preparing || runs && !(now.id == id && now.state == "ended") }
    /** Nothing asks for sound any more, and the browser has not confirmed yet that there is none. */
    val hushing by derivedStateOf { audio.may && !runs }
    /** The controls over the picture have a button on the screen now that stops what plays. */
    internal var stops by mutableStateOf(false)
    /** YouTube's ad has the picture, with buttons of its own in it. */
    val advert by derivedStateOf { now.ad && now.id == id && id.isNotEmpty() && !picture }
    /** What the button does that is there while [sounding]. */
    fun stop() {
        if (runs) return pause()
        if (audio.may) desk.app.scope.launch {
            // With the account closed already nothing else in the session is needed any more.
            if (!audio.silent() && !drop() && desk.app.retiring === this@Player) live.session.close()
        }
    }
    /** Whether [of] may have sound at this very moment: everything about it is as it was, and the page said so just now. */
    private fun lasts(of: Piece?) = of != null && voice == of && of.turn == turn && of.proof != null && of.proof == proof && of.away == away && !asleep && (runs || away) &&
        desk.app.foreground && SystemClock.elapsedRealtime() - voiceAt < NEWS && (released || away || left > 0)
    /**
     * The browser itself keeps the page that plays silent, except while the page says that it plays what the live press
     * was for. So a page that does not answer any more has no sound either. [of] is what the sound is for.
     */
    private fun aloud(of: Piece?) {
        voice = of
        if (of == null) return audio.silence()
        // The browser may still be busy with the silence before. The next word of the page tries again.
        audio.release({ lasts(voice) }, { released = true }, { if (voice?.turn == turn) halt(SOUND) })
        if (listening?.isActive != true) listening = desk.scope.launch { listen() }
    }
    private var listening: Job? = null
    /** When the page last said something that this app took for the press that counts. */
    private var attested = 0L
    /** A page that has sound says every second that it still plays. One that stops saying so loses its sound, and then the video. What it says about anything else does not count. */
    private suspend fun listen() {
        while (runs || away) {
            delay(500)
            // What still loads says nothing for a while, and has a time of its own.
            if (preparing) loadedAt = SystemClock.elapsedRealtime()
            // A video that is over has no sound to lose, and its page has little to say while the next one is counted down to.
            if (still >= HUSHED) { if (countdown == null) broken = "page silent"; aloud(null) }
            if (lapsed && !away) return halt(FAR)
        }
    }
    /** When something was last seen loading. */
    private var loadedAt = 0L
    private val still get() = SystemClock.elapsedRealtime() - maxOf(attested, loadedAt)
    /** The page has said nothing that counts for so long that nobody can tell what it does. */
    private val lapsed get() = still >= HUNG

    private val calling get() = desk.app.activity.getSystemService(android.media.AudioManager::class.java)?.let { it.mode != android.media.AudioManager.MODE_NORMAL } == true
    /** The person pressed Play although a call was going on. That counts until the call is over. */
    private var talks = false
    /** Whether a start may be asked for now. When it may not, it is over and says why. */
    private suspend fun may(mine: Int): Boolean {
        if (!calling) talks = false else if (!talks) { halt(CALL); return false }
        val done = audio.silent()
        if (turn != mine) return false
        if (!done) halt(MUTE)
        return done
    }

    /** Pauses for something that comes between. */
    internal fun yields() { if (runs) pause() }
    /**
     * Stops for a window of Android, which has no button for that. It ends once the browser confirms the silence, or the
     * page that played is gone. Whoever waits for this may give up. The page is still ended then, unless something starts.
     */
    internal suspend fun settle() {
        if (runs || preparing || starting?.isActive == true) pause()
        val mine = turn
        if (!audio.quiet && withTimeoutOrNull(3_000) { audio.silent() } != true) desk.scope.launch { if (turn == mine && !audio.quiet) drop() }.join()
    }
    val queue = mutableStateListOf<Video>()
    /** Videos the person has put before the open one in the queue. They have had their turn, unless the queue goes round. */
    val above = mutableStateListOf<Video>()
    private val previous = mutableStateListOf<Video>()
    var repeatVideo by mutableStateOf(false)
    var repeatQueue by mutableStateOf(false)
    val hasPrevious by derivedStateOf { previous.isNotEmpty() || (inOrder()?.second ?: -1) > 0 }

    fun previous() {
        fun before() = previous.lastOrNull() ?: inOrder()?.let { (items, at) -> items.getOrNull(at - 1) }
        val item = before()
        if (item == null) return seek(0.0)
        if (!free) return
        consent(item.id, { free && !asleep && !picture && before().same(item) }) {
            if (previous.lastOrNull() === item) previous.removeAt(previous.lastIndex)
            seed?.takeIf { it.id == id }?.let {
                if (repeatQueue && queue.lastOrNull() == item) queue.removeAt(queue.lastIndex)
                queue.add(0, it)
            }
            follow(item)
        }
    }

    /** "Play all" started the list that plays, and nothing has come between since. Any stop ends that, and then each video needs its own Play. */
    private var listed by mutableStateOf(false)
    /** What may start by itself after this. That is the rest of such a list, or anything while Autoplay is on. */
    private fun onward(): Video? = if (repeatVideo) null else if (desk.prefs.autoplay) next() else if (listed) waiting() else null

    /** [still] says whether these are the videos of the list on the screen, after the person was asked. */
    fun startList(first: Video, rest: List<Video>, still: () -> Boolean = { true }) = consent(first.id, still) {
        previous.clear()
        repeatVideo = false
        clearQueue()
        queue.addAll(rest)
        play(first)
        listed = runs && id == first.id
    }

    fun editQueue(edit: MutableList<Video>.() -> Unit) {
        queue.edit()
        checkRepeat()
    }

    private fun checkRepeat() {
        if (queue.isEmpty() || stage == Stage.HIDDEN && queue.size < 2) repeatQueue = false
    }

    fun clearQueue() { above.clear(); editQueue { clear() } }

    /** Puts [before] and [after] around the open video. A queue that goes round has no beginning, so there [before] comes last. */
    fun arrange(before: List<Video>, after: List<Video>) {
        above.clear()
        if (!repeatQueue) above.addAll(before)
        editQueue { clear(); addAll(if (repeatQueue) after + before else after) }
    }
    /** Lets the queue go round, or end. */
    fun goRound(on: Boolean) { repeatQueue = on; if (on) arrange(above.toList(), queue.toList()) }
    /** Takes the open video out of the queue. The next one takes its place and waits for Play. Without one the video closes. */
    fun leaveOut() {
        val item = queue.firstOrNull()
        if (item == null || stage == Stage.SHORTS || stage == Stage.HIDDEN) return close()
        editQueue { removeAt(0) }
        ends()
        starting?.cancel(); sizes++; pending = null
        hush()
        if (sleep == -1L) sleepIn(0)
        repeatVideo = false; clip = null; declined = ""; over = ""; resume = null; given = false; dressedFor = ""
        id = item.id; path = path(item); seed = item
        thread = null; panel = Panel.NONE
        laid = id
        problem = PAUSED
    }
    /** The video that took the place of a removed one and has not been asked for yet. */
    private var laid = ""

    /** The playlist whose rest waits in the queue in a new order. Its own order does not count again until something is chosen anew. */
    private var shuffled by mutableStateOf("")
    /** Plays what is left of the open playlist in a new order. What a new order has already played stays out. */
    fun shuffleRest() {
        val list = activeList?.optString("id") ?: return
        val (items, at) = ofList() ?: return
        editQueue {
            val rest = if (shuffled == list) filter { it.set == list } else items.drop(at + 1)
            removeAll { it.set == list }
            addAll(rest.shuffled())
        }
        shuffled = list
    }
    /** The open playlist, while it plays in the order it has. */
    private fun inOrder() = ofList().takeIf { shuffled.isEmpty() || shuffled != playlistId(path) }

    /** Whether what the account left to play may start now. Before anything plays, the page that plays has nothing to prove. */
    private val free get() = if (stage == Stage.HIDDEN) known else desk.following
    /** Whether it is proven right now whose the main page is. Nothing starts without it. */
    private val known get() = live.guest || desk.proven
    /** The page that plays has proven once that it is this account's, so it does not need the time of a first start any more. */
    private var established = false
    /** The proofs both pages give now, or null when one of them gives none. For a guest too the page that plays has to say whose it is. A start is only for the proof it was sent under. */
    private val proof: Any? get() = live.playing.now?.takeIf { known && it.owner == desk.owner && desk.me.isNotEmpty() }?.let { it.turn to if (live.guest) 0 else live.main.now?.turn }
    private val ready get() = proof != null

    /** Plays what waits at [at], and with [only] nothing but that video. What was open stays within reach, unless [keep] is false. */
    fun advance(at: Int = 0, keep: Boolean = true, only: Video? = null) {
        val waiting = queue.getOrNull(at)
        val item = if (asleep || picture || !free) null else (waiting ?: next()).takeIf { only == null || it.same(only) }
        if (item == null) { if (countdown != null) stay("nothing to start"); return }
        val from = id
        val left = countdown
        fun same() = if (waiting != null) queue.getOrNull(at) === waiting else queue.isEmpty() && next().same(item)
        // The time stands still while the person is asked.
        if (asks && item.id != from) if (left != null) { uncounts("mobile data asked"); counting?.cancel() } else if (now.id == from && now.state == "ended") stay()
        val mine = turn
        fun holds() = turn == mine && id == from && !asleep && !picture && free && same()
        consent(item.id, ::holds, { refused ->
            // A no is about this whole video. Nothing asks again when it ends, and nothing follows by itself.
            if (refused && id == from) declined = from
            if (id == from && turn == mine && (left != null || now.state == "ended")) stay("mobile data refused")
        }) {
            if (!holds()) return@consent stay("changed while asked")
            val current = seed?.takeIf { keep && it.id == id }
            if (current != null) {
                previous.add(current)
                if (previous.size > 50) previous.removeAt(0)
            }
            queue.consumeThrough(at, current, repeatQueue)
            follow(item)
            // On the first press the chosen row counts as current only after follow.
            checkRepeat()
        }
    }
    /** Seconds until the next video starts by itself, or null. */
    var countdown by mutableStateOf<Int?>(null)
        private set
    /** The video that the countdown is about. Another one starts the time anew. */
    var proposed by mutableStateOf<Video?>(null)
        private set
    private fun Video?.same(other: Video?) = this?.key == other?.key && this?.id == other?.id && this?.set == other?.set
    /** When the sleep timer pauses the video, by this phone's clock. 0 is never, -1 the end of the video and -2 the end of the list. */
    var sleep by mutableLongStateOf(0)
        private set
    /** The minutes that were chosen for it. */
    var sleepFor by mutableIntStateOf(0)
        private set
    private var sleeping: Job? = null
    private var counting: Job? = null
    private var starting: Job? = null
    /** Tells the page to pause until it has, since a page that still loads does not hear it. */
    private var pausing: Job? = null
    /** The app is out of sight, so nothing may start. */
    private var asleep = false
    private var mounting: Deferred<Boolean>? = null
    private var mountedState by mutableStateOf(false)
    private var dressedFor = ""
    /** The video that the small window was opened for. It plays nothing else. */
    private var framed = ""
    /** Whether YouTube lets this video go on in a small window, and the person wants that. */
    private val permitted by derivedStateOf { desk.prefs.picture && !away && !live.website && stage == Stage.WATCH && now.id == id && !now.live && now.floats }
    /** The video after which the person did not want another one on mobile data. */
    private var declined = ""
    /** The video after which nothing more should play. */
    private var over = ""

    /** The Short that was swiped away, until the website shows another. */
    var gone by mutableStateOf("")
        private set

    /** Leaving the app keeps the video in a small window. The website in front needs none, and YouTube pauses any other video there, which would leave a still picture. */
    val floats by derivedStateOf { permitted && now.playing }

    /** Each swipe waits anew, since it takes the last one's message away. */
    private var swipes by mutableIntStateOf(0)

    /** The page that plays is gone, as when it was loaded again without a connection. What it said last is not true any more. */
    private var cut by mutableStateOf(false)
    private var heardAt = 0L

    /** Where a video goes on once it plays again, by its id. It outlives every retry that fails. */
    private var resume: Pair<String, Double>? = null
    /** The person chose that time when they opened the video. */
    private var chosen = false

    /** The picture belongs to the video that was asked for. */
    val shown by derivedStateOf { !cut && now.id == id && gone != id && id.isNotEmpty() && now.state != "opening" && (now.state != "idle" && (now.width > 0 || now.state != "buffering") || now.ad) }
    /**
     * Nobody has proven at this moment that this account may see what plays. The picture can say more than the title, so it
     * is covered, in the small window too. No page says for sure that a video is public, so this holds for every video in
     * a browser that somebody is signed in to. A guest has no account to hide, so nothing is covered then.
     */
    val veiled by derivedStateOf { stage != Stage.HIDDEN && !away && !desk.following }
    /** Whether the still picture of the video may show, also the one that was tapped. It says as much as the video, so it needs the same proof. */
    val pictured get() = desk.following
    /** What the video is called and who made it. It may be one that only this account can see, so without the account it has no name. */
    val title by derivedStateOf { if (!desk.following) "" else if (now.id == id && now.title.isNotEmpty()) now.title else seed?.title.orEmpty() }
    val by by derivedStateOf { if (!desk.following) "" else if (now.id == id && now.by.isNotEmpty()) now.by else seed?.by?.name.orEmpty() }
    val tall by derivedStateOf { now.id == id && now.height > now.width && now.width > 0 }
    val about get() = desk.around.info("watch:$id")
    /** The website neither plays this video nor says anything about it. There is nothing to show then, so one page says so in place of both. */
    val absent by derivedStateOf { !picture && !preparing && problem.isEmpty() && now.id == id && now.state == "failed" && about.value == null }
    val untold get() = stage == Stage.WATCH && absent
    val chapters get() = if (desk.following) about.value?.optJSONArray("chapters").objects() else emptyList()

    init {
        desk.scope.launch {
            snapshotFlow { when { !mountedState || stage == Stage.HIDDEN || live.website -> PagePlace.COVERED; given && now.ad && now.playing && now.id == id && folded.value == 0f && !veiled -> PagePlace.TOUCH; else -> PagePlace.PICTURE } }
                .collect { place -> if (mountedState) try { live.session.place(PLAYER, place) } catch (_: ClientFailure) { } }
        }
        desk.scope.launch {
            // Removing Watch controls can lower the captions. Wait for the mini player to
            // settle before asking the browser to lay them out. Never delay sound or ad controls.
            snapshotFlow {
                if (mountedState && stage != Stage.SHORTS && (stage != Stage.MINI || browsing || advert))
                    Triple(share(), raised, zoom()) else null
            }.filterNotNull().distinctUntilChanged().collect {
                val asked = fitted
                fitted = false
                val video = id
                took(video, dress(it.first), if (asked) "change how the picture fits" else "")
            }
        }
    }

    init {
        desk.scope.launch {
            snapshotFlow { picture }.collectLatest { small ->
                if (!small) return@collectLatest
                framed = id
                uncounts("small window"); counting?.cancel(); countdown = null
                snapshotFlow { id == framed && permitted }.collect { if (!it) pause() }
            }
        }
    }

    /** A page that is there proves whose it is and tells what it plays, so without both for a while it is gone. */
    init {
        desk.scope.launch {
            // A hidden or unmounted player can remain unproven indefinitely. Wait for a change without polling.
            val visible = snapshotFlow { mountedState && stage != Stage.HIDDEN && !away && desk.app.foreground && !live.website }
            combine(live.playing.held, visible) { held, watching -> watching && held?.owner != desk.owner }.collectLatest { missing ->
                cut = false
                var turns = 0
                while (missing) {
                    delay(250)
                    turns = if (starting?.isActive != true && SystemClock.elapsedRealtime() - heardAt > 1_500) turns + 1 else 0
                    cut = turns >= 4
                    if (turns >= 16 && problem.isEmpty()) if (preparing) halt(FAR) else problem = FAR
                }
            }
        }
    }

    /** YouTube's player does not always go on by itself after the connection was lost. */
    init {
        desk.scope.launch {
            snapshotFlow { (desk.app.foreground && stage != Stage.HIDDEN && !away && !live.website && runs && !preparing && now.id == id && now.busy && !now.ad) to swipes }.collectLatest { (stuck) ->
                var waited = 0
                while (stuck) {
                    delay(250)
                    waited = if (asleep) 0 else waited + 1
                    // A start that still runs gives its own message, or ends while the video still loads.
                    if (waited >= 60 && starting?.isActive != true && problem.isEmpty()) { problem = LATE; break }
                }
            }
        }
    }

    /** The picture's share of the page that plays, which is as large as the window. */
    private fun share(): Double = desk.app.stand().frame.let { frame ->
        if (frame.height == 0) 1.0 else (Stand.place(this, frame).height.toDouble() / Stand.page(this, frame)).coerceIn(.05, 1.0)
    }
    /** How far the picture grows to fill the window. Ads and captions keep their size. */
    private fun zoom(): Double {
        val frame = desk.app.stand().frame
        if (!crop || !Stand.filling(this, frame) || frame.height == 0) return 1.0
        val shape = if (now.width > 0 && now.height > 0) now.width.toDouble() / now.height else 16.0 / 9
        val by = frame.width.toDouble() / frame.height / shape
        return by.coerceAtLeast(1 / by).coerceIn(1.0, 3.0)
    }
    /** The person chose how the picture fits, and the page has not been told yet. */
    private var fitted = false
    /** Fills the screen with the picture, or shows all of it. */
    fun fit(fill: Boolean) { val was = zoom(); crop = fill; if (zoom() != was) fitted = true }
    private suspend fun dress(share: Double) = desk.around.tell("dress", args("on" to true, "part" to share, "up" to raised, "zoom" to zoom()))

    /** Loads the page that plays, so that the first video starts sooner. */
    suspend fun prepare(): Boolean {
        if (mountedState) return true
        // Start in the desk scope so a second tap can cancel the first request without
        // cancelling the shared browser mount or losing its playback subscriptions.
        val job = mounting ?: desk.scope.async {
            try {
                desk.app.stand().holdPlayer(live)
                // A page that was just put there has its sound. It is taken away before anything can play.
                audio.mounted(); audio.silent()
                mountedState = true
                following = desk.scope.launch {
                    launch { live.session.follow(PLAYER, "playback", ::heard) }
                    launch { live.session.follow(PLAYER, "choices") { choices = choices(it) } }
                }
                live.playing.lost()
                true
            } catch (_: ClientFailure) { false }
        }.also { mounting = it }
        return job.await().also { if (mounting === job) mounting = null }
    }

    private var following: Job? = null
    /**
     * Ends the page that plays, together with its browser view. It did not stop, could not be replaced, and nothing says
     * that it is silent. The next start puts a new one there.
     */
    private suspend fun drop(): Boolean {
        if (!mountedState) return true
        // The browser does not end a page that is in front.
        if (away) try { live.session.showWebsite(PLAYER, false) } catch (_: ClientFailure) { }
        val gone = try { live.session.place(PLAYER, PagePlace.COVERED); live.session.unmount(PLAYER) } catch (_: ClientFailure) { false }
        if (!gone) return false
        mountedState = false
        following?.cancel()
        audio.gone(); established = false
        if (desk.app.live === live) desk.app.stand().dropPlayer()
        now = Now()
        return true
    }

    private fun idIn(path: String) = Regex("[?&]v=([\\w-]{11})").find(path)?.groupValues?.get(1).orEmpty()
    /** Opens what the person chose. */
    fun open(path: String, video: Video? = null, from: Double? = null, tapped: Tapped? = null) = consent(idIn(path)) { shuffled = ""; listed = false; bring(path, video, from, tapped) }

    private fun bring(path: String, video: Video?, from: Double? = null, tapped: Tapped? = null) {
        if (asleep) return
        val next = idIn(path).ifEmpty { return }
        if (desk.tab == Tab.SHORTS) desk.show(desk.returnTab)
        // A time that was chosen for an earlier opening does not count for this one.
        if (chosen) resume = null
        begin(next, path, video)
        if (commentLink != null) {
            thread = null
            panel = Panel.COMMENTS
        }
        chosen = from != null
        if (from != null) resume = next to from
        val before = stage
        crop = false
        stage = Stage.WATCH
        parted()
        origin = tapped.takeIf { before == Stage.HIDDEN && !desk.still }
        desk.scope.launch {
            dropped.snapTo(0f)
            if (before == Stage.HIDDEN) folded.snapTo(1f)
            if (origin != null) folded.animateTo(0f, Motion.page()) else settle(0f)
            origin = null
        }
    }

    private fun path(video: Video) = video.path + if (video.set.isNotEmpty()) "&list=${video.set}" else ""
    fun play(video: Video, tapped: Tapped? = null) = open(path(video), video, tapped = tapped)
    /** Goes on with another video without opening the player, so a person who browses is not interrupted. */
    private fun follow(video: Video) { if (stage == Stage.MINI) begin(video.id, path(video), video) else bring(path(video), video) }

    /** An empty [next] asks for a Short of YouTube's own choice. [renew] loads the page that plays anew first. */
    private fun begin(next: String, path: String, video: Video?, force: Boolean = false, since: Long = SystemClock.elapsedRealtime()) {
        begins(since)
        // The website shows a Short in another page than the same video opened from a list.
        val same = next.isNotEmpty() && next == id && now.id == next && path.startsWith("/shorts/") == this.path.startsWith("/shorts/") &&
            playlistId(path) == playlistId(this.path)
        val lost = cut || problem == FAR
        val anew = lost || problem == LATE || problem == "none"
        // The clock of a page that is gone has stopped.
        val at = if (next == id && now.id == next && !now.live && !now.ad && now.state != "ended" && !path.startsWith("/shorts/")) if (cut) now.time else now.time() else 0.0
        if (anew && at > 5) resume = next to at else if (resume?.first != next) resume = null
        if (next != id) {
            repeatVideo = false; clip = null; declined = ""; met = ""
            // The end of the video was the end of that one.
            if (sleep == -1L) sleepIn(0)
        }
        laid = ""
        this.path = path
        commentLink = linkedComment(path, next)?.let { CommentLink(next, it) }
        seed = video ?: seed?.takeIf { it.id == next }
        problem = ""
        if (same && !force && !anew && now.state != "ended" && now.state != "failed") return go()
        id = next
        over = ""
        thread = null
        panel = Panel.NONE
        dressedFor = ""
        if (anew) now = Now()
        val mine = turn
        starting = desk.scope.launch {
            if (!prepare()) {
                if (turn == mine) halt("Could not open the video player")
                return@launch
            }
            val began = SystemClock.elapsedRealtime()
            var loaded = 0L
            var missing = 0L
            // When the page last agreed, how often it did, and under which proof.
            var agreed = 0L
            var times = 0
            var under: Any? = null
            // A page that refused or did not answer has a moment before it is asked again.
            var wait = 0L
            suspend fun ask(again: Boolean) = desk.around.tell("open", named(id, "path" to this@Player.path, "again" to again))?.optBoolean("done") == true
            while (left > 0) {
                if (turn != mine) return@launch
                val clock = SystemClock.elapsedRealtime()
                // Without the account nothing is asked for. A page that only moved proves itself again at once. After that the start is given up.
                if (!known) {
                    if (missing == 0L) missing = clock
                    if (clock - missing > if (times > 0) 2_000 else 10_000) return@launch halt()
                    delay(100)
                    continue
                }
                missing = 0
                // A page that is gone hears nothing, so the app loads one without a video. The video is asked for once that page has proven itself.
                val held = live.playing.now
                val silent = held == null && clock - heardAt > 2_500
                val due = if (loaded == 0L && times == 0) lost || silent && (anew || established && clock - began > 8_000)
                    else silent && clock - maxOf(loaded, agreed) > 15_000
                if (due && (held == null || held.owner == desk.owner)) {
                    loaded = clock
                    under = null
                    load()
                    continue
                }
                val proof = proof
                if (proof == null) { delay(100); continue }
                // What the page said before it was asked can still be about an earlier Short.
                if (id.isEmpty() && agreed > 0 && now.short && now.id.isNotEmpty() && now.at >= agreed && now.request == request) { id = now.id; this@Player.path = "/shorts/$id" }
                if (proof != under) {
                    // A page that loses its proof each time it is asked does not get better by asking.
                    if (times >= TIMES) return@launch halt(if (wait > 0) LATE else UNPROVEN)
                    if (clock < wait) { delay(100); continue }
                    if (stage != Stage.SHORTS) dress(share())
                    if (turn != mine) return@launch
                    if (!may(mine)) return@launch
                    if (this@Player.proof != proof) continue
                    pausing?.cancel()
                    times++
                    val one = Start(mine, proof, times, true) { ask(false) }
                    start = one
                    val said = ask(agreed == 0L && anew && !lost)
                    // It can have been handed over, or ended, before the page's answer arrived.
                    if (turn != mine || start !== one) return@launch
                    agreed = SystemClock.elapsedRealtime()
                    if (said) { under = proof; wait = 0 } else wait = agreed + times * 1_000L
                } else if (shown && now.request == request) {
                    if (now.playing) { start?.let { desk.scope.launch { pursue(it) } }; return@launch }
                    if (now.state == "ended") return@launch ends()
                    if (now.state == "failed") return@launch halt("")
                    // It is there and does not play. That can be YouTube's own wish, and the person has a button.
                    if (clock - agreed > 8_000 && !now.busy) return@launch halt("")
                }
                delay(200)
            }
            if (turn == mine) halt(if (id.isEmpty()) "none" else LATE)
        }
    }

    /**
     * Stays with a start until it has landed. Under a new proof, or without a yes, it is asked for again, [TIMES] in all.
     * What has not landed when the time of the press is over is given up, so that no later proof finds it.
     */
    private suspend fun pursue(one: Start) {
        if (turn != one.turn) return
        start = one
        while (turn == one.turn && start === one) {
            val held = proof
            if (held != null && (held != one.proof || !one.agreed)) {
                if (one.times >= TIMES) return halt(if (one.agreed) UNPROVEN else LATE)
                if (!may(one.turn) || start !== one) return
                one.times++
                one.proof = held
                one.agreed = false
                pausing?.cancel()
                val said = one.again()
                if (turn != one.turn || start !== one) return
                if (said) one.agreed = true else delay(one.times * 1_000L)
            } else delay(200)
            if (turn == one.turn && start === one && left <= 0)
                return if (released && now.playing && now.id == id) settled() else halt(if (now.busy || now.playing) LATE else "")
        }
    }

    fun again() {
        // Nobody has agreed yet to play this one on mobile data.
        if (laid.isNotEmpty() && laid == id) return consent(still = { laid == id }) { laid = ""; again() }
        talks = talks || problem == CALL; begin(id, path, seed, true)
    }
    /** Loads the page that plays once more, since it did not say whose it is. That is no Play, so the video waits for one. */
    fun reprove() {
        if (path.isEmpty() || !mountedState) return
        ends("page loads again")
        starting?.cancel()
        val mine = turn
        reproving?.cancel()
        reproving = desk.scope.launch {
            // The other page has to say first whose the browser is.
            if (withTimeoutOrNull(10_000) { snapshotFlow { known }.first { it } } == null || turn != mine) return@launch
            empty(mine)
        }
    }
    /** Puts a page without a video in the place of the one that plays. Play opens the video again, where it was. */
    private suspend fun empty(mine: Int): Boolean {
        val at = if (now.id == id && !now.live && !now.ad && now.state != "ended") now.time() else 0.0
        if (at > 5) resume = id to at
        val there = load()
        if (turn == mine && stage != Stage.HIDDEN) { now = Now(); if (problem.isEmpty() || problem == UNPROVEN) problem = PAUSED }
        return there
    }
    private var reproving: Job? = null

    /** The page that plays, at an address without a video, so that nothing can play before it is proven whose it is. The address says which page it is, since one that never loaded has not kept that. */
    private suspend fun load(): Boolean {
        val mine = turn
        val there = try { live.session.loadPath(PLAYER, "/feed/library?$ROLE") } catch (_: ClientFailure) { false }
        // A later start asks by itself, and must not lose the proof it has meanwhile.
        if (turn == mine) live.playing.lost()
        return there
    }

    private fun tell(control: String, vararg pairs: Pair<String, Any?>) { desk.scope.launch { desk.around.tell(control, args(*pairs)) } }

    /**
     * Whether the page did what it was asked for [video]. When it did not and that video is still open, it is said once
     * [what] was asked. That is empty when the person did not ask. Without an answer nobody knows whether it was done, so
     * that is what is said then. Nothing is asked again.
     */
    private fun took(video: String, answer: JSONObject?, what: String): Boolean {
        if (answer?.optBoolean("done") == true) return true
        missed(video, answer == null, what)
        return false
    }
    private fun missed(video: String, lost: Boolean, what: String) {
        if (what.isNotEmpty() && desk.app.desk === desk && id == video) desk.app.tell(if (lost) "YouTube was asked to $what, but that couldn't be confirmed" else "YouTube did not $what", open = true)
    }

    /** Waits until it is proven whose pages are open, and nothing happens meanwhile. False when that takes too long or something else came first. */
    private suspend fun steady(mine: Int, starts: Boolean = true): Boolean {
        val began = SystemClock.elapsedRealtime()
        var missing = 0L
        while (turn == mine && stage != Stage.HIDDEN && !ready) {
            val clock = SystemClock.elapsedRealtime()
            if (known) missing = 0 else if (missing == 0L) missing = clock
            if (missing > 0 && clock - missing > 2_000 || clock - began > 10_000) { if (starts) halt(); return false }
            delay(100)
        }
        return turn == mine && stage != Stage.HIDDEN
    }
    /** Starts something in the page, now or as soon as it is proven. When the proof ends before it runs, the same is asked for once more under the next one. */
    private fun begun(what: suspend () -> Boolean) {
        val mine = turn
        desk.scope.launch { if (steady(mine)) pursue(Start(mine, proof, again = what)) }
    }
    /** Plays the open video, from a time if there is one. A page that has another one by now opens it. */
    private fun go(from: Double? = null) {
        val video = id
        val mine = turn
        begun {
            val said = desk.around.tell("play", if (from == null) named(video) else named(video, "from" to from))
            // The answer can belong to a press that is over by now.
            if (turn != mine) return@begun true
            // Somebody paused it in the page, so it stays paused.
            if (said?.optBoolean("rested") == true) rests()
            else if (said?.optBoolean("done") == false) begin(id, path, seed, true, pressedAt)
            said != null
        }
    }
    private var doubt = ""
    /** Leaves a word in the phone's log when the page could not tell its pieces apart, so that somebody can see why there is no sound. It names no video. */
    private fun unsure(loaded: Int, why: String) {
        val next = if (why in DOUBTS || loaded > 1) "sound: ${loaded.coerceIn(0, 99)} loaded, ${why.takeIf { it in DOUBTS } ?: "certain"}" else ""
        if (next != doubt && next.isNotEmpty()) Log.i("applet", next)
        doubt = next
    }
    /** Gives a start up, here and in the page, and says [why] if there is something to say. The person can try again. */
    private fun halt(why: String = UNPROVEN) { ends(when (why) { FAR -> "page silent"; UNPROVEN -> "no proof"; else -> "given up" }); if (why.isNotEmpty()) problem = why; hush() }

    /** What the button does now. From the press until the first picture that is to cancel it. */
    val control by derivedStateOf { Control(when { preparing -> Act.CANCEL; now.id == id && now.playing || runs && now.busy -> Act.PAUSE; else -> Act.PLAY }, pressedAt, id) }
    /**
     * Does what [shown] said, whatever has happened since. Cancel ends its own press and no later one, also when the
     * picture has just come. Pause ends what plays of that video. Play starts nothing that is already on its way.
     */
    fun act(shown: Control) { when (shown.press) {
        Act.CANCEL -> if (shown.since == pressedAt && runs) pause()
        Act.PAUSE -> if (shown.since == pressedAt || shown.video == id) pause()
        Act.PLAY -> if (shown.video == id) play()
    } }
    fun play() {
        if (preparing || asleep || picture && !(id == framed && permitted)) return
        if (id.isNotEmpty() && (now.id != id || problem == UNPROVEN || problem == LATE || problem == FAR)) return again()
        talks = talks || problem == CALL
        begins()
        over = ""
        problem = ""
        go(if (now.state == "ended") 0.0 else null)
    }
    fun pause() {
        if (stage == Stage.HIDDEN) return
        ends("paused")
        if (starting?.isActive == true) { starting?.cancel(); if (id.isEmpty() || now.id != id || now.state == "opening" || now.state == "idle") problem = STOPPED }
        hush()
    }
    /**
     * Tells the page to stop until nothing plays in it. The browser takes its sound away at once. A page that does not
     * answer soon is replaced by one without a video. With [waits] the same press is asked for again under a new proof.
     */
    private fun hush(waits: Boolean = false) {
        aloud(null)
        if (released) broken = "hushed"
        released = false
        if (now.playing) now = now.copy(time = now.time(), state = "paused")
        pausing?.cancel()
        if (!mountedState) return
        val name = request
        val mine = turn
        pausing = desk.scope.launch {
            suspend fun quiet() = withTimeoutOrNull(3_000) {
                while (desk.around.tell("pause", args("request" to name, "order" to order(), "waits" to waits))?.optBoolean("done") != true) delay(250)
                true
            } == true
            if (quiet() || waits) return@launch
            // Without a connection the empty page does not come either. It is tried until something else is asked for.
            while (turn == mine && !empty(mine)) { if (!audio.quiet && drop()) return@launch; delay(5_000); if (quiet()) return@launch }
        }
    }
    fun seek(to: Double) {
        // From its end a video goes on by itself.
        val starts = now.state == "ended"
        if (starts) begins()
        resume = null
        val at = if (now.live) to.coerceIn(now.start, now.end) else to.coerceIn(0.0, now.duration.coerceAtLeast(0.0))
        now = now.copy(time = at, at = SystemClock.elapsedRealtime())
        if (starts) return go(at)
        val mine = turn
        val video = id
        desk.scope.launch { if (steady(mine, false)) took(video, desk.around.tell("seek", args("to" to at, "id" to video, "owner" to desk.me)), "go to that place in the video") }
    }

    /** Plays from [to], as the person asks who picks a place in the video. */
    fun playFrom(to: Double) {
        if (now.ad || now.id != id) return
        if (now.playing || preparing || now.state == "ended" || problem.isNotEmpty() || asleep || picture) return seek(to)
        begins()
        over = ""
        resume = null
        now = now.copy(time = to, at = SystemClock.elapsedRealtime())
        go(to)
    }

    internal var clip by mutableStateOf<Clip?>(null)
        private set

    internal fun preview(selection: Clip) {
        if (!desk.app.foreground || asleep || away || live.website || desk.app.desk !== desk || stage != Stage.WATCH ||
            now.ad || now.live || now.id != selection.id || id != selection.id || starting?.isActive == true) {
            desk.app.tell("Wait for this video to be ready", open = true)
            return
        }
        val ran = now.playing
        begins()
        resume = null
        val started = turn
        previewed = started
        begun {
            if (turn != started || id != selection.id || asleep || away || live.website || stage != Stage.WATCH ||
                !desk.app.foreground || desk.app.desk !== desk) return@begun true
            val result = desk.around.tell("preview", named(selection.id, "start" to selection.start, "end" to selection.end))
            if (desk.app.desk !== desk || id != selection.id || turn != started) return@begun true
            if (result == null) return@begun false
            if (result.optBoolean("done")) {
                clip = selection
                desk.app.tell("Preview without sound · ${selection.title}")
            } else {
                // What was open stays as it was.
                keeps(ran)
                desk.app.tell("Couldn’t start this preview", open = true)
            }
            true
        }
    }

    fun step(seconds: Int) = seek(now.time() + seconds)
    /** Changes something about the open video. The page does it only for that video and for this account. */
    private fun change(control: String, vararg more: Pair<String, Any?>, what: String = "", then: (Boolean) -> Unit = {}) {
        val video = id
        desk.scope.launch { then(took(video, desk.around.tell(control, args("id" to video, "owner" to desk.me, *more)), what)) }
    }
    fun edge() { val mine = turn; val video = id; desk.scope.launch { if (steady(mine, false)) took(video, desk.around.tell("head", args("id" to video, "owner" to desk.me)), "go to live") } }
    /** The speeds that were asked for so far, and the newest of them that the page took. */
    private var speeds = 0
    private var taken = 0
    /** When the page said what [now] holds, by the clock both sides share. */
    private var wordAt = 0L
    /**
     * Only a speed that the page took is saved. Answers can come in another order, and the newest speed that was taken
     * stays then. Only the last one that was asked for says that it failed. When its answer is lost, what the player says
     * after that counts too. With [keep] off it only lasts as long as a finger is down.
     */
    fun rate(to: Double, keep: Boolean = true, refused: () -> Unit = {}) {
        if (!keep) return change("rate", "to" to to)
        val mine = ++speeds
        val video = id
        val asked = System.currentTimeMillis()
        desk.scope.launch {
            val answer = desk.around.tell("rate", args("id" to video, "owner" to desk.me, "to" to to))
            val done = if (answer != null) answer.optBoolean("done") else withTimeoutOrNull(3_000) {
                while (wordAt <= asked || now.id != video || now.rate != to) { if (mine != speeds || id != video) return@withTimeoutOrNull false; delay(100) }
                true
            } == true
            if (done) { if (mine > taken) { taken = mine; desk.prefs.rate = "$to" } }
            else if (mine == speeds) { missed(video, answer == null, "change the speed"); refused() }
        }
    }
    /** Turns the sound on that the person had turned off in YouTube's own player. */
    fun unmute() = change("unmute", what = "turn the sound on")
    /** The size that is asked for now, and the last one that the page took. Both are about the video [sizedFor] only. */
    private var pending by mutableStateOf<String?>(null)
    private var sized by mutableStateOf("")
    private var sizedFor by mutableStateOf("")
    val selectedQuality get() = if (sizedFor == id) pending ?: sized else ""
    /** The sizes that were asked for so far, and the newest of them that the page took. */
    private var sizes = 0
    private var sizeTaken = 0

    /** A size of the website, "" for its own choice, or a plan: "high" and "low" pick the size once this video tells which it has. What the page does not confirm is not shown as chosen, and is said when the person [asked]. An earlier choice can still be answered after a later one was asked for, so it is the newest one taken that stays. */
    fun quality(to: String, asked: Boolean = true) {
        val video = id
        if (sizedFor != video) { sizedFor = video; sized = "" }
        val mine = ++sizes
        pending = to
        desk.scope.launch {
            val plan = to == "high" || to == "low"
            if (plan) withTimeoutOrNull(6_000) { while (mine == sizes && (choices.id != video || choices.qualities.isEmpty())) delay(300) }
            if (mine != sizes) return@launch
            if (id != video) { pending = null; return@launch }
            val size = if (plan) planned(to, choices.qualities.filter { it.playable }.map { it.id }) else to
            val answer = desk.around.tell("quality", args("id" to video, "owner" to desk.me, "to" to size))
            val last = mine == sizes
            val done = took(video, answer, if (asked && last) "change the quality" else "")
            if (sizedFor != video) return@launch
            if (done && mine > sizeTaken) { sizeTaken = mine; sized = to }
            if (last) pending = null
        }
    }

    /** The website names its sizes from the best to the least. */
    private fun planned(plan: String, offered: List<String>): String {
        val order = QUALITIES.map { it.first }.filter(String::isNotEmpty)
        val sizes = order.filter { it in offered }
        val most = if (plan == "high") "hd1080" else "medium"
        return sizes.firstOrNull { order.indexOf(it) >= order.indexOf(most) } ?: sizes.lastOrNull() ?: if (plan == "low") "small" else ""
    }

    private fun mobile(): Boolean {
        val manager = desk.app.activity.getSystemService(android.net.ConnectivityManager::class.java)
        return manager?.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true
    }
    private fun preferredQuality() = when {
        !mobile() -> desk.prefs.quality
        desk.prefs.dataSaver && desk.prefs.saverQuality -> "low"
        else -> desk.prefs.mobileQuality
    }

    private var mobileAllowed = false
    private val asks get() = !mobileAllowed && desk.prefs.dataSaver && desk.prefs.saverAsks && mobile()
    /**
     * Everything that starts another video comes through here before it changes the tab, the queue or the player, so a
     * no leaves all of them as they are. A yes runs [go] and holds until the applet closes. [next] may be playing already.
     * The question is about this account as it was proven then, this page, this window, this open video and what [still]
     * says of the other one. When any of them changes, it goes away unanswered and gives no permission. [no] runs whenever
     * it ends without a yes, and hears whether the person said so. A yes counts only while this very question is open.
     */
    internal fun consent(next: String = "", still: () -> Boolean = { true }, no: (Boolean) -> Unit = {}, go: () -> Unit) {
        if (next.isNotEmpty() && next == id || !asks) return go()
        if (!known) { desk.app.tell("Wait for YouTube to verify this page and try again", open = true); return no(false) }
        val from = id
        val place = desk.place
        val main = live.main.now?.turn
        val page = live.playing.now?.turn
        val proofs = live.playing.turns
        fun window() = listOf(stage, picture, away, live.website, desk.app.foreground)
        val window = window()
        // The page that plays may prove itself for the first time meanwhile, but not once more. While it has proven nothing, the start waits until it has.
        fun proven() = live.guest || desk.proven && main != null && live.main.now?.turn == main &&
            live.playing.now.let { if (page != null) it?.turn == page else if (it == null) live.playing.turns == proofs else it.owner == desk.owner && it.turn == proofs + 1 }
        fun holds() = desk.app.desk === desk && !asleep && id == from && desk.place == place && window() == window && proven() && still()
        var over = false
        var said = false
        lateinit var ask: Sheets.Mobile
        ask = Sheets.Mobile {
            if (!over && desk.sheet === ask && holds()) { over = true; said = true; mobileAllowed = true; desk.sheet = null; go() }
        }
        desk.sheet = ask
        desk.scope.launch {
            snapshotFlow { desk.sheet === ask && holds() }.first { !it }
            over = true
            val refused = desk.sheet !== ask && !said && holds()
            if (desk.sheet === ask) desk.sheet = null
            if (!said) no(refused)
        }
    }
    fun audio(track: String) {
        val video = id
        desk.scope.launch {
            val answer = desk.around.tell("audioTrack", args("id" to video, "track" to track))
            if (answer?.optBoolean("done") != false) withTimeoutOrNull(5_000) {
                while (id == video && (choices.id != video || choices.active != track)) delay(200)
            }
            if (choices.id != video || choices.active != track) missed(video, answer == null, "select that audio track")
        }
    }
    private val styling = Mutex()
    private suspend fun draw(look: CaptionLook) = desk.around.tell("captionStyle", args("size" to look.size, "color" to look.colour, "back" to look.back, "font" to look.font, "edge" to look.edge))
    /** Changes how captions look. While a video is open it is saved once its page has taken it, one choice after the other. Otherwise the next video starts with it. */
    fun styleCaptions(change: (CaptionLook) -> CaptionLook) {
        desk.scope.launch {
            styling.withLock {
                val look = change(desk.prefs.captionLook)
                if (id.isNotEmpty() && stage != Stage.HIDDEN) {
                    val answer = draw(look)
                    // This is about no single video, so it is said whatever is open by then.
                    if (!took(id, answer, "change how captions look")) return@withLock
                }
                desk.prefs.captionLook = look
            }
        }
    }
    /** The next videos start the same way, once the page has taken it. */
    fun captions(id: String) = caption(id, "", true) {
        desk.prefs.captions = id.isNotEmpty()
        if (id.isNotEmpty()) desk.prefs.tongue = tongue(id)
    }
    /** The captions that were asked for so far, and the newest of them that the page took. */
    private var captionings = 0
    private var captionTaken = 0
    /** The video whose captions the person chose. Nothing changes those by itself. */
    private var captioned = ""
    /** Asks the page for these captions. What is chosen here changes, and [keep] runs, once the page has taken them. */
    private fun caption(track: String, into: String, said: Boolean, keep: () -> Unit = {}) {
        val video = id
        if (said) captioned = video else if (captioned == video) return
        val mine = ++captionings
        desk.scope.launch {
            val answer = desk.around.tell("captions", args("video" to video, "owner" to desk.me, "id" to track, "into" to into))
            if (!took(video, answer, if (!said || mine != captionings) "" else if (into.isEmpty()) "change the captions" else "translate the captions") || mine < captionTaken) return@launch
            captionTaken = mine
            keep()
            if (id == video && choices.id == video) choices = choices.of(track, into)
        }
    }
    /** For this video only, and only while captions are on. An empty [code] shows them as they were written. */
    fun translate(code: String) {
        val track = choices.takeIf { it.id == id }?.track.orEmpty()
        if (track.isEmpty() || code.isNotEmpty() && code !in choices.languages) return
        caption(track, code, true)
    }
    /** YouTube names captions `.en`, and `a.en` when it made them itself from what is said. */
    private fun tongue(id: String) = id.substringAfter('.').substringBefore('-').lowercase()
    /** The captions of this video, with those the person can likely read first: chosen before, the phone's languages, English, what is said. */
    val captions: List<Offer> get() {
        val phone = desk.app.activity.resources.configuration.locales.let { all -> List(all.size()) { all[it].language } }
        val wanted = (listOf(desk.prefs.tongue) + phone + "en").filter(String::isNotEmpty).distinct()
        return choices.tracks.sortedBy { track ->
            val at = wanted.indexOf(tongue(track.id))
            (if (at < 0) wanted.size else at) * 2 + if (track.id.startsWith("a.")) 1 else 0
        }
    }

    fun sleepIn(minutes: Int) {
        sleeping?.cancel()
        sleepFor = minutes
        sleep = if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60_000L else minutes.toLong()
        if (minutes > 0) sleeping = desk.scope.launch {
            delay(minutes * 60_000L)
            val video = id
            pause()
            sleep = 0; sleepFor = 0
            // The offer is about this video as the timer left it. After any other start or stop it does nothing.
            val mine = turn
            desk.app.tell("Paused by the sleep timer", "30 more min", open = true) { if (stage != Stage.HIDDEN && turn == mine && id == video && !asleep) { play(); sleepIn(30) } }
        }
    }

    /** The document that speaks, its last word, and the documents that are over. */
    private var speaker = ""
    private var speaking = 0.0
    private var spoken = 0L
    private val silent = mutableSetOf<String>()

    private suspend fun heard(it: JSONObject) {
        // What a document said before the next one began can come late, and so can its own earlier words.
        val document = it.optString("document")
        val word = it.optLong("word")
        if (document != speaker) {
            // The name starts with the time the document began. A clock that was set back must not shut a new one out.
            val began = document.substringBefore('-').toDoubleOrNull() ?: 0.0
            // It counts all the same once the document that spoke last has been silent for long.
            if (document in silent || began <= speaking && SystemClock.elapsedRealtime() - heardAt < 12_000) return
            silent += speaker; speaker = document; speaking = began
        } else if (word <= spoken) return
        spoken = word
        val before = now
        heardAt = SystemClock.elapsedRealtime()
        val named = it.optString("request")
        // Until the page has taken the new press it speaks about what was there before, also about its end.
        if (fresh && !away && named != request) return aloud(null)
        if (runs && !away && named != request) {
            // Another press than the one that plays is not what is open. It changes nothing.
            if (named.isNotEmpty()) return
            // The page forgot the press, as a page does that loaded again.
            ends("page forgot the press")
        }
        unsure(it.optInt("loaded"), it.optString("unsure"))
        // A word that waited for long says nothing about this moment.
        if (System.currentTimeMillis() - it.optLong("sentAt") in -3_000..3_000) attested = heardAt
        wordAt = it.optLong("sentAt")
        now = Now(it.optString("id").takeIf { _ -> !it.isNull("id") }.orEmpty(), it.optString("state"), it.optDouble("time", 0.0), it.optDouble("duration", 0.0), it.optDouble("buffered", 0.0), it.optBoolean("live"),
            it.optDouble("start", 0.0), it.optDouble("end", 0.0), it.optBoolean("head"), it.optBoolean("ad"), it.optDouble("rate", 1.0), it.optString("quality"), it.optBoolean("muted"),
            it.optInt("width"), it.optInt("height"), it.optString("title"), it.optString("by"), it.optString("error"), it.optBoolean("floats"),
            // How old the news is, by the clock both sides share.
            SystemClock.elapsedRealtime() - (System.currentTimeMillis() - it.optLong("sentAt", System.currentTimeMillis())).coerceIn(0, 3_000), it.optBoolean("short"),
            it.optJSONObject("broadcast")?.broadcast(), it.optString("request"), it.optString("strayed"), it.optBoolean("quiet"))
        val piece = Piece(turn, document, now.request, away, now.id, it.optString("media"), now.ad, proof)
        val moves = advances(it, piece)
        // A preview has no sound to wait for. Once its picture moves on the press has what it asked for.
        if (previewed == turn && preparing && ready && now.playing && now.id == id && now.request == request && it.optBoolean("silent")) released = true
        val sounds = previewed != turn && now.playing && moves && it.optBoolean("heard") && !now.ad && !asleep && ready && attested == heardAt && (away && now.request.isEmpty() || runs && now.id == id && now.request == request)
        // The time of the press counts up to the moment something is really heard.
        if (now.playing && preparing && !away && left <= 0) return halt(tardy())
        voiceAt = heardAt - (System.currentTimeMillis() - it.optLong("sentAt")).coerceAtLeast(0)
        aloud(piece.takeIf { sounds })
        // The website moves to another Short by itself. While a start waits, only the page that agreed to it can say where it led.
        if (stage == Stage.SHORTS && now.short && now.id.isNotEmpty() && now.id != id && starting?.isActive != true && (!fresh || now.request == request)) {
            id = now.id; path = "/shorts/$id"; seed = null; commentLink = null
            thread = null
            if (desk.sheet is Sheets.Captions || desk.sheet is Sheets.Speed || desk.sheet is Sheets.ShortDetails || desk.sheet is Sheets.ShortMenu || desk.sheet is Sheets.Talk ||
                desk.sheet is Sheets.CommentOptions || desk.sheet is Sheets.Draft || (desk.sheet as? Sheets.Option)?.commentsOf?.isNotEmpty() == true)
                desk.sheet = null
            // A Short that comes after the wait was over may still not start.
            if (problem.isNotEmpty()) problem = LATE
        }
        val ours = now.id == id && id.isNotEmpty() && now.request == request
        if (now.id == id && !now.ad && (now.live || now.broadcast?.status.let { it == "live" || it == "waiting" })) met = id
        // The moment an ad plays for the person, nothing may start it again behind their back.
        given = now.ad && now.id == id && (given || if (fresh) now.playing && moves && ready && ours else true)
        if (given) settled()
        if (runs && ours && it.optBoolean("rested")) rests()
        if (now.id == id) { if (now.playing) rested = false else if (!fresh && (now.state == "paused" || now.state == "ended")) rested = true }
        if ((problem == LATE || problem == FAR) && shown && now.state != "buffering") problem = ""
        if (stage == Stage.HIDDEN && now.playing) tell("leave", "request" to request, "order" to order())
        // A start that lands while nobody is proven, too. What already ran for a moment goes on under its cover.
        else if (now.playing && (!runs || fresh && !ready) && !away && pausing?.isActive != true) hush(runs)
        if (now.playing && now.id == id && (!fresh || moves && ready && now.request == request)) { if (landed == 0L) landed = heardAt else if (heardAt - landed > 2_000) { fresh = false; start = null } } else landed = 0
        // The page saw the video of this press run to its own end. That counts once, also when the website is somewhere else by now.
        val natural = runs && !away && now.request == request && finished != request && it.optString("finished") == request
        if (natural) { finished = request; ended(!now.live) }
        else if (now.strayed.isNotEmpty() && !away && now.id != id && starting?.isActive != true) {
            // The website did not wait for the app's own countdown, which decides what comes next and when.
            if (stage == Stage.WATCH || stage == Stage.MINI) { if (runs) { if (countdown == null) strays() } else if (countdown == null && problem.isEmpty()) problem = if (over == id) OVER else PAUSED }
        }
        // A Short that the website went to by itself waits for Play.
        if (runs && stage == Stage.SHORTS && now.strayed.isNotEmpty() && now.strayed == id) rests()
        if (now.id != id || now.ad) return
        if (now.playing && dressedFor != id && (away || runs && (ready || !fresh))) dressUp()
        // Without a length the player cannot be told where to go yet.
        if (now.playing && now.duration > 0 && resume?.first == id) { val at = resume!!.second; resume = null; if (abs(now.time - at) > 3) seek(at) }
        if (now.state == "ended" && (before.state != "ended" || before.id != now.id)) {
            if (now.live) {
                // The chat says by itself that it has ended.
                if (panel != Panel.CHAT) panel = Panel.NONE
                problem = if (now.broadcast?.status == "ended") "This live stream has ended" else "Live playback stopped"
            }
            else if (!natural && finished != request) ended(false)
        }
    }

    /**
     * The website went to another video by itself, and nothing says that the open one came to its end. Its page waits
     * there without a sound, and only the person's own Play starts anything.
     */
    private fun strays() {
        // The timer was set for the end of what was open.
        if (sleep == -1L || sleep == -2L && last) sleepIn(0)
        halt(if (over == id) OVER else PAUSED)
    }

    /** It was said that a Short does not repeat. The next one asks by itself, so it is not said each time. */
    private var once = false
    /** The person's own speed, quality and captions, once for each video. */
    private fun dressUp() {
        dressedFor = id
        problem = ""
        desk.aged("/feed/history", "/feed/library")
        desk.scope.launch { styling.withLock { draw(desk.prefs.captionLook) } }
        val video = id
        if (stage == Stage.SHORTS) change("loop", "on" to true, what = if (once) "" else "set this Short to repeat") { if (!it && id == video) once = true }
        desk.prefs.rate.toDoubleOrNull()?.let { if (it != now.rate && !now.live) change("rate", "to" to it) }
        quality(preferredQuality(), asked = false)
        desk.scope.launch {
            // YouTube also shows captions by itself, after a start without sound.
            withTimeoutOrNull(6_000) { while (choices.id != video || (if (desk.prefs.captions) choices.tracks.isEmpty() else choices.track.isEmpty())) delay(300) } ?: return@launch
            if (id == video) caption(if (desk.prefs.captions) captions.first().id else "", "", false)
        }
    }

    /** Nothing of the queue or the playlist is left. */
    private val last get() = queue.isEmpty() && inOrder()?.let { (items, at) -> at < 0 || at >= items.lastIndex } != false

    /** The press whose end has been dealt with. */
    private var finished = ""
    /** The open video is over. Something may follow only when it is [natural], so when it ran to its end by itself. */
    private fun ended(natural: Boolean) {
        // This can be news from before the video was paused, or from before the app went out of sight. What never played has no end either.
        if (asleep || !runs) return
        if (!released) return ends()
        if (picture) { over = id; return ends() }
        if (sleep == -1L || sleep == -2L && last) { sleep = 0; sleepFor = 0; over = id; return ends() }
        if (stage == Stage.SHORTS) return
        // The person is being asked about another video already.
        if (desk.sheet is Sheets.Mobile) return
        if (natural && counts) count() else ends()
    }
    /** Why nothing may follow by itself now, or null when it may. */
    private fun blocked() = when { broken.isNotEmpty() -> broken; !ready -> "no proof"; !desk.following -> "account not confirmed"; onward() == null -> "nothing next"; else -> null }
    private val counts get() = blocked() == null
    /** The log gets the name of what ended a countdown, and nothing about any video. */
    private fun uncounts(why: String) { if (countdown != null) Log.i("applet", "countdown over: $why") }
    /** The video whose countdown is on the screen with its whole Cancel, in the window that has the person's touches. The screen says so. */
    internal var faced by mutableStateOf<Video?>(null)
    /** Whether the person could cancel what is counted down to now. A sheet that was just asked for already covers it. */
    private val cancels get() = proposed.let { it != null && it.same(faced) } && desk.sheet == null && desk.app.foreground
    /** Counts down to the next video. */
    private fun count() {
        counting?.cancel()
        (blocked() ?: if (declined == id) "declined" else null)?.let { return stay(it) }
        uncounts("next changed")
        val from = id
        val next = onward()
        proposed = next
        countdown = COUNT
        counting = desk.scope.launch {
            // Whose list this is and what comes next have to stay the same all the way.
            val watch = launch { snapshotFlow { counts && onward().same(next) }.first { !it }; count() }
            for (left in COUNT downTo 1) {
                countdown = left
                // Only a second that the person could use to cancel counts. In the small bar or behind a sheet the time stands still.
                do {
                    snapshotFlow { cancels }.first { it }
                    val away = withTimeoutOrNull(1_000) { snapshotFlow { cancels }.first { !it } } != null
                    // What changed at the very end has not been told yet, so it is looked at once more.
                } while (away || !cancels)
            }
            if (id != from || asleep || !runs || !released || !counts || desk.sheet is Sheets.Mobile) return@launch stay(blocked() ?: "not running any more")
            if (!onward().same(next)) return@launch count()
            watch.cancel()
            // The next round of [listen] may still be ahead.
            if (lapsed) return@launch halt(FAR)
            uncounts("next starts")
            countdown = null
            advance(only = next)
        }
    }
    fun stay(why: String = "cancelled") { ends(why); over = id }
    /** Starts [video], the one that was shown, before the countdown is over. */
    fun hasten(video: Video) { if (next().same(video)) advance(only = video) else if (countdown != null) count() }

    /** What is left of the queue and of the playlist. */
    private fun waiting(): Video? = queue.firstOrNull() ?: inOrder()?.let { (items, at) -> if (at < 0) null else items.getOrNull(at + 1) }
    /** What the person can go on with once this video is over and nothing follows by itself. */
    val offered get() = if (desk.following) waiting() else null

    /** What plays after this: the person's own queue first, then the playlist, then what YouTube suggests. */
    fun next(): Video? = waiting() ?: desk.around.list("related:$id").rows.firstNotNullOfOrNull { it as? Video }

    internal fun ofList() = playlist
    // One video may belong to several playlists. Ignore cached details from the previous list.
    val activeList by derivedStateOf {
        val requested = playlistId(path)
        if (requested.isEmpty()) null else about.value?.optJSONObject("list")?.takeIf { it.optString("id") == requested }
    }

    private val playlist by derivedStateOf {
        val list = activeList ?: return@derivedStateOf null
        val items = list.optJSONArray("items").objects().map { it.optJSONObject("data") ?: it }.mapNotNull { runCatching { Read.video(it.getString("id"), it).copy(set = list.optString("id")) }.getOrNull() }
        val indicated = list.optInt("at", -1)
        items to if (items.getOrNull(indicated)?.id == id) indicated else items.indexOfFirst { it.id == id }
    }
    fun skip() = advance()

    /**
     * When one of the proofs ends while something is still starting, the page has to forget it at once. The same thing is
     * asked for again by [pursue] when the same account is proven again soon. What already plays goes on under its cover.
     */
    init {
        desk.scope.launch { live.playing.held.collect {
            if (it?.owner == desk.owner) established = true
            // The page belongs to somebody else now, so what this person played is over in it.
            else if (it != null && stage != Stage.HIDDEN) pause()
        } }
        desk.scope.launch {
            snapshotFlow { proof to known }.collectLatest { (held, main) ->
                if (!runs || !fresh || away || stage == Stage.HIDDEN || !mountedState || held != null) return@collectLatest
                val mine = turn
                hush(true)
                // Before the page was told anything, and while a video opens, whoever waits there gives up by itself.
                if (start?.turn != mine || starting?.isActive == true) return@collectLatest
                delay(if (main) 10_000 else 2_000)
                if (turn == mine && fresh) halt()
            }
        }
    }

    init {
        // Whatever plays is silent the moment nobody is proven, and what the page says under the next proof counts from its beginning.
        // After a while without one the video waits for the next Play.
        desk.scope.launch { snapshotFlow { proof }.collectLatest { held ->
            aloud(null)
            // Every proof has a name of its own, so another one also means that there was a moment without any.
            if (released) broken = "proof changed"
            if (held != null || !runs || !released) return@collectLatest
            val mine = turn
            delay(10_000)
            if (turn == mine && runs && stage != Stage.HIDDEN && !away) halt()
        } }
        // The time of a press is over although the page says nothing, or shows something else all along.
        desk.scope.launch { snapshotFlow { if (preparing && !away) turn else -1 }.collectLatest { mine ->
            if (mine < 0) return@collectLatest
            delay(left.coerceAtLeast(0) + 100)
            if (turn == mine && preparing && !away) halt(tardy())
        } }
    }

    // Count only active viewing. Playback samples also arrive during ads, buffering and background pauses.
    private var sinceBreak = 0
    init {
        desk.scope.launch {
            snapshotFlow { desk.app.foreground && stage != Stage.HIDDEN && now.id == id && now.playing && !now.ad && !away && !live.website }
                .collectLatest { active ->
                    while (active) {
                        delay(1_000)
                        if (asleep) continue
                        desk.prefs.viewed(stage == Stage.SHORTS)
                        if (stage == Stage.SHORTS && desk.prefs.shortsFull()) {
                            limitReached(id)
                            break
                        }
                        if (desk.sheet == null && !picture && desk.prefs.bedtimeDue(java.time.LocalDateTime.now())) {
                            pause()
                            desk.sheet = Sheets.Bedtime
                            break
                        }
                        val interval = desk.prefs.breakMinutes.toIntOrNull() ?: 0
                        if (interval == 0) sinceBreak = 0
                        else if (++sinceBreak >= interval * 60 && desk.sheet == null && !picture) {
                            sinceBreak = 0
                            pause()
                            desk.sheet = Sheets.Break
                            break
                        }
                    }
                }
        }
    }

    private fun limitReached(start: String) {
        desk.prefs.saveTime()
        limited = start
        desk.sheet = null
        if (stage == Stage.SHORTS) close()
    }

    /** Goes on with the Short that the limit interrupted. */
    fun ignoreLimit() { val was = limited; consent(still = { limited == was }) { desk.prefs.freeShorts(); shorts(limited?.ifEmpty { null }) } }

    /** Whoever calls this has asked with [consent] before. */
    fun shorts(start: String? = null) {
        if (desk.prefs.shortsFull()) return limitReached(start.orEmpty())
        limited = null
        val first = start ?: desk.feeds.list("/").rows.firstNotNullOfOrNull { row -> (row as? Strip)?.takeIf { it.shorts }?.items?.firstNotNullOfOrNull { it as? ShortVideo }?.id }
        full = false
        stage = Stage.SHORTS
        listed = false
        parted()
        desk.scope.launch { dropped.snapTo(0f); folded.snapTo(0f) }
        // Home does not always hold Shorts.
        begin(first.orEmpty(), "/shorts/${first.orEmpty()}", null)
    }
    fun nextShort(forward: Boolean) { if (asleep) return; val from = id; val ran = now.playing; begins(); problem = ""; swipes++; desk.scope.launch { step(forward, from, ran) } }
    /** False when the website stays where it is, as it does at either end of the row. */
    private suspend fun step(forward: Boolean, from: String, ran: Boolean): Boolean {
        val mine = turn
        if (!steady(mine) || id != from || !may(mine)) return false
        pausing?.cancel()
        val one = Start(mine, proof, 1, true) { landed(mine, from); true }
        start = one
        val said = desk.around.tell(if (forward) "nextShort" else "previousShort", named(from))
        if (turn == mine && start === one) {
            // Nothing new starts, and what was open is as it was.
            if (said?.optBoolean("rested") == true) rests()
            else if (said?.optBoolean("done") == false) keeps(ran)
            else {
                // Without an answer the page may have moved or not. Where it is says which.
                one.agreed = said != null
                desk.scope.launch { pursue(one) }
            }
        }
        if (said?.optBoolean("missing") == true && id == from) desk.app.tell("This Short's page has no button the app knows", "Open YouTube") { desk.app.website("/shorts/$from", "Short", PLAYER) }
        return said?.optBoolean("done") != false
    }
    /** The website has picked the Short after [from] while the proof was away, so that very one is played and not the one before. */
    private suspend fun landed(mine: Int, from: String) {
        val there = withTimeoutOrNull(4_000) { snapshotFlow { now.id.takeIf { now.short && it.isNotEmpty() && it != from && it == id } }.filterNotNull().first() }
        if (turn != mine) return
        val said = there?.let { desk.around.tell("play", named(it)) }
        if (turn != mine) return
        if (said?.optBoolean("rested") == true) rests() else if (said?.optBoolean("done") != true) halt(if (there == null) LATE else UNPROVEN)
    }
    fun swiped(forward: Boolean) {
        if (asleep) return
        val ran = now.playing
        begins()
        val from = id
        gone = from
        problem = ""
        swipes++
        desk.scope.launch {
            // At either end of the row the website stays where it is.
            val moves = step(forward, from, ran)
            if (moves) delay(8_000)
            if (gone == from) gone = ""
        }
    }
    fun leaveShorts() { if (stage == Stage.SHORTS) { desk.prefs.saveTime(); close() } }

    /** Lets the picture come to rest, with the [speed] a finger gave it in parts a second. */
    suspend fun settle(to: Float, speed: Float = 0f) {
        if (desk.still) folded.snapTo(to) else folded.animateTo(to, Motion.settle(), speed)
    }
    /** Goes back to where it was before a finger moved it. */
    fun rest(speed: Float = 0f) { desk.scope.launch { settle(if (stage == Stage.WATCH) 0f else 1f, speed) } }
    /** Whether Back would make the open video small, so that the gesture can show it coming. */
    val folds get() = stage == Stage.WATCH && !full && !fills && thread == null && panel == Panel.NONE
    fun lean(part: Float) { if (folds) desk.scope.launch { folded.snapTo(part) } }
    fun fold(speed: Float = 0f) {
        if (stage != Stage.WATCH) return
        full = false
        origin = null
        stage = Stage.MINI
        if (desk.prefs.mini) desk.scope.launch { settle(1f, speed) } else dismiss(speed)
    }
    fun unfold(speed: Float = 0f) { if (stage == Stage.MINI) { stage = Stage.WATCH; desk.scope.launch { settle(0f, speed) } } }
    /** The small bar goes back to its place after a finger that did not mean to close it. */
    fun stays() { desk.scope.launch { if (desk.still) dropped.snapTo(0f) else dropped.animateTo(0f, Motion.settle()) } }
    /** Ends the small video at once. What is left of it on the screen can do nothing any more and sinks out of sight. */
    fun dismiss(speed: Float = 0f) {
        if (stage != Stage.MINI) return
        if (desk.still || !pictured) return close()
        val left = Parting(title, by, seed?.image.orEmpty().ifEmpty { "https://i.ytimg.com/vi/$id/hqdefault.jpg" }, now.playing || now.busy || preparing)
        close()
        parting = left
        leaving = desk.scope.launch {
            try { coroutineScope { launch { settle(1f, speed) }; launch { dropped.animateTo(1f, Motion.quick()) } } }
            // Something new may have opened meanwhile, and then the place is no longer this one's to clear.
            finally { if (parting === left) { parting = null; withContext(NonCancellable) { dropped.snapTo(0f) } } }
        }
    }

    /** Ends the video. The page that played it stays, without a video in it. */
    fun close() {
        parted()
        desk.scope.launch { dropped.snapTo(0f) }
        if (stage == Stage.HIDDEN) return
        ends("closed")
        starting?.cancel(); sleeping?.cancel(); pausing?.cancel()
        sleep = 0; sleepFor = 0; full = false
        stage = Stage.HIDDEN
        origin = null
        clip = null
        id = ""; path = ""; seed = null; now = Now(); met = ""; problem = ""; resume = null; given = false
        queue.clear()
        above.clear()
        previous.clear()
        shuffled = ""
        repeatQueue = false
        repeatVideo = false
        panel = Panel.NONE
        thread = null
        val name = request
        val mine = turn
        // The browser has silenced the page. One that does not answer is replaced by one without a video.
        if (mountedState) live.scope.launch {
            repeat(12) {
                if (turn != mine) return@launch
                val heard = try { live.session.control(PLAYER, "leave", args("request" to name, "order" to order()), Json) { it -> it.contains("true") } } catch (_: ClientFailure) { false }
                if (heard) return@launch
                delay(250)
            }
            while (turn == mine) {
                if (try { live.session.loadPath(PLAYER, "/feed/library?$ROLE") } catch (_: ClientFailure) { false }) return@launch
                if (audio.quiet || drop()) return@launch
                delay(5_000)
            }
        }
    }

    /** The app is not on the screen any more. */
    fun stopped() { desk.prefs.saveTime(); asleep = true; aloud(null); pause() }
    fun woken() { asleep = false }

    /** True when Back was for the player. */
    fun back(): Boolean = when {
        full -> { full = false; true }
        // What lies behind a picture that fills the screen stays open for later.
        fills && stage == Stage.WATCH -> { fold(); true }
        thread != null -> { thread = null; true }
        panel != Panel.NONE -> { panel = Panel.NONE; true }
        stage == Stage.WATCH -> { fold(); true }
        else -> false
    }

    private fun choices(it: JSONObject) = Choices(it.optString("id"), it.optString("quality"), it.optDouble("rate", 1.0),
        it.optJSONArray("qualities").objects().map { one -> Offer(one.optString("id"), one.optString("label"), one.optBoolean("playable", true)) },
        it.optJSONArray("rates").let { all -> if (all == null) emptyList() else List(all.length()) { at -> all.optDouble(at) } },
        it.optJSONArray("tracks").objects().map { one -> Offer(one.optString("id"), one.optString("name")) }, it.optString("track"), it.optBoolean("background"),
        it.optJSONArray("audio").objects().map { one -> Offer(one.optString("id"), one.optString("label")) }, it.optString("active"),
        it.optJSONArray("languages").let { all -> if (all == null) emptyList() else List(all.length()) { at -> all.optString(at) }.filter(String::isNotEmpty) }, it.optString("into"))
}
