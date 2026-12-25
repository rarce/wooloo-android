package dev.herdroid.ui.components

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.ui.terminal.NewQuestionMillis
import dev.herdroid.ui.terminal.UncoveredAnswers
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** Quick taps on the composer's answers that go on once those shrank or went, on whatever is there by then. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp", application = android.app.Application::class)
class TapsUnderSheetAnswersTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private var open by mutableStateOf(true)
    private var answers by mutableStateOf(emptyList<QuickReply>())
    private val sent = mutableListOf<String>()
    private var under = 0
    private val slop get() = ViewConfiguration.get(compose.activity).scaledTouchSlop

    private val five = List(5) { QuickReply("Do part ${it + 1} of the plan as it was written, whole", "${it + 1}") }
    private val two = listOf(QuickReply("Yes", "1"), QuickReply("No", "2"))

    @Before fun setUp() {
        answers = five
        compose.setContent {
            WoolooMobileTheme {
                Box(Modifier.fillMaxSize().clickable { under++ })
                if (open) ComposerSheet("Message", AgentStatus.BLOCKED, true, onDismiss = { open = false },
                    onQuickReply = { sent += it.input }, onSend = { _, _, _ -> Result.success(Unit) }, answers = answers)
            }
        }
        later(2_000)
    }

    private fun later(ms: Long) = repeat((ms / 50).toInt()) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(50))
        compose.mainClock.advanceTimeBy(50)
        compose.waitForIdle()
    }

    private fun show(replies: List<QuickReply>) { compose.runOnUiThread { answers = replies }; compose.waitForIdle() }

    private fun window(): View = (ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window ?: compose.activity.window).decorView

    private var began = 0L
    private fun touch(action: Int, vararg at: Pair<Float, Float>) = compose.runOnUiThread {
        event(action, *at).let { window().dispatchTouchEvent(it); it.recycle() }
    }

    private fun event(action: Int, vararg at: Pair<Float, Float>): MotionEvent {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) began = now
        val fingers = Array(at.size) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(at.size) { MotionEvent.PointerCoords().apply { x = at[it].first; y = at[it].second; pressure = 1f; size = 1f } }
        return MotionEvent.obtain(began, now, action, at.size, fingers, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
    }

    private fun tap(at: Pair<Float, Float>) { touch(MotionEvent.ACTION_DOWN, at); touch(MotionEvent.ACTION_UP, at); compose.waitForIdle() }

    private fun drag(from: Pair<Float, Float>, right: Float = 0f, down: Float = 0f) {
        touch(MotionEvent.ACTION_DOWN, from)
        for (i in 1..10) { later(50); touch(MotionEvent.ACTION_MOVE, from.first + right * i / 10 to from.second + down * i / 10) }
        touch(MotionEvent.ACTION_UP, from.first + right to from.second + down)
        later(1_000)
    }

    private fun place(label: String): Rect = compose.onNodeWithText(label).fetchSemanticsNode().boundsInWindow
    private val Rect.middle get() = center.x to center.y
    private fun assertSent(why: String, vararg keys: String) = compose.runOnIdle { assertEquals(why, keys.toList(), sent) }

    /** Shows [two] until they have been read, then none. A place that was on Yes and is on the Enter key now. */
    private fun answerTheLast(): Pair<Float, Float> {
        show(two)
        later(2_000)
        val yes = place("Yes")
        show(emptyList())
        val both = place("⏎ Enter").intersect(yes)
        assertTrue("Enter moved under Yes: $both", both.width > 0 && both.height > 2)
        return both.middle
    }

    @Test fun theKeysThatMoveUnderTheFingerAreNotPressed() {
        val at = answerTheLast()
        repeat(20) { tap(at); later(150) }
        assertSent("while the taps go on")
        later(NewQuestionMillis)
        tap(at)
        assertSent("after a pause", "\r")
    }

    @Test fun norIsTheAreaOutsideThatClosesTheSheet() {
        val at = place(five[0].label).let { it.center.x to it.top + 3 }
        show(two)
        later(50)
        repeat(20) { tap(at); later(150) }
        assertTrue("while the taps go on", open)
        later(NewQuestionMillis)
        tap(at)
        later(1_000)
        assertFalse("after a pause", open)
        assertEquals(0, under)
    }

    @Test fun norIsTheScreenUnderASheetThatCloses() {
        val at = place(five[0].label).middle
        compose.runOnUiThread { open = false }
        compose.waitForIdle()
        repeat(20) { tap(at); later(150) }
        assertEquals("while the taps go on", 0, under)
        tap(at.first to 20f)
        assertEquals("elsewhere, at once", 1, under)
        later(NewQuestionMillis)
        tap(at)
        assertEquals("after a pause", 2, under)
    }

    @Test fun theOtherButtonsRespondAtOnce() {
        val yes = place(five.last().label)
        show(emptyList())
        val esc = place("Esc")
        assertTrue("under where the answers were", esc.bottom - 2 > yes.bottom)
        tap(esc.center.x to esc.bottom - 2)
        assertSent("a tap", "\u001b")
    }

    @Test fun soDoScreenReadersAndBack() {
        answerTheLast()
        compose.onNodeWithText("⏎ Enter").performSemanticsAction(SemanticsActions.OnClick)
        assertSent("a screen reader's click", "\r")
        compose.runOnUiThread { @Suppress("DEPRECATION") ShadowDialog.getLatestDialog().onBackPressed() }
        later(1_000)
        assertFalse("Back", open)
    }

    @Test fun aSecondFingerIsAPressToo() {
        val at = answerTheLast()
        val title = place("Message").middle
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        touch(MotionEvent.ACTION_DOWN, title)
        touch(MotionEvent.ACTION_POINTER_DOWN or second, title, at)
        touch(MotionEvent.ACTION_POINTER_UP or second, title, at)
        touch(MotionEvent.ACTION_UP, title)
        assertSent("beside another one")
    }

    /** What a window gets of [touches], in which the answers just left 300 to 400 pixels down. */
    private fun passedOn(vararg touches: () -> MotionEvent): List<Pair<Int, Float>> {
        val got = mutableListOf<Pair<Int, Float>>()
        compose.runOnUiThread {
            val window = android.app.Dialog(compose.activity).window!!
            val callback = window.callback
            window.callback = object : android.view.Window.Callback by callback {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean { got += event.actionMasked to event.y; return true }
            }
            val answers = UncoveredAnswers()
            val stray = StrayTouches.of(window, answers)
            answers.cover(300, 400)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
            answers.gone()
            for (touch in touches) touch().let { stray.dispatchTouchEvent(it); it.recycle() }
        }
        return got
    }

    /** The first finger's button would wait for it for ever. */
    @Test fun aSecondFingerThatDoesNotCountEndsTheFirstOnesTouch() {
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        val first = 50f to 100f
        assertEquals(
            listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP),
            passedOn(
                { event(MotionEvent.ACTION_DOWN, first) }, { event(MotionEvent.ACTION_POINTER_DOWN or second, first, 50f to 350f) },
                { event(MotionEvent.ACTION_MOVE, first, 50f to 900f) }, { event(MotionEvent.ACTION_POINTER_UP or second, first, 50f to 900f) },
                { event(MotionEvent.ACTION_UP, first) }, { event(MotionEvent.ACTION_DOWN, first) }, { event(MotionEvent.ACTION_UP, first) },
            ).map { it.first },
        )
    }

    @Test fun aDragIsPassedOnFromWhereItBeganAndOnlyUpOrDown() {
        val far = 350f + 3 * slop
        assertEquals(
            listOf(MotionEvent.ACTION_DOWN to 350f, MotionEvent.ACTION_MOVE to far, MotionEvent.ACTION_UP to far),
            passedOn({ event(MotionEvent.ACTION_DOWN, 50f to 350f) }, { event(MotionEvent.ACTION_MOVE, 50f to 350f + slop) },
                { event(MotionEvent.ACTION_MOVE, 50f to far) }, { event(MotionEvent.ACTION_UP, 50f to far) }),
        )
        assertEquals("sideways", emptyList<Any>(),
            passedOn({ event(MotionEvent.ACTION_DOWN, 50f to 350f) }, { event(MotionEvent.ACTION_MOVE, 50f + 20 * slop to 350f) },
                { event(MotionEvent.ACTION_UP, 50f + 20 * slop to 350f) }))
    }

    @Test fun aWindowIsWrappedOnce() = compose.runOnUiThread {
        val window = android.app.Dialog(compose.activity).window!!
        val touches = StrayTouches.of(window)
        assertTrue(touches === StrayTouches.of(window) && touches === window.callback)
    }

    /** Too short to leave a wait of their own, they must not end the one before. */
    @Test fun answersThatComeBackBrieflyDoNotEndTheWaitUnderTaps() {
        val at = answerTheLast()
        repeat(4) { tap(at); later(150) }
        tap(at)
        show(two)
        later(100)
        tap(at)
        show(emptyList())
        // By the next tap, the wait before them would be over.
        repeat(4) { later(300); tap(at) }
        assertFalse("Enter among $sent", "\r" in sent)
    }

    @Test fun aDragDownStillClosesTheSheet() {
        drag(answerTheLast(), down = 700f)
        assertFalse(open)
        assertSent("and presses nothing")
    }

    @Test fun aTapThatSlipsDoesNothing() {
        drag(answerTheLast(), down = 2.5f * slop)
        assertSent("down")
        // Still on the key, for which it would be a tap.
        val at = answerTheLast()
        drag(at.first - 2 * slop to at.second, right = 3.5f * slop)
        assertSent("sideways")
        assertTrue(open)
        compose.runOnUiThread { answers = two }
        later(2_000)
        val yes = place("Yes").middle
        compose.runOnUiThread { open = false }
        compose.waitForIdle()
        drag(yes, down = 2.5f * slop)
        assertEquals("on the screen under it", 0, under)
    }

    @Test fun norDoesADragOutsideTheSheet() {
        val at = place(five[0].label).let { it.center.x to it.top + 3 }
        show(two)
        later(50)
        drag(at, down = 4f * slop)
        assertTrue(open)
        compose.onNodeWithContentDescription("Close sheet").performSemanticsAction(SemanticsActions.OnClick)
        later(1_000)
        assertFalse("a screen reader's click", open)
    }
}
