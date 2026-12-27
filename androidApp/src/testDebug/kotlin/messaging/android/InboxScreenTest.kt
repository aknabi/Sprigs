package messaging.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.drawToBitmap
import android.graphics.Bitmap
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-w390dp-h844dp-port")
class InboxScreenTest {
    @get:Rule val ui = createAndroidComposeRule<SampleActivity>()

    private fun capture(file: String) {
        val image = ui.runOnIdle { ui.activity.window.decorView.drawToBitmap() }
        File("build/$file.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun expandAndCountShortcutsKeepDraftsSeparate() {
        ui.onNodeWithContentDescription("Hide topics · Petra Weber").performClick()
        ui.onNodeWithText("Job hunting").assertDoesNotExist()
        ui.onNodeWithContentDescription("Show topics · Petra Weber").performClick()
        ui.onNodeWithText("Drinks next week").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("Keep this for later")
        ui.onNodeWithContentDescription("Petra Weber, 4, Newest unread message").performClick()
        ui.onNodeWithText("Job hunting").assertExists()
        ui.onNodeWithText("Petra Weber").performClick()
        ui.onNodeWithText("Keep this for later").assertExists()
    }

    @Test fun createTopicAndResumeThePreviousDraft() {
        capture("inbox")
        ui.onNodeWithText("Petra Weber").performClick()
        ui.onNodeWithText("Job hunting").assertExists()
        capture("topic")
        ui.onNode(hasSetTextAction()).performTextInput("Still writing")
        ui.onNodeWithText("New topic").performClick()
        ui.onNodeWithText("Topic name").performTextInput("Hiking")
        ui.onNodeWithText("First message").performTextInput("Walk on Sunday?")
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("Walk on Sunday?").assertExists()
        ui.onNodeWithText("Send").performClick()
        ui.onNodeWithText("Walk on Sunday?").assertExists()
        ui.onNodeWithContentDescription("Mute").performClick()
        ui.onNodeWithContentDescription("Unmute").assertExists()
        ui.onNodeWithText("Petra Weber").performClick()
        ui.onNodeWithText("Still writing").assertExists()
        ui.onNodeWithText("Job hunting").assertExists()
    }

    @Test fun searchGroupTopicAndCheckAudience() {
        ui.onNode(hasSetTextAction()).performTextInput("August")
        ui.onNodeWithText("August picks", substring = true).performClick()
        ui.onNodeWithText("Book club").assertExists()
        ui.onNodeWithText("New topic").performClick()
        ui.onNodeWithText("Everyone in this group will see the topic and message.").assertExists()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("August picks").assertExists()
    }

    @Test
    @Config(qualifiers = "en-w1000dp-h840dp-land")
    fun wideLayoutKeepsInboxAndConversationTogether() {
        ui.onNodeWithText("People").assertExists()
        ui.onNodeWithText("New topic").assertExists()
        ui.onNodeWithText("Drinks next week", substring = true).performClick()
        ui.onNodeWithText("Book club").assertExists()
        ui.onNodeWithText("Thursday works. There’s a new place by the canal.").assertExists()
        capture("wide")
    }

    @Test
    @Config(qualifiers = "de-w360dp-h800dp-port")
    fun germanMainIsReserved() {
        ui.onNodeWithText("Personen").assertExists()
        ui.onNodeWithText("Petra Weber").performClick()
        ui.onNodeWithText("Neues Thema").performClick()
        ui.onNodeWithText("Name des Themas").performTextInput("Allgemein")
        ui.onNodeWithText("Erste Nachricht").performTextInput("Hallo")
        ui.onNodeWithText("Senden").performClick()
        ui.onNodeWithText("Wähle einen Namen", substring = true).assertExists()
        ui.onNodeWithText("Abbrechen").performClick()
        ui.onNodeWithText("Job hunting").assertExists()
        capture("de")
    }
}
