package dev.herdroid.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/** What is written in a composer outlives its sheet, for its own pane only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
class ComposerDraftsTest {
    @get:Rule val compose = createComposeRule()

    private val drafts = ComposerDrafts()
    private val first = DraftKey("host", "default", "p1")
    private var shownFor by mutableStateOf<DraftKey?>(first)
    private var result: Result<Unit> = Result.success(Unit)

    private fun show() = compose.setContent {
        WoolooMobileTheme {
            shownFor?.let { key ->
                ComposerSheet("Message", null, true, onDismiss = { shownFor = null }, onQuickReply = {},
                    onSend = { _, _, _ -> result }, drafts = drafts, draftKey = key)
            }
        }
    }

    private fun open(key: DraftKey?) {
        compose.runOnIdle { shownFor = key }
        compose.waitForIdle()
    }

    private fun write(text: String) = compose.onNode(hasSetTextAction()).performTextInput(text)
    private fun written(key: DraftKey) = compose.runOnIdle { drafts.of(key).text.text.toString() }

    @Test fun dismissingTheSheetKeepsTheTextAndImagesForNextTime() {
        val image = File(RuntimeEnvironment.getApplication().cacheDir, "draft.png").apply { writeBytes(ByteArray(8)) }
        drafts.of(first).images += image
        show()
        write("a long message")
        // The sheet's own dismissal, as a swipe or a tap outside ends.
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).onFirst()
            .performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitUntil(5_000) { shownFor == null }
        compose.onNodeWithText("a long message").assertDoesNotExist()
        open(first)
        compose.onNodeWithText("a long message").assertExists()
        compose.onNodeWithContentDescription("Remove image").assertExists()
        assertTrue(image.exists())
    }

    @Test fun eachPaneHasItsOwnDraft() {
        show()
        write("for the first")
        listOf(first.copy(paneId = "p2"), first.copy(hostId = "other"), first.copy(session = "work")).forEach { other ->
            open(null)
            open(other)
            compose.onNodeWithText("for the first").assertDoesNotExist()
            assertEquals("", written(other))
        }
        open(null)
        open(first)
        compose.onNodeWithText("for the first").assertExists()
    }

    @Test fun onlyASuccessfulSendClearsTheDraft() {
        val image = File(RuntimeEnvironment.getApplication().cacheDir, "sent.png").apply { writeBytes(ByteArray(8)) }
        drafts.of(first).images += image
        result = Result.failure(IOException("offline"))
        show()
        write("keep me")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.onNodeWithText("offline").assertExists()
        open(null)
        open(first)
        compose.onNodeWithText("keep me").assertExists()
        assertTrue(image.exists())

        result = Result.success(Unit)
        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitUntil(5_000) { shownFor == null }
        assertEquals("", written(first))
        compose.runOnIdle { assertTrue(drafts.images.isEmpty()) }
        assertFalse(image.exists())
    }

    @Test fun emptyingTheFieldEmptiesTheDraft() {
        show()
        write("never mind")
        compose.onNode(hasSetTextAction()).performTextClearance()
        open(null)
        assertEquals("", written(first))
    }

    @Test fun pruningKeepsTheImagesOfLiveDrafts() {
        val context = RuntimeEnvironment.getApplication()
        val dir = File(context.cacheDir, "attachments").apply { mkdirs() }
        val (kept, stale) = listOf("kept.png", "stale.png").map { name ->
            File(dir, name).apply { writeBytes(ByteArray(8)); setLastModified(System.currentTimeMillis() - 48 * 60 * 60 * 1000L) }
        }
        drafts.of(first).images += kept
        ImageAttachments.pruneStale(context, drafts.images)
        assertTrue(kept.exists())
        assertFalse(stale.exists())
    }
}
