package dev.herdroid.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A button whose action follows a prompt that can change under it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PressedClickTest {
    @get:Rule val compose = createComposeRule()
    private var prompt by mutableStateOf("first")
    private val done = mutableListOf<String>()
    private val button get() = compose.onNodeWithTag("button")

    private fun show() = compose.setContent {
        val shown = prompt
        val click = rememberPressedClick { done += shown }
        Box(Modifier.testTag("button").size(80.dp).then(click.modifier).clickable(onClick = click))
    }

    /** What TalkBack does on a double tap. */
    private fun accessibilityClick() = button.performSemanticsAction(SemanticsActions.OnClick)
    private fun change(to: String) { compose.runOnIdle { prompt = to }; compose.waitForIdle() }
    private fun assertDone(vararg actions: String) = compose.runOnIdle { assertEquals(actions.toList(), done) }

    @Test fun aTapDoesWhatWasShownWhenItBegan() {
        show()
        button.performTouchInput { down(center) }
        change("second")
        button.performTouchInput { up() }
        assertDone("first")
        button.performTouchInput { click() }
        assertDone("first", "second")
    }

    @Test fun anAccessibilityClickDuringAPressIsTheOnlyAction() {
        show()
        button.performTouchInput { down(center) }
        accessibilityClick()
        assertDone("first")
        change("second")
        button.performTouchInput { up() }
        assertDone("first")
        button.performTouchInput { click() }
        assertDone("first", "second")
    }

    @Test fun anAccessibilityClickAnswersWhatIsShownNowNotWhatTheFingerPressed() {
        show()
        button.performTouchInput { down(center) }
        change("second")
        accessibilityClick()
        accessibilityClick()
        button.performTouchInput { up() }
        assertDone("second")
    }

    @Test fun aPressThatLeavesTheButtonDoesNothingAndDoesNotCountLater() {
        show()
        button.performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, 900f)); up() }
        assertDone()
        change("second")
        accessibilityClick()
        assertDone("second")
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun anAccessibilityClickWhileAKeyIsHeldIsTheOnlyAction() {
        show()
        button.requestFocus()
        button.performKeyInput { keyDown(Key.Enter) }
        change("second")
        accessibilityClick()
        change("third")
        button.performKeyInput { keyUp(Key.Enter) }
        assertDone("second")
        button.performKeyInput { keyDown(Key.Enter); keyUp(Key.Enter) }
        assertDone("second", "third")
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun aKeyDoesWhatWasShownWhenItWentDown() {
        show()
        button.requestFocus()
        button.performKeyInput { keyDown(Key.Enter) }
        change("second")
        button.performKeyInput { keyUp(Key.Enter) }
        assertDone("first")
        accessibilityClick()
        assertDone("first", "second")
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun aKeyHeldSinceBeforeTheButtonHadTheFocusDoesNothing() {
        var other: androidx.compose.ui.focus.FocusRequester? = null
        compose.setContent {
            val shown = prompt
            val click = rememberPressedClick { done += shown }
            val focus = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }.also { other = it }
            androidx.compose.foundation.layout.Column {
                Box(Modifier.testTag("other").size(80.dp).focusRequester(focus).focusable())
                Box(Modifier.testTag("button").size(80.dp).then(click.modifier).clickable(onClick = click))
            }
        }
        compose.runOnIdle { other!!.requestFocus() }
        compose.onNodeWithTag("other").performKeyInput { keyDown(Key.Enter) }
        button.requestFocus()
        button.performKeyInput { advanceEventTime(2_000); keyUp(Key.Enter) }
        assertDone()
        button.performKeyInput { keyDown(Key.Enter); keyUp(Key.Enter) }
        assertDone("first")
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun itIsToldHowLongAgoAPressBegan() {
        val told = mutableListOf<Long>()
        compose.setContent {
            val click = rememberPressedClick({ told += it; true }) {}
            Box(Modifier.testTag("button").size(80.dp).then(click.modifier).clickable(onClick = click))
        }
        // The app's clock goes on without the one of the test's touches: they arrive later and later.
        fun later(ms: Long) { compose.waitForIdle(); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(ms)) }
        later(1_000)
        button.requestFocus()
        button.performKeyInput { keyDown(Key.Enter) }
        later(700)
        button.performKeyInput { keyUp(Key.Enter); keyDown(Key.Enter) }
        button.performKeyInput { keyUp(Key.Enter) }
        later(700)
        button.performTouchInput { down(center); up() }
        accessibilityClick()
        later(3_600_000)
        button.performTouchInput { down(center); up() }
        compose.runOnIdle {
            assertEquals("$told", 5, told.size)
            assertEquals("a key, $told", 700.0, (told[1] - told[0]).toDouble(), 100.0)
            assertEquals("a finger, $told", 700.0, (told[2] - told[1]).toDouble(), 100.0)
            assertEquals("a screen reader's click, and a clock that can't be the same", listOf(0L, 0L), told.drop(3))
        }
    }
}
