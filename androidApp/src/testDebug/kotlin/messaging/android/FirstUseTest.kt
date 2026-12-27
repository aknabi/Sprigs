package messaging.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-w390dp-h844dp-port")
class FirstUseTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test
    fun launchAsksOnlyForTheDisplayName() {
        ui.waitUntil(10000) {
            ui.onAllNodesWithText("Create profile").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Create profile").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextInput("   ")
        ui.onNodeWithText("Create profile").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextReplacement("Petra")
        ui.onNodeWithText("Create profile").assertIsEnabled()
        ui.onNodeWithText("P").assertExists()
        ui.onNodeWithText("Petra Weber").assertDoesNotExist()
        ui.onNodeWithText("Relay test").assertDoesNotExist()
    }
}
