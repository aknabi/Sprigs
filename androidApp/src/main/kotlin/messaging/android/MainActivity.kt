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
    PROFILES,
    GROUP,
    MEMBER,
    PIN,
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
}

internal class ProfileRow(
    val id: String,
    val name: String,
    val locked: Boolean,
    val vacant: Boolean = false,
)

internal class ClientModel(application: Application, private val handle: SavedStateHandle) :
    AndroidViewModel(application) {
    private val worker = Delivery.worker
    var profile by mutableStateOf(Profiles.current(application))
        private set

    var profiles by mutableStateOf(listOf<ProfileRow>())
        private set

    // End times of invitations a service did not confirm as withdrawn.
    var unrevoked by mutableStateOf(listOf<Long>())
    var relayAddress by mutableStateOf("")
    var sponsorID by mutableStateOf("")

    // Read names on the device only. A profile with a device lock stays unnamed.
    fun loadProfiles() {
        val app = getApplication<Application>()
        viewModelScope.launch {
            profiles =
                withContext(worker) {
                    Profiles.list(app).map { id ->
                        val view = runCatching { Delivery.get(app, id).view() }.getOrNull()
                        ProfileRow(
                            id,
                            view?.name.orEmpty(),
                            view?.deviceLock == true,
                            vacant(app, id),
                        )
                    }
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
    fun switchTo(next: String?, carry: Invitation? = null) {
        if (!locked) change(next, carry)
    }

    private fun change(next: String?, carry: Invitation?) {
        if (busy || hidden || failed || !::engine.isInitialized || next == profile) return
        busy = true
        error = 0
        val app = getApplication<Application>()
        val source = engine
        val from = profile
        viewModelScope.launch {
            var ready = false
            try {
                val (id, target) =
                    withContext(worker) {
                        val known = Profiles.list(app)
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
                polling?.cancel()
                generation++
                home()
                obscured = true
                state =
                    withContext(worker) {
                        if (carry != null) source.dropInvitation(carry.code, carry.origin)
                        source.lock()
                        val fresh = id !in Profiles.list(app)
                        Profiles.select(app, id)
                        engine = target
                        if (fresh) Push.added(app, id)
                        target.view()
                    }
                profile = id
                locked = state!!.deviceLock
                expanded = emptySet()
                announce = carry != null
                if (foreground) resume()
                showHeld()
            } catch (e: CancellationException) {
                throw e
            } catch (_: InviteLimit) {
                error = R.string.invites_full_there
            } catch (_: ProfilesFull) {
                error = R.string.profiles_full
            } catch (_: Exception) {
                // Before that point only the other profile was touched. This one still works.
                if (ready) failed = true else error = R.string.profile_closed
            } finally {
                busy = false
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

    /** Continue what had to wait for a lock, a hidden inbox or another action. */
    private fun settle() {
        hold()
        val target = wanted ?: return
        if (state == null || busy || hidden || obscured || failed) return
        val app = getApplication<Application>()
        if (target == profile || target !in Profiles.list(app)) {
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

    /** Stops before erasing if a code could still reach a profile that no longer exists. */
    fun removeProfile(anyway: Boolean) {
        if (busy || hidden || locked) return
        busy = true
        error = 0
        val app = getApplication<Application>()
        val gone = profile
        viewModelScope.launch {
            try {
                val left =
                    if (anyway) emptyList() else withContext(worker) { engine.withdrawInvitations() }
                unrevoked = left
                if (left.isNotEmpty()) return@launch
                polling?.cancel()
                generation++
                obscured = true
                val next =
                    withContext(worker) {
                        runCatching { engine.registerPush(null) }
                        Delivery.erase(app, gone)
                        val id = Profiles.current(app)
                        engine = Delivery.get(app, id)
                        engine.lock()
                        id to engine.view()
                    }
                arrived.removeAll { it.profile == gone }
                home()
                profile = next.first
                state = next.second
                locked = next.second.deviceLock
                expanded = emptySet()
                if (foreground) resume()
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
                obscured = false
            }
            settle()
        }
    }

    // Opened links and scanned codes. Memory only, until an unlocked profile has stored them.
    // A scan belongs to the profile that started it. A link has none.
    private class Arrival(val item: Invitation, val profile: String?)

    private val arrived = mutableListOf<Arrival>()
    private var announce = false

    private fun arrive(item: Invitation, owner: String?) {
        if (owner != null && owner !in Profiles.list(getApplication())) return
        arrived.removeAll { it.item == item && it.profile == owner }
        arrived.add(Arrival(item, owner))
        if (arrived.size > 8) arrived.removeAt(0)
        hold()
    }

    private fun hold() {
        if (!::engine.isInitialized || state == null || locked || hidden || failed) return
        val ready = arrived.filter { it.profile == null || it.profile == profile }
        if (ready.isEmpty()) return
        arrived.removeAll(ready)
        val source = engine
        viewModelScope.launch {
            for (entry in ready) {
                try {
                    val next =
                        withContext(worker) {
                            source.holdInvitation(entry.item.code, entry.item.origin)
                            source.view()
                        }
                    // Another profile may be open by now. This one shows it when it returns.
                    if (engine !== source) continue
                    publish(next)
                    announce = true
                    showHeld()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: InviteLimit) {
                    error = R.string.invites_full
                } catch (_: IllegalStateException) {
                    // A hidden inbox opened first. Wait until it closes.
                    arrived.add(entry)
                } catch (_: Exception) {
                    if (engine === source) failed = true
                }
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
        page(Page.REVIEW)
    }

    fun accept(item: Invitation, service: String) {
        var connection = ""
        runAction({ connection = connect(item.code, service) }) {
            selection = connection
            page(Page.REQUEST)
        }
    }

    private lateinit var engine: Messenger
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
                state =
                    withContext(worker) {
                        // Remove temporary captures left by a process death.
                        // One may still belong to a scan whose result is on its way.
                        captures.listFiles()?.forEach { if (it.name != expected) it.delete() }
                        application.cacheDir
                            .listFiles()
                            ?.filter { it.name.startsWith("voice-") && it.name.endsWith(".m4a") }
                            ?.forEach { it.delete() }
                        engine = Delivery.get(application, profile)
                        engine.view()
                    }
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
            settle()
            return
        }
        val uri = intent.data ?: return
        intent.data = null
        if (intent.action != Intent.ACTION_VIEW) return
        // The strict parser decides. Opening a link never contacts any service.
        arrive(parseInvitation(uri.toString()) ?: return, null)
    }

    fun resume() {
        foreground = true
        polling?.cancel()
        polling =
            viewModelScope.launch {
                while (isActive) {
                    if (!locked && !failed && state?.name?.isNotEmpty() == true) {
                        try {
                            val before = state?.revision
                            val next =
                                withContext(worker) {
                                    engine.sync()
                                    Push.refresh(getApplication<Application>(), engine, profile)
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
        foreground = false
        generation++
        polling?.cancel()
        if (state?.deviceLock == true) locked = true
        notice = null
        if (::engine.isInitialized && (hidden || locked || page == Page.PIN)) {
            // Cover the last frame until every pending PIN operation and the lock
            // have finished, even when the user immediately reopens the app.
            obscured = true
            home()
            viewModelScope.launch {
                val next =
                    withContext(worker) {
                        engine.lock()
                        engine.view()
                    }
                publish(next)
                obscured = false
                settle()
            }
        }
    }

    fun unlocked() {
        locked = false
        showHeld()
        showProblem()
        settle()
    }

    private fun publish(next: InboxView, incoming: Boolean = false) {
        if ((state?.revision ?: -1) > next.revision) return
        val previous = state
        state = next
        if (previous?.access != Access.NORMAL || previous?.name.isNullOrEmpty()) {
            hold()
            if (next.name.isNotEmpty() && previous?.name?.isEmpty() == true) {
                announce = announce || next.pendingInvites.isNotEmpty()
                showHeld()
            }
        }
        if (!foreground && next.deviceLock) locked = true
        if (locked || obscured || !foreground) {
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
            runCatching { engine.relayReport(origin, provider) }.getOrNull()
        }

    fun runAction(block: Messenger.() -> Unit, done: () -> Unit = {}) {
        if (busy) return
        busy = true
        perform(true, done, block)
    }

    fun perform(block: Messenger.() -> Unit) = perform(false, {}, block)

    private fun perform(interactive: Boolean, done: () -> Unit, block: Messenger.() -> Unit) {
        if (failed || !::engine.isInitialized) {
            busy = false
            return
        }
        if (interactive) error = 0
        val epoch = generation
        val origin = page
        viewModelScope.launch {
            try {
                val next =
                    withContext(worker) {
                        engine.block()
                        engine.view()
                    }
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

    fun page(p: Page) {
        error = 0
        notice = null
        popup = null
        if (p != Page.ENTER) problem = null
        if (p != Page.CHAT) {
            searching = false
            query = ""
        }
        page = p
    }

    fun home() {
        page(Page.HOME)
        chatFilter = ChatFilter.ALL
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
            Page.TRANSFER -> page(Page.SETTINGS)
            Page.INVITES -> page(Page.ADD)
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
        scrollRequest++
        draft = topic.draft
        reveal = if (unread || draft.isBlank()) topic.latestUnread?.id else null
        query = ""
        inboxQuery = ""
        searching = false
        page(Page.CHAT)
    }

    fun readVisible(id: String, topic: String, through: String) {
        if (
            foreground &&
                !locked &&
                !obscured &&
                page == Page.CHAT &&
                selection == id &&
                branch == topic &&
                popup == null &&
                !searching
        ) {
            perform { read(id, topic, through) }
        }
    }

    fun edit(value: String) {
        val id = selection
        val t = branch
        draft = value
        perform { draft(id, t, value) }
    }

    fun sendNow(body: String, title: String? = null) {
        val id = selection
        val t = branch
        var opened = ""
        runAction({ opened = send(id, t, body, title) }) {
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
    private val scanner =
        object : Scanner {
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
    BackHandler(enabled = !vm.locked && (vm.page != Page.HOME || vm.hidden || vm.popup != null)) {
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
                else -> {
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
                                    Page.PROFILES -> ProfilesScreen(vm, state)
                                    Page.GROUP,
                                    Page.MEMBER -> GroupEditor(vm, state)
                                    Page.PIN -> PinScreen(vm)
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
