package messaging.android

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import java.io.File
import messaging.client.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private const val CODE = "ABCDEFGHJKLMNPQRSTUV"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en")
class ProfileListTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun clear() {
        Delivery.prefs(context).edit().clear().commit()
        File(context.noBackupFilesDir, "work.v4.sqlite").delete()
    }

    @Test
    fun earlierPersonalAndWorkProfilesKeepTheirStores() {
        assertEquals(listOf("account"), Profiles.list(context))
        // The previous release stored only a switch, and a file once work was used.
        Delivery.prefs(context).edit().putBoolean("work", true).commit()
        assertEquals(listOf("account", "work"), Profiles.list(context))
        assertEquals("work", Profiles.current(context))
        Delivery.prefs(context).edit().putBoolean("work", false).commit()
        assertEquals(listOf("account"), Profiles.list(context))
        File(context.noBackupFilesDir, "work.v4.sqlite").writeText("sealed")
        assertEquals(listOf("account", "work"), Profiles.list(context))
        assertEquals("account", Profiles.current(context))
        val id = Profiles.newID()
        Profiles.select(context, id)
        assertEquals(listOf("account", "work", id), Profiles.list(context))
        assertEquals(id, Profiles.current(context))
        // The previous release then opens personal, never the wrong store.
        assertFalse(Delivery.prefs(context).getBoolean("work", true))
        Profiles.select(context, "work")
        assertTrue(Delivery.prefs(context).getBoolean("work", false))
        Profiles.remove(context, "work")
        assertEquals(listOf("account", id), Profiles.list(context))
        assertEquals("account", Profiles.current(context))
        assertThrows(IllegalArgumentException::class.java) { Profiles.select(context, "../other") }
        repeat(Profiles.LIMIT - 2) { Profiles.select(context, Profiles.newID()) }
        assertThrows(IllegalStateException::class.java) { Profiles.select(context, Profiles.newID()) }
    }

    @Test
    fun alertsAndPushAddressesStaySeparate() {
        val id = Profiles.newID()
        Profiles.select(context, id)
        Profiles.select(context, Profiles.PERSONAL)
        assertEquals("default", Profiles.pushInstance(Profiles.PERSONAL))
        assertEquals(id, Profiles.ofPushInstance(Profiles.pushInstance(id)))
        assertEquals(
            setOf("remove.false", "remove.true", "remove.$id"),
            listOf(Profiles.PERSONAL, Profiles.WORK, id).map(Profiles::pushField).toSet(),
        )
        shadowOf(context.applicationContext as android.app.Application)
            .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val mgr = context.getSystemService(NotificationManager::class.java)
        mgr.cancelAll()
        Delivery.prefs(context).edit().putBoolean("delivery", true).commit()
        Delivery.foreground = true
        Delivery.notify(context, DeliveryDecision(1) { 0 }, Profiles.PERSONAL)
        assertTrue("the open profile needs no alert", mgr.activeNotifications.isEmpty())
        Delivery.notify(context, DeliveryDecision(1) { 0 }, id)
        Delivery.foreground = false
        Delivery.notify(context, DeliveryDecision(2) { 0 }, Profiles.PERSONAL)
        assertEquals(setOf(null, id), mgr.activeNotifications.map { it.tag }.toSet())
        val targets =
            mgr.activeNotifications.associate {
                it.tag to
                    shadowOf(it.notification.contentIntent).savedIntent.getStringExtra(Profiles.EXTRA)
            }
        assertEquals(mapOf(null to Profiles.PERSONAL, id to id), targets)
        // Nothing on screen says which profile an alert belongs to.
        for (n in mgr.activeNotifications) assertFalse(n.notification.extras.toString().contains(id))
        mgr.cancelAll()
    }

    @Test
    fun drawnCodesReadBackAsStrictInvitations() {
        val link = inviteLink("https://chat.example.org", CODE)
        val size = 420
        val code = MultiFormatWriter().encode(link, BarcodeFormat.QR_CODE, size, size)
        for (inverted in listOf(false, true)) {
            val pixels = IntArray(size * size) { if (code[it % size, it / size] != inverted) -0x1000000 else -1 }
            val item = parseInvitation(readCode(size, size, pixels)!!)!!
            assertEquals(CODE to "https://chat.example.org", item.code to item.origin)
        }
        assertNull(readCode(size, size, IntArray(size * size) { -1 }))
        assertNull(readCode(byteArrayOf(1, 2, 3)))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-w390dp-h844dp-port")
class InvitationScreensTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private val active = RelayView("https://chat.example.org", "Friends", "active", "device", true)

    private fun view(
        pending: List<Invitation> = emptyList(),
        invites: List<InviteView> = emptyList(),
        requests: List<Request> = emptyList(),
    ) =
        InboxView(
            "Alex at work",
            emptyList(),
            requests,
            false,
            false,
            Access.NORMAL,
            false,
            1,
            relays = listOf(active),
            invites = invites,
            pendingInvites = pending,
        )

    private fun show(content: @Composable (ClientModel) -> Unit) {
        ui.runOnIdle {
            val model = ViewModelProvider(ui.activity)[ClientModel::class.java]
            ui.activity.setContent {
                MaterialTheme(colorScheme = paperColors) {
                    Column(Modifier.fillMaxSize()) { content(model) }
                }
            }
        }
    }

    @Test
    fun aReviewNamesTheServiceAndProfileBeforeAnyRequest() {
        show { ReviewScreen(it, view(listOf(Invitation(CODE, "https://chat.example.org")))) }
        ui.onNodeWithText("https://chat.example.org").assertIsDisplayed()
        ui.onNodeWithText("Alex at work").assertIsDisplayed()
        ui.onNodeWithText("Request connection").assertIsEnabled()
        ui.onNodeWithText("Use another profile").assertExists()
    }

    @Test
    fun anUnknownServiceNeedsASeparateDecision() {
        show { ReviewScreen(it, view(listOf(Invitation(CODE, "https://other.example.org")))) }
        ui.onNodeWithText("https://other.example.org").assertIsDisplayed()
        ui.onNodeWithText("Request connection").assertDoesNotExist()
        ui.onNodeWithText("See how to join this service").performScrollTo().performClick()
        ui.runOnIdle {
            val model = ViewModelProvider(ui.activity)[ClientModel::class.java]
            assertEquals(Page.RELAYS, model.page)
            assertEquals("https://other.example.org", model.relayAddress)
        }
    }

    @Test
    fun outgoingCodesShowTheNameTheRecipientGets() {
        val quick =
            Request("id", "", Phase.INVITED, null, "ABCD2345EFGH", Long.MAX_VALUE, route = active.origin)
        val model = ui.runOnIdle { ViewModelProvider(ui.activity)[ClientModel::class.java] }
        ui.runOnIdle { model.selection = "id" }
        show { RequestScreen(it, view(requests = listOf(quick))) }
        ui.onNodeWithText("They will see your name: Alex at work").performScrollTo().assertIsDisplayed()
        val invite =
            InviteView("one", CODE, "Gardeners", 2, 5, System.currentTimeMillis() + 60000, "open", active.origin)
        show { InvitesScreen(it, view(invites = listOf(invite))) }
        ui.onNodeWithText("2 of 5 uses", substring = true).assertExists()
        ui.onNodeWithText("Gardeners").performClick()
        ui.onNodeWithText("They will see your name: Alex at work").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Revoke invitation").performScrollTo().assertExists()
    }

    @Test
    fun aPresentedCodeEndsWhenItIsUsed() {
        val until = System.currentTimeMillis() + 60000
        val item = Presented("account", "", "id", "ABCD2345EFGH", inviteLink(active.origin, "ABCD2345EFGH"), 1, until)
        var requests by
            mutableStateOf(
                listOf(Request("id", "", Phase.INVITED, null, "ABCD2345EFGH", until, route = active.origin))
            )
        show { PresentScreen(view(requests = requests), item) {} }
        ui.onNodeWithContentDescription("QR code of an invitation from Alex at work").assertIsDisplayed()
        ui.onNodeWithText("For one person", substring = true).assertIsDisplayed()
        ui.runOnIdle { requests = listOf(Request("id", "Lea", Phase.VERIFY, "safety", null, until)) }
        ui.onNodeWithContentDescription("QR code of an invitation from Alex at work").assertDoesNotExist()
        ui.onNodeWithText("This invitation can’t be used anymore.").assertIsDisplayed()
        ui.onNodeWithText("Lea").assertDoesNotExist()
    }

    @Test
    fun pendingShowsWhatNeedsItsReaderFirst() {
        val soon = System.currentTimeMillis() + 60000
        val state =
            view(
                listOf(Invitation(CODE, "")),
                listOf(InviteView("one", CODE, "Gardeners", 1, 5, soon - 120000, "open", active.origin)),
                listOf(
                    Request("a", "Lea", Phase.VERIFY, "safety", null, soon, via = "Gardeners"),
                    Request("b", "", Phase.INVITED, null, null, soon - 120000, mine = true),
                ),
            )
        show { PendingScreen(it, state) }
        ui.onNodeWithText("Review invitation").assertIsDisplayed()
        ui.onNodeWithText("Compare the code, then accept · Gardeners").assertIsDisplayed()
        ui.onNodeWithText("once the service confirms", substring = true).assertExists()
        // The service last said "open", and its time is over.
        ui.onNodeWithText("Expired").performScrollTo().assertExists()
        show { InvitesScreen(it, state) }
        ui.runOnIdle { ViewModelProvider(ui.activity)[ClientModel::class.java].inviteShown = "one" }
        ui.onNodeWithText("Gardeners").assertExists()
        ui.onNodeWithText("They will see your name", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Show QR code only").assertDoesNotExist()
        ui.onNodeWithText("Revoke invitation").assertDoesNotExist()
        // The same page of a hidden inbox has nothing to tell.
        val hidden = InboxView("Alex", emptyList(), state.requests, true, false, Access.HIDDEN, false, 1,
            invites = state.invites, pendingInvites = state.pendingInvites)
        assertTrue(hidden.pending().empty)
    }

    @Test
    fun contactDetailsKeepBothNames() {
        val chat = Chat("id", "Lea").apply {
            nick = "Lea from the lake"
            source = Source.INVITE
            via = "Gardeners"
        }
        show { ContactFacts(it, view(), chat) }
        ui.onNodeWithText("Calls themselves Lea").assertIsDisplayed()
        ui.onNodeWithText("Your invitation · Gardeners").assertIsDisplayed()
        ui.onNodeWithText("Not recorded").assertIsDisplayed()
        ui.onNodeWithText("The date wasn’t recorded.", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Edit nickname").performClick()
        ui.onNodeWithText("so do groups", substring = true).assertExists()
    }

    @Test
    fun hiddenInboxesNeverShowHeldInvitations() {
        show {
            Inbox(
                it,
                InboxView("Alex", emptyList(), emptyList(), true, false, Access.EMPTY, false, 1,
                    pendingInvites = listOf(Invitation(CODE, ""))),
            )
        }
        ui.onNodeWithText("Review invitation", substring = true).assertDoesNotExist()
    }

    @Test
    fun aNoteIsEditedInPlaceAndSaysItStaysLocal() {
        val chat = Chat("id", "Lea").apply { note = "Met at the lake" }
        show { PrivateNote(it, chat) }
        ui.onNodeWithText("Met at the lake").assertIsDisplayed()
        ui.onNodeWithText("Edit private note").performClick()
        ui.onNodeWithText("Never sent to your contact", substring = true).assertExists()
    }

    @Test
    fun aRefusedLinkIsClearedWithoutOpeningAnything() {
        ui.waitUntil(10000) {
            ui.onAllNodesWithText("Create profile").fetchSemanticsNodes().isNotEmpty()
        }
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://evil.example/$CODE"))
        ui.runOnIdle {
            val model = ViewModelProvider(ui.activity)[ClientModel::class.java]
            model.incoming(intent)
            assertNull(intent.data)
            assertEquals(Page.HOME, model.page)
            assertFalse(model.failed)
            assertTrue(model.state!!.pendingInvites.isEmpty())
        }
    }
}
