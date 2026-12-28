package messaging.android

import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import messaging.client.*
import messaging.client.Card

internal enum class Page {
    HOME,
    CHAT,
    DETAILS,
    SETTINGS,
    BLOCKED,
    MY_HANDLE,
    FIND_HANDLE,
    FIRST_CONTACTS,
    RELAYS,
    TRANSFER,
    ADD,
    ENTER,
    REQUEST,
    REVIEW,
    INVITES,
    PENDING,
    PROFILES,
    SHARE,
    GROUP,
    MEMBER,
    PIN,
    QUIET,
    IDENTITY,
    SEND_CARD,
    NAME_HISTORY,
    CARD,
    PRIVACY,
}

internal enum class PinMode {
    SET,
    OPEN,
    ALTERNATE,
}

internal enum class Popup {
    TOPICS,
    NEW_TOPIC,
    ACTION,
    MOVE,
    REMOVE,
    BLOCK,
    LEAVE,
    EXPEL,
    PHOTO,
}

/**
 * A listed profile. The ID says where it is stored, not who it is. A new profile can take the place of
 * an erased one, so whatever acts on a row later compares [identity] as well.
 */
internal class ProfileRow(
    val id: String,
    val name: String,
    val locked: Boolean,
    /** Its storage can't be read, so nobody knows whether it has a lock. Says nothing else. */
    val unavailable: Boolean,
    val vacant: Boolean = false,
    val look: Look = Look(),
    val alerts: Boolean = false,
    val invites: Int? = null,
    val unread: Int = 0,
    val identity: String = "",
    val quiet: Quiet = Quiet(),
    /** Null unless this identity opted in and its ordinary inbox is available. */
    val pendingCount: Int? = null,
)

internal class ClientModel(application: Application, private val handle: SavedStateHandle) :
    AndroidViewModel(application) {
    private val worker = Delivery.worker
    val navigation = NavigationReport()
    val photoDownloads = PhotoDownloads(application)

    fun record(event: NavigationEvent) {
        if (!hidden && !locked && !obscured && !moving && !failed && page != Page.PIN)
            navigation.record(event)
    }

    var profile by mutableStateOf(Profiles.current(application))
        private set

    var profiles by mutableStateOf(listOf<ProfileRow>())
        private set

    // The profile that asked for its removal, with the end times of invitations its service did not
    // confirm as withdrawn. Only that profile can go on without them, and only until it is left.
    private var refusal by mutableStateOf<Pair<String, List<Long>>?>(null)
    val unrevoked
        get() = refusal?.takeIf { it.first == profile }?.second.orEmpty()

    /** How the open profile looks to its owner. Only this device has it. */
    var look by mutableStateOf(Look())
        private set

    /** The invitation to review and the one to show, if one was chosen from a list. */
    var reviewing by mutableStateOf<Invitation?>(null)
    var inviteShown by mutableStateOf("")

    /** Shows only guests of one invitation, by its ID and label. */
    var guests by mutableStateOf<Pair<String, String>?>(null)

    fun showGuests(id: String, label: String) {
        home()
        guests = id to label
    }

    fun request(id: String) {
        page(Page.REQUEST)
        selection = id
    }

    val voices = Voices(application, viewModelScope)

    suspend fun fetchVoice(chat: String, topic: String, post: String): ByteArray {
        val source = session
        return withContext(worker) {
            check(session === source)
            source.engine.download(chat, topic, post)
        }
    }

    suspend fun dueVoices(days: Int) = withContext(worker) { session.engine.dueVoices(days) }

    /**
     * Stores it for sending with its bars and length, or nothing of it. Its ID was given when it
     * was recorded, so another try is the same message.
     */
    fun sendVoice(place: Place, draft: VoiceDraft) {
        if (place.profile != profile) return
        voices.stop()
        runAction({
            val note = VoiceNote(draft.wave, draft.seconds)
            attach(place.chat, place.topic, "Voice.m4a", "audio/mp4", draft.data, draft.id, note)
            // On the main thread, and also if its page was left meanwhile.
            viewModelScope.launch { if (voices.drafts[place] === draft) voices.drafts.remove(place) }
        }) {
            scrollRequest++
        }
    }

    fun openAt(chat: Chat, topic: Topic, post: Post) {
        open(chat, topic)
        reveal = post.id
    }

    /** The name and photo being edited, while its page is open or its photo is being chosen. */
    var card by mutableStateOf<CardDraft?>(null)
        private set

    // Choosing a photo leaves the app, which can lock it. Come back to the editor afterwards.
    private var choosing = false

    fun editCard() {
        val view = state ?: return
        val old = card
        if (old?.profile == profile && old.identity == view.identity) return
        card = CardDraft(profile, view.identity, view.card)
    }

    private fun forgetCard() {
        choosing = false
        cardTurn++
        card = null
    }

    private fun showCard() {
        if (!choosing || card?.profile != profile || locked || hidden) return
        choosing = false
        if (page == Page.HOME) page = Page.IDENTITY
    }

    fun saveCard(draft: CardDraft) {
        if (draft !== card || draft.reading) return
        val name = draft.name
        val photo = draft.photo
        var stored = false
        runAction({ stored = setIdentity(name, photo, draft.was) }) {
            val view = state ?: return@runAction
            card = CardDraft(profile, view.identity, view.card).apply { changed = !stored }
            if (stored) page(Page.SEND_CARD)
        }
    }

    // The last choice counts, whether that is another photo or none.
    private var cardTurn = 0

    fun dropCardPhoto() {
        cardTurn++
        card?.apply {
            photo = ""
            reading = false
            broken = false
        }
    }

    fun startCardPhoto(id: String, identity: String) {
        if (card?.profile != id || card?.identity != identity) return
        startPhoto(id, identity)
        handle["photoShared"] = true
        choosing = true
    }

    // Nothing is stored here. The photo goes into the editor that asked for it, if it is still there.
    private fun cardPhoto(uri: android.net.Uri?) {
        val draft = card
        if (uri == null || draft == null) return showCard()
        val turn = ++cardTurn
        draft.reading = true
        draft.broken = false
        val app = getApplication<Application>()
        viewModelScope.launch {
            val small =
                withContext(Dispatchers.Default) {
                    runCatching {
                            app.contentResolver.openInputStream(uri)!!.use {
                                shrinkPhoto(
                                    it.bounded(32 * 1024 * 1024),
                                    128,
                                    CARD_PHOTO,
                                    listOf(80, 60, 40, 25),
                                )
                            }
                        }
                        .getOrNull()
                        ?.let { java.util.Base64.getEncoder().encodeToString(it) }
                        ?.takeIf { Card.validPhoto(it) }
                }
            if (turn != cardTurn || draft !== card) return@launch
            draft.reading = false
            if (small == null) draft.broken = true else draft.photo = small
            showCard()
        }
        showCard()
    }

    /** The very card on the screen. A newer one needs a new look. */
    var offered by mutableStateOf<Card?>(null)
        private set

    var newerCard by mutableStateOf(false)
        private set

    private var cardFrom = Page.PENDING

    fun reviewCard(chat: Chat) {
        val from = if (page == Page.DETAILS) Page.DETAILS else Page.PENDING
        page(Page.CARD)
        cardFrom = from
        selection = chat.id
        offered = chat.offered
    }

    fun answerCard(id: String, card: Card, use: Boolean) {
        var made = false
        runAction({ made = answerCard(id, card, use) }) {
            val next = current?.offered
            if (made || next == null) back()
            else {
                offered = next
                newerCard = true
            }
        }
    }

    suspend fun storage(): Storage? =
        withContext(worker) { runCatching { session.engine.storage() }.getOrNull() }

    /** The profile whose look is being edited. */
    var styling by mutableStateOf("")
    var presented by mutableStateOf<Presented?>(null)

    // "Show QR" on another card. Opens that profile's invitations once it is open and unlocked.
    private var sharing: Pair<String, String>? = null

    var relayAddress by mutableStateOf("")
    var sponsorID by mutableStateOf("")

    // Read names on the device only. A profile with a device lock stays unnamed.
    fun loadProfiles() {
        val app = getApplication<Application>()
        val shown = profile
        if (locked) return forgetProfiles()
        val request = ++listing
        viewModelScope.launch {
            val rows =
                withContext(worker) {
                    Profiles.list(app).map { id ->
                        val view = runCatching { Delivery.get(app, id).view() }.getOrNull()
                        // The open one is unlocked, or this list could not be on screen.
                        val open = view?.takeIf { !it.deviceLock || id == shown }
                        val style = if (open == null) Look() else Delivery.look(app, id)
                        val counted = open?.takeIf {
                            it.access == Access.NORMAL && it.name.isNotBlank() &&
                                style.showsCounts(it.identity)
                        }
                        ProfileRow(
                            id,
                            open?.name.orEmpty(),
                            view != null && open == null,
                            view == null,
                            view != null && vacant(app, id),
                            style,
                            Delivery.enabled(app),
                            open?.activeInvites(),
                            counted?.chats?.sumOf { it.unread } ?: 0,
                            view?.identity.orEmpty(),
                            open?.quiet ?: Quiet(),
                            counted?.pending()?.todo,
                        )
                    }
                }
            // It shows what that profile's reader may see. Another one, or a lock, ends that.
            if (request == listing) profiles = rows
        }
    }

    private var listing = 0

    /** Rows read for an unlocked profile must not outlive it, not even for one frame. */
    private fun forgetProfiles() {
        listing++
        profiles = emptyList()
    }

    /** Changes the look of any profile here, unless it was erased or replaced meanwhile. */
    fun decorate(id: String, identity: String, done: () -> Unit = {}, edit: (Look) -> Look) {
        if (busy || locked || hidden || failed) return
        busy = true
        error = 0
        brokenPhoto = null
        val app = getApplication<Application>()
        viewModelScope.launch {
            var saved = false
            try {
                val next =
                    withContext(worker) {
                        Delivery.requireSame(app, id, identity)
                        edit(Delivery.look(app, id)).also { Delivery.saveLook(app, id, it) }
                    }
                if (id == profile) look = next
                saved = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: ProfileReplaced) {
                error = R.string.profile_changed
            } catch (_: Exception) {
                error = R.string.look_failed
            } finally {
                busy = false
            }
            loadProfiles()
            if (saved && !locked) done()
            settle()
        }
    }

    /** Opens the invitations of one profile. Another profile opens first, and may ask to unlock. */
    fun share(id: String, identity: String) {
        if (busy || locked) return
        if (id == profile && identity == state?.identity) return page(Page.SHARE)
        change(id, null, identity, true)
    }

    private fun showShare() {
        if (sharing != profile to state?.identity || locked || hidden) return
        sharing = null
        page(Page.SHARE)
    }

    fun present(item: InviteView) {
        if (item.open)
            present(item.id, item.code, item.origin, item.uses, item.until)
    }

    fun present(id: String, code: String, origin: String, uses: Int, until: Long) {
        val next = Presented(profile, state?.identity.orEmpty(), id, code, inviteLink(origin, code), uses, until)
        if (!locked && !hidden && valid(next)) presented = next else error = R.string.invite_over
    }

    /** Asked again with every change, so a late answer can't keep or bring back a used code. */
    fun valid(item: Presented) =
        item.profile == profile && state?.let(item::stillOpen) == true

    /** Runs only if this code still works. A screen can be a moment behind its end. */
    fun whileOffered(
        id: String,
        code: String,
        origin: String,
        until: Long,
        action: (String) -> Unit,
    ) {
        val offer = Presented(profile, state?.identity.orEmpty(), id, code, inviteLink(origin, code), 1, until)
        if (!locked && !hidden && valid(offer)) action(offer.link) else error = R.string.invite_over
    }

    fun inviteOnce() {
        if (state?.relays?.any { it.selected && it.paused } == true) {
            error = R.string.service_paused
            return
        }
        var id = ""
        runAction({ id = invite() }) {
            state?.requests?.firstOrNull { it.id == id }?.let { r ->
                r.invite?.let { present(r.id, it, r.route, 1, r.expires) }
            }
        }
    }


    val canAdd
        get() =
            profiles.isNotEmpty() &&
                (profiles.size < Profiles.LIMIT || profiles.any { it.vacant && it.id != profile })

    /**
     * Opens another profile, or a new one for null. [carry] is saved there before this one lets go
     * of it. Until then nothing changes here, so a refusal leaves this profile open and in sync.
     */
    fun switchTo(next: String?, carry: Invitation? = null, identity: String? = null) {
        if (!locked) change(next, carry, identity)
    }

    // While this is set the profile on screen is about to be replaced.
    private var moving = false

    // [identity] is the one its row showed. Without it only the place counts, as for a new setup.
    private fun change(
        next: String?,
        carry: Invitation?,
        identity: String? = null,
        share: Boolean = false,
    ) {
        if (busy || hidden || failed || !::session.isInitialized || next == profile) return
        busy = true
        error = 0
        val app = getApplication<Application>()
        val source = session
        val from = profile
        viewModelScope.launch {
            var ready = false
            try {
                val (id, target) =
                    withContext(worker) {
                        val known = Profiles.list(app)
                        if (next != null && identity != null)
                            Delivery.requireSame(app, next, identity)
                        // An abandoned setup is used again before another one is added.
                        val id =
                            next
                                ?: known.firstOrNull { it != from && vacant(app, it) }
                                ?: Profiles.newID()
                        if (id !in known && known.size >= Profiles.LIMIT) throw ProfilesFull()
                        val target = Delivery.get(app, id)
                        target.lock()
                        if (carry != null)
                            try {
                                target.holdInvitation(carry.code, carry.origin)
                            } catch (e: VaultFailure) {
                                Delivery.reload(id)
                                throw e
                            }
                        id to target
                    }
                ready = true
                navigation.setRecording(false)
                moving = true
                polling?.cancel()
                generation++
                forgetProfiles()
                presented = null
                sharing = null
                forgetCard()
                voices.forget()
                home()
                obscured = true
                var seen = Look()
                state =
                    withContext(worker) {
                        seen = Delivery.look(app, id)
                        if (carry != null)
                            source.engine.dropInvitation(carry.code, carry.origin)
                        source.engine.lock()
                        val fresh = id !in Profiles.list(app)
                        Profiles.select(app, id)
                        session = Session(id, target)
                        if (fresh) Push.added(app, id)
                        target.view()
                    }
                profile = id
                look = seen
                locked = state!!.deviceLock
                expanded = emptySet()
                announce = carry != null
                if (share) sharing = id to state!!.identity
                if (foreground) resume()
                showHeld()
                showShare()
            } catch (e: CancellationException) {
                throw e
            } catch (_: InviteLimit) {
                error = R.string.invites_full_there
            } catch (_: ProfilesFull) {
                error = R.string.profiles_full
            } catch (_: ProfileReplaced) {
                error = R.string.profile_changed
                loadProfiles()
            } catch (_: Exception) {
                // Before that point only the other profile was touched. This one still works.
                if (ready) failed = true else error = R.string.profile_closed
            } finally {
                busy = false
                moving = false
                obscured = false
            }
            settle()
        }
    }

    private class ProfilesFull : Exception()

    // Called on the worker only.
    private fun vacant(app: Application, id: String) =
        runCatching { Delivery.get(app, id).vacant }.getOrDefault(false)

    // A profile named by one of our own alerts, until it can be opened.
    private var wanted: String? = null

    private var wantedUntil = 0L

    /** Continue what had to wait for a lock, a hidden inbox or another action. */
    private fun settle() {
        hold()
        val target = wanted ?: return
        if (state == null || busy || hidden || obscured || failed) return
        val app = getApplication<Application>()
        // Unlocking much later is no longer an answer to that alert.
        val late = android.os.SystemClock.elapsedRealtime() > wantedUntil
        if (late || target == profile || target !in Profiles.list(app)) {
            wanted = null
            return
        }
        if (!locked) {
            wanted = null
            change(target, null)
            return
        }
        // Leave a locked profile only for one with its own lock. Anything else waits here.
        viewModelScope.launch {
            val guarded =
                withContext(worker) {
                    runCatching { Delivery.get(app, target).view().deviceLock }.getOrDefault(false)
                }
            if (guarded && locked && !busy && wanted == target) {
                wanted = null
                change(target, null)
            }
        }
    }

    /**
     * Stops before erasing if a code could still reach a profile that no longer exists. [anyway]
     * answers exactly that refusal, for this profile, and nothing else.
     */
    fun removeProfile(anyway: Boolean) {
        if (busy || hidden || locked || failed || !::session.isInitialized) return
        if (anyway && unrevoked.isEmpty()) return
        busy = true
        error = 0
        refusal = null
        val app = getApplication<Application>()
        val source = session
        val gone = profile
        viewModelScope.launch {
            try {
                val left =
                    if (anyway) emptyList()
                    else withContext(worker) { Delivery.withdraw(source.engine) }
                if (left.isNotEmpty()) refusal = gone to left
                else {
                    navigation.setRecording(false)
                    moving = true
                    polling?.cancel()
                    generation++
                    forgetProfiles()
                    presented = null
                    forgetCard()
                    voices.forget()
                    obscured = true
                    var seen = Look()
                    val view =
                        withContext(worker) {
                            check(session === source && source.id == gone)
                            runCatching { source.engine.registerPush(null) }
                            Delivery.erase(app, gone)
                            val id = Profiles.current(app)
                            session = Session(id, Delivery.get(app, id))
                            seen = Delivery.look(app, id)
                            session.engine.lock()
                            session.engine.view()
                        }
                    arrived.removeAll { it.profile == gone }
                    home()
                    profile = session.id
                    look = seen
                    state = view
                    locked = view.deviceLock
                    expanded = emptySet()
                    if (foreground) resume()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
                moving = false
                obscured = false
            }
            settle()
        }
    }

    // Opened links and scanned codes. Memory only, until an unlocked profile has stored them.
    // A scan belongs to the profile that started it. A link has none.
    private class Arrival(val item: Invitation, val profile: String?) {
        fun fits(id: String) = profile == null || profile == id
    }

    private val arrived = mutableListOf<Arrival>()
    private var announce = false

    private fun arrive(item: Invitation, owner: String?) {
        if (owner != null && owner !in Profiles.list(getApplication())) return
        arrived.removeAll {
            it.item.code == item.code && it.item.origin == item.origin && it.profile == owner
        }
        arrived.add(Arrival(item, owner))
        if (arrived.size > 8) arrived.removeAt(0)
        hold()
    }

    // Nothing arrives while a profile is being switched, erased or covered. [settle] comes back
    // for it. The worker checks again before writing, because a change can start meanwhile.
    private fun hold() {
        if (!::session.isInitialized || state == null || busy || obscured) return
        if (locked || hidden || failed) return
        val ready = arrived.filter { it.fits(profile) }
        if (ready.isEmpty()) return
        arrived.removeAll(ready)
        val source = session
        viewModelScope.launch {
            // Each entry leaves this list once it is stored or refused.
            val left = ready.toMutableList()
            var full = false
            try {
                val next =
                    withContext(worker) {
                        while (left.isNotEmpty()) {
                            val entry = left.first()
                            if (session !== source || !entry.fits(source.id)) break
                            if (source.engine.view().access != Access.NORMAL) break
                            try {
                                source.engine.holdInvitation(entry.item.code, entry.item.origin)
                            } catch (_: InviteLimit) {
                                full = true
                            }
                            left.removeAt(0)
                        }
                        source.engine.view()
                    }
                arrived.addAll(0, left)
                // Another profile may be open by now. This one shows it when it returns.
                if (session === source && left.size < ready.size) {
                    publish(next)
                    if (full) error = R.string.invites_full
                    else {
                        announce = true
                        showHeld()
                    }
                }
                // That change may have looked for waiting entries before these came back.
                if (left.isNotEmpty() && session !== source) hold()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                arrived.addAll(0, left)
                if (session === source) failed = true
            }
        }
    }

    /** Scanned codes and pasted links wait for the same review as opened ones. */
    fun review(item: Invitation) = arrive(item, profile)

    // A scan leaves the app for the camera or the picture chooser. The inbox can lock, rotate or
    // lose its process meanwhile, so only the saved state knows what is under way.
    private val captures = java.io.File(application.cacheDir, "camera")
    private var problem by mutableStateOf<Pair<String, Int>?>(null)
    val scanProblem
        get() = problem?.takeIf { it.first == profile }?.second ?: 0

    /** Remembers which profile scans. Returns the file for the camera, if it is the source. */
    fun startScan(camera: Boolean): java.io.File? {
        endScan()
        problem = null
        handle["scanProfile"] = profile
        if (!camera) return null
        captures.mkdirs()
        return java.io.File.createTempFile("code-", ".jpg", captures).also {
            handle["scanFile"] = it.name
        }
    }

    /** Without a result. Also deletes a picture nobody read. */
    fun endScan(issue: Int = 0) {
        handle.remove<String>("scanFile")?.let { java.io.File(captures, it).delete() }
        val owner = handle.remove<String>("scanProfile")
        if (issue != 0) problem = (owner ?: profile) to issue
    }

    fun photographed(success: Boolean) {
        val name = handle.get<String>("scanFile")
        if (!success || name == null) return endScan()
        handle.remove<String>("scanFile")
        val file = java.io.File(captures, name)
        read({ file.inputStream() }) { file.delete() }
    }

    fun picked(uri: android.net.Uri?) {
        if (uri == null) return endScan()
        val reader = getApplication<Application>().contentResolver
        read({ reader.openInputStream(uri)!! }) {}
    }

    private var brokenPhoto by mutableStateOf<String?>(null)
    val photoFailed
        get() = brokenPhoto
    val photoProblem
        get() = brokenPhoto != null && brokenPhoto == styling

    // Choosing a photo leaves the app too, so the saved state remembers whose look it is for.
    fun startPhoto(id: String, identity: String) {
        photoTurn++
        brokenPhoto = null
        handle["photoProfile"] = id
        handle["photoIdentity"] = identity
        handle.remove<Boolean>("photoShared")
    }

    // The last choice counts, whether that is another photo or none. Reading one takes a moment.
    private var photoTurn = 0

    fun removePhoto(id: String, identity: String) {
        photoTurn++
        decorate(id, identity) { it.without() }
    }

    /** Saved even while locked, but only for the profile that asked and still exists. */
    fun portrait(uri: android.net.Uri?) {
        val id = handle.remove<String>("photoProfile") ?: return
        val identity = handle.remove<String>("photoIdentity") ?: return
        if (handle.remove<Boolean>("photoShared") == true) return cardPhoto(uri)
        if (uri == null) return
        val turn = ++photoTurn
        val app = getApplication<Application>()
        viewModelScope.launch {
            val saved =
                runCatching {
                    val small =
                        withContext(Dispatchers.Default) {
                            app.contentResolver.openInputStream(uri)!!.use {
                                shrinkPhoto(it.bounded(32 * 1024 * 1024))
                            }
                        }
                    if (turn != photoTurn) return@launch
                    withContext(worker) {
                        Delivery.requireSame(app, id, identity)
                        Delivery.look(app, id).with(photo = checkNotNull(small)).also {
                            Delivery.saveLook(app, id, it)
                        }
                    }
                }
            saved.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            if (turn != photoTurn) return@launch loadProfiles()
            val next = saved.getOrNull()
            if (next == null) brokenPhoto = id else if (id == profile) look = next
            loadProfiles()
        }
    }

    /** Decodes in memory even while locked. The result waits for its own, unlocked profile. */
    private fun read(open: () -> java.io.InputStream, done: () -> Unit) {
        val owner = handle.remove<String>("scanProfile")
        if (owner == null) {
            done()
            return
        }
        viewModelScope.launch {
            val text =
                try {
                    withContext(Dispatchers.Default) {
                        runCatching { readCode(open().use { it.bounded(32 * 1024 * 1024) }) }
                            .getOrNull()
                    }
                } finally {
                    done()
                }
            val item = text?.let(::parseInvitation)
            when {
                item != null -> arrive(item, owner)
                text == null -> problem = owner to R.string.no_code
                text.startsWith("sprigs://relay/") -> problem = owner to R.string.service_code
                else -> problem = owner to R.string.not_invite
            }
            if (item == null && !locked) showProblem()
        }
    }

    // Locking left the scan page. Return there if the scan has something to say.
    private fun showProblem() {
        if (scanProblem != 0 && page == Page.HOME && !hidden && state?.name?.isNotEmpty() == true)
            page(Page.ENTER)
    }

    // Show the review once. Leaving it keeps the invitation in the inbox.
    private fun showHeld() {
        val view = state ?: return
        if (!announce || locked || hidden || view.name.isEmpty() || view.pendingInvites.isEmpty())
            return
        announce = false
        // New links still go to Pending, but cannot replace a link already under review.
        if (page == Page.REVIEW && reviewing != null) return
        reviewing = view.pendingInvites.first()
        page(Page.REVIEW)
    }

    fun accept(item: Invitation, service: String) {
        var connection = ""
        runAction({ connection = connect(item.code, service) }) {
            selection = connection
            page(Page.REQUEST)
        }
    }

    /** A profile with its client. Only the worker replaces it, so the two never disagree there. */
    private class Session(val id: String, val engine: Messenger) {
        val photos = PhotoCache()
    }

    private fun canLoadPhotos(source: Session) =
        session === source && source.id == profile && foreground && !hidden && !locked &&
            !obscured && !moving && !failed

    suspend fun photo(
        chat: String,
        topic: String,
        post: String,
        file: Attachment,
        automatic: Boolean = true,
    ): ByteArray {
        val source = session
        check(canLoadPhotos(source))
        val bytes = source.photos.load(file) {
            check(canLoadPhotos(source))
            check(!automatic || photoDownloads.canStart())
            val transfer = withContext(worker) {
                check(session === source)
                source.engine.preparePhoto(chat, topic, post, file)
            }
            check(canLoadPhotos(source))
            check(!automatic || photoDownloads.canStart())
            withContext(Dispatchers.IO) { transfer() }
        }
        check(canLoadPhotos(source))
        return bytes
    }

    fun cachedPhoto(file: Attachment): ByteArray? =
        if (::session.isInitialized && canLoadPhotos(session)) session.photos.get(file) else null

    fun sentPhoto(id: String, bytes: ByteArray) {
        if (canLoadPhotos(session)) {
            currentTopic?.posts?.firstOrNull { it.id == id && it.mine }?.file?.let {
                session.photos.put(it, bytes)
            }
        }
    }

    @Volatile private lateinit var session: Session
    private var polling: Job? = null
    val syncing
        get() = polling?.isActive == true

    var foreground by mutableStateOf(false)
        private set

    private var generation = 0
    var state by mutableStateOf<InboxView?>(null)
        private set

    var locked by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var error by mutableIntStateOf(0)
    var page by mutableStateOf(Page.HOME)
    var popup by mutableStateOf<Popup?>(null)
    var pinMode by mutableStateOf(PinMode.OPEN)
    var selection by mutableStateOf("")
    var branch by mutableStateOf(MAIN)
    var post by mutableStateOf("")
    var inputCode by mutableStateOf("")
    var query by mutableStateOf("")
    var chatFilter by mutableStateOf(ChatFilter.ALL)
    var inboxQuery by mutableStateOf("")
    var notice by mutableStateOf<Pair<String, String>?>(null)
    var obscured by mutableStateOf(false)
    var expanded by mutableStateOf(setOf<String>())
    var draft by mutableStateOf("")
    var scrollRequest by mutableIntStateOf(0)
    var reveal by mutableStateOf<String?>(null)
    var target by mutableStateOf("")
    var searching by mutableStateOf(false)
    val hidden
        get() = state?.access != Access.NORMAL

    val current
        get() = state?.chats?.find { it.id == selection }

    val currentTopic
        get() = current?.topics?.find { it.id == branch }

    init {
        // Read this now. A result can arrive and take it over before the cleanup below runs.
        val expected = handle.get<String>("scanFile")
        viewModelScope.launch {
            try {
                var seen = Look()
                state =
                    withContext(worker) {
                        // Remove temporary captures left by a process death.
                        // One may still belong to a scan whose result is on its way.
                        captures.listFiles()?.forEach { if (it.name != expected) it.delete() }
                        application.cacheDir
                            .listFiles()
                            ?.filter { it.name.startsWith("voice-") && it.name.endsWith(".m4a") }
                            ?.forEach { it.delete() }
                        session = Session(profile, Delivery.get(application, profile))
                        seen = Delivery.look(application, profile)
                        session.engine.view()
                    }
                look = seen
                locked = state!!.deviceLock
                settle()
            } catch (_: Exception) {
                failed = true
            }
        }
    }

    fun incoming(intent: Intent?) {
        if (intent == null) return
        // Reopened from the list of recent apps. Its alert or link was handled then.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val target = Profiles.ofAlert(intent)
        if (target != null) {
            wanted = target
            wantedUntil = android.os.SystemClock.elapsedRealtime() + 120000
            // Opening an alert leaves a hidden inbox, as putting the app away does.
            if (state != null && hidden && !busy) runAction({ lock() }) { home() } else settle()
            return
        }
        val uri = intent.data ?: return
        intent.data = null
        if (intent.action != Intent.ACTION_VIEW) return
        // The strict parser decides. Opening a link never contacts any service.
        arrive(parseInvitation(uri.toString()) ?: return, null)
    }

    fun resume() {
        if (!foreground) record(NavigationEvent.FOREGROUND)
        foreground = true
        polling?.cancel()
        polling =
            viewModelScope.launch {
                while (isActive) {
                    if (!locked && !failed && state?.name?.isNotEmpty() == true) {
                        val looking = !hidden
                        try {
                            val before = state?.revision
                            val next =
                                withContext(worker) {
                                    val (id, engine) = session.run { id to engine }
                                    // What waited for the end of quiet time has been seen now.
                                    if (looking) engine.seen()
                                    engine.sync()
                                    Push.refresh(getApplication<Application>(), engine, id)
                                    engine.pollIntroductions()
                                    if (engine.revisionNumber != before) engine.view() else null
                                }
                            if (next != null) publish(next, true)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            failed = true
                        }
                    }
                    withContext(Dispatchers.IO) { delay(2100) }
                }
            }
    }

    fun stop() {
        if (foreground) record(NavigationEvent.BACKGROUND)
        foreground = false
        generation++
        polling?.cancel()
        if (state?.deviceLock == true) locked = true
        notice = null
        if (locked || hidden) navigation.setRecording(false)
        if (locked) forgetProfiles()
        if (locked || hidden) presented = null
        if (locked || hidden) voices.forget() else voices.leave()
        if (::session.isInitialized && (hidden || locked || page == Page.PIN)) {
            // Cover the last frame until every pending PIN operation and the lock
            // have finished, even when the user immediately reopens the app.
            obscured = true
            home()
            viewModelScope.launch {
                val next =
                    withContext(worker) {
                        session.engine.lock()
                        session.engine.view()
                    }
                publish(next)
                // A switch or removal under way uncovers the inbox itself.
                if (!moving) obscured = false
                settle()
            }
        }
    }

    fun unlocked() {
        locked = false
        showHeld()
        showProblem()
        showShare()
        showCard()
        settle()
    }

    private fun publish(next: InboxView, incoming: Boolean = false) {
        if ((state?.revision ?: -1) > next.revision) return
        val previous = state
        state = next
        if (hidden) navigation.setRecording(false)
        if (previous?.access != Access.NORMAL || previous?.name.isNullOrEmpty()) {
            hold()
            if (next.name.isNotEmpty() && previous?.name?.isEmpty() == true) {
                announce = announce || next.pendingInvites.isNotEmpty()
                showHeld()
            }
        }
        if (!foreground && next.deviceLock && !locked) {
            locked = true
            navigation.setRecording(false)
            forgetProfiles()
        }
        if (locked || obscured || !foreground || presented != null) {
            notice = null
            return
        }
        if (hidden) notice = null
        else if (
            incoming &&
                previous?.access == Access.NORMAL &&
                page == Page.CHAT &&
                !searching &&
                popup == null
        ) {
            notice = next.newAlertSince(previous, selection, branch) ?: notice
        }
        val renewal = previous?.requests?.find { it.id == selection }?.replaces
        if (page == Page.REQUEST && renewal != null && next.requests.none { it.id == selection }) {
            val chat = next.chats.firstOrNull { it.id == renewal }
            if (
                chat != null &&
                    previous.requests.first { it.id == selection }.fingerprint == chat.safety
            )
                open(chat)
            else home()
            return
        }
        if (page == Page.REQUEST && next.chats.any { it.id == selection && !it.closed })
            open(current!!)
    }

    // Only the worker touches private keys, disk or the network.
    suspend fun report(origin: String, provider: String): RelayReport? =
        withContext(worker) {
            runCatching { session.engine.relayReport(origin, provider) }.getOrNull()
        }

    fun runAction(block: Messenger.() -> Unit, done: () -> Unit = {}) {
        if (busy) return
        busy = true
        perform(true, done, block)
    }

    fun perform(block: Messenger.() -> Unit) = perform(false, {}, block)

    private fun perform(interactive: Boolean, done: () -> Unit, block: Messenger.() -> Unit) {
        if (failed || !::session.isInitialized) {
            busy = false
            return
        }
        if (interactive) error = 0
        val epoch = generation
        val origin = page
        val source = session
        viewModelScope.launch {
            try {
                val next =
                    withContext(worker) {
                        // An edit belongs to the profile it was made in, or to none.
                        if (session !== source) return@withContext null
                        source.engine.block()
                        source.engine.view()
                    }
                if (next == null || session !== source) return@launch
                publish(next)
                if (epoch == generation && (origin == page || origin == Page.PIN)) done()
            } catch (e: CancellationException) {
                throw e
            } catch (_: VaultFailure) {
                failed = true
            } catch (_: InvalidInvitation) {
                error = R.string.expired
            } catch (_: InviteLimit) {
                error = R.string.invites_limit
            } catch (_: InvitesUnsupported) {
                error = R.string.invites_unsupported
            } catch (_: RelayPaused) {
                error = R.string.service_paused
            } catch (_: MediaGone) {
                error = R.string.voice_gone
            } catch (_: DownloadLimited) {
                error = R.string.media_limited
            } catch (issue: ReplyPending) {
                error =
                    if (issue.stage == ReplyStage.CLEANUP) R.string.handle_cleanup
                    else R.string.handle_pending
            } catch (issue: DirectoryFailure) {
                error =
                    when (issue.status) {
                        400 -> R.string.handle_bad
                        403 -> R.string.handle_review
                        404 -> R.string.handle_missing
                        409 -> R.string.handle_conflict
                        412 -> R.string.handle_changed
                        429 -> R.string.handle_limited
                        else -> R.string.handle_unavailable
                    }
            } catch (_: java.io.IOException) {
                error = R.string.relay_fail
            } catch (_: Exception) {
                error = R.string.bad_input
            } finally {
                if (interactive) {
                    busy = false
                    settle()
                }
            }
        }
    }

    // Pages with more than one way in.
    private val cameFrom = mutableMapOf<Page, Page>()
    val cardTarget: String?
        get() = if (cameFrom[Page.SEND_CARD] == Page.DETAILS) selection else null

    fun page(p: Page) {
        error = 0
        notice = null
        popup = null
        if (p != Page.ENTER) problem = null
        if (p != Page.PROFILES) styling = ""
        if (p != Page.INVITES) inviteShown = ""
        if (p != Page.REVIEW) reviewing = null
        if (p != Page.CARD) {
            offered = null
            newerCard = false
        }
        // Leaving the editor drops what wasn't saved, and a photo still being read.
        if (p != Page.IDENTITY && !choosing && card != null) forgetCard()
        if (p == Page.IDENTITY && page in setOf(Page.SETTINGS, Page.PRIVACY)) cameFrom[p] = page
        if (p == Page.NAME_HISTORY && page in setOf(Page.IDENTITY, Page.PRIVACY)) cameFrom[p] = page
        if (p == Page.SEND_CARD) cameFrom[p] = page
        refusal = null
        if (p != Page.CHAT) {
            searching = false
            query = ""
        }
        page = p
    }

    fun home() {
        page(Page.HOME)
        chatFilter = ChatFilter.ALL
        guests = null
        selection = ""
        branch = MAIN
        draft = ""
        post = ""
        query = ""
        inboxQuery = ""
        searching = false
        target = ""
        inputCode = ""
    }

    fun back() {
        if (presented != null) {
            presented = null
            return
        }
        if (page == Page.PROFILES && styling.isNotEmpty()) {
            styling = ""
            return
        }
        if (popup != null) {
            popup = null
            error = 0
            return
        }
        if (page == Page.CHAT && searching) {
            searching = false
            query = ""
            return
        }
        if (page == Page.PIN && busy) return
        when (page) {
            Page.DETAILS -> page(Page.CHAT)
            Page.MEMBER -> page(Page.DETAILS)
            Page.MY_HANDLE,
            Page.BLOCKED,
            Page.PROFILES,
            Page.QUIET,
            Page.PRIVACY,
            Page.TRANSFER -> page(Page.SETTINGS)
            Page.IDENTITY -> page(cameFrom[page] ?: Page.SETTINGS)
            Page.SEND_CARD -> page(cameFrom[page] ?: Page.IDENTITY)
            Page.NAME_HISTORY -> page(cameFrom[page] ?: Page.IDENTITY)
            Page.CARD -> page(if (hidden) Page.DETAILS else cardFrom)
            Page.SHARE -> page(Page.PROFILES)
            Page.INVITES ->
                if (inviteShown.isNotEmpty()) inviteShown = "" else page(Page.ADD)
            Page.RELAYS -> if (sponsorID.isNotBlank()) page(Page.DETAILS) else page(Page.SETTINGS)
            Page.PIN -> {
                if (pinMode == PinMode.OPEN) page(Page.SETTINGS) else home()
            }
            Page.HOME -> if (hidden) runAction({ lock() }) { home() }
            else -> home()
        }
    }

    fun open(chat: Chat, topic: Topic = chat.preferred(), unread: Boolean = false) {
        selection = chat.id
        branch = topic.id
        record(NavigationEvent.SELECTION)
        scrollRequest++
        draft = topic.draft
        reveal = if (unread || draft.isBlank()) topic.latestUnread?.id else null
        query = ""
        inboxQuery = ""
        searching = false
        page(Page.CHAT)
    }

    /** Whether the open chat is really on screen. A presented code covers all of it. */
    val reading
        get() =
            foreground &&
                !locked &&
                !obscured &&
                presented == null &&
                page == Page.CHAT &&
                popup == null &&
                !searching

    fun readVisible(id: String, topic: String, through: String) {
        if (reading && selection == id && branch == topic) perform { read(id, topic, through) }
    }

    fun edit(value: String) {
        val id = selection
        val t = branch
        draft = value
        perform { draft(id, t, value) }
    }

    /** When the button last sent something. It turns into the microphone then. */
    var sentAt = -1000L
        private set

    fun sendNow(body: String, title: String? = null) {
        val id = selection
        val t = branch
        var opened = ""
        runAction({ opened = send(id, t, body, title) }) {
            sentAt = android.os.SystemClock.elapsedRealtime()
            if (page == Page.CHAT && selection == id && branch == t) {
                val chat = current ?: return@runAction
                if (title != null) open(chat, chat.topic(opened))
                else {
                    if (draft == body) draft = ""
                    reveal = null
                    scrollRequest++
                }
            }
        }
    }

    fun connect(code: String?) {
        if (state?.relays?.any { it.selected && it.paused } == true) {
            sponsorID = ""
            page(Page.RELAYS)
            return
        }
        var connection = ""
        runAction({ connection = if (code == null) invite() else connect(code) }) {
            inputCode = ""
            selection = connection
            page(Page.REQUEST)
        }
    }

    fun pin(mode: PinMode) {
        navigation.setRecording(false)
        pinMode = mode
        page(Page.PIN)
    }

    fun hide(topicOnly: Boolean) {
        val id = selection
        val t = if (topicOnly) branch else null
        if (state?.hasPin != true) {
            target = if (topicOnly) "topic" else "chat"
            pin(PinMode.SET)
        } else runAction({ hide(id, t) }) { home() }
    }

    fun submitPin(pin: String) {
        val id = selection
        val t = branch
        val action = target
        val mode = pinMode
        var ok = true
        runAction({
            when (mode) {
                PinMode.SET -> {
                    setPin(pin)
                    if (action == "topic" || action == "chat")
                        hide(id, if (action == "topic") t else null)
                }
                PinMode.OPEN -> ok = unlock(pin)
                PinMode.ALTERNATE -> addAlternate(pin)
            }
        }) {
            if (ok) {
                home()
                expanded = emptySet()
            } else error = R.string.pin_invalid
        }
    }

    override fun onCleared() {
        polling?.cancel()
        voices.forget()
        endScan()
    }
}

class MainActivity : ComponentActivity() {
    private val model by viewModels<ClientModel>()
    private var pendingUnlock: (() -> Unit)? = null
    private val systemLock =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val success = pendingUnlock
            pendingUnlock = null
            if (it.resultCode == RESULT_OK) success?.invoke()
        }

    // Registered with the activity, not with a screen. Locking removes every screen, and rotation
    // or a new process must still find the receiver of a result.
    private val photograph =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { model.photographed(it) }
    private val choose =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { model.picked(it) }
    private val portrait =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { model.portrait(it) }
    private val scanner =
        object : Scanner {
            override fun portrait(profile: String, identity: String) {
                try {
                    model.startPhoto(profile, identity)
                    portrait.launch(arrayOf("image/*"))
                } catch (_: Exception) {
                    model.portrait(null)
                }
            }

            override fun shared(profile: String, identity: String) {
                try {
                    model.startCardPhoto(profile, identity)
                    portrait.launch(arrayOf("image/*"))
                } catch (_: Exception) {
                    model.portrait(null)
                }
            }

            override fun camera() {
                try {
                    val file = checkNotNull(model.startScan(true))
                    val owner = "$packageName.camera"
                    photograph.launch(FileProvider.getUriForFile(this@MainActivity, owner, file))
                } catch (_: Exception) {
                    model.endScan(R.string.no_camera)
                }
            }

            override fun picture() {
                try {
                    model.startScan(false)
                    choose.launch(arrayOf("image/*"))
                } catch (_: Exception) {
                    model.endScan(R.string.no_code)
                }
            }
        }

    @Suppress("DEPRECATION")
    private fun authenticate(done: () -> Unit) {
        val guard = getSystemService(KeyguardManager::class.java)
        if (!guard.isDeviceSecure) {
            model.error = R.string.no_lock
            return
        }
        val name = getString(R.string.product_name)
        if (Build.VERSION.SDK_INT >= 29) {
            BiometricPrompt.Builder(this)
                .setTitle(name)
                .setDeviceCredentialAllowed(true)
                .build()
                .authenticate(
                    CancellationSignal(),
                    mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(
                            result: BiometricPrompt.AuthenticationResult
                        ) {
                            done()
                        }
                    },
                )
        } else {
            pendingUnlock = done
            systemLock.launch(guard.createConfirmDeviceCredentialIntent(name, null))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        // A recreated activity can carry an old intent. Its link was handled already.
        if (savedInstanceState == null) model.incoming(intent)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) nightColors else paperColors) {
                CompositionLocalProvider(LocalScanner provides scanner) {
                    Root(model, ::authenticate)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        model.incoming(intent)
    }

    override fun onStart() {
        super.onStart()
        Delivery.foreground = true
        Push.start(applicationContext)
        getSystemService(android.app.NotificationManager::class.java)
            .cancel(Profiles.tag(Profiles.current(this)), 300)
        Delivery.clearTemporary(this)
        model.resume()
    }

    override fun onStop() {
        model.stop()
        Delivery.foreground = false
        super.onStop()
    }
}

@Composable
private fun Root(vm: ClientModel, auth: (() -> Unit) -> Unit) {
    val state = vm.state
    BackHandler(enabled = !vm.locked && (vm.page != Page.HOME || vm.hidden || vm.popup != null || vm.presented != null)) {
        vm.back()
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
            when {
                vm.failed -> Text(stringResource(R.string.save_fail), Modifier.padding(28.dp))
                state == null ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                vm.obscured -> Unit
                vm.locked -> Locked(vm) { auth(vm::unlocked) }
                state.name.isEmpty() ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = 510.dp)) { Welcome(vm) }
                    }
                vm.presented != null ->
                    PresentScreen(state, vm.presented!!) { vm.presented = null }
                else -> {
                    if (vm.foreground && !vm.hidden) {
                        vm.photoDownloads.ObserveNetwork()
                        if (vm.photoDownloads.automatic) IncomingPhotos(vm, state)
                    }
                    if (vm.error != 0 && vm.popup == null) ErrorLine(vm)
                    BoxWithConstraints(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        val split =
                            maxWidth >= 700.dp &&
                                state.chats.isNotEmpty() &&
                                vm.page in setOf(Page.HOME, Page.CHAT, Page.DETAILS)
                        Row(
                            Modifier.widthIn(max = if (split) 1150.dp else 600.dp).fillMaxHeight()
                        ) {
                            if (split) {
                                Column(Modifier.width(310.dp).padding(end = 14.dp)) {
                                    Inbox(vm, state)
                                }
                                VerticalDivider()
                                Spacer(Modifier.width(16.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                when (vm.page) {
                                    Page.HOME ->
                                        if (split) {
                                            Box(
                                                Modifier.fillMaxSize(),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Small(stringResource(R.string.select_chat))
                                            }
                                        } else Inbox(vm, state)
                                    Page.CHAT -> Conversation(vm, state)
                                    Page.DETAILS -> Details(vm, state)
                                    Page.SETTINGS -> Settings(vm, state, auth)
                                    Page.MY_HANDLE,
                                    Page.FIND_HANDLE,
                                    Page.FIRST_CONTACTS -> HandleScreen(vm, state)
                                    Page.BLOCKED -> Blocked(vm, state)
                                    Page.RELAYS -> RelaysScreen(vm, state)
                                    Page.TRANSFER -> TransferScreen(vm, state)
                                    Page.ADD,
                                    Page.ENTER -> Connect(vm)
                                    Page.REQUEST -> RequestScreen(vm, state)
                                    Page.REVIEW -> ReviewScreen(vm, state)
                                    Page.INVITES -> InvitesScreen(vm, state)
                                    Page.PENDING -> PendingScreen(vm, state)
                                    Page.PROFILES -> ProfilesScreen(vm, state)
                                    Page.SHARE -> ShareScreen(vm, state)
                                    Page.GROUP,
                                    Page.MEMBER -> GroupEditor(vm, state)
                                    Page.PIN -> PinScreen(vm)
                                    Page.QUIET -> QuietScreen(vm, state)
                                    Page.IDENTITY -> IdentityScreen(vm, state)
                                    Page.SEND_CARD -> SendCardScreen(vm, state)
                                    Page.NAME_HISTORY -> NameHistoryScreen(vm, state)
                                    Page.CARD -> CardScreen(vm, state)
                                    Page.PRIVACY -> PrivacyScreen(vm, state)
                                }
                            }
                        }
                    }
                    if (vm.popup != null) PopupScreen(vm, state)
                }
            }
        }
    }
}
