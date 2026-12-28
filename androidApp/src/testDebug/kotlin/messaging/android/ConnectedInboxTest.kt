package messaging.android

import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import androidx.lifecycle.ViewModelProvider
import java.io.File
import messaging.client.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-w390dp-h844dp-port")
class ConnectedInboxTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test
    fun onlyTheOrdinaryInboxLeadsToMessageRequests() {
        val mode = androidx.compose.runtime.mutableStateOf(Access.NORMAL)
        val model = ui.runOnIdle { ViewModelProvider(ui.activity)[ClientModel::class.java] }
        ui.runOnIdle {
            ui.activity.setContent {
                MaterialTheme(colorScheme = paperColors) {
                    // Even if stale counts were delivered, private surfaces must ignore them.
                    val view =
                        InboxView(
                            "Alex",
                            emptyList(),
                            emptyList(),
                            true,
                            false,
                            mode.value,
                            false,
                            1,
                            firstContacts = 2,
                            pendingInvites = listOf(Invitation("ABCDEFGHJKLM", "")),
                        )
                    Column(Modifier.fillMaxSize()) {
                        if (model.page == Page.PENDING) PendingScreen(model, view)
                        else Inbox(model, view)
                    }
                }
            }
        }
        // Two message requests and one invitation, all through one door.
        ui.onNodeWithText("Pending · 3", substring = true).assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(Page.PENDING, model.page) }
        ui.onNodeWithText("Review invitation").assertIsDisplayed()
        ui.onNodeWithText("Message requests · 2").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(Page.FIRST_CONTACTS, model.page) }
        ui.runOnIdle { model.home() }
        ui.onNodeWithText("Find by handle").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(Page.FIND_HANDLE, model.page) }
        val shortcuts = listOf("Pending", "Message requests", "Review invitation", "Find by handle", "· 2", "· 3")
        for (access in listOf(Access.HIDDEN, Access.EMPTY)) {
            // On the inbox itself, and if the list was still open when the inbox changed.
            for (page in listOf(Page.HOME, Page.PENDING)) {
                ui.runOnIdle {
                    mode.value = access
                    model.page(page)
                }
                for (text in shortcuts.filter { page == Page.HOME || it != "Pending" })
                    ui.onNodeWithText(text, substring = true).assertDoesNotExist()
            }
            ui.onNodeWithText("Nothing needs you right now.").assertIsDisplayed()
            ui.runOnIdle { model.home() }
        }
    }

    @Test
    fun handlesAreClosedByDefaultAndSharingIsExplicit() {
        var saved = ""
        val data = HandleInbox(true, true, null, "closed", emptyList())
        ui.runOnIdle {
            ui.activity.setContent {
                MaterialTheme(colorScheme = paperColors) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            ScrollForm {
                                HandlePreferences(data, true) { name, mode ->
                                    saved = "$name/$mode"
                                }
                            }
                        }
                    }
                }
            }
        }
        ui.onNodeWithText("Nobody").assertIsSelected()
        ui.onNodeWithText("Other services", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Reserve handle").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextInput("@Ha")
        ui.onNodeWithText("Reserve handle").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextInput("ns")
        ui.onNodeWithText("Reserve handle").performScrollTo().performClick()
        ui.runOnIdle { assertEquals("hans/closed", saved) }
        ui.onNodeWithText("Requests only").performClick().assertIsSelected()
        ui.onNodeWithText("Reserve handle").performClick()
        ui.runOnIdle { assertEquals("hans/requests", saved) }
        val image = ui.runOnIdle { ui.activity.window.decorView.drawToBitmap() }
        File("build/handles.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        ui.onNodeWithText("Anyone can send a first message").performClick().assertIsSelected()
        ui.onNodeWithText("Reserve handle").performClick()
        ui.runOnIdle { assertEquals("hans/public", saved) }
    }

    @Test
    fun timerMenuOffersOnlyFixedDurationsAndTheGlobalStopHasNoIndicator() {
        val chat = Chat("id", "Sample").apply { hidden = true }
        ui.runOnIdle {
            val model = ViewModelProvider(ui.activity)[ClientModel::class.java]
            Delivery.prefs(ui.activity).edit().putBoolean("delivery", true).apply()
            org.robolectric.Shadows.shadowOf(ui.activity.application)
                .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            ui.activity.setContent {
                MaterialTheme(colorScheme = paperColors) {
                    Column(Modifier.fillMaxSize()) {
                        EndAlerts()
                        TimerOption(model, chat, null)
                        TimerOption(model, chat, chat.topic(MAIN))
                    }
                }
            }
        }
        for (scope in listOf("chat", "topic")) {
            ui.onNodeWithText("Temporary alerts for this $scope").performClick()
            for (duration in listOf("1 hour", "4 hours", "12 hours", "24 hours")) ui.onNodeWithText(
                    "For $duration"
                )
                .assertIsDisplayed()
            ui.onNodeWithText("Always").assertDoesNotExist()
            ui.onNodeWithText("Cancel").performClick()
        }
        repeat(2) { ui.onNodeWithText("End temporary alerts").assertIsDisplayed().performClick() }
        ui.onNodeWithText("End temporary alerts").assertIsDisplayed()
    }

    @Test
    fun settingsShowBundledLicenseTextWithoutAConnection() {
        val view = InboxView("Alex", emptyList(), emptyList(), false, false, Access.NORMAL, true, 1)
        ui.runOnIdle {
            val model = ViewModelProvider(ui.activity)[ClientModel::class.java]
            ui.activity.setContent {
                MaterialTheme(colorScheme = paperColors) {
                    Column(Modifier.fillMaxSize()) { Settings(model, view) {} }
                }
            }
        }
        ui.onNodeWithText("Licenses and credits").performScrollTo().performClick()
        ui.onNodeWithText("Sprigs contributors", substring = true).assertIsDisplayed()
        ui.onNodeWithText("SIL OPEN FONT LICENSE", substring = true, ignoreCase = true)
            .assertExists()
        ui.onNodeWithText("Close").performClick()
        ui.onNodeWithText("Sprigs contributors", substring = true).assertDoesNotExist()
    }

    @Test
    fun previewSeparatesSharedRequestsFromDevicePush() {
        val model = ui.runOnIdle { ViewModelProvider(ui.activity)[ClientModel::class.java] }
        ui.waitUntil(10000) { model.state != null }
        java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            val origin = "http://127.0.0.1:" + server.localPort
            val response =
                """{"push":["simulated"],"directory":"shared","chat":"same-relay","peers":["https://community.test"]}"""
            val request =
                java.util.concurrent.FutureTask {
                    server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        val lines =
                            generateSequence { input.readLine() }
                                .takeWhile { it.isNotEmpty() }
                                .toList()
                        socket.getOutputStream().bufferedWriter().use {
                            it.write(
                                "HTTP/1.1 200 OK\r\nContent-Length: " +
                                    response.length +
                                    "\r\nConnection: close\r\n\r\n" +
                                    response
                            )
                        }
                        lines
                    }
                }
            kotlin.concurrent.thread(isDaemon = true) { request.run() }
            ui.runOnIdle {
                ui.activity.setContent {
                    MaterialTheme(colorScheme = paperColors) {
                        Column { RelayFeatures(model, origin, false) }
                    }
                }
            }
            ui.waitUntil(8000) {
                ui.onAllNodesWithText("See other relays").fetchSemanticsNodes().isNotEmpty()
            }
            val headers = request.get(1, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals("GET /v3/capabilities HTTP/1.1", headers.first())
            assertEquals(false, headers.any { it.startsWith("X-Device:", ignoreCase = true) })
            ui.onNodeWithText("Test relay · simulated push only").assertIsDisplayed()
            ui.onNodeWithText("https://community.test").assertDoesNotExist()
            ui.onNodeWithText("See other relays").performClick()
            ui.onNodeWithText("https://community.test").assertIsDisplayed()
            ui.onNodeWithText("Hide relay list").performClick()
            ui.onNodeWithText("https://community.test").assertDoesNotExist()
        }
    }

    @Test
    fun resumingAnOldAddressRequiresExplicitConfirmation() {
        val old =
            RelayView("https://old.example.test", "Previous service", "active", "o", false, true)
        val current = RelayView("https://friends.example.test", "Friends", "active", "f", true)
        val view =
            InboxView(
                "Alex",
                emptyList(),
                emptyList(),
                false,
                false,
                Access.NORMAL,
                false,
                1,
                listOf(current, old),
            )
        ui.runOnIdle {
            val model = ViewModelProvider(ui.activity)[ClientModel::class.java]
            ui.activity.setContent {
                MaterialTheme(colorScheme = paperColors) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.padding(horizontal = 16.dp)) { RelaysScreen(model, view) }
                    }
                }
            }
        }
        ui.onNodeWithText("Make default").assertDoesNotExist()
        ui.onNodeWithText("Resume delivery").assertIsDisplayed()
        val image = ui.runOnIdle { ui.activity.window.decorView.drawToBitmap() }
        File("build/independent-services.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        ui.onNodeWithText("Resume delivery").performClick()
        ui.onNodeWithText("Verify that the original operator", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Pause delivery").performClick()
        ui.onNodeWithText("This profile will stop", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Resume delivery").assertIsDisplayed()
    }

    @Test
    fun filtersAndUnreadShortcutUseTheConnectedInbox() {
        val now = System.currentTimeMillis()
        val hans = Chat("h", "Hans Weber")
        hans.topic(MAIN).posts.add(Post("m", text = "Hello!", time = now, unread = true))
        hans.topics.add(
            Topic("jobs", "Jobs").apply {
                draft = "Any news?"
                edited = now
            }
        )
        val club = Chat("c", "Book club", group = true)
        club.topic(MAIN).posts.add(Post("p", writer = "Sam", text = "Chapter four", time = now))
        val view =
            InboxView(
                "Alex",
                listOf(hans, club),
                emptyList(),
                false,
                false,
                Access.NORMAL,
                false,
                1,
            )
        val vm =
            ui.runOnIdle {
                val model = ViewModelProvider(ui.activity)[ClientModel::class.java]
                ui.activity.setContent {
                    MaterialTheme(colorScheme = paperColors) {
                        Surface(Modifier.fillMaxSize()) {
                            Column(Modifier.padding(horizontal = 16.dp)) { Inbox(model, view) }
                        }
                    }
                }
                model
            }
        ui.onNodeWithText("Sam · Chapter four").assertIsDisplayed()
        ui.onNodeWithText("Any news?", substring = true).assertIsDisplayed()
        val image = ui.runOnIdle { ui.activity.window.decorView.drawToBitmap() }
        File("build/connected-inbox.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        ui.onNodeWithText("Groups").performClick()
        ui.onNodeWithText("Hans Weber").assertDoesNotExist()
        ui.onNodeWithText("Book club").assertIsDisplayed()
        ui.onNodeWithText("Drafts").performClick()
        ui.onNodeWithText("Book club").assertDoesNotExist()
        ui.onNodeWithText("Hans Weber").performClick()
        ui.runOnIdle { assertEquals("jobs", vm.branch) }
        ui.onNodeWithText("Unread").performClick()
        ui.onNodeWithContentDescription("Newest unread message").performClick()
        ui.runOnIdle {
            assertEquals(MAIN, vm.branch)
            assertEquals("m", vm.reveal)
        }
    }

    private fun screen(content: @androidx.compose.runtime.Composable (ClientModel) -> Unit): ClientModel {
        val model = ui.runOnIdle { ViewModelProvider(ui.activity)[ClientModel::class.java] }
        ui.waitUntil(10000) { model.state != null }
        ui.runOnIdle {
            ui.activity.setContent {
                MaterialTheme(colorScheme = paperColors) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.padding(horizontal = 16.dp)) { content(model) }
                    }
                }
            }
        }
        return model
    }

    @Test
    fun aNewNameWaitsInPendingAndWarnsAboutATakenOne() {
        val hans =
            Chat("hans", "Hans").apply { offered = messaging.client.Card("alex", "", 1, "card") }
        val other = Chat("other", "Alex")
        val view = InboxView("Pat", listOf(hans, other), emptyList(), true, false, Access.NORMAL, false, 1)
        val model = screen { PendingScreen(it, view) }
        ui.onNodeWithText("Wants to change their name or photo").performClick()
        ui.runOnIdle {
            assertEquals(Page.CARD, model.page)
            assertEquals("card", model.offered?.id)
            model.back()
            assertEquals(Page.PENDING, model.page)
            assertEquals(null, model.offered)
        }
    }

    @Test
    fun onlyAConfirmedSingleUseInvitationCanSuggestANickname() {
        val chat = Chat("hans", "Hans").apply {
            source = Source.INVITE
            origin = "https://friends.example"
            inviteId = "party"
            via = "Chess club"
        }
        fun hint(uses: Int, id: String = "party", access: Access = Access.NORMAL) =
            InboxView(
                "Alex", listOf(chat), emptyList(), false, false, access, false, 1,
                invites = listOf(InviteView(id, "", "Chess club", 1, uses, 1L, "used", chat.origin)),
            ).nicknameHint(chat)
        assertEquals("Chess club", hint(1))
        assertEquals(null, hint(3))
        assertEquals(null, hint(1, "other"))
        assertEquals(null, hint(1, access = Access.HIDDEN))
        assertEquals("", chat.nick)
        chat.nick = "Private"
        assertEquals(null, hint(1))
    }

    @Test
    fun previewFromDetailsOffersOnlyThisContactWithoutSelectingIt() {
        val one = Chat("first", "Sam").apply { knows = "Pat" }
        val two = Chat("second", "Sam").apply { knows = "Pat" }
        val view = InboxView("Pat", listOf(one, two), emptyList(), true, false, Access.NORMAL, false, 1)
        val vm = screen { model ->
            if (model.page == Page.SEND_CARD) SendCardScreen(model, view)
        }
        ui.runOnIdle {
            vm.selection = one.id
            vm.page(Page.DETAILS)
            vm.page(Page.SEND_CARD)
        }
        ui.onAllNodesWithText("Sam").assertCountEquals(1)
        ui.onNodeWithText("Send to 0").performScrollTo().assertIsNotEnabled()
        ui.runOnIdle {
            vm.back()
            assertEquals(Page.DETAILS, vm.page)
        }
    }

    @Test
    fun nobodyIsChosenForANewNameBeforehand() {
        val hans = Chat("hans", "Hans").apply { knows = "Pat" }
        val eva =
            Chat("eva", "Eva").apply { told = Told("Patricia", false, 1000, waits = true) }
        val view = InboxView("Patricia", listOf(hans, eva), emptyList(), true, false, Access.NORMAL, false, 1)
        screen { SendCardScreen(it, view) }
        ui.onNodeWithText("Knows you as Pat").assertIsDisplayed()
        ui.onNodeWithText("Waiting to be sent: Patricia").assertIsDisplayed()
        ui.onNodeWithText("Send to 0").performScrollTo().assertIsNotEnabled()
        ui.onNodeWithText("Hans").performScrollTo().performClick()
        ui.onNodeWithText("Send to 1").performScrollTo().assertIsEnabled()
    }

    @Test
    fun aWeeklyTimeIsEditedByLabelAndNeedsADay() {
        val plan = QuietPlan(listOf(0), 1320, 420)
        val view =
            InboxView("Pat", emptyList(), emptyList(), true, false, Access.NORMAL, false, 1, quiet = Quiet().with(listOf(plan)))
        screen { QuietScreen(it, view) }
        ui.onNodeWithText("Mon").performScrollTo().performClick()
        ui.onNodeWithText("Ends on the next day.").assertIsDisplayed()
        ui.onNodeWithText("Monday").performScrollTo().assertIsOn().performClick()
        ui.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
        ui.onNodeWithText("Sunday").performScrollTo().performClick()
        ui.onNodeWithText("Save").performScrollTo().assertIsEnabled()
        ui.onNodeWithText("Cancel").performScrollTo().performClick()
        ui.onNodeWithText("Every week", ignoreCase = true).assertExists()
    }

    @Test
    fun navigationReportIsOptInBoundedAndClearedBeforeThePinScreen() {
        val vm = screen { NavigationReportOption(it.navigation) }
        ui.runOnIdle {
            vm.navigation.record(NavigationEvent.ROW_TAP)
            assertEquals("", vm.navigation.preview())
        }
        ui.onNodeWithText("Navigation report").performClick()
        ui.onNodeWithText("Share report").assertDoesNotExist()
        ui.onNodeWithText("Start recording steps").performClick()
        ui.onNodeWithText("Share report").assertIsDisplayed()
        ui.onNodeWithText("Close").performClick()
        ui.runOnIdle {
            repeat(70) { vm.navigation.record(NavigationEvent.INBOX) }
            vm.navigation.record(NavigationEvent.ROW_TAP)
            val events = vm.navigation.preview().trimEnd().lines().drop(2)
            assertEquals(List(63) { "INBOX" } + "ROW_TAP", events)
            vm.pin(PinMode.OPEN)
            assertEquals("", vm.navigation.preview())
            assertEquals(false, vm.navigation.enabled)
        }
    }

    @Test
    fun automaticPhotoPolicyFailsClosedOnUnknownWifiAndPersists() {
        assertEquals(true, PhotoPolicy.AUTOMATIC.allows(false))
        assertEquals(false, PhotoPolicy.WIFI.allows(false))
        assertEquals(true, PhotoPolicy.WIFI.allows(true))
        assertEquals(false, PhotoPolicy.MANUAL.allows(true))
        val vm = screen { PhotoDownloadOption(it.photoDownloads) }
        ui.onNodeWithText("Photo downloads").performClick()
        ui.onNodeWithText("Manual").performClick().assertIsSelected()
        ui.runOnIdle {
            assertEquals(PhotoPolicy.MANUAL, PhotoDownloads(ui.activity).policy)
            assertEquals(false, vm.photoDownloads.canStart())
            vm.photoDownloads.choose(PhotoPolicy.AUTOMATIC)
        }
    }

    @Test
    fun manualPhotoWaitsForTapAndViewerCanZoomAndClose() {
        val png = java.io.ByteArrayOutputStream().apply {
            Bitmap.createBitmap(320, 160, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        val viewing = androidx.compose.runtime.mutableStateOf(false)
        var requests = 0
        screen { model ->
            InlinePhoto("River.png", true, automatic = false, open = { viewing.value = true }) {
                check(!it)
                requests++
                png
            }
            if (viewing.value) PhotoViewer(model, "River.png", png) { viewing.value = false }
        }
        ui.onNodeWithText("Download photo").assertIsDisplayed()
        assertEquals(0, requests)
        ui.onNodeWithText("Download photo").performClick()
        ui.waitUntil(10000) {
            ui.onAllNodesWithContentDescription("River.png").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithContentDescription("River.png").performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithText("Zoom in").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Save a copy").assertIsDisplayed()
        ui.onNodeWithText("Zoom in").performClick()
        ui.onNodeWithText("Fit to screen").performClick()
        ui.onNodeWithText("Close").performClick()
        ui.onNodeWithText("Save a copy").assertDoesNotExist()
        assertEquals(1, requests)
    }

    @Test
    fun anIncomingPhotoRetriesAndReopensWithoutAnotherTransfer() {
        val png = java.io.ByteArrayOutputStream().apply {
            Bitmap.createBitmap(1600, 800, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        val file = Attachment("a".repeat(64), "b".repeat(43), "image/png", png.size)
        val cache = PhotoCache()
        var attempts = 0
        val open = androidx.compose.runtime.mutableStateOf(true)
        screen {
            if (open.value) InlinePhoto("Garden.png", true) {
                cache.load(file) {
                    if (++attempts == 1) throw java.io.IOException()
                    png
                }
            }
        }
        ui.onNodeWithText("Retry photo").performClick()
        fun shown() {
            ui.waitUntil(10000) {
                ui.onAllNodesWithContentDescription("Garden.png").fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithContentDescription("Garden.png").assertIsDisplayed()
        }
        shown()
        ui.runOnIdle { open.value = false }
        ui.onNodeWithContentDescription("Garden.png").assertDoesNotExist()
        ui.runOnIdle { open.value = true }
        shown()
        assertEquals(2, attempts)
        val small = checkNotNull(photoBitmap(png, 640))
        assertEquals(400, small.width)
        assertEquals(200, small.height)
        assertEquals(null, photoBitmap(byteArrayOf(1, 2, 3), 640))
    }

    @Test
    fun aVoiceMessageHasLabelledControlsAndShowsItsWords() {
        val post =
            Post(
                "voice",
                text = "Voice.m4a",
                file = Attachment(type = "audio/mp4"),
                voice = VoiceNote("f".repeat(VOICE_BARS), 72.0, "Meet at the boathouse"),
            )
        val gone = Post("gone", text = "Voice.m4a", voice = VoiceNote(cleaned = true))
        val chat = Chat("hans", "Hans")
        screen {
            VoiceBubble(it, chat, chat.topic(MAIN), post)
            androidx.compose.material3.Text(gone.shown())
        }
        ui.onNodeWithContentDescription("Play voice message").assertIsDisplayed().assertIsEnabled()
        ui.onNodeWithContentDescription("Position in the voice message").assertIsDisplayed()
        ui.onNodeWithText("1:12").assertDoesNotExist()
        ui.onNodeWithContentDescription("Speed 1×").performClick()
        ui.onNodeWithContentDescription("Speed 1.5×").performClick()
        ui.onNodeWithContentDescription("Speed 2×").assertIsDisplayed()
        ui.onNodeWithContentDescription("Written out on this device: Meet at the boathouse")
            .assertIsDisplayed()
        ui.onNodeWithText("Voice message · no longer on this device").assertIsDisplayed()
        // Nothing on Android writes one out. See VoiceBubble.
        ui.onNodeWithText("Write out", substring = true).assertDoesNotExist()
    }

    @Test
    fun cleanupIsOffAndAsksBeforeItStarts() {
        val model = screen { VoiceCleanup(it, it.state!!) }
        ui.onNodeWithText("Never").assertIsSelected()
        ui.onNodeWithText("After 30 days").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("None is that old yet.").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Turn on").assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Turn on").assertDoesNotExist()
        ui.runOnIdle { assertEquals(0, model.state!!.voiceDays) }
        ui.onNodeWithText("Never").assertIsSelected()
    }

    @Test
    fun aChatSaysTheNameItReallyKnows() {
        val hans = Chat("hans", "Hans").apply { knows = "Pat" }
        val group =
            Chat("group", "Rowing", true).apply {
                knows = "Pat"
            }
        val view =
            InboxView("PrivateNew", listOf(hans, group), emptyList(), true, false, Access.NORMAL, false, 1)
        val shown = androidx.compose.runtime.mutableStateOf(Page.CHAT)
        val model = screen {
            // The model finds its chats in its own state, so this one is given to it.
            if (it.current != null)
                Column { if (shown.value == Page.CHAT) Conversation(it, view) else Details(it, view) }
        }
        fun open(chat: Chat, page: Page) =
            ui.runOnIdle {
                // Only the model sets this otherwise.
                ClientModel::class.java.getDeclaredMethod("setState", InboxView::class.java)
                    .apply { isAccessible = true }
                    .invoke(model, view)
                model.open(chat)
                shown.value = page
            }
        for (chat in listOf(hans, group)) {
            open(chat, Page.CHAT)
            ui.onNodeWithText("as Pat").assertIsDisplayed()
            ui.onNodeWithText("PrivateNew", substring = true).assertDoesNotExist()
        }
        open(group, Page.DETAILS)
        ui.onNodeWithText("Pat · Owner").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("PrivateNew", substring = true).assertDoesNotExist()
    }
}
