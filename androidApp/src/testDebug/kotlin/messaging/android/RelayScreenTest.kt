package messaging.android

import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.drawToBitmap
import androidx.lifecycle.ViewModelProvider
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Two independent clients take turns on one Robolectric display. Run scripts/relay-lab.sh ui. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-w390dp-h844dp-port-night")
class RelayScreenTest {
    @get:Rule val ui = createAndroidComposeRule<SampleActivity>()

    private fun awaitText(text: String) {
        ui.waitUntil(12000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun connect(code: String) {
        ui.onNode(hasSetTextAction()).performTextInput(code)
        ui.onNodeWithText("Connect to relay").performClick()
        awaitText("Sync")
        ui.onNodeWithText("Send").assertDoesNotExist()
    }

    private fun capture(file: String) {
        val image = ui.runOnIdle { ui.activity.window.decorView.drawToBitmap() }
        File("build/$file.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun pairCompareApproveChatAndForget() {
        val (left, right) = File(System.getenv("SPRIGS_UI_CODES")!!).readLines()
        ui.onNodeWithText("HW").assertIsDisplayed()
        capture("inbox-night")
        ui.onNodeWithText("Relay test").performClick()
        connect(left)
        awaitText("Waiting for the other device")
        val models = ViewModelProvider(ui.activity)
        val a = models[LabModel::class.java]
        val b = models["second", LabModel::class.java]
        val current = mutableStateOf(b)
        ui.runOnIdle {
            ui.activity.setContent {
                MaterialTheme(colorScheme = paperColors) {
                    key(current.value) { RelayScreen(current.value) }
                }
            }
        }
        connect(right)
        awaitText("Codes match · Approve")
        val fingerprint = ui.runOnIdle { checkNotNull(b.state?.fingerprint) }
        ui.onNodeWithText(fingerprint).assertIsDisplayed()
        ui.runOnIdle { current.value = a }
        ui.onNodeWithText("Sync").performClick()
        awaitText(fingerprint)
        ui.onNodeWithText("Codes match · Approve").performClick()
        awaitText("Waiting for approval")
        ui.onNodeWithText("Send").assertDoesNotExist()

        ui.runOnIdle { current.value = b }
        ui.onNodeWithText("Codes match · Approve").performClick()
        awaitText("Encrypted test chat")
        ui.onNodeWithText("Message").performTextInput("Free on Thursday?")
        ui.onNodeWithText("Send").assertIsEnabled().performClick()
        awaitText("Main")
        ui.runOnIdle { current.value = a }
        awaitText("Free on Thursday?")
        ui.onNodeWithText("Topic (blank for Main)").performTextInput("Drinks next week")
        ui.onNodeWithText("Message").performTextInput("Yes, at seven by the canal.")
        ui.onNodeWithText("Send").assertIsEnabled().performClick()
        ui.waitUntil(10000) { ui.runOnIdle { a.state?.messages?.size == 2 } }
        ui.runOnIdle { current.value = b }
        awaitText("Yes, at seven by the canal.")
        ui.onNodeWithText("Drinks next week").assertIsDisplayed()
        ui.onNodeWithText("Main").assertIsDisplayed()
        capture("relay")
        ui.onNodeWithText("End test").performClick()
        ui.onNodeWithText("Connect to relay").assertIsDisplayed()
        ui.onNodeWithText("Yes, at seven by the canal.").assertDoesNotExist()
    }
}
