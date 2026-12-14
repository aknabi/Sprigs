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
        ui.onNodeWithText("SIL OPEN FONT LICENSE", substring = true, ignoreCase = true).assertExists()
        ui.onNodeWithText("Close").performClick()
        ui.onNodeWithText("Sprigs contributors", substring = true).assertDoesNotExist()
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
}
