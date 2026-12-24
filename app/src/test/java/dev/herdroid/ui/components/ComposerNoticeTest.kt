package dev.herdroid.ui.components

import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.test.getBoundsInRoot
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A button that moves as a finger comes down is another answer under it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h640dp", application = android.app.Application::class)
class ComposerNoticeTest {
    @get:Rule val compose = createComposeRule()
    private val snackbar = SnackbarHostState()
    private val sent = mutableListOf<String>()
    private val answers = listOf("1 Yes", "2 Yes, and don't ask again", "3 No")
    private val buttons = answers + listOf("⏎ Enter", "Esc")
    private lateinit var scope: CoroutineScope
    private val drafts = ComposerDrafts()
    private val key = DraftKey("host", null, "pane")
    private var checking by mutableStateOf(false)
    private var offered by mutableStateOf(answers)

    private fun open(fontScale: Float = 1f) {
        // The sheet is its own window, with the configuration's density: scale the font there.
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            WoolooMobileTheme {
                scope = rememberCoroutineScope()
                ComposerSheet("Message reviewer", AgentStatus.BLOCKED, true, onDismiss = {}, onQuickReply = { sent += it.label },
                    onSend = { _, _, _ -> Result.success(Unit) }, answers = offered.map { QuickReply(it, it.take(1)) },
                    question = "Do you want to proceed?", drafts = drafts, draftKey = key, checkingPane = checking, snackbar = snackbar)
            }
        }
    }

    private fun places(): Map<String, DpRect> = buttons.associateWith { compose.onNodeWithText(it).getBoundsInRoot() }

    private fun notice(text: String) {
        compose.runOnIdle { scope.launch { snackbar.showSnackbar(text, duration = SnackbarDuration.Indefinite) } }
        compose.waitForIdle()
    }

    private fun dismiss() { compose.runOnIdle { snackbar.currentSnackbarData?.dismiss() }; compose.waitForIdle() }

    private fun nothingMoves(fontScale: Float) {
        open(fontScale)
        val before = places()
        val notices = listOf(
            "Sent 1 Yes to reviewer", UnseenPromptException.Waiting().message!!, UnseenPromptException.Possible().message!!,
            "Delivery unconfirmed. Check the terminal output before sending again.",
            "Send to a reviewer with a long name failed: the connection to the machine was lost while the pane was being read, and it did not come back.",
        )
        for (text in notices) {
            notice(text)
            compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
            compose.onNode(hasText(text) and hasAnyAncestor(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)),
                useUnmergedTree = true).assertExists()
            assertEquals("with: $text", before, places())
            dismiss()
            assertEquals("after: $text", before, places())
        }
        compose.runOnIdle { checking = true }
        compose.onNodeWithText("Checking the pane…").assertExists()
        assertEquals("checking", before, places())
        compose.runOnIdle { checking = false }
        assertEquals("checked", before, places())
    }

    @Test fun noNoticeMovesTheButtons() = nothingMoves(1f)

    @Test fun noNoticeMovesTheButtonsAtLargeText() = nothingMoves(2f)

    /** What it covers can't be seen, so it can't be pressed either. */
    @Test fun aNoticeOverAnAnswerTakesTheTap() {
        open(2f)
        val text = "word ".repeat(120).trim()
        notice(text)
        val covering = compose.onNodeWithText(text, useUnmergedTree = true).getBoundsInRoot()
        val yes = places().getValue("1 Yes")
        assertTrue("$covering over $yes", covering.top < yes.top && covering.bottom > yes.bottom)
        compose.onNodeWithText("1 Yes").performTouchInput { down(center); up() }
        compose.runOnIdle { assertEquals(emptyList<String>(), sent) }
    }

    /** The buttons can still move for something else, such as a draft that grows, or become another question's. */
    @Test fun aPressBeforeTheButtonsChangedIsNeverAnotherAnswer() {
        open()
        val draft = compose.runOnIdle { drafts.of(key, null).text }
        var overAnother = 0
        for (pressed in buttons) for (lines in 0..4) for (next in listOf(answers, answers.reversed(), listOf("1 Delete it", "2 Delete everything"))) {
            compose.runOnIdle { draft.clearText(); sent.clear(); offered = answers }
            val at = places().getValue(pressed).let { (it.top + it.bottom) / 2 to (it.left + it.right) / 2 }
            compose.onNodeWithText(pressed).performTouchInput { down(center) }
            compose.runOnIdle { draft.setTextAndPlaceCursorAtEnd("line\n".repeat(lines)); offered = next }
            compose.waitForIdle()
            for (label in (next + buttons).distinct()) compose.onAllNodesWithText(label).fetchSemanticsNodes().forEach { node ->
                val it = with(compose.density) { node.boundsInRoot.run { DpRect(left.toDp(), top.toDp(), right.toDp(), bottom.toDp()) } }
                if (label != pressed && at.first in it.top..it.bottom && at.second in it.left..it.right) overAnother++
            }
            compose.onNodeWithText("Esc").performTouchInput { up() }
            compose.runOnIdle {
                assertTrue("$pressed, $lines lines, then $next: sent $sent", sent.all { it == pressed })
                if (lines == 0 && next == answers) assertEquals(listOf(pressed), sent)
            }
        }
        assertTrue("another answer came under the finger", overAnother > 0)
    }
}
