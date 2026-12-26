package dev.herdroid.ui.terminal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuickAnswersMultiSelectTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val touches = TouchesArriveAtOnce()

    private fun prompt(vararg rows: String) = parsePrompt(rows.asSequence())

    private val fruits = arrayOf(
        "Which fruits do you like?",
        "❯ 1. [ ] Apple",
        "  2. [✔] Banana",
        "  3. [ ] Cherry",
        "  4. [ ] Type something",
        "     Next",
        "──────────",
        "  5. Chat about this",
    )

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
    private fun state(state: ToggleableState) = SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, state)

    @Test fun checkboxItemsAreTogglesThatSendTheirDigitAndShowTheNextFrame() {
        val keys = mutableListOf<String>()
        var current by mutableStateOf(prompt(*fruits))
        compose.setContent { WoolooMobileTheme { QuickAnswers(current.options, current.advance) { keys.add(it) } } }
        compose.readQuestion()

        compose.onNodeWithText("Banana").assertIsDisplayed()
            .assert(role(Role.Checkbox)).assert(state(ToggleableState.On))
        compose.onNodeWithText("Apple").assertIsDisplayed()
            .assert(role(Role.Checkbox)).assert(state(ToggleableState.Off)).assertIsSelected()
            .assert(SemanticsMatcher("click label") { it.config[SemanticsActions.OnClick].label == "Toggle 1" })
            .performClick()
        // No optimistic flip: Apple stays unchecked until the screen says otherwise.
        compose.onNodeWithText("Apple").assert(state(ToggleableState.Off))
        assertEquals(listOf("1"), keys)

        current = prompt(*fruits.map { it.replace("[ ] Apple", "[✔] Apple") }.toTypedArray())
        compose.onNodeWithText("Apple").assert(state(ToggleableState.On))
        compose.onNodeWithText("Type something").assertIsDisplayed()
            .assert(role(Role.Checkbox)).assert(state(ToggleableState.Off))
    }

    /** The first one moves the focus out of the field, which Next waits for. */
    @Test fun afterATickTheOtherBoxesStayOnAndNextWaits() {
        val keys = mutableListOf<String>()
        val drawn = prompt(*fruits.map { it.replace("❯ 1. [ ] Apple", "  1. [ ] Apple").replace("  4. [ ] Type", "❯ 4. [ ] Type") }.toTypedArray())
        compose.setContent { WoolooMobileTheme { QuickAnswers(drawn.options, drawn.advance, claude = true) { keys.add(it) } } }
        compose.readQuestion()
        compose.onNodeWithText("Apple").performClick()
        compose.onNodeWithText("Next").assertIsNotEnabled()
        compose.onNodeWithText("Chat about this").assertIsNotEnabled()
        compose.onNodeWithText("Cherry").assertIsEnabled().performClick()
        assertEquals(listOf("\u001b[A1", "3"), keys)
    }

    @Test fun everyAnswerHasA48dpTouchHeight() {
        compose.setContent { WoolooMobileTheme { prompt(*fruits).let { QuickAnswers(it.options, it.advance) { true } } } }
        val min = with(compose.density) { 48.dp.roundToPx() }
        val answers = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
        assertTrue(answers.size >= 3)
        answers.forEach { assertTrue("answer is ${it.size.height}px tall", it.size.height >= min) }
    }

    @Test fun nextMovesTheFocusOntoTheRowAndPressesEnter() {
        val keys = mutableListOf<String>()
        compose.setContent {
            WoolooMobileTheme { prompt(*fruits).let { QuickAnswers(it.options, it.advance) { k -> keys.add(k) } } }
        }
        compose.readQuestion()
        // Chat about this stays a plain button with its digit.
        compose.onNodeWithText("Chat about this").assertIsDisplayed()
            .assert(role(Role.Button))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .performClick()
        compose.onNodeWithText("Next").assertIsDisplayed()
            .assert(role(Role.Button)).assertIsNotSelected()
            .assert(SemanticsMatcher("click label") { it.config[SemanticsActions.OnClick].label == "Next question" })
            .performClick()
        assertEquals(listOf("5", "\u001b[B".repeat(4) + "\r"), keys)
    }

    @Test fun aFocusedSubmitRowIsHighlightedAndOnlyPressesEnter() {
        val keys = mutableListOf<String>()
        val focused = prompt("  1. [✔] Hammer", "  2. [ ] Saw", "  3. [ ] Type something", "❯    Submit", "  4. Chat about this")
        compose.setContent { WoolooMobileTheme { QuickAnswers(focused.options, focused.advance) { keys.add(it) } } }
        compose.readQuestion()
        compose.onNodeWithText("Hammer").assertIsNotSelected()
        compose.onNodeWithText("Submit").assertIsDisplayed().assertIsSelected()
            .assert(SemanticsMatcher("click label") { it.config[SemanticsActions.OnClick].label == "Submit" })
            .performClick()
        assertEquals(listOf("\r"), keys)
    }

    @Test fun singleSelectPromptsHaveNoTogglesOrAdvanceButton() {
        val keys = mutableListOf<String>()
        val color = prompt("❯ 1. Red", "  2. Blue", "  3. Type something.", "  4. Chat about this")
        compose.setContent { WoolooMobileTheme { QuickAnswers(color.options, color.advance) { keys.add(it) } } }
        compose.readQuestion()
        compose.onAllNodes(role(Role.Checkbox)).assertCountEquals(0)
        compose.onNodeWithText("Next").assertDoesNotExist()
        compose.onNodeWithText("Blue").assert(role(Role.Button)).performClick()
        assertEquals(listOf("2"), keys)
    }

    private val next = "\u001b[B".repeat(4) + "\r"
    private val fruitsFocusOnNext = fruits.map {
        it.replace("❯ 1. [ ] Apple", "  1. [ ] Apple").replace("     Next", "❯    Next")
    }.toTypedArray()

    @Test fun afterNextEveryButtonWaitsWhileTheQuestionIsTheSame() {
        val keys = mutableListOf<String>()
        var current by mutableStateOf(prompt(*fruits))
        compose.setContent { WoolooMobileTheme { QuickAnswers(current.options, current.advance) { keys.add(it) } } }
        compose.readQuestion()
        compose.onNodeWithText("Next").assertIsDisplayed().performClick()
        // The intermediate frame: the focus is on Next, the question hasn't changed yet.
        current = prompt(*fruitsFocusOnNext)
        compose.onNodeWithText("Next").assertIsDisplayed().assertIsNotEnabled().performClick()
        // A toggle or digit now would land on the next question.
        compose.onNodeWithText("Cherry").assertIsDisplayed().assertIsNotEnabled().performClick()
        compose.onNodeWithText("Chat about this").assertIsDisplayed().assertIsNotEnabled().performClick()
        assertEquals("arrows or digits sent now would answer the next question", listOf(next), keys)
    }

    @Test fun tapsBeforeTheNextCompositionAreHeldToo() {
        val keys = mutableListOf<String>()
        compose.setContent { WoolooMobileTheme { prompt(*fruits).let { QuickAnswers(it.options, it.advance) { k -> keys.add(k) } } } }
        compose.readQuestion()
        val nextButton = compose.onNodeWithText("Next").assertIsDisplayed()
        val cherry = compose.onNodeWithText("Cherry").assertIsDisplayed()
        // Fetch both nodes first: a query waits for idle, which would recompose in between.
        val nextClick = nextButton.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val cherryClick = cherry.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnUiThread {
            nextClick()
            nextClick()
            cherryClick()
        }
        assertEquals("one Next, and no toggle that would land on the next question", listOf(next), keys)
    }

    @Test fun theNextQuestionTakesTapsAgain() {
        val keys = mutableListOf<String>()
        var current by mutableStateOf(prompt(*fruits))
        compose.setContent { WoolooMobileTheme { QuickAnswers(current.options, current.advance) { keys.add(it) } } }
        compose.readQuestion()
        compose.onNodeWithText("Next").assertIsDisplayed().performClick()
        current = prompt("Pick a color", "❯ 1. Red", "  2. Blue", "  3. Type something.", "  4. Chat about this")
        compose.readQuestion()
        compose.onNodeWithText("Blue").assertIsEnabled().performClick()
        assertEquals(listOf(next, "2"), keys)
    }

    /** Drawn with Apple unticked; by the time the tap gets there, the screen says otherwise. */
    @Test fun aTapOnBoxesThatChangedSinceSaysSo() {
        val keys = mutableListOf<String>()
        var changed = 0
        val drawn = prompt(*fruits)
        var latest = drawn
        compose.setContent { WoolooMobileTheme {
            QuickAnswers(drawn.options, drawn.advance, current = { latest }, onChanged = { changed++ }) { keys.add(it) }
        } }
        compose.readQuestion()
        latest = prompt(*fruits.map { it.replace("[ ] Apple", "[✔] Apple") }.toTypedArray())
        compose.onNodeWithText("Next").performClick()
        assertEquals(1, changed)
        compose.onNodeWithText("Apple").performClick()
        assertEquals("a box too", 2, changed)
        assertEquals(emptyList<String>(), keys)
        latest = drawn
        val tap = compose.onNodeWithText("Next").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        // Both before the button turns off.
        compose.runOnUiThread { tap(); latest = prompt(*fruitsFocusOnNext); tap() }
        assertEquals("sent, and then on its way", 2, changed)
        assertEquals(1, keys.size)
    }

    @Test fun aLostNextStopsWaitingAfterATimeout() {
        val keys = mutableListOf<String>()
        val lock = AnswerLock { compose.mainClock.currentTime }
        compose.setContent { WoolooMobileTheme { prompt(*fruits).let { QuickAnswers(it.options, it.advance, lock = lock) { k -> keys.add(k) } } } }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(NewQuestionMillis)
        val nextButton = compose.onNodeWithText("Next").assertIsDisplayed()
        // The same screen keeps coming, as if the keys were lost; only the clock moves.
        compose.mainClock.autoAdvance = false
        // A gesture needs frames the paused clock doesn't give; the click action runs right away.
        nextButton.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf(next), keys)
        compose.waitForIdle() // applies the click's state change; the clock stays put
        compose.mainClock.advanceTimeBy(AdvancePendingMillis / 2)
        compose.onNodeWithText("Apple").assertIsNotEnabled()
        compose.mainClock.advanceTimeBy(AdvancePendingMillis / 2 + 100)
        compose.onNodeWithText("Apple").assertIsEnabled()
        nextButton.assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf(next, next), keys)
    }

    @Test fun withTheFocusInTheFreeTextFieldDigitsMoveUpFirst() {
        val keys = mutableListOf<String>()
        val field = prompt(*fruits.map {
            it.replace("❯ 1. [ ] Apple", "  1. [ ] Apple").replace("  4. [ ] Type something", "❯ 4. [ ] Type something")
        }.toTypedArray())
        var current by mutableStateOf(field)
        compose.setContent { WoolooMobileTheme { QuickAnswers(current.options, current.advance, claude = true) { keys.add(it) } } }
        compose.readQuestion()
        for ((number, label) in listOf(1 to "Apple", 4 to "Type something", 5 to "Chat about this")) {
            compose.onNodeWithText(label).assertIsDisplayed().performClick()
            // The focus moved: as if the screen showed it (anything else), so the next tap counts.
            current = PromptOptions(current.options.map { it.copy(focused = false) }, current.advance)
            compose.waitForIdle()
            current = field
            compose.waitForIdle()
            assertEquals("\u001b[A$number", keys.last())
        }
        assertEquals(3, keys.size)
    }

    @Test fun otherAgentsSendTheBareDigitFromTheField() {
        val keys = mutableListOf<String>()
        val field = prompt(*fruits.map {
            it.replace("❯ 1. [ ] Apple", "  1. [ ] Apple").replace("  4. [ ] Type something", "❯ 4. [ ] Type something")
        }.toTypedArray())
        compose.setContent { WoolooMobileTheme { QuickAnswers(field.options, field.advance, claude = false) { keys.add(it) } } }
        compose.readQuestion()
        compose.onNodeWithText("Apple").assertIsDisplayed().performClick()
        compose.onNodeWithText("Banana").assertIsDisplayed().performClick()
        assertEquals(listOf("1", "2"), keys)
    }

    @Test fun aDigitThatMovesTheFocusHoldsNextUntilTheScreenShowsIt() {
        // Fixture 51 → 52: Up+1 from the free-text field toggles Apple and leaves the focus on 3.
        val keys = mutableListOf<String>()
        var current by mutableStateOf(claudeMultiSelectFrame("51-digit2-on-type"))
        compose.setContent { WoolooMobileTheme { QuickAnswers(current.options, current.advance, claude = true) { keys.add(it) } } }
        compose.readQuestion()
        val apple = compose.onNodeWithText("Apple").assertIsDisplayed()
        val nextButton = compose.onNodeWithText("Next").assertIsDisplayed()
        val appleClick = apple.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val nextClick = nextButton.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnUiThread { appleClick(); nextClick() }
        nextButton.assertIsNotEnabled().performClick()
        assertEquals("Down+Enter from the stale focus 4 would uncheck the field", listOf("\u001b[A1"), keys)
        // A plain digit doesn't move the focus and doesn't hold.
        current = claudeMultiSelectFrame("52-up-then-digit1-from-type")
        compose.onNodeWithText("Banana").assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithText("Next").assertIsDisplayed().performClick()
        assertEquals(listOf("\u001b[A1", "2", "\u001b[B\u001b[B\r"), keys)
    }

    @Test fun nextStaysHeldThroughFramesWithoutThePrompt() {
        val keys = mutableListOf<String>()
        val lock = AnswerLock()
        var current by mutableStateOf(prompt(*fruits))
        var shown by mutableStateOf(true)
        compose.setContent {
            WoolooMobileTheme {
                // As the terminal screen does: nothing without a prompt or when not blocked.
                if (shown && current.options.isNotEmpty()) QuickAnswers(current.options, current.advance, lock = lock) { keys.add(it) }
            }
        }
        compose.readQuestion()
        compose.onNodeWithText("Next").assertIsDisplayed().performClick()
        current = PromptOptions()
        compose.onAllNodes(role(Role.Button)).assertCountEquals(0)
        shown = false
        compose.waitForIdle()
        shown = true
        current = prompt(*fruitsFocusOnNext)
        compose.onNodeWithText("Next").assertIsDisplayed().assertIsNotEnabled().performClick()
        assertEquals("a second Enter would answer the next question", listOf(next), keys)
        current = prompt("Pick a color", "❯ 1. Red", "  2. Blue", "  3. Type something.", "  4. Chat about this")
        compose.readQuestion()
        compose.onNodeWithText("Blue").assertIsEnabled().performClick()
        assertEquals(listOf(next, "2"), keys)
    }

    private val fruitsFocusOn2 = fruits.map {
        it.replace("❯ 1. [ ] Apple", "  1. [ ] Apple").replace("  2. [✔] Banana", "❯ 2. [✔] Banana")
    }.toTypedArray()

    @Test fun afterAnExtraKeyNextWaitsForTheFrameAndUsesItsFocus() {
        val keys = mutableListOf<String>()
        val lock = AnswerLock()
        var remote by mutableStateOf(prompt(*fruitsFocusOn2))
        compose.setContent {
            WoolooMobileTheme { QuickAnswers(remote.options, remote.advance, lock = lock, current = { remote }) { keys.add(it) } }
        }
        compose.readQuestion()
        // ↑ on the extra keys, as the screen's listener reports it: the focus goes 2 → 1 remotely.
        lock.inputSent(remote)
        compose.onNodeWithText("Next").assertIsDisplayed().performClick()
        assertEquals("3×Down from the stale focus 2 would land on Type something", emptyList<String>(), keys)
        remote = prompt(*fruits)
        compose.onNodeWithText("Next").assertIsDisplayed().assertIsEnabled().performClick()
        assertEquals(listOf(next), keys)
    }

    @Test fun keysComeFromTheLatestPromptNotTheComposedOne() {
        val keys = mutableListOf<String>()
        val composed = prompt(*fruitsFocusOn2)
        val latest = prompt(*fruits)
        compose.setContent {
            WoolooMobileTheme { QuickAnswers(composed.options, composed.advance, current = { latest }) { keys.add(it) } }
        }
        compose.readQuestion()
        compose.onNodeWithText("Next").assertIsDisplayed().performClick()
        assertEquals("from the focus on 1", listOf(next), keys)
    }

    @Test fun comingBackToAPromptAlreadyAdvancedFromAllowsNextAgain() {
        val keys = mutableListOf<String>()
        val first = prompt(*fruits)
        var current by mutableStateOf(first)
        compose.setContent { WoolooMobileTheme { QuickAnswers(current.options, current.advance) { keys.add(it) } } }
        compose.readQuestion()
        compose.onNodeWithText("Next").assertIsDisplayed().performClick()
        // The next question, then back (←) to the same screen as before.
        current = prompt("❯ 1. Red", "  2. Blue", "  3. Type something.", "  4. Chat about this")
        compose.readQuestion()
        compose.waitForIdle()
        current = first
        compose.readQuestion()
        compose.onNodeWithText("Next").assertIsDisplayed().performClick()
        assertEquals(List(2) { "\u001b[B".repeat(4) + "\r" }, keys)
    }
}
