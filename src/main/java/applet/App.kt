package applet

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.*
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.client.SessionSignal
import computer.nirvana.moksha.contracts.FailureCode
import computer.nirvana.moksha.runtime.MokshaSettings
import computer.nirvana.moksha.runtime.WebsiteSheet
import computer.nirvana.moksha.sdk.Session
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

enum class Theme(val title: String) { MOKSHA("Moksha theme"), LIGHT("Classic Light"), DARK("Classic Dark");
    companion object { fun named(name: String?) = entries.firstOrNull { it.name == name } ?: MOKSHA }
}

internal fun initialScreen(person: Person, hasAccounts: Boolean, hasGuestHistory: Boolean, choseEntry: Boolean): State =
    if (person.guest && !hasAccounts && !hasGuestHistory && !choseEntry) State.Welcome else State.Opening(person)

/** What the window shows. [Open] is the only one with anybody's rows in it. */
sealed interface State {
    data object Welcome : State
    data class Opening(val person: Person) : State
    data class SigningIn(val person: Person, val refused: Boolean = false) : State
    data class Open(val desk: Desk) : State
    /** [unkept] when YouTube answered but the phone could not write the account down. */
    data class Broken(val person: Person, val unkept: Boolean = false) : State
}

/** [open] says nothing about anybody, so it also shows while it is not proven whose page is there. */
data class Told(val text: String, val action: String = "", val at: Long = System.nanoTime(), val open: Boolean = false, val run: () -> Unit = {})

/** One try to open somebody's YouTube. Another try is for the same person and the same wish to sign in. */
@Immutable class Attempt(val person: Person, val adding: Boolean)

/** One open session with the website, in the browser profile of one person. */
class Live(val session: Session, val person: Person, scope: CoroutineScope) {
    val scope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    val main = Proof(session, MAIN, this.scope)
    val playing = Proof(session, PLAYER, this.scope)
    /** pending, guest or ready, as the page that browses says. */
    val phase = MutableStateFlow("pending")
    val guest get() = phase.value == "guest"
    var website by mutableStateOf(false)
    internal var asked = false
    internal var openingLink = false
    /** Somebody's things were open in it, so its pages may hold more than the one that browses. */
    internal var admitted = false
    /** Counts how often the website came to the front, so that a check of an earlier visit does not end a later one. */
    internal var visits = 0
    internal val since = SystemClock.elapsedRealtime()
    /** Its page has said who it is for, or is only slow, and the proof is still to come. */
    internal var waiting = false
    /** Another account or channel is there now, so this session is on its way out. */
    internal var over = false
}

/** The whole applet: who is using it, how it looks, and the one session that is open. */
@Stable
class App(val activity: Activity, val scope: CoroutineScope, val stand: () -> Stand) {
    private val store = activity.getSharedPreferences("app", Context.MODE_PRIVATE)
    val people = People(activity)
    val reach = Reach(activity)
    private val look = mutableStateOf(Theme.named(store.getString("theme", null)))
    var theme: Theme
        get() = look.value
        set(value) { desk?.prefs?.theme = value.name; wear(value) }
    /** Each account has its own look. The last one is kept, so that the next start opens with it. */
    private fun wear(value: Theme) { look.value = value; store.edit().putString("theme", value.name).apply() }
    val palette: Palette get() = when (theme) { Theme.LIGHT -> Light; Theme.DARK -> Dark; Theme.MOKSHA -> MokshaLight }

    var state by mutableStateOf(initialScreen(people.current, people.all.isNotEmpty() || people.unread,
        owners(Person.GUEST.handle).isNotEmpty(), store.getBoolean("choseEntry", false)))
        private set
    val desk: Desk? get() = (state as? State.Open)?.desk
    var live by mutableStateOf<Live?>(null)
        private set
    var attempt by mutableStateOf(Attempt(people.current, false))
        private set
    /** The website was in front, where the person may have changed the account. Nothing shows until it is proven again. */
    var checking by mutableStateOf(false)
        private set
    /** Android is set to show no animations. */
    var still by mutableStateOf(false)
        internal set
    var told by mutableStateOf<Told?>(null)
    /** The account that Google signed out, while a guest watches in its place. It stays the one that opens at the next start. */
    var signedOut by mutableStateOf<Person?>(null)
        private set
    private val albums = HashMap<String, Images>()
    /** The picture of an account shows while another one is open, so it is kept apart from the pictures of both. */
    fun album(person: Person) = albums.getOrPut(person.handle) { Images(activity.cacheDir, face(person.handle), scope) }
    private fun face(handle: String) = "face $handle"
    private var opening: Job? = null
    private var leaving: Job? = null
    /** Who was in use before somebody started to add an account. */
    var before = people.current
        private set
    /** Accounts that were removed since the start. Nothing that still waits may open one of them again. */
    private val removed = HashSet<String>()

    /** Covers everything of the account until it is proven again. A notice about its things goes for good. */
    private fun hide() { checking = true; told = null }

    fun tell(text: String, action: String = "", open: Boolean = false, run: () -> Unit = {}) { told = Told(text, action, open = open, run = run) }

    fun begin() {
        if (state != State.Welcome) start(false)
    }

    fun chooseEntry(signIn: Boolean) {
        if (state != State.Welcome) return
        state = State.Opening(people.current)
        store.edit().putBoolean("choseEntry", true).apply()
        start(signIn)
    }

    private fun start(signIn: Boolean) {
        scope.launch {
            if (signIn) add() else enter(people.current)
        }
    }

    fun privateViewing() = leave {
        val guest = people.privateGuest()
        // Leave the regular profile selected. A killed process can never restore this one.
        if (people.started(guest)) enter(guest) else tell("Could not create an isolated browser profile", open = true)
    }
    fun add() = leave {
        if (live?.person?.privateViewing == true) return@leave tell("Leave Incognito before signing in", "Leave", open = true) { switch(people.current) }
        if (people.unread) return@leave refuse()
        // A sign-in that was begun goes on where it was. If Google finished it, the account opens and is kept.
        val begun = people.unfinished.lastOrNull() ?: people.spare()
        val fresh = begun ?: people.fresh()
        if (begun == null && !people.started(fresh)) {
            return@leave refuse("This phone could not write down a new account")
        }
        before = people.current
        enter(fresh, adding = true)
    }
    /** A new account would have to be written over the list that is there. */
    private fun refuse(why: String = "The accounts saved on this phone could not be read, so no account was added. They were left as they are") {
        if (live == null) { attempt = Attempt(people.current, false); state = State.Broken(people.current) }
        tell(why, open = true)
    }
    fun switch(person: Person) {
        if (person.handle != live?.person?.handle || state !is State.Open) leave {
            // It may have been removed while the last change was finished.
            if (person.guest || known(person)) { people.current = person; signedOut = null; enter(person) }
        } else leaving?.cancel()
    }

    /** Closing a session drops what it is still sending, so what was tapped here goes to YouTube first. The last choice of where to go counts. */
    private fun leave(go: () -> Unit) {
        leaving?.cancel()
        val actions = desk?.actions
        if (actions?.busy != true) return go()
        tell("Finishing your last change first", open = true)
        leaving = scope.launch {
            val done = withTimeoutOrNull(10_000) { while (actions.busy) delay(50); true } == true
            go()
            if (!done) tell("YouTube may not have got your last change", open = true)
        }
    }
    private fun known(person: Person) = people.all.any { it.handle == person.handle }
    fun retry() = attempt.let { enter(it.person, it.adding) }
    /** Asks the first page again whose it is, without closing what is open. A page that failed to load can say nothing, so it is loaded again. The page that plays has [Player.reprove]. */
    fun prove() {
        val now = live ?: return
        now.scope.launch {
            reload(now)
            now.main.lost()
        }
    }
    /** Watching goes on as a guest. Nothing of the account shows until it is proven again. */
    private fun expired(person: Person) { enter(Person.GUEST); signedOut = person.takeIf(::known) }
    /** Signs in again to an account that Google signed out. */
    fun renew(person: Person) = leave {
        // It may have been removed while the last change was finished.
        if (!known(person)) return@leave
        before = person; enter(person, adding = true)
    }
    /** Goes on with a sign-in that was begun earlier. */
    fun resume(person: Person) = leave {
        if (people.unread) return@leave refuse()
        if (!people.closed(person.handle) && (people.unfinished + people.older.map { it.person }).any { it.handle == person.handle }) { before = people.current; enter(person, adding = true) }
    }
    /** Google's page once more, in the session that is open. */
    fun signInAgain() {
        val now = live
        if (now == null || now.admitted || now.over) return enter(now?.person ?: attempt.person, adding = true)
        state = State.SigningIn(now.person)
        now.scope.launch { signIn(now) }
    }

    /** By account and channel. What the disk did not take yet waits here, also while somebody else is open. */
    internal val drafts = HashMap<String, Drafts>()

    /** Forgets an account on this phone. Nothing changes at Google. */
    fun remove(person: Person) {
        if (!people.remove(person)) return tell("This phone could not remove the account", open = true)
        removed += person.handle
        if (signedOut?.handle == person.handle) signedOut = null
        if (before.handle == person.handle) before = people.current
        val last = live?.takeIf { it.person.handle == person.handle }
        val pictures = listOfNotNull(desk?.images?.takeIf { last != null }, albums.remove(person.handle))
        if (last != null) { leaving?.cancel(); enter(Person.GUEST) }
        scope.launch {
            // What is still open would write again what is erased here.
            for (owner in owners(person.handle)) drafts.remove(settings(owner, person.handle))?.end()
            val closed = last == null || withTimeoutOrNull(8_000) { while (!last.session.closed) delay(50) } != null
            pictures.forEach { it.close() }
            // This runs because the person asked just now. If the app stops first, the next start asks again.
            val erased = erase(person.handle) && closed
            val gone = erased && try { Session.removeProfile(activity, Bindings.CONFIG, Bindings.MODULE, person.handle) } catch (failure: ClientFailure) { Log.w("applet", "profile stays ${failure.code}"); false }
            if (gone && people.erased(person.handle)) store.edit().remove("owners ${person.handle}").commit()
            tell(when {
                gone -> "It is gone from this phone"
                erased -> "Its lists, drafts and settings are erased. Its sign-in is still on this phone. Finish removing it under Accounts after the app has started again"
                else -> "Some of it could not be erased. Finish removing it under Accounts after the app has started again"
            }, open = true)
        }
        tell("Removing the account", open = true)
    }

    /** Erases what the applet itself kept for an account. The list of owners stays until the browser's part is gone too, so a stopped clean-up starts again. False when something is left. */
    private suspend fun erase(handle: String): Boolean {
        for (owner in owners(handle)) drafts.remove(settings(owner, handle))?.end()
        return withContext(Dispatchers.IO) { files(handle) }
    }
    private fun files(handle: String): Boolean {
        val kept = owners(handle).flatMap { listOf(Images.erase(activity.cacheDir, it), activity.deleteSharedPreferences(settings(it, handle))) }
        return Images.erase(activity.cacheDir, face(handle)) && kept.all { it }
    }

    /** The scopes that were ever used in a profile: one for each channel. */
    private fun owners(handle: String) = store.getStringSet("owners $handle", emptySet()).orEmpty()

    /** Closes one person's session completely before another opens, so two people are never open at once. */
    private fun enter(whom: Person, adding: Boolean = false) {
        val person = if (whom.handle in removed || people.closed(whom.handle)) people.current else whom
        val signs = adding && person === whom
        attempt = Attempt(person, signs)
        opening?.cancel()
        desk?.close()
        state = State.Opening(person)
        // Their own look from the start, when it is clear which of their channels opens.
        owners(person.handle).singleOrNull()?.let { wear(Theme.named(activity.getSharedPreferences(settings(it, person.handle), Context.MODE_PRIVATE).getString("theme", null))) }
        checking = false
        told = null
        if (!person.guest) signedOut = null
        val last = live
        live = null
        last?.scope?.cancel()
        stand().clear()
        last?.session?.close()
        opening = scope.launch {
            withTimeoutOrNull(5_000) { while (last != null && !last.session.closed) delay(20) }
            try { connect(person, signs) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                Log.w("applet", "session did not open", failure)
                state = State.Broken(person)
            }
        }
    }

    /** Opens a session and stays with it. A phone that is only slow to start its browser gets a few more tries before the person is asked. */
    private suspend fun connect(person: Person, adding: Boolean) {
        var pause = 500L
        var tries = 0
        while (true) {
            var opened: Session? = null
            try {
                opened = Session.open(activity, Bindings.CONFIG, Bindings.MODULE, profile = person.handle.ifEmpty { null })
                val session = opened
                val now = Live(session, person, scope)
                live = now
                session.onSignal { signal -> now.scope.launch { react(now, signal) } }
                stand().hold(now)
                now.scope.launch { session.follow(MAIN, "session") { now.phase.value = it.optString("phase", "pending") } }
                now.scope.launch { now.playing.held.collect { if (it != null) match(now, it) } }
                now.scope.launch { settle(now, adding) }
                now.scope.launch { combine(now.main.held, now.phase) { held, phase -> held to phase }.collect { (held, phase) -> judge(now, held, phase) } }
                session.failure.collect {
                    if (it != null) {
                        Log.w("applet", "session ended ${it.code}")
                        if (it.code in slow && !now.admitted && !now.asked && !now.over) throw it
                        broken(now)
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                live?.scope?.cancel()
                live = null
                stand().clear()
                opened?.close()
                if (failure !is ClientFailure || failure.code !in slow || ++tries >= TRIES) throw failure
                Log.w("applet", "session opens again after ${failure.code}")
                withTimeoutOrNull(5_000) { while (opened?.closed == false) delay(20) }
                snapshotFlow { foreground }.first { it }
                delay(pause)
                pause = (pause * 2).coerceAtMost(8_000)
            }
        }
    }

    /** What is proven later does not open it again. The person does, with a new session. */
    private fun broken(now: Live, unkept: Boolean = false) {
        if (live !== now || now.over) return
        now.over = true
        // A session that ended no longer says that its website was closed.
        now.website = false
        desk?.close()
        told = null
        state = State.Broken(now.person, unkept)
    }

    /** Both pages share one browser, so a player that belongs to somebody else means that this account is not there any more. */
    private fun match(now: Live, held: Held) {
        val owner = desk?.owner ?: return
        if (live !== now || now.over || held.owner == owner) return
        // A new session would be the same again when this happens at once.
        if (SystemClock.elapsedRealtime() - now.since < 10_000) broken(now) else enter(now.person)
    }

    /** An account that YouTube signed out is not shown as a guest under its own name. */
    private fun judge(now: Live, held: Held?, phase: String) {
        if (live !== now || now.over || phase == "pending") return
        if (now.person.privateViewing && phase == "ready") {
            now.over = true
            enter(people.current)
            tell("Incognito closed because the browser signed in", open = true)
            return
        }
        if (phase == "guest" && !now.person.guest) { if (desk != null) expired(now.person) }
        else if (held != null) admit(now, held.owner)
    }

    /**
     * Waits until the page knows who it is for, and then opens that person's things or asks them to sign in. A slow
     * page is not a broken one: it is waited for, and now and then loaded again, until it answers.
     */
    private suspend fun settle(now: Live, adding: Boolean) {
        val phase = patient(now) { now.phase.first { it != "pending" } }
        if (live !== now || now.over) return
        if (phase == "guest" && !now.person.guest) {
            if (adding) { state = State.SigningIn(now.person); signIn(now) } else expired(now.person)
            return
        }
        // [judge] opens the desk as soon as the proof is there.
        now.waiting = true
        now.main.lost()
        patient(now) { now.main.held.first { it != null } }
        now.waiting = false
    }

    /**
     * Waits for [ready]. The page is loaded again after a while without an answer, a few times and each time later,
     * and whenever the network or the person comes back. An answer counts however late it is.
     */
    private suspend fun <T : Any> patient(now: Live, ready: suspend () -> T?): T? = coroutineScope {
        var left = 3
        val back = launch {
            launch { snapshotFlow { reach.offline }.drop(1).filter { !it }.collect { reload(now) } }
            snapshotFlow { foreground }.drop(1).filter { it && left == 0 }.collect { reload(now) }
        }
        var wait = 45_000L
        var found: T? = null
        while (found == null && left > 0) {
            found = withTimeoutOrNull(wait) { ready() }
            if (found == null) { reload(now); left--; wait *= 2 }
        }
        if (found == null) found = ready()
        back.cancel()
        found
    }

    /** Loads the first page again, unless the person has the website in front or the applet is out of sight. */
    private suspend fun reload(now: Live) {
        if (live !== now || now.over || !foreground || now.website || now.asked) return
        try { now.session.loadPath(MAIN, "/") } catch (failure: ClientFailure) { Log.w("applet", "page did not load again ${failure.code}") }
    }

    /** Google's own pages, in front, in a profile that nobody else uses. */
    private suspend fun signIn(now: Live) {
        if (live !== now || now.over || now.asked || now.website) return
        // From here somebody may be signed in there, whatever the page says later.
        if (!people.shown(now.person)) { state = State.SigningIn(now.person, refused = true); return }
        now.asked = true
        now.main.resting = true
        try {
            val sheet = WebsiteSheet("Sign in", "accounts.google.com", stand().paint(palette.paper), stand().paint(palette.accent), "/")
            if (!now.session.loadPath(MAIN, "/signin?next=%2F") || live !== now || now.over ||
                !now.session.showWebsite(MAIN, sheet)) {
                now.asked = false
                now.main.resting = !foreground
                if (live === now && !now.over && state is State.SigningIn) state = State.SigningIn(now.person, refused = true)
                return
            }
            // Google sometimes sends the person to an address of its own, so the signed-in page counts too.
            now.scope.launch {
                now.phase.first { it == "ready" }
                if (live === now && now.asked) runCatching { now.session.showWebsite(MAIN, false) }
            }
        } catch (failure: ClientFailure) {
            Log.w("applet", "sign-in did not open ${failure.code}")
            broken(now)
        }
    }

    private suspend fun react(now: Live, signal: SessionSignal) {
        if (live !== now) return
        when (signal) {
            // The chat belongs to nobody, so it proves nothing about the account.
            is SessionSignal.Account -> if (!signal.verified && signal.context != CHAT) (if (signal.context == PLAYER) now.playing else now.main).lost()
            is SessionSignal.Website -> {
                // Both pages share one browser profile, so either can change the account of the other.
                if (signal.context == PLAYER) { now.playing.resting = signal.visible; desk?.player?.visited(signal.visible) }
                else { now.website = signal.visible; now.main.resting = signal.visible; if (signal.visible) desk?.let { it.player.yields(); it.sheet = null }; if (signal.context == CHAT) desk?.chat?.visited(signal.visible) }
                now.visits++
                if (signal.visible) { if (desk != null) hide() }
                else if (now.asked && signal.context == MAIN) returned(now)
                else again(now)
            }
            else -> Unit
        }
    }

    /**
     * Back from the website. Nothing shows until the page is proven to be the same account's. When somebody else is
     * there now, [judge] opens their things as soon as the page has said so, and [match] does for the player.
     */
    private suspend fun again(now: Live) {
        val visit = now.visits
        if (stand().playerHeld) now.playing.lost()
        val owner = owner(now)
        if (live === now && !now.over && now.visits == visit && desk?.owner == owner) { checking = false; desk?.actions?.returned() }
    }

    /** Whose page it is, however long that takes. Until then the cover offers another try and the other accounts. */
    private suspend fun owner(now: Live): String { now.main.lost(); return now.main.held.filterNotNull().first().owner }

    /** Back from Google's pages. The person has signed in, or has changed their mind. */
    private suspend fun returned(now: Live) {
        now.asked = false
        if (live === now && !now.over && desk == null) state = State.Opening(now.person)
        delay(400)
        now.waiting = true
        // The page that was there before still says nobody is signed in, until the new one has loaded.
        var phase = patient(now) { now.phase.first { it != "pending" } }
        for (turn in 1..12) { if (phase == "ready") break; delay(500); phase = patient(now) { now.phase.first { it != "pending" } } }
        now.waiting = false
        if (live !== now || now.over) return
        if (phase == "ready") {
            now.waiting = true
            patient(now) { owner(now) }
            now.waiting = false
            now.session.flushProfile()
            return
        }
        if (known(now.person)) expired(now.person) else enter(before)
    }

    private var noticed = false
    /** Once after the start: what about the accounts on this phone needs the person's choice. Nothing is chosen for them. */
    private fun notice() {
        val text = when {
            people.unread -> "The accounts saved on this phone could not be read. They were left as they are"
            people.strayed -> "The account you used last was not found, so nobody is signed in"
            people.older.any { it.past == Past.REMOVED } -> "An account you removed still has data on this phone"
            people.older.any { it.past == Past.PRIVATE } -> "An Incognito session still has data on this phone"
            else -> return
        }
        tell(text, "Accounts", open = true) { desk?.let { it.sheet = Sheets.Accounts } }
    }

    /** Opens the things of the proven account. The same account keeps what it had open. */
    private fun admit(now: Live, owner: String) {
        if (desk?.owner == owner || now.person.privateViewing && !now.guest) return
        val person = now.person
        if (desk != null || now.admitted) {
            // The session's pages belong to the one before, or to the time before YouTube signed this account out. The same profile opens again with new ones.
            now.over = true
            desk?.close()
            told = null
            state = State.Opening(person)
            now.scope.launch { runCatching { now.session.flushProfile() }; if (live === now) enter(person) }
            return
        }
        val scopes = owners(person.handle)
        // Without these the next start would not know the account, or could not erase what it keeps when it is removed.
        if (owner !in scopes && !store.edit().putStringSet("owners ${person.handle}", scopes + owner).commit()) return broken(now, unkept = true)
        if (!now.guest && !person.guest) { if (!known(person) && !people.keep(person)) return broken(now, unkept = true); people.current = person }
        attempt = Attempt(person, false)
        now.admitted = true
        val next = Desk(this, now, owner, activity)
        checking = false
        if (!person.privateViewing) wear(Theme.named(next.prefs.theme))
        state = State.Open(next)
        if (!noticed) { noticed = true; notice() }
        if (person.guest && !now.guest) tell("This sign-in is not one of your accounts here", "Add it", open = true) { add() }
        if (!now.guest) next.scope.launch {
            val page = next.feeds.info("page:/feed/library")
            launch {
                snapshotFlow { page.value?.optJSONObject("head") }.collect { head ->
                    val name = head?.optString("title").orEmpty()
                    if (name.isNotEmpty() && !person.guest) people.keep(Person(person.handle, name, head!!.optString("handle"), head.optString("avatar"), owner = owner))
                }
            }
            // The name and picture of a new account or another channel are on this page. The first rows are not kept waiting for it.
            if (person.guest || next.face.owner == owner) return@launch
            withTimeoutOrNull(20_000) { snapshotFlow { next.feeds.list("/").known }.first { it } }
            delay(1_500)
            next.load(Place.Page("/feed/library"))
        }
    }

    var foreground by mutableStateOf(false)
        private set

    fun visible(shown: Boolean) {
        foreground = shown
        if (shown && state is State.Broken) return retry()
        val now = live ?: return
        for (proof in listOf(now.main, now.playing)) {
            proof.resting = !shown || proof === now.main && now.website
            if (shown && !proof.resting && (desk != null || now.waiting && proof === now.main) && (proof === now.main || stand().playerHeld)) proof.lost()
        }
        if (shown) desk?.player?.woken()
        else { desk?.drafts?.flush(); desk?.player?.stopped(); now.scope.launch { if (!now.guest) runCatching { now.session.flushProfile() } } }
    }

    /** Cover the previous account before navigation can replace its document. The [context] shows the page, and [going] runs once nothing speaks against it. */
    fun website(path: String, title: String, context: String = MAIN, going: () -> Unit = {}, shown: () -> Unit = {}) {
        val source = desk ?: return
        val now = source.live
        if (now.person.privateViewing) return tell("Leave Incognito to open YouTube pages", "Leave", open = true) { switch(people.current) }
        if (live !== now || !foreground || now.over || checking || now.website || now.openingLink) return
        if (now.main.held.value?.owner != source.owner) return tell("Wait for YouTube to verify this page and try again", open = true)
        val visit = now.visits
        fun current() = live === now && desk === source && !now.over && now.visits == visit
        going()
        source.player.yields()
        hide()
        now.main.resting = true
        now.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val opened = try {
                current() && foreground && (context != CHAT || source.chat.ready()) && now.session.loadPath(context, path) && current() && foreground &&
                    now.session.showWebsite(context, WebsiteSheet(title, if (context == CHAT) "www.youtube.com" else "m.youtube.com", stand().paint(palette.paper), stand().paint(palette.accent)))
            } catch (failure: ClientFailure) {
                if (failure.code == FailureCode.contextReplaced) broken(now)
                false
            }
            // The page that came to the front counts as a visit of its own, so only the account is compared.
            if (opened && live === now && desk === source && !now.over) shown()
            if (!opened && context == CHAT) source.chat.stayed()
            if (!opened && current()) {
                now.main.resting = !foreground
                tell("YouTube could not open this page", open = true)
                again(now)
            }
        }
    }

    /** Outside links never inherit the signed-in browser. */
    fun browse(url: String) {
        val source = desk ?: return
        val now = source.live
        if (live !== now || !foreground || now.over || checking || now.website || now.openingLink) return
        now.openingLink = true
        now.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val opened = try {
                desk === source && !checking && !now.over && foreground && now.session.openLink(MAIN, url)
            } catch (failure: ClientFailure) {
                if (failure.code == FailureCode.contextReplaced) broken(now)
                false
            }
            finally { now.openingLink = false }
            if (!opened && desk === source) {
                if (MokshaSettings.engine(activity).supportsOutsideLinks) tell("This link did not open", open = true)
                else tell("Outside links need WebView and a separate sign-in", "Settings", open = true) { MokshaSettings.show(activity) }
            }
        }
    }

    /** Whatever waited for the network goes on as soon as it is back. */
    init {
        scope.launch {
            snapshotFlow { reach.offline }.drop(1).filter { !it }.collectLatest {
                val now = live
                if (state is State.Broken && foreground) return@collectLatest retry()
                if (now == null || desk == null || now.main.resting || now.main.now != null) return@collectLatest
                now.main.lost()
                delay(5_000)
                if (live === now && now.main.now == null) prove()
            }
        }
    }

    /** Ends what is open before the window goes. */
    fun end() { reach.end(); desk?.close(); live?.session?.close(); live = null }

    companion object {
        /** What a slow phone or a slow network causes, and time cures. */
        private val slow = setOf(FailureCode.deadline, FailureCode.overload)
        fun settings(owner: String, handle: String) = "desk-${digest(owner + handle)}"
        private const val TRIES = 5
        /** Once in each process. */
        private var first = true
    }
}
