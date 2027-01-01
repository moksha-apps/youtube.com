package applet

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import computer.nirvana.moksha.runtime.Submission
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

enum class Tab(val title: String, val glyph: Glyph) { HOME("Home", Glyph.HOME), SHORTS("Shorts", Glyph.SHORTS), FOLLOWING("Subscriptions", Glyph.FOLLOWING), YOU("You", Glyph.PERSON) }

/** A screen in a tab's history. It keeps its own scroll position, so going back finds the list as it was left. */
/** The pages of the settings. */
enum class Part(val title: String) {
    MAIN("Settings"), ACCOUNT("Account"), TIME("Time management"), PLAYBACK("Playback"), QUALITY("Video quality"), DATA("Data saver"),
    ACCESS("Accessibility"), CAPTIONS("Caption style"), HELP("Help and feedback"), ABOUT("About"),
}

@Stable sealed class Place {
    val list = LazyGridState()
    /** A list of the website, by its address. */
    class Page(val path: String, val title: String = "", val postThread: PostThread? = null) : Place() {
        var filter by mutableStateOf("All")
        var order by mutableStateOf("YouTube order")
        /** What a search is narrowed to. It is part of [path] too. */
        internal var sift = Sift()
        var channel by mutableStateOf("")
        var query by mutableStateOf("")
        /** Whether the field to search this list is open. */
        var finding by mutableStateOf(false)
            private set
        val wish = Wish(false)
        fun find() { finding = true; wish.ask() }
        /** Whether videos that can no longer be played stay out of the list. */
        var tidy by mutableStateOf(false)
        /** A temporary hide belongs only to this visit to the bell. */
        internal var hiddenNotices by mutableStateOf(emptySet<String>())
        /** What the bar says under the title. */
        var note = ""

        fun unfind() { finding = false; query = "" }

        /** The rows as this page showed them last, so that going back finds them ready. */
        internal var laid: Laid? = null
            set(value) { field = value; placed = value?.asked?.rows }
        /** The rows that [laid] was made from, for whoever waits until new ones are on the page. */
        internal var placed by mutableStateOf<List<Entry>?>(null, referentialEqualityPolicy())
            private set

        /** The shapes that stand for its rows. The cover hands its own to the first page. */
        internal var shapes = Shapes()
        /** Whether rows of it were ever on the screen, or a message in their place. */
        internal var begun by mutableStateOf(false)

        /** When its rows came last, by the clock that never jumps. */
        var readAt = 0L
    }
    class Search(val start: String = "", val channel: String = "") : Place() {
        var text by mutableStateOf(start)
        var spoken by mutableStateOf<String?>(null)
        val wish = Wish()
    }
    class Arrange(videos: List<Video>) : Place() {
        // Each occurrence has its own row key, even when the video is repeated.
        val choices = videos.filterNot { it.unavailable }.map { it.copy(set = "", entry = "", acts = emptyList()) }
        private val available = choices.associateBy { it.key }
        private val picked = mutableStateListOf<Video>()
        val order: List<Video> get() = picked.toList()
        var reviewing by mutableStateOf(false)

        fun toggle(key: String) {
            val video = available[key] ?: return
            if (!picked.remove(video)) picked.add(video)
            if (picked.isEmpty()) reviewing = false
        }

        fun move(key: String, offset: Int) {
            val from = picked.indexOfFirst { it.key == key }
            val to = from + offset
            if (from >= 0 && to in picked.indices) picked.add(to, picked.removeAt(from))
        }
    }
    class Settings(val part: Part = Part.MAIN) : Place()
    class People : Place()
    /** The details of a video, or a post, that the person writes down before YouTube's own page takes over. */
    class Make(val post: Boolean, val short: Boolean = false) : Place() {
        /** The second step of a video: who it is for. */
        var audience by mutableStateOf(false)
    }
}

internal fun isBedtime(now: java.time.LocalDateTime, bedtime: String, reminded: String): Boolean {
    val scheduled = runCatching { java.time.LocalTime.parse(bedtime) }.getOrNull() ?: return false
    return now.toLocalDate().toString() != reminded && now.toLocalTime() >= scheduled
}

internal fun commentPath(video: String, comment: String = ""): String? {
    if (!video.matches(Regex("[a-zA-Z0-9_-]{11}")) || !comment.matches(Regex("[a-zA-Z0-9._-]{0,256}"))) return null
    return "/watch?v=$video" + if (comment.isEmpty()) "" else "&lc=$comment"
}

internal fun draftKey(video: String, replyTo: String): String {
    requireNotNull(commentPath(video, replyTo))
    return "comment " + digest("$video/$replyTo")
}

internal fun recentQueries(values: List<String>): List<String> = values.asSequence()
    .map { it.replace('\n', ' ').replace('\r', ' ').trim() }
    .filter(String::isNotEmpty).distinct().take(20).toList()

/** A setting of another kind than expected counts as not set, so that it can't stop the app from opening. */
internal class Lenient(private val from: SharedPreferences) : SharedPreferences by from {
    private fun <T> read(start: T, from: () -> T): T = try { from() } catch (_: Exception) { start }
    /** False when the phone can't read the file at all. That is not the same as an empty one, so nothing is written over it. */
    val whole get() = words != null
    /** It can be read, but its spare copy is damaged, so the phone takes no change. */
    val fixed get() = from is Fixed
    /** The person can go back to what it shows. */
    val back get() = from is Fixed && from.back
    /** Everything in it, or null when the phone can't read it. */
    val words: Map<String, *>? get() = try { from.all } catch (_: Exception) { null }
    override fun getString(name: String, start: String?) = read(start) { from.getString(name, start) }
    override fun getBoolean(name: String, start: Boolean) = read(start) { from.getBoolean(name, start) }
    override fun getInt(name: String, start: Int) = read(start) { from.getInt(name, start) }
    override fun getLong(name: String, start: Long) = read(start) { from.getLong(name, start) }
    /** Whether [value] is of the kind that is there. What the app writes by itself never takes the place of something else. */
    fun fits(name: String, value: Any) = try { from.all[name].let { it == null || it::class == value::class } } catch (_: Exception) { false }
}

/** The choices of one account on this phone. */
class Prefs(from: SharedPreferences, private val vault: Vault) {
    private val store = Lenient(from)
    /** What was saved can't be read. Everything starts as if new, lasts until the applet closes and is written nowhere. */
    val lost = !store.whole
    /** What was saved shows, but nothing can be written. What the person changes lasts until the applet closes. */
    val fixed = store.fixed
    /** What shows was saved before the damage, and the person can go back to it. */
    val back = store.back
    private fun flag(name: String, start: Boolean) = object : MutableState<Boolean> {
        private val state = mutableStateOf(store.getBoolean(name, start))
        override var value: Boolean
            get() = state.value
            set(now) { state.value = now; store.edit().putBoolean(name, now).apply() }
        override fun component1() = value
        override fun component2(): (Boolean) -> Unit = { value = it }
    }
    private fun word(name: String, start: String) = object : MutableState<String> {
        private val state = mutableStateOf(store.getString(name, start) ?: start)
        override var value: String
            get() = state.value
            set(now) { state.value = now; store.edit().putString(name, now).apply() }
        override fun component1() = value
        override fun component2(): (String) -> Unit = { value = it }
    }
    var theme by word("theme", Theme.MOKSHA.name)
    var shorts by flag("shorts", true)
    var autoplay by flag("autoplay", true)
    var picture by flag("picture", true)
    /** Moving pictures cost data, so they wait until the person turns them on. Choices from before this was so stay, also the one that was never written down. */
    var previews by word("previews", if (lost || store.all.isEmpty()) "Off".also { note("previews" to it) } else "Wi-Fi only")
    var reducedMotion by flag("reducedMotion", false)
    var captionSize by word("captionSize", "Default")
    // "Default" is what YouTube draws by itself. Somebody who chose that keeps it.
    var captionColour by word("captionColour", CAPTION_COLOUR)
    var captionBack by word("captionBack", if (store.getBoolean("contrast", false)) "Black" else CAPTION_BACK)
    var captionFont by word("captionFont", "Default")
    var captionEdge by word("captionEdge", "Default")
    var captionLook: CaptionLook
        get() = CaptionLook(captionSize, captionColour, captionBack, captionFont, captionEdge)
        // Only what is another one is written.
        set(to) {
            val was = captionLook
            if (to.size != was.size) captionSize = to.size
            if (to.colour != was.colour) captionColour = to.colour
            if (to.back != was.back) captionBack = to.back
            if (to.font != was.font) captionFont = to.font
            if (to.edge != was.edge) captionEdge = to.edge
        }
    var captions by flag("captions", false)
    /** The language of the captions the person chose last. */
    var tongue by word("tongue", "")
    var skip by word("skip", "10")
    var holdSpeed by word("holdSpeed", "2")
    var timeout by word("timeout", "3")
    var ambient by flag("ambient", false)
    var mini by flag("mini", true)
    var chatView by word("chatView", "top")
    var chatTimes by flag("chatTimes", false)
    var breakMinutes by word("breakMinutes", "0")
    var limitMinutes by word("limitMinutes", "0")
    var bedtime by word("bedtime", "")
    /** Empty in a bedtime from an older version, which has only a start and lasts until midnight. */
    var bedtimeEnd by word("bedtimeEnd", "")
    private var reminded = store.getString("reminded", "").orEmpty()
    /** The day the person set the Shorts limit aside. */
    private var freed by word("shortsFreed", "")
    fun freeShorts() { rollDay(); freed = day.orEmpty() }
    private var day = store.getString("day", null)
    private var total by mutableIntStateOf(store.getInt("watchedSeconds", 0))
    val todaySeconds get() = if (day == java.time.LocalDate.now().toString()) total else 0
    val shortsSeconds get() = if (day == java.time.LocalDate.now().toString()) watched else 0
    private var watched by mutableIntStateOf(store.getInt("shortsSeconds", 0))
    private fun rollDay() {
        val today = java.time.LocalDate.now().toString()
        if (day == today) return
        note("days" to days().entries.joinToString(",") { "${it.key}=${it.value}" })
        day = today; watched = 0; total = 0
        saveTime()
    }
    fun saveTime() = note("day" to day.orEmpty(), "shortsSeconds" to watched, "watchedSeconds" to total)
    /** Writes what nobody asked for just now, except over something of another kind. */
    private fun note(vararg what: Pair<String, Any>) {
        val edit = store.edit()
        for ((name, value) in what) if (store.fits(name, value)) when (value) { is String -> edit.putString(name, value); is Int -> edit.putInt(name, value); is Long -> edit.putLong(name, value) }
        edit.apply()
    }

    /** The seconds watched on each of the last fourteen days, as far as this phone knows them. */
    fun days(): Map<java.time.LocalDate, Int> {
        val first = java.time.LocalDate.now().minusDays(13)
        val past = store.getString("days", "").orEmpty().split(',') + "$day=$total"
        return past.mapNotNull { one ->
            val date = runCatching { java.time.LocalDate.parse(one.substringBefore('=')) }.getOrNull()
            val seconds = one.substringAfter('=').toIntOrNull()
            if (date == null || seconds == null || date < first) null else date to seconds
        }.toMap()
    }

    fun viewed(short: Boolean) {
        rollDay()
        if (short) watched++
        if (++total % 10 == 0) saveTime()
    }

    fun bedtimeDue(now: java.time.LocalDateTime): Boolean {
        val start = runCatching { java.time.LocalTime.parse(bedtime) }.getOrNull() ?: return false
        val end = runCatching { java.time.LocalTime.parse(bedtimeEnd) }.getOrNull()?.takeIf { it != start }
        val clock = now.toLocalTime()
        if (end != null && start < end && clock >= end) return false
        // After midnight it is still the night that began the day before, and that one is reminded of once.
        val night = if (end != null && end < start && clock < end) now.toLocalDate().minusDays(1).atTime(java.time.LocalTime.MAX) else now
        if (!isBedtime(night, bedtime, reminded)) return false
        reminded = night.toLocalDate().toString()
        note("reminded" to reminded)
        return true
    }

    fun shortsFull(): Boolean {
        rollDay()
        val limit = limitMinutes.toIntOrNull() ?: 0
        return limit > 0 && watched >= limit * 60 && freed != day
    }
    var quality by word("quality", "")
    var mobileQuality by word("mobileQuality", quality)
    var dataSaver by flag("dataSaver", false)
    var saverQuality by flag("saverQuality", true)
    var saverPreviews by flag("saverPreviews", true)
    var saverAsks by flag("saverAsks", false)
    var rate by word("rate", "1")
    /** Empty when there is nothing. Null when something is there that does not open, which must not be written over. */
    private fun sealed(name: String): String? = when (val kept = (store.words ?: return null)[name]) { null, "" -> ""; is String -> runCatching { vault.unlock(kept) }.getOrNull(); else -> null }
    private val kept: String? = sealed("past").let { if (!lost && store.all["past"].let { raw -> raw == null || raw == "" }) "" else it?.takeIf(String::isNotBlank) }
    /** The searches are there but could not be opened. New ones then last until the applet closes. Only clearing them all replaces those. */
    var unread by mutableStateOf(kept == null)
        private set
    var searches by mutableStateOf(recentQueries(kept.orEmpty().split('\n')))
        private set
    private fun past(now: List<String>, all: Boolean = false) {
        searches = now
        if (lost || fixed || unread && !all) return
        runCatching { if (now.isEmpty()) "" else vault.lock(now.joinToString("\n")) }.onSuccess { store.edit().putString("past", it).apply(); unread = false }
    }
    /** Until when the videos of a followed channel count as seen. The first look at the feed starts the count. */
    private val since = store.getLong("following", 0L).let { if (it > 0) it else System.currentTimeMillis().also { now -> note("following" to now) } }
    private val visits = mutableStateMapOf<String, Long>()
    /** When the channel was last looked at. Null until [recall] has read it, so that a tile on its way in never waits for that. */
    fun visited(channel: String): Long? = visits[channel]
    /** Reads away from the screen when these channels were last looked at. */
    suspend fun recall(channels: List<String>) {
        val fresh = channels.filter { it !in visits }
        if (fresh.isEmpty()) return
        val found = withContext(Dispatchers.Default) { fresh.map { it to store.getLong("seen ${digest(it)}", since) } }
        for ((channel, at) in found) if (channel !in visits) visits[channel] = at
    }
    fun visit(channel: String) { System.currentTimeMillis().let { visits[channel] = it; note("seen ${digest(channel)}" to it) } }
    /** Empty when there is none. Null when there is one that does not open, which must not be written over. */
    fun draft(key: String): String? = if (key !in (store.words ?: return null)) "" else sealed(key)?.takeIf(String::isNotEmpty)
    /** Waits for the disk, so it runs away from the screen. False when the text is not kept. */
    suspend fun saveDraft(key: String, text: String): Boolean = withContext(Dispatchers.IO) { runCatching {
        val edit = store.edit()
        if (text.isEmpty()) edit.remove(key) else edit.putString(key, vault.lock(text))
        edit.commit()
    }.getOrDefault(false) }

    fun searched(text: String) = past(recentQueries(listOf(text) + searches))
    /** Null clears them all, also those that could not be opened. */
    fun unsearched(text: String?) = past(if (text == null) emptyList() else searches.filter { it != text }, text == null)
    /**
     * The one write about each [effect] that was sent and is not settled yet, whichever button sent it. It is on disk
     * before the press, so that a restart cannot lose it. False when the disk did not take it, or another one waits there.
     */
    suspend fun sent(effect: String, write: Submission): Boolean = withContext(Dispatchers.IO) { synchronized(store) {
        val name = place(effect)
        !lost && store.all[name].let { it == null || it == line(write) } && store.edit().putString(name, line(write)).commit()
    } }
    /** Every write that is not settled yet. */
    fun unsettled(): List<Submission> = store.words.orEmpty().entries.filter { it.key.startsWith("write ") }.mapNotNull { (it.value as? String)?.split(' ', limit = 6)?.takeIf { it.size == 6 } }
        .map { Submission(it[3], it[4], it[5], it[0], it[1], it[2]) }
    /** Tries whose note the person does not want to see. They are still unconfirmed. */
    private var quiet by mutableStateOf(store.getString("quiet", "").orEmpty().split(' ').filter(String::isNotEmpty).toSet())
    fun hidden(write: Submission) = write.submissionId in quiet
    fun hide(write: Submission) { quiet = quiet + write.submissionId; store.edit().putString("quiet", quiet.joinToString(" ")).apply() }
    /** Save a final result under the original identity before the host forgets its receipt. */
    fun reviewed(write: Submission): Outcome? = when (store.getString(reviewKey(write), "")) {
        "yes" -> Outcome.DONE
        "no" -> Outcome.FAILED
        else -> null
    }

    suspend fun reviewing(write: Submission, result: Outcome): Boolean = withContext(Dispatchers.IO) {
        synchronized(store) {
            if (result != Outcome.DONE && result != Outcome.FAILED || write !in unsettled() || lost || fixed ||
                reviewed(write)?.let { it != result } == true) return@synchronized false
            store.edit().putString(reviewKey(write), if (result == Outcome.DONE) "yes" else "no").commit()
        }
    }

    private fun reviewKey(write: Submission) = "review " + digest(line(write))

    /** Forgets this write, and never a newer one about the same thing. */
    fun settled(write: Submission) = synchronized(store) {
        val edit = store.edit().remove(reviewKey(write))
        for ((name, value) in store.words.orEmpty()) if (name.startsWith("write ") && value == line(write)) edit.remove(name)
        edit.apply()
    }
    private fun line(write: Submission) = "${write.submissionId} ${write.attemptId} ${write.beforeRevision} ${write.context} ${write.command} ${write.target}"
    private fun place(effect: String) = "write ${digest(effect)}"
}

/** A page, its tab, and how many pages lie below it there. */
data class Spot(val place: Place, val tab: Tab, val depth: Int)

/**
 * Everything one account sees and has open. Another account or channel gets a new one, so nothing can stay behind.
 */
@Stable
class Desk(val app: App, val live: Live, val owner: String, context: Context) {
    val scope = CoroutineScope(app.scope.coroutineContext + SupervisorJob(app.scope.coroutineContext[Job]))
    val feeds = Feeds(live.session, MAIN, owner, live.main, scope) { key ->
        val path = key.removePrefix("page:")
        key == "me" || key == "suggest" || roots.values.any { it.path == path } ||
            stacks.values.any { stack -> stack.any { it is Place.Page && (it.path == path || it.postThread?.key == key) } }
    }.apply { seen = ::wants }
    val around = Feeds(live.session, PLAYER, owner, live.playing, scope) { key -> player.id.isNotEmpty() && key.endsWith(player.id) || key == "replies:${player.id}:${player.thread?.key}" }.apply { seen = ::watches }
    val images = Images(context.cacheDir, owner, scope, memoryOnly = live.person.privateViewing)
    val prefs = Prefs(Stores.open(context, App.settings(owner, live.person.handle)), Vault.notes(context))
    /** What is being written stays with the account, so a page, a sheet or another account in between does not lose it. */
    val drafts = App.settings(owner, live.person.handle).let { file -> app.drafts[file]?.takeIf { !it.lost } ?: Drafts(prefs, file, app.scope).also { app.drafts[file] = it } }
    val player = Player(this)
    val chat = Chat(this)
    val actions = Actions(this)
    /** The page's own opaque name for the account. Every write carries it, and the page refuses another. */
    private val myself = feeds.info("me")
    val me: String get() = myself.value?.optString("owner").orEmpty()

    /**
     * Whether it is proven at this moment that this account's own page is open. What belongs to the account shows and
     * answers only then. Reading it in a screen draws that screen again as soon as it changes.
     */
    val proven get() = app.desk === this && !app.checking && live.main.now?.owner == owner
    /** The same for what lies around the video, which comes from a page of its own. */
    val provenHere get() = proven && live.playing.now?.owner == owner
    /** Whether what YouTube or the person put after this video may show and be played. */
    val following get() = live.guest || provenHere
    /** The app itself is on the screen, with neither the website nor the cover over it. Nothing begins by itself while it is not. */
    internal val inSight get() = app.foreground && !live.website && !app.checking
    /** Whether nothing should move, as the person or Android asks for. */
    val still get() = prefs.reducedMotion || app.still
    /** The name and picture of this very channel. Until YouTube has said them it has none, whatever the profile was called before. */
    val face: Person get() = live.person.let { now -> if (now.guest) now else app.people.all.find { it.handle == now.handle && it.owner == owner } ?: Person(now.handle) }
    /** What an account is called at this moment, in every list, label and question. A name from an earlier channel is never used. */
    fun named(person: Person): Person = when {
        person.guest -> person
        person.handle == live.person.handle -> face
        else -> app.people.all.find { it.handle == person.handle } ?: Person(person.handle)
    }

    var tab by mutableStateOf(Tab.HOME)
        private set
    /** A Short opened from a card belongs to that tab's current stack. The Shorts tab itself returns Home. */
    var shortsOrigin by mutableStateOf<Tab?>(null)
        private set
    internal val returnTab get() = if (tab == Tab.SHORTS) shortsOrigin ?: Tab.HOME else Tab.HOME
    private val stacks = Tab.entries.associateWith { mutableStateListOf<Place>() }
    private val roots = mapOf(Tab.HOME to Place.Page("/").also { it.shapes = app.shapes }, Tab.FOLLOWING to Place.Page("/feed/subscriptions", "Subscriptions"), Tab.YOU to Place.Page("/feed/library", "You"), Tab.SHORTS to Place.Page("/shorts"))
    val place: Place get() = stacks.getValue(tab).lastOrNull() ?: roots.getValue(tab)
    val deep: Boolean get() = stacks.getValue(tab).isNotEmpty()
    /** Whether this is the page a tab starts with. */
    fun root(place: Place) = roots.values.any { it === place }
    /** Whether another tab would open with [place], or Back would lead to it in this one. */
    internal fun returns(place: Place) = stacks.any { (of, stack) -> (if (of == tab) stack.getOrNull(stack.lastIndex - 1) else stack.lastOrNull()) === place }
    /** The open page and where it lies. */
    val spot get() = Spot(place, tab, stacks.getValue(tab).size)
    /** The page that Back would show, or nothing where Back leaves the applet. */
    val beneath: Spot? get() {
        // Back only closes the search of a list first, so there is no page to show yet.
        if ((place as? Place.Page)?.finding == true || (place as? Place.Make)?.let { it.audience || !proven || making(it).any } == true) return null
        val stack = stacks.getValue(tab)
        if (stack.isNotEmpty()) return Spot(stack.getOrNull(stack.lastIndex - 1) ?: roots.getValue(tab), tab, stack.lastIndex)
        if (tab == Tab.HOME) return null
        val target = returnTab
        return stacks.getValue(target).let { Spot(it.lastOrNull() ?: roots.getValue(target), target, it.size) }
    }
    /** Whether the page on screen wears the dark bar of Incognito. */
    val dark get() = live.person.privateViewing && tab != Tab.SHORTS && root(place)
    /** How far a finger has pulled the open page away with the Back gesture. */
    var leaving by mutableStateOf<Float?>(null)
    val tabs: List<Tab> get() = Tab.entries.filter { it != Tab.SHORTS || prefs.shorts }

    /** The menu or choice shown over everything. */
    var showing by mutableStateOf<Showing?>(null)
        private set
    var sheet: Sheets?
        get() = showing?.sheet
        set(next) { if (next != showing?.sheet) showing = next?.let(::Showing) }
    /**
     * The person closes the sheet, and nothing keeps it open. A draft that this phone could not save stays in memory. That
     * is said, with a way back to it, and the place to write under those comments says it too.
     */
    fun dismiss() {
        if ((sheet as? Sheets.SaveVideo)?.fromQueue == true && proven && !actions.busy) {
            sheet = Sheets.QueueOptions
            return
        }
        if (sheet == Sheets.QueueOptions && proven) {
            sheet = Sheets.Queue
            return
        }
        val left = (sheet as? Sheets.Draft)?.takeIf { it.video == player.id && provenHere }
        val draft = left?.let { drafts.of(it.video, it.parent) }
        val video = when (val current = sheet) {
            is Sheets.Option -> current.commentsOf
            is Sheets.Draft -> current.video
            is Sheets.CommentOptions -> current.video
            else -> ""
        }
        returnToDiscussion(video)
        if (left == null || draft == null || draft.shut || !draft.unkept) return
        scope.launch {
            if (draft.store() || !draft.unkept || app.desk !== this@Desk || sheet == left) return@launch
            app.tell("This phone could not save your draft. It is lost when the app closes", "Open draft", open = true) {
                if (player.id == left.video && provenHere) sheet = left else app.tell("The draft is under the comments of its video", open = true)
            }
        }
    }

    /** Shorts replaces the discussion with a sheet. Watch leaves its panel under the sheet. */
    fun returnToDiscussion(video: String) {
        sheet = if (video.isNotEmpty() && player.id == video && player.stage == Stage.SHORTS && following) Sheets.Talk else null
    }

    fun show(next: Tab) {
        if (next == tab) { if (stacks.getValue(tab).isNotEmpty()) stacks.getValue(tab).clear() else top++ ; return }
        if (next == Tab.SHORTS) return watchShorts()
        val before = tab
        tab = next
        if (before == Tab.SHORTS) {
            player.leaveShorts()
            shortsOrigin = null
        }
    }
    /** Back to Home from an unavailable video should not reopen an old search or lose a draft. */
    internal fun returnHome() {
        if (tab != Tab.HOME) show(Tab.HOME)
        val stack = stacks.getValue(Tab.HOME)
        while (stack.isNotEmpty()) {
            val editor = stack.last() as? Place.Make
            if (editor != null && unmake(editor)) return
            stack.removeAt(stack.lastIndex)
        }
    }

    private fun watchShorts(first: String? = null) {
        val go = {
            if (tab != Tab.SHORTS) shortsOrigin = tab.takeIf { first != null }
            tab = Tab.SHORTS
            player.shorts(first)
        }
        // Once the day's Shorts are used up nothing plays, so there is nothing to ask.
        if (prefs.shortsFull()) go() else player.consent(go = go)
    }
    /** Counts requests to go back to the start of the list. */
    var top by mutableIntStateOf(0)
        private set

    fun open(place: Place) {
        if (tab == Tab.SHORTS) show(returnTab)
        if (player.stage == Stage.WATCH) player.fold()
        val stack = stacks.getValue(tab)
        stack.add(place)
        if (stack.size > 12) stack.removeAt(0)
    }

    fun back(): Boolean {
        // The search of a list closes before its page does.
        (place as? Place.Page)?.takeIf { it.finding }?.let { it.unfind(); return true }
        (place as? Place.Make)?.let { if (unmake(it)) return true }
        val stack = stacks.getValue(tab)
        if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); return true }
        if (tab != Tab.HOME) { show(returnTab); return true }
        return false
    }

    /** Whether the list of [key] is asked for again when nothing came. A page that waits out of sight does that when it is back. */
    private fun wants(key: String): Boolean {
        val page = place as? Place.Page
        if (page != null && (page.path == key || page.postThread?.key == key || page.order == ACTIVE && key == roots.getValue(Tab.FOLLOWING).path)) return sees(page)
        // One that was left is not wanted any more. What was asked for goes on when it is opened again.
        return false
    }
    /** The same for the lists around the open video. They stay composed behind the small player, where nobody sees them. */
    internal fun watches(key: String): Boolean {
        if (!inSight || !following || player.id.isEmpty()) return false
        if (player.stage != Stage.SHORTS && !player.spread) return false
        // Comments are read in a panel of the video's page, or in a sheet over a Short.
        val talks = if (player.stage == Stage.SHORTS) sheet == Sheets.Talk else player.panel == Panel.COMMENTS
        return when {
            key.startsWith("comments:") -> talks && key.endsWith(player.id)
            key.startsWith("replies:") -> talks && key == "replies:${player.id}:${player.thread?.key}"
            key.startsWith("related:") -> key.endsWith(player.id) && player.stage == Stage.WATCH && player.panel == Panel.NONE
            else -> key.endsWith(player.id)
        }
    }

    /** Takes one search off this phone, or all of them. It never says so while the phone takes no change. */
    internal fun forgets(search: String?) {
        if (prefs.fixed) app.tell("Part of what is saved here is damaged, so nothing in it can be changed. Nothing was deleted", open = true) else prefs.unsearched(search)
    }
    /** For everything that deletes. Whose it is must be proven at the very moment it goes. */
    internal fun deletes(act: () -> Unit) { if (proven) act() else app.tell("Wait for YouTube to verify this page and try again", open = true) }

    /** Takes [page] away if it is still the open one. */
    internal fun leave(page: Place) { val stack = stacks.getValue(tab); if (stack.lastOrNull() === page) stack.removeAt(stack.lastIndex) }

    /** Follows a link of the website to the screen that shows it. */
    fun follow(path: String, title: String = "") {
        val short = Regex("^/shorts/([\\w-]{11})").find(path)?.groupValues?.get(1)
        when {
            path.isEmpty() -> Unit
            path.startsWith("/watch?") -> player.open(path)
            short != null && !prefs.shorts -> app.tell("Shorts are turned off in Settings", open = true)
            short != null -> watchShorts(short)
            path == "/" -> show(Tab.HOME)
            path.startsWith("/") -> open(Place.Page(path, title))
            else -> app.browse(path)
        }
    }

    /** Puts a video after the others that wait, and offers a look at them. */
    fun enqueue(video: Video, next: Boolean = false) {
        player.editQueue { if (next) add(0, video) else add(video) }
        queued(if (next) "Plays next" else "Added to queue")
    }

    fun queued(message: String) = app.tell(message, "View") { viewQueue() }

    fun viewQueue() {
        if (app.desk !== this || !proven || player.stage == Stage.SHORTS) return
        if (player.stage != Stage.HIDDEN && !following) return app.tell("Wait for YouTube to verify the player", open = true)
        if (player.queue.isEmpty() && player.stage == Stage.HIDDEN) return app.tell("Your queue is empty")
        player.unfold()
        sheet = Sheets.Queue
    }

    /** Lists that something done here has changed since they were read. */
    private val stale = HashSet<String>()

    /** Has these lists read again when they are opened next. */
    fun aged(vararg paths: String) { stale += paths.filter(feeds::knows) }

    /** Has these lists read again, at once when one is on the screen and otherwise when it is opened next. */
    fun changed(vararg paths: String) {
        aged(*paths)
        for (path in paths) if (path in stale) {
            (place as? Place.Page)?.takeIf { it.path == path && sees(it) }?.let { load(it) }
        }
    }

    /** The next rows, because the person pressed for them. */
    fun further(page: Place.Page) {
        if (!sees(page)) return
        val list = feeds.list(page.path)
        if (!list.ready || list.wanted.isNotEmpty()) return
        list.anew()
        more(page, list)
    }

    /** The person asks once more for what did not come: the page itself, its newer version, or its next rows. */
    fun retry(page: Place.Page) {
        val list = feeds.list(page.path)
        if (list.rows.isEmpty()) load(page, true) else feeds.again(list, "more", args("key" to page.path, "path" to page.path))
    }

    fun load(page: Place.Page, again: Boolean = false) {
        val list = feeds.list(page.path)
        feeds.info("page:${page.path}")
        if (list.loading) return
        val renew = stale.remove(page.path) || again
        if (list.known && !renew) return
        feeds.ask(list, if (page.path == "/" && !renew) "first" else "load", args("key" to page.path, "path" to page.path))
    }

    fun more(page: Place.Page, list: Listing) {
        if (!sees(page) || !list.ready || list.wanted.isNotEmpty() || feeds.list(page.path) !== list) return
        feeds.ask(list, "more", args("key" to page.path, "path" to page.path))
    }

    /** Turns to another tab of a channel. What is above the tabs stays while the tab loads. */
    fun turn(page: Place.Page, path: String) {
        val next = feeds.info("page:${if (path.endsWith("/playlists")) "$path?$NEWEST" else path}")
        val now = feeds.info("page:${page.path}").value
        if (next.value == null && now != null) next.value = JSONObject().put("head", now.optJSONObject("head"))
            .put("tabs", JSONArray(now.optJSONArray("tabs").objects().map { JSONObject(it.toString()).put("on", it.optString("path") == path) }))
        val stack = stacks.getValue(tab)
        val place = Place.Page(if (path.endsWith("/playlists")) "$path?$NEWEST" else path, page.title)
        if (stack.isEmpty()) stack.add(place) else stack[stack.lastIndex] = place
    }

    /** The same playlists of a channel in another order. What is above them stays. */
    internal fun sorted(page: Place.Page, path: String) {
        val next = feeds.info("page:$path")
        if (next.value == null) next.value = feeds.info("page:${page.path}").value
        val stack = stacks.getValue(tab)
        if (stack.lastOrNull() === page) stack[stack.lastIndex] = Place.Page(path, page.title)
    }

    /** The same search, narrowed another way, in the place of the one before. */
    internal fun sift(page: Place.Page, sift: Sift) {
        val stack = stacks.getValue(tab)
        val next = Place.Page(searchPath(page.title, sift = sift), page.title).apply { this.sift = sift }
        if (stack.lastOrNull() === page) stack[stack.lastIndex] = next else stack.add(next)
    }

    /** Uses one of the website's own filters. */
    fun choose(page: Place.Page, text: String) {
        val list = feeds.list(page.path)
        if (list.wanted.isNotEmpty()) return
        list.wanted = text
        feeds.drop(list)
        feeds.ask(list, "chip", args("key" to page.path, "path" to page.path, "text" to text))
        scope.launch {
            snapshotFlow { list.loading }.first { !it }
            if (list.problem.isNotEmpty()) { list.problem = ""; list.last = null; app.tell("YouTube did not show \"$text\"", "Open page") { app.website(page.path, page.title.ifEmpty { "YouTube" }) } }
            else withTimeoutOrNull(1_500) { snapshotFlow { feeds.info("page:${page.path}").value }.first { info -> info?.optJSONArray("chips").objects().any { it.optString("text") == text && it.optBoolean("on") } } }
            list.wanted = ""
        }
    }

    /** Uses one of the website's own filters over what is next to the open video. The rows stay until the new ones are here. */
    fun beside(id: String, text: String, rail: String) {
        val list = around.list("related:$id")
        val who = me
        // The row of filters that was pressed. YouTube may name others, or for somebody else, before the press gets there.
        fun same() = proven && me == who && player.id == id && around.info("watch:$id").value?.optString("rail") == rail
        if (list.wanted.isNotEmpty() || !same()) return
        list.wanted = text
        scope.launch {
            try {
                // The next rows of the filter before this one are let in first, so that they cannot join the new ones.
                withTimeoutOrNull(6_000) { snapshotFlow { list.loading }.first { !it } }
                if (!same()) return@launch
                around.drop(list)
                around.ask(list, "filterRelated", args("id" to id, "text" to text, "rail" to rail))
                snapshotFlow { list.loading }.first { !it }
                if (player.id != id) return@launch
                val shown = list.problem.isEmpty() && withTimeoutOrNull(1_500) { snapshotFlow { around.info("watch:$id").value }.first { info -> info?.optString("rail") == rail && info.optJSONArray("filters").objects().any { it.optString("text") == text && it.optBoolean("on") } } } != null
                if (!shown) { list.problem = ""; list.last = null; app.tell("YouTube did not show \"$text\"", "Open page") { app.website("/watch?v=$id", "Video") } }
            } finally { list.wanted = "" }
        }
    }

    /** A video chosen in a playlist plays as part of it. */
    // Retain at most one source card. A different video must never borrow its menu.
    var watchSource by mutableStateOf<Pair<Video, From>?>(null)
        private set

    fun play(video: Video, from: From? = null, tapped: Tapped? = null, comments: Boolean = false) {
        val list = from?.path?.let { Regex("^/playlist\\?list=([\\w-]+)").find(it)?.groupValues?.get(1) }
        if (video.unavailable) app.tell("This video is not available", open = true)
        // A card belongs to the account, so its Play does not wait for the account to be proven again.
        else if (!live.guest && !proven) app.tell("Wait for YouTube to verify this page and try again", open = true)
        else player.consent(video.id) {
            watchSource = if (from?.context == MAIN) video to from else null
            player.play(if (list == null) video else video.copy(set = list), tapped)
            if (player.id == video.id) {
                player.thread = null
                player.panel = if (comments) Panel.COMMENTS else Panel.NONE
            }
        }
    }

    /** Plays these in order. A list of the website is named, so that YouTube knows it too. */
    fun playAll(videos: List<Video>, list: String, still: () -> Boolean = { true }) {
        val first = videos.firstOrNull { !it.unavailable } ?: return
        val rest = if (list.isEmpty()) videos.filterNot { it.unavailable }.drop(1).map { it.copy(set = "") } else emptyList()
        player.startList(first.copy(set = list), rest, still)
    }

    fun close() {
        prefs.saveTime()
        drafts.flush()
        player.close()
        chat.close()
        scope.cancel()
        images.trim()
    }
}

/** Opens a page of the settings and keeps what plays in the small bar. */
internal fun Desk.settings(part: Part = Part.MAIN) {
    sheet = null
    open(Place.Settings(part))
}

/** Puts [text] on the clipboard, hidden from the preview that Android shows of it. An empty [message] says nothing. */
internal fun Desk.copy(label: String, text: String, message: String): Boolean {
    val clipboard = app.activity.getSystemService(android.content.ClipboardManager::class.java)
    val clip = android.content.ClipData.newPlainText(label, text)
    clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    val done = clipboard != null && runCatching { clipboard.setPrimaryClip(clip) }.isSuccess
    if (!done) app.tell("Could not copy that", open = true) else if (message.isNotEmpty()) app.tell(message)
    return done
}

/** The list that a video was found in: the page of the website that holds it, and that page's address. */
data class From(val context: String, val path: String)
/** How YouTube asks for a channel's playlists with the last changed one first. */
internal const val NEWEST = "view=1&sort=lad"
val LocalFrom = staticCompositionLocalOf<From?> { null }

/** What a sheet offers. */
@Stable sealed interface Sheets {
    data class VideoMenu(val video: Video, val from: From?) : Sheets
    data class Feedback(val change: Change, val from: From, val historyRow: Video? = null) : Sheets
    data class SaveVideo(val id: String, val title: String, val short: Boolean, val source: From?, val fromPlayer: Boolean,
                         val fromQueue: Boolean = false) : Sheets {
        val path get() = if (short) "/shorts/$id" else "/watch?v=$id"
    }
    data class PostMenu(val post: Post) : Sheets
    data class PostCommentMenu(val page: Place.Page, val comment: Comment, val list: Listing) : Sheets
    data object History : Sheets
    /** [head] is what the website says about the channel, and [path] the page that is open. */
    data class ChannelMenu(val head: JSONObject, val path: String) : Sheets
    data class ChannelAbout(val head: JSONObject) : Sheets
    data object About : Sheets
    data object Chapters : Sheets
    data object Cast : Sheets
    data object Queue : Sheets
    data object Quality : Sheets
    data object Audio : Sheets
    data object Speed : Sheets
    data object Captions : Sheets
    data object Translate : Sheets
    data object More : Sheets
    data object ClearQueue : Sheets
    data object QueueOptions : Sheets
    data object Microphone : Sheets
    data object ShortDetails : Sheets
    data object Remix : Sheets
    data object ShortMenu : Sheets
    /** A suggestion belongs to the video it appeared under. A browse card needs no player at all. */
    data class Share(val videoId: String, val title: String, val seconds: Long = 0, val duration: Long = 0,
                     val short: Boolean = false, val image: String = "", val boundTo: String? = videoId) : Sheets
    data class Option(val title: String, val options: List<Pair<String, String>>, val selected: String, val details: Map<String, String> = emptyMap(), val commentsOf: String = "", val choose: (String) -> Unit) : Sheets
    data object Bedtime : Sheets
    data object Break : Sheets
    data object ClearSearches : Sheets
    data object Create : Sheets
    data object Studio : Sheets
    data object Private : Sheets
    data object Accounts : Sheets
    data object TemporaryChoice : Sheets
    data class PersonMenu(val person: Person) : Sheets
    data object Sleep : Sheets
    data class CommentOptions(val video: String, val comment: Comment) : Sheets
    data class Draft(val video: String, val parent: String = "", val author: String = "",
        val thread: String = parent, val handle: String = "") : Sheets { val wish = Wish() }
    data object Talk : Sheets
    /** What the live chat shows. */
    data object Chat : Sheets
    /** A change that YouTube's own page makes. */
    data class There(val change: Change) : Sheets
    data class Sifting(val page: Place.Page) : Sheets
    /** Links to other parts of YouTube, as title and path. */
    data class Explore(val links: List<Pair<String, String>>) : Sheets
    /** A nonempty page belongs to browsing. Otherwise this question belongs to just one open video. */
    data class Subscription(val channel: String, val page: String, val name: String, val now: Boolean?, val video: String = "") : Sheets {
        val fromPlayer get() = page.isEmpty()
        fun matches(currentVideo: String) = !fromPlayer || video.isNotEmpty() && video == currentVideo
    }
    data class Unsubscribe(val source: Subscription) : Sheets
    data class ListMenu(val list: Playlist, val privacy: String) : Sheets
    data class PlaylistMenu(val head: JSONObject, val page: Place.Page) : Sheets
    data class AlertMenu(val alert: Alert) : Sheets
    data class Forget(val person: Person) : Sheets
    /** Sought before the page of a draft closes. */
    data class Keep(val place: Place.Make) : Sheets
    /** Who may see a video that is still a draft, and from which day. */
    data class Seen(val place: Place.Make) : Sheets
    data class Licence(val title: String, val file: String) : Sheets
    /** Sought before a video uses mobile data. */
    data class Mobile(val play: () -> Unit) : Sheets
}
