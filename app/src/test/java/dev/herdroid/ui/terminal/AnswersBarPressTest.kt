package dev.herdroid.ui.terminal

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import dev.herdroid.ui.theme.WoolooMobileTheme
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** What the quick answers' bar tells [UncoveredAnswers] of the fingers on it: when each came down, before anything else gets it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp", application = android.app.Application::class)
class AnswersBarPressTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private var time = 10_000L
    private val uncovered = UncoveredAnswers { time }
    /** What an answer does when a finger comes down on it. */
    private var onAnswerPressed: () -> Unit = {}
    private var downAt = 0L

    /** Answers were all over the screen for 5 s, and shrank to a bar at its bottom at 15 000. */
    @Before fun setUp() {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
        uncovered.cover(0, 5_000)
        time += 5_000
        compose.setContent {
            WoolooMobileTheme {
                QuickAnswersBar(10, onHeight = {}, uncovered = uncovered) {
                    Box(Modifier.fillMaxWidth().height(100.dp).pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) if (awaitPointerEvent(PointerEventPass.Main).changes.any { it.changedToDownIgnoreConsumed() }) onAnswerPressed()
                        }
                    })
                }
            }
        }
        compose.waitForIdle()
    }

    /** On the bar, reaching the app [late] ms after it happened. */
    private fun touch(action: Int, late: Long = 0) = compose.runOnUiThread {
        val root = compose.activity.window.decorView
        val at = SystemClock.uptimeMillis() - late
        if (action == MotionEvent.ACTION_DOWN) downAt = at
        val event = MotionEvent.obtain(downAt, at, action, root.width / 2f, root.height - 20f, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        root.dispatchTouchEvent(event)
        event.recycle()
    }

    /** Above the bar, where the answers were. A press that doesn't count starts the wait again, so once per test. */
    private fun countsAbove() = uncovered.press(10)

    @Test fun aFingerThatComesDownStartsTheWaitAgain() {
        time += 300
        touch(MotionEvent.ACTION_DOWN)
        time += NewQuestionMillis - 1
        assertEquals(false, countsAbove())
    }

    @Test fun whatTheFingerDoesNextDoesNot() {
        time += 300
        touch(MotionEvent.ACTION_DOWN)
        repeat(4) { time += 100; touch(MotionEvent.ACTION_MOVE) }
        touch(MotionEvent.ACTION_UP)
        time += NewQuestionMillis - 400
        assertEquals(true, countsAbove())
    }

    @Test fun itCountsFromWhenTheFingerCameDown() {
        time += 480
        touch(MotionEvent.ACTION_DOWN, late = 180)
        time += NewQuestionMillis - 180
        assertEquals(true, countsAbove())
    }

    @Test fun theBarKnowsBeforeTheAnswerDoes() {
        var counted: Boolean? = null
        onAnswerPressed = { time += 400; counted = countsAbove() }
        time += 300
        touch(MotionEvent.ACTION_DOWN)
        assertEquals("700 ms after they left, 400 after this finger", false, counted)
    }
}
