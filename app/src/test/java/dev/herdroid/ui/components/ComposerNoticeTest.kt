package dev.herdroid.ui.components

import android.os.Looper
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
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.test.getBoundsInRoot
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog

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

    private fun open(fontScale: Float = 1f, question: String = "Do you want to proceed?") {
        // The sheet is its own window, with the configuration's density: scale the font there.
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            WoolooMobileTheme {
                scope = rememberCoroutineScope()
                ComposerSheet("Message reviewer", AgentStatus.BLOCKED, true, onDismiss = {}, onQuickReply = { sent += it.label },
                    onSend = { _, _, _ -> Result.success(Unit) }, answers = offered.map { QuickReply(it, it.take(1)) },
                    question = question, drafts = drafts, draftKey = key, checkingPane = checking, snackbar = snackbar)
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

    /**
     * What is asked can be read as long as something here would answer it, whatever the notice. A lower window is
     * what the keyboard leaves of it.
     */
    private fun neverHidesWhatItAnswers(fontScale: Float, roomy: Boolean = false) {
        val short = "Bash command\n  npm test\nDo you want to proceed?"
        val long = "Bash command\n" + (1..12).joinToString("\n") { "  rm -rf build/output-$it &&" } + "\nDo you want to proceed?"
        var asked by mutableStateOf(short)
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            WoolooMobileTheme {
                scope = rememberCoroutineScope()
                ComposerSheet("Message reviewer", AgentStatus.BLOCKED, true, onDismiss = {}, onQuickReply = { sent += it.label },
                    onSend = { _, _, _ -> Result.success(Unit) }, answers = offered.map { QuickReply(it, it.take(1)) },
                    question = asked, drafts = drafts, draftKey = key, snackbar = snackbar)
            }
        }
        val answering = answers + listOf("⏎ Enter", "⇧Tab")
        for (question in listOf(short, long)) {
            compose.runOnIdle { asked = question }
            val before = places()
            val longest = "word ".repeat(120).trim()
            for (text in listOf("Sent 1 Yes to reviewer", PromptChangedException().message!!, UnseenPromptException.Found().message!!,
                failedMessageNotice("a reviewer with a long name", "word ".repeat(60), false), longest)) {
                notice(text)
                val over = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                val read = compose.onNodeWithText(question).fetchSemanticsNode().boundsInRoot
                if (!over.intersect(read).isEmpty) {
                    assertTrue("covered by $text", !roomy || question == long || text == longest)
                    answering.forEach { compose.onNodeWithText(it).assertIsNotEnabled() }
                } else if (over.top - NOTICE_MARGIN >= read.bottom) answering.forEach { compose.onNodeWithText(it).assertIsEnabled() }
                listOf("Esc", "Ctrl‑C").forEach { compose.onNodeWithText(it).assertIsEnabled() }
                assertEquals("with: $text", before, places())
                dismiss()
                answering.forEach { compose.onNodeWithText(it).assertIsEnabled() }
                assertEquals("after: $text", before, places())
            }
        }
    }

    @Test @Config(qualifiers = "w320dp-h700dp") fun theQuestionIsNeverHiddenWithItsAnswersOn() = neverHidesWhatItAnswers(1f, roomy = true)

    @Test @Config(qualifiers = "w320dp-h319dp") fun norWithTheKeyboard() = neverHidesWhatItAnswers(1f)

    @Test @Config(qualifiers = "w320dp-h700dp") fun norAtLargeText() = neverHidesWhatItAnswers(2f)

    @Test @Config(qualifiers = "w320dp-h319dp") fun norAtLargeTextWithTheKeyboard() = neverHidesWhatItAnswers(2f)

    @Test @Config(qualifiers = "w320dp-h319dp") fun theLongestFailedMessageFitsOverTheKeyboardAtLargeText() {
        open(2f)
        val reasons = listOf("Delivery unconfirmed. Check the terminal output before sending again.", "word ".repeat(60), "No such file: /home/tester/.cache/herdr/uploads/2026-12-24/screenshot-of-the-settings.png",
            "Couldn't store screenshot-2026.png on the machine", "considerable misunderstandings notwithstanding ".repeat(4))
        for (closed in listOf(true, false)) for (name in listOf("reviewer", "a reviewer with a long name", "auth-refactor-service-worker")) for (text in
            reasons.map { failedMessageNotice(name, it, closed) } + unconfirmedMessageNotice(name, closed) +
                unconfirmedReplyNotice("2 No, and tell Claude what to do", name)) {
            notice(text)
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(layouts)
            assertTrue("$text: ${layouts.single().multiParagraph.height} in ${layouts.single().size}",
                layouts.single().run { multiParagraph.height <= size.height })
            dismiss()
        }
    }

    private fun boundsOf(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).getBoundsInRoot()

    /** Over the title, not over what is being typed; with a question, over the message field and not over that. */
    @Test @Config(qualifiers = "w320dp-h700dp") fun withoutAnswersANoticeStaysAtTheTop() {
        open()
        val text = "Sent Esc to reviewer"
        for (nothingAsked in listOf(true, false)) {
            compose.runOnIdle { offered = if (nothingAsked) emptyList() else answers }
            notice(text)
            val at = boundsOf(text)
            val keys = boundsOf("Esc")
            if (nothingAsked) assertTrue("$at above $keys", at.bottom < keys.top) else assertTrue("$at below $keys", at.top > keys.bottom)
            dismiss()
        }
    }

    /** The sheet's window goes on under both. */
    @Test @Config(qualifiers = "w320dp-h700dp") fun aNoticeStaysAboveTheKeyboardAndTheNavigationBar() {
        open()
        val text = "Sent 1 Yes to reviewer"
        notice(text)
        for ((bar, keyboard) in listOf(0 to 0, 48 to 0, 48 to 260)) {
            compose.runOnIdle {
                ViewCompat.dispatchApplyWindowInsets(
                    ShadowDialog.getLatestDialog().window!!.decorView,
                    WindowInsetsCompat.Builder()
                        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bar))
                        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
                        .setVisible(WindowInsetsCompat.Type.ime(), keyboard > 0)
                        .build(),
                )
                shadowOf(Looper.getMainLooper()).idle()
            }
            compose.waitForIdle()
            val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
            val bottom = node.positionOnScreen.y + node.size.height
            val free = 700 - maxOf(bar, keyboard)
            // Its own margin, and no more room than that.
            assertTrue("$bottom, with $free free", bottom <= free - NOTICE_MARGIN / 2 && bottom > free - 2 * NOTICE_MARGIN)
        }
    }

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

/** Around the text of one, in px at the tests' density of 1. */
private const val NOTICE_MARGIN = 26
