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
import androidx.lifecycle.AndroidViewModel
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

internal class ClientModel(application: Application) : AndroidViewModel(application) {
    private val worker = Delivery.worker
    var work by mutableStateOf(Delivery.prefs(application).getBoolean("work", false))
    var sponsorID by mutableStateOf("")

    fun switchAccount() {
        if (busy || hidden || locked) return
        busy = true
        polling?.cancel()
        generation++
        home()
        obscured = true
        val next = !work
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                state =
                    withContext(worker) {
                        engine.lock()
                        engine = Delivery.get(app, next)
                        engine.lock()
                        engine.view()
                    }
                work = next
                Delivery.prefs(app).edit().putBoolean("work", next).apply()
                locked = state!!.deviceLock
                expanded = emptySet()
                if (foreground) resume()
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
                obscured = false
            }
        }
    }

    private lateinit var engine: Messenger
    private var polling: Job? = null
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
        viewModelScope.launch {
            try {
                state =
                    withContext(worker) {
                        // Remove temporary captures left by a process death.
                        java.io.File(application.cacheDir, "camera").listFiles()?.forEach {
                            it.delete()
                        }
                        application.cacheDir
                            .listFiles()
                            ?.filter { it.name.startsWith("voice-") && it.name.endsWith(".m4a") }
                            ?.forEach { it.delete() }
                        engine = Delivery.get(application, work)
                        engine.view()
                    }
                locked = state!!.deviceLock
                checkLink()
            } catch (_: Exception) {
                failed = true
            }
        }
    }

    private fun checkLink() {
        if (inputCode.isNotEmpty() && !locked && !hidden && !state?.name.isNullOrEmpty())
            page(Page.ENTER)
    }

    fun incoming(intent: Intent?) {
        val uri = intent?.data ?: return
        intent.data = null
        if (
            intent.action == Intent.ACTION_VIEW &&
                uri.scheme == "sprigs" &&
                uri.host == "connect" &&
                uri.pathSegments.size == 1
        ) {
            if (hidden && state != null) return
            inputCode = uri.lastPathSegment.orEmpty().take(256)
            checkLink()
        }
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
                                    Push.refresh(getApplication<Application>(), engine, work)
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
            }
        }
    }

    fun unlocked() {
        locked = false
        checkLink()
    }

    private fun publish(next: InboxView, incoming: Boolean = false) {
        if ((state?.revision ?: -1) > next.revision) return
        val previous = state
        state = next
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
                if (interactive) busy = false
            }
        }
    }

    fun page(p: Page) {
        error = 0
        notice = null
        popup = null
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
            Page.TRANSFER -> page(Page.SETTINGS)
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
        reveal = if (unread || draft.isBlank()) topic.posts.lastOrNull { it.unread }?.id else null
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
        model.incoming(intent)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) nightColors else paperColors) {
                Root(model, ::authenticate)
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
        getSystemService(android.app.NotificationManager::class.java).cancel(300)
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
