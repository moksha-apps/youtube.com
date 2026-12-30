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
import org.json.JSONObject

enum class Theme(val title: String) { MOKSHA("Moksha theme"), LIGHT("Classic Light"), DARK("Classic Dark");
    companion object { fun named(name: String?) = entries.firstOrNull { it.name == name } ?: MOKSHA }
}

internal fun initialScreen(person: Person, hasAccounts: Boolean, hasGuestHistory: Boolean, choseEntry: Boolean): State =
    if (person.guest && !hasAccounts && !hasGuestHistory && !choseEntry) State.Welcome else State.Opening(person)

/** What the window shows. [Open] is the only one with anybody's rows in it. */
sealed interface State {
    data object Welcome : State
    data class Opening(val person: Person) : State
    /** Nobody is chosen, so no browser profile is open and the person says who watches. [note] is what came before it. */
    data class Choosing(val note: String = "") : State
    /**
     * The browser of [person] is signed in as somebody else than expected: at all, where a guest was chosen, or with a
     * channel that never opened in it. Nothing of [owner] opens before the person says so.
     */
    data class Found(val owner: String, val person: Person = Person.GUEST) : State
    data class SigningIn(val person: Person, val refused: Boolean = false) : State
    data class Open(val desk: Desk) : State
    /** [unkept] when YouTube answered but the phone could not write the account down. [loud] when the browser did not confirm that its pages are silent. */
    data class Broken(val person: Person, val unkept: Boolean = false, val loud: Boolean = false) : State
}

/** [open] says nothing about anybody, so it also shows while it is not proven whose page is there. */
data class Told(val text: String, val action: String = "", val at: Long = System.nanoTime(), val open: Boolean = false, val run: () -> Unit = {})

/** One try to open somebody's YouTube. Another try is for the same person and the same wish to sign in. */
@Immutable class Attempt(val person: Person, val adding: Boolean, val deliberate: Boolean = adding)

/** One open session with the website, in the browser profile of one person. */
class Live(val session: Session, val person: Person, scope: CoroutineScope, private var approved: String = "") {
    /** The person said to open [owner] in this one session. The answer counts once, and for nobody else. */
    internal fun approves(owner: String) = (approved == owner).also { approved = "" }

    val scope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    val main = Proof(session, MAIN, this.scope)
    val playing = Proof(session, PLAYER, this.scope)
    /** pending, guest or ready, as the page that browses says. */
    val phase = MutableStateFlow("pending")
    val guest get() = phase.value == "guest"
    var website by mutableStateOf(false)
    internal var asked = false
    /** The visit to the website that was asked for and is not in front yet. */
    internal var coming: Job? = null
    /** Somebody's things were open in it, so its pages may hold more than the one that browses. */
    internal var admitted = false
    /** The person signed in here or let another channel in, so what is found about it is written down once. Any other start only looks. */
    internal var deliberate = false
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
    private var store = Lenient(Stores.open(activity, "app"))
    /** The sheet or question that is open and has been seen, so that Back answers it. */
    internal var asked: Any? = null
    /** What the finger on the glass came down on. */
    val touch = Touch(this)
    val people = People(activity, { store.fixed }) { store.all }
    /** The channels that opened since the start, also those that are not written down. */
    private val loose = HashMap<String, Set<String>>()
    /**
     * The channels that opened at a start nobody asked anything of. They are no word about the accounts and let nobody
     * in. They only say later which files a removal has to erase.
     */
    private var traces = Stores.open(activity, "traces")
    private fun marks(name: String): Set<String>? = try { traces.getStringSet(name, null).orEmpty() } catch (_: Exception) { null }
    /** Something else in the place of the list is left as it is, and new channels are written down beside it. */
    private fun place(handle: String) = if (marks(handle) == null) "$handle again" else handle
    private fun traced(handle: String): Set<String> = marks(handle).orEmpty() + marks("$handle again").orEmpty()
    /** Lists the phone did not take when they were written last. It shows them as written all the same, so they are written again. */
    private val doubted = HashSet<String>()
    /** The same for the list beside the accounts. */
    private val unsaved = HashSet<String>()
    /** True once the disk has it. Only then may anything be kept for that channel, because a removal could not find it otherwise. */
    private fun trace(handle: String, owner: String): Boolean {
        if (handle !in doubted && owner in traced(handle)) return true
        val name = place(handle)
        return traces.edit().putStringSet(name, (marks(name) ?: return false) + owner).commit().also { if (it) doubted -= handle else doubted += handle }
    }
    /** Whether every channel that was ever used in this account is written down. Earlier builds did not always do that. */
    fun counted(person: Person) = marks(person.handle) != null && try { traces.getBoolean(COUNTED + person.handle, false) } catch (_: Exception) { false }
    /** An account was removed whose channels were not all written down. */
    var partly by mutableStateOf(try { traces.getBoolean(PARTLY, false) } catch (_: Exception) { true })
        private set
    val reach = Reach(activity)
    private val look = mutableStateOf(Theme.named(store.getString("theme", null)))
    var theme: Theme
        get() = look.value
        set(value) { desk?.prefs?.theme = value.name; wear(value, asked = true) }
    /** Each account has its own look. The last one is kept, so that the next start opens with it. Something else in its place stays until the person picks a look. */
    private fun wear(value: Theme, asked: Boolean = false) { look.value = value; if (asked && store.whole || store.fits("theme", value.name) && store.getString("theme", null) != value.name) store.edit().putString("theme", value.name).apply() }
    val palette: Palette get() = when (theme) { Theme.LIGHT -> Light; Theme.DARK -> Dark; Theme.MOKSHA -> MokshaLight }

    var state by mutableStateOf(initialScreen(people.chosen ?: Person.GUEST, people.all.isNotEmpty() || people.frozen,
        owners(Person.GUEST.handle).isNotEmpty(), store.getBoolean("choseEntry", false)).let { if (it is State.Opening && people.chosen == null) State.Choosing() else it })
        private set
    val desk: Desk? get() = (state as? State.Open)?.desk
    var live by mutableStateOf<Live?>(null)
        private set
    /** The shapes on the cover, which the first page of the next session goes on with. */
    internal var shapes = Shapes()
        private set
    var attempt by mutableStateOf(Attempt(people.chosen ?: Person.GUEST, false))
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
    /** Who was in use before somebody started to add an account, if anybody was. */
    var before = people.chosen
        private set
    /** Accounts that were removed since the start. Nothing that still waits may open one of them again. */
    private val removed = HashSet<String>()

    /** Covers everything of the account until it is proven again. A notice about its things goes for good. */
    private fun hide() { checking = true; told = null }

    fun tell(text: String, action: String = "", open: Boolean = false, run: () -> Unit = {}) { told = Told(text, action, open = open, run = run) }

    fun begin() {
        if (state is State.Opening) scope.launch { home() }
    }
    /** Opens whoever was chosen last. */
    private fun home(person: Person? = people.chosen) { if (person == null) choose() else enter(person) }

    fun chooseEntry(signIn: Boolean) {
        if (state != State.Welcome) return
        state = State.Opening(Person.GUEST)
        store.edit().putBoolean("choseEntry", true).apply()
        scope.launch { if (signIn) add() else switch(Person.GUEST) }
    }

    fun privateViewing() = leave {
        val guest = people.privateGuest()
        // Leave the regular profile selected. A killed process can never restore this one.
        if (people.started(guest)) enter(guest, deliberate = true) else tell(if (people.frozen) stuck else "Could not create an isolated browser profile", open = true)
    }
    fun leavePrivate() = leave { home() }
    /** Always in a profile that nobody has used. Only [resume] goes on with an earlier one. */
    fun add() = leave {
        if (live?.person?.privateViewing == true) return@leave tell("Leave Incognito before signing in", "Leave", open = true) { leavePrivate() }
        if (people.frozen) return@leave refuse()
        val fresh = people.spare() ?: people.fresh().takeIf(people::started) ?: return@leave refuse(if (people.failed) stuck else "This phone could not write down a new account")
        before = people.chosen
        enter(fresh, adding = true)
    }
    /** Reads again what could not be read, because the person asked for it. */
    fun reread() {
        val now = desk
        if (state is State.Choosing) {
            read()
            state = State.Choosing()
        } else if (now != null && (now.prefs.lost || now.prefs.fixed)) {
            if (Lenient(Stores.open(activity, settings(now.owner, now.live.person.handle))).let { it.whole && (now.prefs.lost || !it.fixed) }) leave { if (desk === now) enter(now.live.person) }
            else tell(if (now.prefs.lost) "It still can't be read. It was left as it is" else "It is still damaged. It was left as it is", open = true)
        }
    }
    private fun read() {
        store = Lenient(Stores.open(activity, "app"))
        traces = Stores.open(activity, "traces")
        people.again()
        damaged = harmed()
        if (store.whole) wear(Theme.named(store.getString("theme", null)))
    }
    /** Something about the accounts is damaged, and the person can go back to how it was saved before. */
    val returns get() = damaged && !people.failed
    private var damaged by mutableStateOf(harmed())
    private fun harmed() = store.back || people.back || traces.let { it is Fixed && it.back }
    /** Gives up what is damaged for what was saved before it, because the person pressed that. Whoever opens after this is proven anew, as at a start. */
    fun goBack() {
        val now = desk
        if (now == null) {
            val said = Stores.back(activity, SHARED)
            if (said == Stores.Back.FULL || said == Stores.Back.FAILED) return choose(kept(said))
            read()
            choose()
        } else if (now.prefs.back) leave {
            if (desk !== now) return@leave
            val said = Stores.back(activity, listOf(settings(now.owner, now.live.person.handle)))
            if (said == Stores.Back.FULL || said == Stores.Back.FAILED) tell(kept(said), open = true) else enter(now.live.person)
        }
    }
    private fun kept(said: Stores.Back) = if (said == Stores.Back.FULL) FULL else "This phone could not copy the damaged version, read the last saved one or write down that it has to ask who is watching, so nothing was changed. Free some space and try again"
    /** Why nothing about the accounts can be changed now. */
    val stuck get() = if (people.failed) FAILED else if (people.unread) UNREAD else if (people.fixed) FIXED else FROZEN
    /** A new account would have to be written next to what can't be explained. */
    private fun refuse(why: String = stuck) { if (desk == null) choose(why) else tell(why, open = true) }
    fun switch(person: Person) {
        if (person.handle != live?.person?.handle || state !is State.Open) leave {
            // It may have been removed while the last change was finished.
            if (person.guest || known(person)) { people.choose(person); signedOut = null; enter(person) }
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
    fun retry() = attempt.let { enter(it.person, it.adding, deliberate = it.deliberate) }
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
        if (people.frozen) return@leave refuse()
        if (people.unfinished?.handle == person.handle) { before = people.chosen; enter(person, adding = true) }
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

    /** Only an account that is open and proven at this moment can be removed, so nobody removes what is somebody else's. */
    fun removable(person: Person) = desk.let { it != null && it.proven && !person.guest && it.live.person.handle == person.handle } && known(person) && !people.frozen

    /** Forgets the open account on this phone. Nothing changes at Google. */
    fun remove(person: Person) {
        val kept = "The account was not removed. YouTube has to show that it is open first"
        if (!removable(person)) return tell(kept, open = true)
        leave { if (removable(person)) take(person) else tell(kept, open = true) }
    }
    private fun take(person: Person) {
        val last = live ?: return
        if (!people.remove(person)) return tell(if (people.failed) stuck else "This phone could not remove the account", open = true)
        removed += person.handle
        if (before?.handle == person.handle) before = people.chosen
        val pictures = listOfNotNull(desk?.images, albums.remove(person.handle))
        val counted = counts(listOf(person.handle))
        val writers = (owners(person.handle) + traced(person.handle)).mapNotNull { drafts.remove(settings(it, person.handle)) }
        writers.forEach { it.stop() }
        choose("Removing the account")
        sweep(listOf(person.handle), counted) {
            val closed = withTimeoutOrNull(8_000) { while (!last.session.closed) delay(50) } != null
            pictures.forEach { it.close() }
            writers.forEach { it.end() }
            closed
        }
    }
    /** Whether every channel of all these is written down. When not, that is said for as long as the applet's storage is there. It names nobody. */
    private fun counts(handles: Collection<String>) = handles.all { counted(Person(it)) }.also { if (!it) { partly = true; traces.edit().putBoolean(PARTLY, true).apply() } }
    /** A removal is at work. */
    private var sweeping by mutableStateOf(false)
    /** An account was removed before, but something of it is still on this phone. Nothing goes on with it before the person asks. */
    val unerased get() = pending.isNotEmpty()
    /** Whose things may be erased. Never those of the account that is open, whatever is written down about it. */
    private val pending get() = if (sweeping || people.frozen) emptyList() else people.removed.filter { it != live?.person?.handle }
    /** What [finishRemoving] is about. No name of a removed account is kept, so they are counted. */
    val left get() = "Some data of ${pending.size.let { if (it == 1) "a removed account" else "$it removed accounts" }} is still on this phone. “$FINISH” tries to erase it, and with it every damaged version of the lists that all accounts share"
    /** Does what a removal did not get done, because the person pressed that. */
    fun finishRemoving() { pending.let { if (it.isNotEmpty()) sweep(it, counts(it)) { true } } }

    /** Erases what this phone keeps for removed accounts, after [ready] has closed what was open. This runs because the person asked just now. If the app stops first, it goes on only when they ask again. */
    private fun sweep(handles: Collection<String>, counted: Boolean, ready: suspend () -> Boolean) {
        sweeping = true
        scope.launch {
            var erased = ready()
            var gone = erased
            var forgotten = erased
            for (handle in handles) {
                // What is written down can't be trusted any more, so nobody else is erased by it.
                if (people.failed) { erased = false; gone = false; forgotten = false; break }
                val clean = erase(handle)
                val free = clean && erased && try { Session.removeProfile(activity, Bindings.CONFIG, Bindings.MODULE, handle) } catch (failure: ClientFailure) { Log.w("applet", "profile stays ${failure.code}"); false }
                // Without its owners the mark still says what it was. Without its mark the owners would belong to nobody.
                val done = free && traces.edit().remove(handle).remove("$handle again").remove(COUNTED + handle).commit() && store.edit().remove(People.OWNERS + handle).commit() && people.erased(handle)
                erased = erased && clean; gone = gone && free; forgotten = forgotten && done
            }
            sweeping = false
            val text = when {
                gone && !forgotten -> "The account is gone from this phone, but the phone could not finish its own notes about it. They hold no name and open nothing"
                gone && counted -> "The account is gone from this phone, with everything this applet kept for it"
                gone -> "The account is gone from this phone"
                erased -> "${if (counted) "Its lists, drafts and settings" else "The lists, drafts and settings known to be its own"} are erased. Its browser data and sign-in are still on this phone, but it does not open here again. You can end the sign-in in your Google Account under Your devices"
                else -> "Some of its saved data could not be erased, and Manage accounts keeps saying so. YouTube's site may also still be signed in to it on this phone. The account does not open here again, and you can end the sign-in in your Google Account under Your devices"
            } + (if (forgotten) "" else if (people.failed) ". $FAILED" else ". “$FINISH” ${if (state is State.Choosing) "below" else "in Settings"} tries again. $AGAIN") + if (counted) "" else ". $UNCOUNTED"
            if (state is State.Choosing) state = State.Choosing(text) else tell(text, open = true)
        }
    }

    /** Erases what the applet itself kept for an account. The list of owners stays until the browser's part is gone too, so a stopped clean-up starts again. False when something is left. */
    private suspend fun erase(handle: String): Boolean {
        (owners(handle) + traced(handle)).forEach { Drafts.forget(settings(it, handle)) }
        return withContext(Dispatchers.IO) { files(handle) }
    }
    private fun files(handle: String): Boolean {
        // When nobody can say which channels there were, something may be left. What is known goes all the same.
        val known = scopes(handle) != null && marks(handle) != null && marks("$handle again") != null
        val kept = (owners(handle) + traced(handle)).flatMap {
            listOf(Images.erase(activity.cacheDir, it), Stores.erase(activity, settings(it, handle))) }
        // A damaged version of what all accounts share may name this one, and nobody can take out a part of it.
        val forgotten = SHARED.map { Stores.forget(activity, it) }
        return Images.erase(activity.cacheDir, face(handle)) && kept.all { it } && forgotten.all { it } && known
    }

    /** The scopes that were ever used in a profile: one for each channel. */
    private fun owners(handle: String) = scopes(handle).orEmpty()
    /** The channels that are written down for somebody, in the list as well. */
    private fun channels(person: Person) = owners(person.handle) + people.all.filter { it.handle == person.handle && it.owner.isNotEmpty() }.map { it.owner }
    /** Null when it is there but can't be read. */
    private fun scopes(handle: String): Set<String>? = written(handle)?.plus(loose[handle].orEmpty())
    private fun written(handle: String): Set<String>? = try { store.getStringSet(People.OWNERS + handle, null).orEmpty() } catch (_: Exception) { null }

    /** Closes one person's session completely before another opens, so two people are never open at once. */
    private fun enter(person: Person, adding: Boolean = false, approved: String = "", deliberate: Boolean = adding || approved.isNotEmpty()) {
        if (person.handle in removed || !people.opens(person)) return choose()
        attempt = Attempt(person, adding, deliberate)
        val last = shut(State.Opening(person))
        // Their own look from the start, when it is clear which of their channels opens.
        owners(person.handle).singleOrNull()?.let { wear(Theme.named(Lenient(Stores.open(activity, settings(it, person.handle))).getString("theme", null))) }
        if (!person.guest) signedOut = null
        opening = scope.launch {
            withTimeoutOrNull(5_000) { while (last != null && !last.session.closed) delay(20) }
            try { connect(person, adding, approved, deliberate) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                Log.w("applet", "session did not open", failure)
                state = State.Broken(person)
            }
        }
    }

    /** Closes what is open and opens nothing. The person says who watches. */
    private fun choose(note: String = "") { signedOut = null; shut(State.Choosing(note)) }

    /** Ends the open session and shows [next] at once. */
    private fun shut(next: State): Live? {
        opening?.cancel()
        val player = desk?.player ?: retiring
        desk?.close()
        state = next
        checking = false
        told = null
        val last = live
        live = null
        last?.scope?.cancel()
        stand().clear()
        // This ends the session's pages before it returns, and their sound with them.
        last?.session?.close()
        player?.audio?.gone()
        retiring = null
        return last
    }

    /** The player of somebody whose things are closed already, for as long as its page may still be heard. */
    internal var retiring by mutableStateOf<Player?>(null)
        private set
    /** Whatever may be heard now, or in a moment. Every screen has a button that stops it. */
    internal val sounding: Player? get() = desk?.player?.takeIf { it.sounding } ?: retiring
    /** The window of Android that waits for silence. */
    private var exiting: Job? = null
    /** The link outside YouTube that is not in front yet. */
    private var linking: Job? = null
    /** Something newer was asked for, or the person goes back or away. A window or a link that still waits does not open any more. */
    internal fun stays() { exiting?.cancel(); exiting = null; linking?.cancel(); linking = null }
    /** The page that plays is confirmed silent, and so is one that is on its way out. */
    private fun hushed(player: Player?) = sounding == null && player?.audio?.quiet != false
    /**
     * The only way to a window of Android or a page of the browser, which cover the button that stops the sound. With nothing to hear [open]
     * runs in this very call. Otherwise it waits until the browser confirms the silence, for five seconds in all, and only
     * runs when nothing else was asked for meanwhile, the page and its proof are the same and [still] agrees. When only
     * the proof is another one, the person still looks at what they pressed, so they hear that it did not open.
     */
    internal fun leaves(still: () -> Boolean = { true }, open: () -> Unit) {
        stays()
        val desk = desk
        val player = desk?.player
        if (hushed(player)) { if (still()) open(); return }
        val place = desk?.place
        val proof = desk?.live?.main?.now
        val video = player?.id
        val shown = desk?.showing
        val covered = checking
        fun here() = this.desk === desk && desk?.place === place && player?.id == video && desk?.showing === shown && checking == covered && foreground
        val own = scope.launch(start = CoroutineStart.LAZY) {
            val silent = withTimeoutOrNull(5_000) {
                player?.settle()
                snapshotFlow { hushed(player) }.first { it }
            } == true
            if (!here()) return@launch
            if (desk?.live?.main?.now != proof) return@launch tell(UNOPENED, open = true)
            if (!still()) return@launch
            if (silent) open() else tell("The video could not be stopped yet. Try again in a moment.", open = true)
        }
        exiting = own
        own.invokeOnCompletion { if (exiting === own) exiting = null }
        own.start()
    }
    /** Moksha's own settings are a window over everything too. A button of [from] opens them only while that is still what is open. */
    internal fun mokshaSettings(from: Desk? = desk) = leaves({ desk === from }) { MokshaSettings.show(activity) }
    /** Ends what is open while its session stays. The button that stops its sound outlives it, until the browser confirms silence or ends the page. */
    private fun retire(now: Live) {
        val player = desk?.player
        desk?.close()
        if (player?.audio?.may != true) return
        retiring = player
        scope.launch {
            do delay(50) while (retiring === player && player.audio.may && !now.session.closed)
            if (now.session.closed) player.audio.gone()
            if (retiring === player) retiring = null
        }
    }

    /** The person said to open the one that was found. It counts for the session that opens now, and never for a later one. */
    fun allow(found: State.Found) { if (state === found && allowed(found)) enter(found.person, attempt.adding, found.owner) }
    /** Another channel has to be written down before it opens, so while nothing can be, only one that already is may open. */
    fun allowed(found: State.Found) = !people.frozen || found.owner in channels(found.person)

    /** Opens a session and stays with it. A phone that is only slow to start its browser gets a few more tries before the person is asked. */
    private suspend fun connect(person: Person, adding: Boolean, approved: String, deliberate: Boolean) {
        var pause = 500L
        var tries = 0
        while (true) {
            var opened: Session? = null
            // The yes is for this one try, also when no session comes of it.
            val approval = approved.takeIf { tries == 0 }.orEmpty()
            try {
                opened = Session.open(activity, Bindings.CONFIG, Bindings.MODULE, profile = person.handle.ifEmpty { null })
                val session = opened
                val now = Live(session, person, scope, approval)
                now.deliberate = deliberate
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
    private fun broken(now: Live, unkept: Boolean = false, loud: Boolean = false) {
        if (live !== now || now.over) return
        now.over = true
        // A session that ended no longer says that its website was closed.
        now.website = false
        retire(now)
        told = null
        state = State.Broken(now.person, unkept, loud)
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
            home()
            tell("Incognito closed because the browser signed in", open = true)
            return
        }
        if (phase == "guest" && !now.person.guest) { if (desk != null) expired(now.person) }
        else if (held != null) {
            if (desk?.owner == held.owner || !strange(now, held.owner, phase) || now.approves(held.owner)) admit(now, held.owner)
            else { now.approves(""); retire(now); told = null; state = State.Found(held.owner, now.person) }
        }
    }

    /**
     * Whether nobody expects [owner] here. Someone who chose to be a guest expects no account at all. A browser that was
     * used before may hold another channel now. One that no channel is known of says nothing either way.
     */
    private fun strange(now: Live, owner: String, phase: String): Boolean {
        if (phase != "ready" || now.person.privateViewing) return false
        if (now.person.guest) return true
        val before = channels(now.person)
        return before.isNotEmpty() && owner !in before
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
        if (!silent(now)) { if (live === now && desk == null) broken(now, loud = true); return }
        if (live !== now || now.over || !foreground || now.website || now.asked) return
        try { now.session.loadPath(MAIN, "/") } catch (failure: ClientFailure) { Log.w("applet", "page did not load again ${failure.code}") }
    }

    /** Whether the browser confirms that the page in [context] has no sound. Nothing is loaded or shown there before it has. */
    private suspend fun silent(now: Live, context: String = MAIN): Boolean {
        repeat(4) { turn ->
            if (turn > 0) delay(300)
            if (live !== now || now.over) return false
            // The page that plays has one owner of its sound, who knows then that it is silent.
            if (context == PLAYER) return desk?.player?.audio?.silent() == true
            if (try { now.session.setAudioMuted(context, true) } catch (_: ClientFailure) { false }) return true
        }
        return false
    }

    /** Google's own pages, in front, in a profile that nobody else uses. */
    private suspend fun signIn(now: Live) {
        if (live !== now || now.over || now.asked || now.website) return
        // From here somebody may be signed in there, whatever the page says later.
        if (!people.shown(now.person)) { state = State.SigningIn(now.person, refused = true); return }
        now.asked = true
        now.main.resting = true
        if (!silent(now)) { now.asked = false; return broken(now, loud = true) }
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

    private var looking: Job? = null
    /**
     * The page that browses never has sound, also while the person looks at it. Only then may a video run in it, after
     * their own Play. The page hears that every second, so a new page in it hears it too.
     */
    private fun seen(now: Live, shown: Boolean) {
        looking?.cancel()
        looking = now.scope.launch {
            var tries = 0
            var loud = 0
            while (live === now && (shown || ++tries <= 40)) {
                val on = shown && foreground
                val said = silent(now)
                // A visit does not go on in a browser that no longer says that the page is silent.
                if (shown && live === now && !said && ++loud == 2) {
                    try { now.session.showWebsite(MAIN, false) } catch (_: ClientFailure) { broken(now, loud = true) }
                    tell(LOUD, open = true)
                    return@launch
                }
                if (said) loud = 0
                val done = listen(now, on)
                if (!shown && done) return@launch
                delay(if (shown) 1_000 else 250)
            }
        }
    }
    /** True once the browser and the page have both taken it. */
    private suspend fun listen(now: Live, on: Boolean): Boolean {
        val said = try { now.session.setAudioMuted(MAIN, true) } catch (_: ClientFailure) { false }
        return try { now.session.control(MAIN, "visit", args("on" to on), Json) { JSONObject(it).optBoolean("done") } } catch (_: ClientFailure) { false } && said
    }

    /** The headphones are gone, or a call comes in. Whatever has sound stops, and nothing goes on by itself. */
    fun quiet() {
        desk?.player?.pause()
        live?.let { if (it.website) it.scope.launch { listen(it, false) } }
    }

    private suspend fun react(now: Live, signal: SessionSignal) {
        if (live !== now) return
        when (signal) {
            // The chat belongs to nobody, so it proves nothing about the account.
            is SessionSignal.Account -> if (!signal.verified && signal.context != CHAT) (if (signal.context == PLAYER) now.playing else now.main).lost()
            is SessionSignal.Website -> {
                // Both pages share one browser profile, so either can change the account of the other.
                if (signal.context == PLAYER) { now.playing.resting = signal.visible; desk?.player?.visited(signal.visible) }
                else { now.website = signal.visible; now.main.resting = signal.visible; if (signal.visible) desk?.let { it.player.yields(); it.sheet = null }; if (signal.context == CHAT) desk?.chat?.visited(signal.visible) else seen(now, signal.visible) }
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
        if (known(now.person)) expired(now.person) else home(before)
    }

    /** Opens the things of the proven account. The same account keeps what it had open. */
    private fun admit(now: Live, owner: String) {
        if (desk?.owner == owner || now.person.privateViewing && !now.guest) return
        val person = now.person
        if (desk != null || now.admitted) {
            // The session's pages belong to the one before, or to the time before YouTube signed this account out. The same profile opens again with new ones.
            now.over = true
            retire(now)
            told = null
            state = State.Opening(person)
            now.scope.launch { runCatching { now.session.flushProfile() }; if (live === now) enter(person, deliberate = now.deliberate) }
            return
        }
        now.approves("")
        // What is written down about this profile may have changed since it opened.
        if (!people.opens(person)) return choose()
        // Google's page never opened here, so nobody can say who signed in. It is not used for a new sign-in any more.
        if (!now.guest && people.unused(person)) { people.shown(person); return choose("Somebody is already signed in to YouTube in a browser that was meant for a new account. Nothing of that account is shown") }
        val scopes = channels(person)
        // While something can't be explained nothing is written down, not even a guest. A channel that nobody wrote down stays closed then.
        if (people.frozen) { if (!now.guest && owner !in scopes) return choose(stuck) }
        // Without these the next start would not know the account, or could not erase what it keeps when it is removed.
        else if (now.deliberate && (person.handle in unsaved || owner !in written(person.handle).orEmpty())) {
            // From its first channel on, every one of this account is written down.
            if (scopes.isEmpty() && !person.guest && !known(person) && traced(person.handle).isEmpty()) traces.edit().putBoolean(COUNTED + person.handle, true).commit()
            if (!store.edit().putStringSet(People.OWNERS + person.handle, scopes + owner).commit()) { unsaved += person.handle; return broken(now, unkept = true) }
            unsaved -= person.handle
        }
        // A start that nobody asked anything of writes nothing about the accounts. The channel is remembered for a removal.
        if (!person.guest && (person.handle in unsaved || owner !in written(person.handle).orEmpty()) && !trace(person.handle, owner)) return broken(now, unkept = true)
        loose[person.handle] = loose[person.handle].orEmpty() + owner
        if (!now.guest && !person.guest) { if (!known(person) && !people.keep(person)) return broken(now, unkept = true); if (now.deliberate) people.choose(person) }
        attempt = Attempt(person, false)
        now.admitted = true
        // Earlier builds wrote no channel next to the name. With one channel ever used here the name can only be its own.
        val sole = !person.guest && scopes.all { it == owner }
        if (sole && scopes.isNotEmpty()) people.name(Person(person.handle, owner = owner), sole = true)
        val next = Desk(this, now, owner, activity)
        shapes = Shapes()
        checking = false
        if (!person.privateViewing) wear(Theme.named(next.prefs.theme))
        state = State.Open(next)
        if (next.prefs.lost) tell("What was saved here for this account can't be read. It was left as it is", "Try again", open = true) { reread() }
        else if (next.prefs.fixed) tell("Part of what was saved here for this account is damaged. What can be read is shown, and nothing new is saved", if (next.prefs.back) "Settings" else "Try again", open = true) { if (next.prefs.back) desk?.takeIf { it === next }?.settings() else reread() }
        // Who watches was picked, but the next start will not know it.
        else if (people.failed) tell(FAILED, open = true)
        else if (people.asks && !people.frozen && !person.privateViewing) tell(UNPICKED, open = true)
        // An earlier build kept no channel, and a new sign-in has none yet, so the person is told whose this is.
        var named = scopes.isNotEmpty() || person.guest
        if (!now.guest) next.scope.launch {
            val page = next.feeds.info("page:/feed/library")
            launch {
                snapshotFlow { page.value?.optJSONObject("head") }.collect { head ->
                    val name = head?.optString("title").orEmpty()
                    if (name.isNotEmpty() && !named) { named = true; tell("You're using YouTube as $name") }
                    val complete = name.isNotEmpty() && head!!.optString("avatar").isNotEmpty()
                    if (name.isNotEmpty() && !person.guest) people.name(Person(person.handle, name, head!!.optString("handle"), head.optString("avatar"), owner = owner), sole, save = now.deliberate && complete)
                    if (complete) now.deliberate = false
                }
            }
            // The name and picture of a new account or another channel are on this page. The first rows are not kept waiting for it.
            if (person.guest || next.face.owner == owner) return@launch
            withTimeoutOrNull(20_000) { snapshotFlow { next.feeds.list("/").known }.first { it } }
            // This is the one page that loads for a tab nobody opened, so it waits until the account is in front, proven, and stays so.
            fun there() = desk === next && next.inSight && next.proven
            do { snapshotFlow { there() }.first { it }; delay(1_500) } while (!there())
            next.load(Place.Page("/feed/library"))
        }
    }

    var foreground by mutableStateOf(false)
        private set

    fun visible(shown: Boolean) {
        foreground = shown
        if (!shown) stays()
        if (shown && state is State.Broken) return retry()
        val now = live ?: return
        for (proof in listOf(now.main, now.playing)) {
            proof.resting = !shown || proof === now.main && now.website
            if (shown && !proof.resting && (desk != null || now.waiting && proof === now.main) && (proof === now.main || stand().playerHeld)) proof.lost()
        }
        if (shown) desk?.player?.woken()
        else { recall(now); desk?.drafts?.flush(); desk?.player?.stopped(); now.scope.launch { if (!now.guest) runCatching { now.session.flushProfile() } } }
    }

    /**
     * Back while the cover is up. It ends a visit that is still on its way, so the cover goes as soon as the account is
     * proven again. Nothing behind the cover hears of it, because nobody can see what it would change.
     */
    fun uncover(): Boolean {
        val now = live ?: return false
        if (!checking || desk == null) return false
        recall(now)
        return true
    }

    /** Ends a visit that is not in front yet. The account is asked for again, at once or as soon as the applet is back. */
    private fun recall(now: Live) {
        val left = now.coming ?: return
        if (now.website) return
        now.coming = null
        now.visits++
        now.main.resting = !foreground
        left.cancel()
        now.scope.launch { left.join(); again(now) }
    }

    /** Cover the previous account before navigation can replace its document. The [context] shows the page. */
    fun website(path: String, title: String, context: String = MAIN, shown: () -> Unit = {}) {
        val source = desk ?: return
        val now = source.live
        if (now.person.privateViewing) return tell("Leave Incognito to open YouTube pages", "Leave", open = true) { leavePrivate() }
        if (live !== now || !foreground || now.over || checking || now.website) return
        if (now.main.held.value?.owner != source.owner) return tell("Wait for YouTube to verify this page and try again", open = true)
        val visit = now.visits
        // What plays has to be silent before anything covers it. The page that opens is another one and is muted by itself.
        leaves({ live === now && !now.over && now.visits == visit && !now.website }) { visit(source, visit, path, title, context, shown) }
    }

    private fun visit(source: Desk, visit: Int, path: String, title: String, context: String, shown: () -> Unit) {
        val now = source.live
        fun current() = live === now && desk === source && !now.over && now.visits == visit
        hide()
        now.main.resting = true
        now.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val own = coroutineContext.job
            now.coming = own
            var silent = true
            var asked = false
            val opened = try {
                current() && foreground && (context != CHAT || withContext(NonCancellable) { source.chat.ready() }) && silent(now, context).also { silent = it } && current() && foreground && now.session.loadPath(context, path) && current() && foreground && hushed(source.player) &&
                    now.session.also { asked = true }.showWebsite(context, WebsiteSheet(title, when (context) { CHAT -> "www.youtube.com"; PLAYER -> "m.youtube.com"; else -> "m.youtube.com · no sound here" }, stand().paint(palette.paper), stand().paint(palette.accent)))
            } catch (failure: ClientFailure) {
                if (failure.code == FailureCode.contextReplaced) broken(now)
                false
            } catch (left: CancellationException) {
                // The browser drops a page that it has not shown yet. One that came up in this very moment goes again before the account is asked for.
                if (now.coming !== own && live === now && !now.over) withContext(NonCancellable) {
                    if (asked) try { now.session.showWebsite(context, false) } catch (_: ClientFailure) { broken(now) }
                    if (context == CHAT) source.chat.stayed()
                }
                throw left
            }
            if (now.coming === own) now.coming = null
            // The page that came to the front counts as a visit of its own, so only the account is compared.
            if (opened && live === now && desk === source && !now.over) shown()
            if (!opened && context == CHAT) source.chat.stayed()
            if (!opened && current()) {
                now.main.resting = !foreground
                // A video that was started again from outside, as from the notification, is an answer of its own.
                if (hushed(source.player)) tell(if (silent) "YouTube could not open this page" else LOUD, open = true)
                again(now)
            }
        }
    }

    /** Outside links never inherit the signed-in browser. */
    fun browse(url: String) {
        val source = desk ?: return
        val now = source.live
        if (live !== now || !foreground || now.over || checking || now.website) return
        leaves({ live === now && !now.over && !now.website }) { link(source, url) }
    }

    /** Anything newer cancels this one, and the browser then drops the link that it has not shown yet. It opens over the page it was pressed on, or not at all. */
    private fun link(source: Desk, url: String) {
        val now = source.live
        val place = source.place
        val shown = source.showing
        val proof = now.main.now
        fun here() = desk === source && source.place === place && source.showing === shown && !checking && !now.over && foreground && hushed(source.player)
        linking = now.scope.launch {
            var silent = true
            var same = true
            val opened = try {
                silent = silent(now)
                same = now.main.now == proof
                silent && same && here() && now.session.openLink(MAIN, url)
            } catch (failure: ClientFailure) {
                if (failure.code == FailureCode.contextReplaced) broken(now)
                false
            }
            if (!opened && here()) {
                if (!silent) tell(LOUD, open = true)
                else if (!same) tell(UNOPENED, open = true)
                else if (MokshaSettings.engine(activity).supportsOutsideLinks) tell("This link did not open", open = true)
                else tell("Outside links need WebView and a separate sign-in", "Settings", open = true) { mokshaSettings(source) }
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
        const val UNOPENED = "This did not open. Try again in a moment."
        const val STALE = "The account that was open last doesn't fit what is saved about it, so it stays closed. Its data was left as it is. Pick another account or watch as a guest. The choice lasts until the app is closed, and then you will be asked again"
        const val LOUD = "This phone's browser did not confirm that YouTube's pages stay silent, so none was opened. Try again, or update Android System WebView"
        private const val TRIES = 5
        const val UNREAD = "The list of accounts on this phone can't be read. It was left as it is. You can try to read it again or watch as a guest, but no account can be opened or added"
        const val FAILED = "This phone did not write down the last change to the accounts, and only a new start can tell what is saved. Until then no account can be added, moved or removed, and a choice lasts until the app is closed. Free some space, close the applet completely and open it again"
        const val UNPICKED = "This phone could not save your choice. It lasts until the app is closed, and then you will be asked again. Free some space and pick the account once more"
        const val COUNTED = "all "
        /** What is written down about all accounts together. */
        private val SHARED = listOf("app", Stores.PEOPLE, "traces")
        const val RETURN = "Go back to the last saved settings"
        const val RETURNS = "After going back the newest change may be missing. A copy of the damaged version stays on this phone, and removing an account can delete it"
        const val RETURNED = "The last saved settings are back. The newest change may be missing. Choose an account or watch as a guest"
        private const val FULL = "${Stores.KEPT} damaged versions are kept on this phone already, and none of them is deleted for another one. Nothing was changed"
        const val FINISH = "Finish removing"
        private const val AGAIN = "It can help to close the applet completely first"
        private const val PARTLY = "removed partly"
        /** What a removal can't promise when an earlier version did not write down every channel. */
        const val UNCOUNTED = "An older version did not write down every channel, so drafts and settings of a channel used only then may still be on this phone. Nothing opens them. Clearing the applet's storage in Android's settings removes them, together with every other account"
        const val FIXED = "Part of what is saved about the accounts on this phone is damaged. All of it was left as it is. Nothing opens before you choose. The choice lasts until the app is closed, and then you will be asked again. None can be added, changed or removed, and Incognito is off"
        const val FROZEN = "Something saved about an account on this phone doesn't fit together. It was left as it is. Accounts that aren't part of it still open. A choice made now lasts until the app is closed. After that the app starts with the account that was saved before, or asks again. None can be added, changed or removed, and Incognito is off"
    }
}
