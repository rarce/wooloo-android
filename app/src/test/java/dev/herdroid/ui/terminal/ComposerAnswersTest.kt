package dev.herdroid.ui.terminal

import dev.herdroid.ui.components.QuickReply
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import dev.herdroid.ui.components.ComposerSheet
import dev.herdroid.ui.components.AgentKeyReplies
import dev.herdroid.ui.components.agentKeyReplies
import dev.herdroid.ui.components.composerKeyboard
import androidx.compose.ui.text.input.KeyboardCapitalization
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
class ComposerAnswersTest {
    @get:Rule val compose = createComposeRule()

    private val six = parsePromptOptions(sequenceOf(
        "❯ 1. Postgres", "  2. MySQL", "  3. SQLite", "  4. DuckDB", "  5. Type something.", "  6. Submit",
    ))

    @Test fun promptOptionsAreLabelledAndTheKeysHaveNoDigits() {
        val labels = six.map { it.asQuickReply() }.let { it + agentKeyReplies(it) }.map { it.label }
        assertEquals(
            // y and n answer nothing in a numbered menu: left out.
            listOf("1 Postgres", "2 MySQL", "3 SQLite", "4 DuckDB", "5 Type something.", "6 Submit",
                "⏎ Enter", "Esc", "⇧Tab", "Ctrl‑C"),
            labels,
        )
        // Without a menu read from the screen, y and n stay.
        assertEquals(listOf("⏎ Enter", "y", "n", "Esc", "⇧Tab", "Ctrl‑C"), agentKeyReplies().map { it.label })
        assertEquals((1..6).map { "$it" }, six.map { it.asQuickReply().input })
        assertEquals(emptyList<String>(), AgentKeyReplies.map { it.label }.filter { it[0].isDigit() })
    }

    @Test fun chipsSendTheOptionsDigit() {
        val sent = mutableListOf<String>()
        compose.setContent {
            WoolooMobileTheme {
                ComposerSheet("Message", null, true, onDismiss = {}, onQuickReply = { sent += it.input },
                    onSend = { _, _, _ -> Result.success(Unit) }, answers = six.map { it.asQuickReply() })
            }
        }
        compose.onNodeWithText("1 Postgres").performClick()
        // Wrapped, not scrolled: the last option is on screen without any scrolling.
        compose.onNodeWithText("6 Submit").assertIsDisplayed()
        compose.onNodeWithText("6 Submit").performClick()
        compose.runOnIdle { assertEquals(listOf("1", "6"), sent) }
    }

    @Test fun withoutOptionsThereAreNoNumberedAnswers() {
        compose.setContent {
            WoolooMobileTheme {
                ComposerSheet("Message", null, true, onDismiss = {}, onQuickReply = {},
                    onSend = { _, _, _ -> Result.success(Unit) })
            }
        }
        listOf("1", "2", "3").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText("⏎ Enter").assertExists()
    }

    @Test fun onlyAnAgentsMessageIsWrittenAsProse() {
        assertEquals(KeyboardCapitalization.Sentences, composerKeyboard(isAgent = true).capitalization)
        assertEquals(null, composerKeyboard(isAgent = true).autoCorrectEnabled)
        assertEquals(KeyboardCapitalization.None, composerKeyboard(isAgent = false).capitalization)
        assertEquals(false, composerKeyboard(isAgent = false).autoCorrectEnabled)
    }

    private fun watching(isAgent: Boolean, sent: MutableList<String>, sentKeys: MutableList<String>,
                         live: Boolean = true, takeControl: () -> Unit) {
        compose.setContent {
            WoolooMobileTheme {
                ComposerSheet("Message", null, isAgent, onDismiss = {}, onQuickReply = { sentKeys += it.input },
                    onSend = { text, _, _ -> sent += text; Result.success(Unit) },
                    watchOnly = true, canTakeControl = live, onTakeControl = takeControl)
            }
        }
    }

    @Test fun watchingDisablesKeysButStillMessagesAnAgent() {
        val sent = mutableListOf<String>()
        val keys = mutableListOf<String>()
        var takeControl = 0
        watching(isAgent = true, sent, keys) { takeControl++ }
        compose.onNodeWithText("⏎ Enter").assertIsNotEnabled()
        compose.onNodeWithText("Esc").assertIsNotEnabled()
        compose.onNodeWithText("Watching only, take control to send keys.").assertExists()
        compose.onNodeWithText("Take control").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("carry on")
        compose.onNodeWithContentDescription("Send").assertIsEnabled().performClick()
        compose.waitUntil(5000) { sent.isNotEmpty() }
        compose.runOnIdle {
            assertEquals(1, takeControl)
            assertEquals(listOf("carry on"), sent)
            assertEquals(emptyList<String>(), keys)
        }
    }

    @Test fun watchingAShellCantSend() {
        val sent = mutableListOf<String>()
        watching(isAgent = false, sent, mutableListOf()) {}
        compose.onNodeWithText("Ctrl‑C").assertIsNotEnabled()
        compose.onNodeWithText("Watching only, take control to send keys.").assertExists()
        compose.onNode(hasSetTextAction()).assertIsNotFocused()
        compose.onNodeWithText("Watching only: take control to run commands here.").assertExists()
        compose.onNodeWithText("Runs in this pane when you send.").assertDoesNotExist()
        compose.onNodeWithContentDescription("Attach image").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("ls")
        compose.onNodeWithContentDescription("Send").assertIsNotEnabled()
    }

    @Test fun takeControlIsOfferedOnlyForALivePane() {
        watching(isAgent = true, mutableListOf(), mutableListOf(), live = false) {}
        compose.onNodeWithText("Watching only, take control to send keys.").assertExists()
        compose.onNodeWithText("Take control").assertDoesNotExist()
        compose.onNodeWithContentDescription("Attach image").assertIsEnabled()
    }

    @Test fun inControlTheKeysWork() {
        val keys = mutableListOf<String>()
        compose.setContent {
            WoolooMobileTheme {
                ComposerSheet("Send", null, false, onDismiss = {}, onQuickReply = { keys += it.input },
                    onSend = { _, _, _ -> Result.success(Unit) })
            }
        }
        compose.onNodeWithText("Take control").assertDoesNotExist()
        compose.onNodeWithText("Ctrl‑C").assertIsEnabled().performClick()
        compose.onNode(hasSetTextAction()).performTextInput("ls")
        compose.onNodeWithContentDescription("Send").assertIsEnabled()
        compose.runOnIdle { assertEquals(listOf("\u0003"), keys) }
    }

    private fun open(isAgent: Boolean, answers: List<dev.herdroid.ui.components.QuickReply>) {
        compose.setContent {
            WoolooMobileTheme {
                ComposerSheet("Message", null, isAgent, onDismiss = {}, onQuickReply = {},
                    onSend = { _, _, _ -> Result.success(Unit) }, answers = answers)
            }
        }
    }

    @Test fun overAPromptsAnswersTheFieldWaitsForATap() {
        open(isAgent = true, answers = six.map { it.asQuickReply() })
        compose.onNodeWithText("1 Postgres").assertExists()
        compose.onNode(hasSetTextAction()).assertIsNotFocused()
    }

    @Test fun withoutAnswersTheFieldTakesFocus() {
        open(isAgent = true, answers = emptyList())
        compose.onNode(hasSetTextAction()).assertIsFocused()
    }

    @Test fun aShellTakesFocus() {
        open(isAgent = false, answers = emptyList())
        compose.onNode(hasSetTextAction()).assertIsFocused()
    }

    @Test fun anAgentHasOneHelperLine() {
        open(isAgent = true, answers = emptyList())
        compose.onNodeWithText("Quick keys send immediately to the pane.").assertExists()
        compose.onNodeWithText("Send a message to this agent.").assertDoesNotExist()
    }

    @Test fun aShellKeepsItsHelper() {
        open(isAgent = false, answers = emptyList())
        compose.onNodeWithText("Runs in this pane when you send.").assertExists()
    }

    @Test fun aPressedChipRepliesToThePromptItWasPressedOn() {
        val sent = mutableListOf<String>()
        var prompt by mutableStateOf("first")
        compose.setContent {
            WoolooMobileTheme {
                val shown = prompt
                ComposerSheet("Message", null, true, onDismiss = {}, onQuickReply = { sent += "$shown: ${it.label}" },
                    onSend = { _, _, _ -> Result.success(Unit) },
                    answers = listOf(QuickReply("1 Yes", "1"), QuickReply(if (shown == "first") "2 No" else "2 Delete everything", "2")))
            }
        }
        for (label in listOf("2 No", "⏎ Enter")) {
            compose.runOnIdle { prompt = "first" }
            compose.onNodeWithText(label).performTouchInput { down(center) }
            compose.runOnIdle { prompt = "second" }
            compose.waitForIdle()
            compose.onNodeWithText(if (label == "2 No") "2 Delete everything" else label).performTouchInput { up() }
            compose.waitForIdle()
        }
        assertEquals(listOf("first: 2 No", "first: ⏎ Enter"), sent)
        // Without a finger on it, as TalkBack does, it is what the chip says.
        compose.onNodeWithText("2 Delete everything").performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals("second: 2 Delete everything", sent.last()) }
    }
}
