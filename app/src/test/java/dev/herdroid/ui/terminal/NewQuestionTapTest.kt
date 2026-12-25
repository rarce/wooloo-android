package dev.herdroid.ui.terminal

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.test.platform.app.InstrumentationRegistry
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.terminal.PromptAsks
import dev.herdroid.ui.components.ComposerSheet
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** Taps on the answers of a question that has just appeared, in the terminal's bar and in the composer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NewQuestionTapTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val touches = TouchesArriveAtOnce()
    private var time = 10_000L
    private var input: InputModeManager? = null
    private val sent = mutableListOf<String>()
    private var shown by mutableStateOf(true)
    private var prompt by mutableStateOf(asking("ls"))

    private fun asking(command: String) = parsePrompt(sequenceOf("❯ 1. Yes", "  2. No")).copy(asks = PromptAsks("Run $command?"))

    private fun bar() = compose.setContent {
        val lock = remember { AnswerLock { time } }
        input = LocalInputModeManager.current
        WoolooMobileTheme { if (shown) QuickAnswers(prompt.options, prompt.advance, prompt.asks, prompt.appearance, lock = lock) { sent += it; true } }
    }

    private fun sheet() = compose.setContent {
        WoolooMobileTheme {
            ComposerSheet("Message", AgentStatus.BLOCKED, true, onDismiss = {}, onQuickReply = { sent += it.input },
                onSend = { _, _, _ -> Result.success(Unit) }, answers = if (shown) composerAnswers(prompt, true) else emptyList(),
                asking = AskedQuestion(prompt), now = { time })
        }
    }

    private fun later(ms: Long) { compose.waitForIdle(); time += ms }
    private fun change(block: () -> Unit) { compose.runOnIdle(block); compose.waitForIdle() }
    private fun assertSent(why: String, vararg keys: String) = compose.runOnIdle { assertEquals(why, keys.toList(), sent) }

    private fun ignoresUntilRead(no: String) {
        val button = compose.onNodeWithText(no)
        later(NewQuestionMillis - 1)
        button.assertIsEnabled().performClick()
        assertSent("a tap")
        button.performTouchInput { down(center) }
        later(NewQuestionMillis)
        button.performTouchInput { up() }
        assertSent("a tap that ends later")
        change { prompt = asking("rm") }
        button.assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        assertSent("a screen reader's click")
        later(NewQuestionMillis)
        // Gone for a while, then drawn again: it was read.
        change { shown = false }
        change { shown = true; prompt = asking("rm") }
        button.performClick()
        assertSent("the same question", "2")
        change { prompt = asking("mv") }
        button.performClick()
        assertSent("another one", "2")
        later(NewQuestionMillis)
        button.performSemanticsAction(SemanticsActions.OnClick)
        assertSent("once read", "2", "2")
    }

    private fun ignoresTapsWhileTheyGoOn(no: String) {
        val button = compose.onNodeWithText(no)
        repeat(20) { later(150); button.performClick() }
        assertSent("taps")
        repeat(3) { later(400); button.performSemanticsAction(SemanticsActions.OnClick) }
        assertSent("a screen reader's clicks")
        // From when the last one began, not ended.
        button.performTouchInput { down(center) }
        later(NewQuestionMillis)
        button.performTouchInput { up() }
        button.performClick()
        assertSent("one after a pause", "2")
        button.performClick()
        assertSent("and the next", "2", "2")
    }

    @Test fun theBarIgnoresTapsWhileTheyGoOn() { bar(); ignoresTapsWhileTheyGoOn("No") }

    @Test fun andSoDoesTheComposer() { sheet(); ignoresTapsWhileTheyGoOn("2 No") }

    @Test fun otherKeysDoNotDelayAnAnswer() {
        sheet()
        later(NewQuestionMillis - 100)
        for (key in listOf("Esc", "⇧Tab")) compose.onNodeWithText(key).performClick()
        later(100)
        compose.onNodeWithText("2 No").performClick()
        assertSent("all of them", "\u001b", "\u001b[Z", "2")
    }

    @Test fun theBarIgnoresTapsOnAQuestionThatHasJustAppeared() { bar(); ignoresUntilRead("No") }

    @Test fun soDoesTheComposer() { sheet(); ignoresUntilRead("2 No") }

    @Test fun theComposersKeysRespondAtOnce() {
        sheet()
        for (key in listOf("⏎ Enter", "Esc", "⇧Tab", "Ctrl‑C")) compose.onNodeWithText(key).performClick()
        assertSent("keys", "\r", "\u001b", "\u001b[Z", "\u0003")
    }

    /** Buttons only take the focus out of touch mode. */
    @OptIn(ExperimentalTestApi::class)
    private fun ignoresKeyPressesUntilRead(no: String, show: () -> Unit) {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        show()
        compose.runOnIdle { input?.requestInputMode(InputMode.Keyboard) }
        val button = compose.onNodeWithText(no)
        button.requestFocus().assertIsFocused()
        button.performKeyInput { keyDown(Key.Enter) }
        later(NewQuestionMillis)
        button.performKeyInput { keyUp(Key.Enter) }
        assertSent("a key that went down too early")
        change { prompt = asking("rm") }
        repeat(3) {
            later(400)
            button.performKeyInput { keyDown(Key.Enter); keyUp(Key.Enter) }
        }
        assertSent("keys while they go on")
        later(400)
        // Held, it repeats.
        button.performKeyInput { keyDown(Key.Enter); repeat(5) { time += 300; advanceEventTime(300) } }
        assertSent("a key held down")
        button.performKeyInput { keyUp(Key.Enter) }
        assertSent("a held key let go")
        button.performKeyInput { keyDown(Key.Enter); keyUp(Key.Enter) }
        assertSent("once read", "2")
    }

    @Test fun theBarIgnoresKeyPressesToo() { ignoresKeyPressesUntilRead("No", ::bar) }

    @Test fun andTheComposer() { ignoresKeyPressesUntilRead("2 No", ::sheet) }

    /** [button] answers [first], then the same comes up again. */
    private fun ignoresATwin(first: PromptOptions, button: String) {
        prompt = first
        bar()
        later(NewQuestionMillis)
        compose.onNodeWithText(button).performClick()
        compose.runOnIdle { assertEquals(1, sent.size) }
        // Past the hold after an answer.
        later(AdvancePendingMillis)
        change { prompt = first.copy(appearance = 1) }
        compose.mainClock.advanceTimeBy(AdvancePendingMillis)
        compose.onNodeWithText(button).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals("asked again", 1, sent.size) }
        later(NewQuestionMillis)
        compose.onNodeWithText(button).performClick()
        compose.runOnIdle { assertEquals("once read", 2, sent.size) }
    }

    private val form = parsePrompt(sequenceOf("❯ 1. [ ] Apple", "  2. [ ] Pear", "     Next")).copy(asks = PromptAsks("Which?"))

    @Test fun anAnsweredQuestionThatIsAskedAgainIsNew() = ignoresATwin(asking("ls"), "No")

    @Test fun soIsOneLeftWithNext() = ignoresATwin(form, "Next")

    @Test fun aToggleLeavesTheQuestionAsItIs() {
        prompt = form
        bar()
        later(NewQuestionMillis)
        compose.onNodeWithText("Pear").performClick()
        change { prompt = form.copy(appearance = 1) }
        compose.onNodeWithText("Apple").performClick()
        assertSent("both", "2", "1")
    }

    /** A tap on [no] whose finger came down [ago] milliseconds before the app gets it. */
    private fun lateTap(no: String, ago: Long, view: () -> View) {
        val at = compose.onNodeWithText(no).fetchSemanticsNode().boundsInWindow.center
        compose.runOnIdle {
            val began = SystemClock.uptimeMillis() - ago
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP))
                MotionEvent.obtain(began, began, action, at.x, at.y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }.let { view().dispatchTouchEvent(it); it.recycle() }
        }
        compose.waitForIdle()
    }

    private fun countsFromWhenTheFingerCameDown(no: String, view: () -> View) {
        later(NewQuestionMillis + 100)
        lateTap(no, ago = 200, view)
        assertSent("it came down 400 ms after the question")
        later(NewQuestionMillis - 200)
        lateTap(no, ago = 0, view)
        assertSent("500 ms after that one", "2")
    }

    @Test fun aBusyAppDoesNotMakeATapInTheBarCount() {
        lateinit var root: View
        compose.setContent { root = LocalView.current.rootView; WoolooMobileTheme { QuickAnswers(prompt.options, lock = remember { AnswerLock { time } }) { sent += it; true } } }
        countsFromWhenTheFingerCameDown("No") { root }
    }

    @Test fun norInTheComposer() { sheet(); countsFromWhenTheFingerCameDown("2 No") { ShadowDialog.getLatestDialog().window!!.decorView } }
}
