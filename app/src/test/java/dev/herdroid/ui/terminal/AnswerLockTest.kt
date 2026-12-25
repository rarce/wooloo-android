package dev.herdroid.ui.terminal

import dev.herdroid.terminal.PromptAsks
import android.app.Activity
import android.os.Looper
import android.widget.LinearLayout
import dev.herdroid.terminal.ModifierState
import dev.herdroid.terminal.SpecialKey
import dev.herdroid.terminal.TerminalModel
import dev.herdroid.terminal.TerminalView
import dev.herdroid.terminal.TerminalViewListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** When the quick answers hold their taps: [AnswerLock] on its own and wired to a [TerminalView] as the screen does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class AnswerLockTest {
    private var time = 0L
    private val lock = AnswerLock { time }
    private val sent = mutableListOf<String>()
    private val send: (String) -> Boolean = { sent.add(it) }

    private fun prompt(vararg rows: String) = parsePrompt(rows.asSequence())
    private val fruits = prompt("❯ 1. [ ] Apple", "  2. [ ] Banana", "  3. [ ] Type something", "     Next", "  4. Chat about this")
    private val color = prompt("Pick a color", "❯ 1. Red", "  2. Blue", "  3. Type something.", "  4. Chat about this")
    private val next = "\u001b[B".repeat(3) + "\r"

    private val activityController = Robolectric.buildActivity(Activity::class.java)

    @After fun tearDown() {
        if (activityController.get() != null) activityController.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun keysThatDidNotGoOutHoldNothing() {
        lock.advance(fruits) { false }
        lock.advance(fruits, send)
        assertEquals(listOf(next), sent)
    }

    @Test fun theDeadlineIsAbsolute() {
        lock.advance(fruits, send)
        time = AdvancePendingMillis - 1
        lock.advance(fruits, send)
        // No timer had to run (the quick answers were hidden): the deadline alone lets taps through.
        time = AdvancePendingMillis
        lock.advance(fruits, send)
        assertEquals(listOf(next, next), sent)
    }

    @Test fun aClaudeSingleSelectAnswerHoldsUntilAnotherQuestion() {
        lock.digit(color, 2, claude = true, send)
        lock.digit(color, 1, claude = true, send)
        lock.observe(color.copy(options = color.options.map { it.copy(focused = it.number == 2) }))
        lock.digit(color, 1, claude = true, send)
        assertEquals("the same question with the focus moved still holds", listOf("2"), sent)
        lock.observe(prompt("❯ 1. Submit answers", "  2. Cancel"))
        lock.digit(color, 1, claude = true, send)
        assertEquals(listOf("2", "1"), sent)
    }

    @Test fun theExcerptAloneIsNotAnotherPrompt() {
        // The terminal's prompt has the excerpt; what the quick answers observe doesn't.
        val read = color.copy(excerpt = listOf("Pick a color"))
        lock.inputSent(read)
        lock.observe(color)
        lock.digit(color, 1, claude = false, send)
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun togglesAndOtherAgentsDigitsDoNotHold() {
        lock.digit(fruits, 2, claude = true, send)
        lock.digit(fruits, 1, claude = true, send)
        lock.digit(color, 2, claude = false, send)
        lock.digit(color, 1, claude = false, send)
        assertEquals(listOf("2", "1", "2", "1"), sent)
        assertTrue(lock.holds.isEmpty())
    }

    /** As from the message sheet, which holds after everything it sends. */
    @Test fun aTickHoldsAnswersButNoOtherTick() {
        for (number in listOf(1, 2, 1)) {
            assertTrue(lock.digit(fruits, number, claude = true, send))
            lock.inputSent(fruits, ticked = true)
        }
        assertEquals(listOf("1", "2", "1"), sent)
        assertFalse(lock.advance(fruits, send))
        assertTrue(lock.held && !lock.holds(tick = true))
        time = StaleInputMillis
        assertTrue(lock.advance(fruits, send))
        assertFalse("a Next holds them too", lock.digit(fruits, 1, claude = true, send))
    }

    @Test fun otherKeysHoldTicks() {
        lock.inputSent(fruits)
        assertFalse(lock.digit(fruits, 1, claude = true, send))
    }

    /** The first one moves the focus out of the field, which the screen doesn't show yet. */
    @Test fun ticksFromTheFreeTextFieldLeaveItOnce() {
        val field = claudeMultiSelectFrame("50-focus-type")
        assertEquals("\u001b[A2", field.digitInput(2, claude = true))
        assertTrue(lock.digit(field, 2, claude = true, send))
        assertTrue(lock.digit(field, 1, claude = true, send))
        assertEquals(listOf("\u001b[A2", "1"), sent)
        assertFalse(lock.advance(field, send))
    }

    @Test fun aBoxCanBeTickedAgainWhileTheScreenCatchesUp() {
        fun PromptOptions.tick(number: Int) = copy(options = options.map { if (it.number == number) it.copy(checked = it.checked?.not()) else it })
        val after = fruits.tick(2)
        assertTrue(lock.digit(fruits, 2, claude = true, send))
        // Pressed on what was drawn before, let go once the screen showed the first one.
        assertTrue(lock.digit(after, 2, claude = true, fruits, send))
        assertEquals(listOf("2", "2"), sent)
        assertFalse("changed by someone else", lock.digit(fruits.tick(1), 1, claude = true, fruits, send))
        assertFalse("in another question", lock.digit(after.copy(appearance = 5), 2, claude = true, fruits, send))
        time = AdvancePendingMillis
        assertFalse("long after", lock.digit(after, 2, claude = true, fruits, send))
    }

    @Test fun otherInputHoldsUntilTheScreenChangesOrBriefly() {
        lock.inputSent(fruits)
        lock.advance(fruits, send)
        lock.observe(fruits)
        lock.advance(fruits, send)
        assertTrue("nothing while the screen is unchanged", sent.isEmpty())
        time = StaleInputMillis // Up at the top changes nothing
        lock.advance(fruits, send)
        assertEquals(listOf(next), sent)
    }

    @Test fun typingWithoutAPromptKeepsOneHold() {
        // Nothing observes or expires holds while no quick answers are shown.
        repeat(1000) {
            lock.inputSent(PromptOptions())
            time += 10
        }
        assertEquals(1, lock.holds.size)
    }

    @Test fun otherInputDoesNotReplaceANextHold() {
        lock.advance(fruits, send)
        repeat(50) {
            lock.inputSent(fruits)
            time += 10
        }
        assertEquals(2, lock.holds.size)
        time = StaleInputMillis + 600 // the last key's hold is over, the Next's isn't
        lock.observe(fruits)
        lock.advance(fruits, send)
        assertEquals("still held by the Next", listOf(next), sent)
        lock.observe(color) // the next question
        lock.digit(color, 2, claude = false, send)
        assertEquals(listOf(next, "2"), sent)
    }

    @Test fun anExtraKeyFromTheViewHoldsButTheQuickAnswersOwnKeysDoNot() {
        val activity = activityController.setup().get()
        val output = mutableListOf<String>()
        val view = TerminalView(activity, TerminalModel(), ModifierState())
        // As the terminal screen wires it: every input to the pane passes the lock first.
        view.listener = object : TerminalViewListener {
            override fun onInput(data: String) { lock.inputSent(fruits); output.add(data) }
            override fun onGridSizeChanged(cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) {}
            override fun onScroll(up: Boolean, lines: Int, column: Int, row: Int) {}
            override fun onTap(column: Int, row: Int) {}
            override fun onLongPress(column: Int, row: Int) {}
            override fun onFontSizeChanged(sp: Float) {}
        }
        activity.setContentView(LinearLayout(activity).apply { addView(view, LinearLayout.LayoutParams(400, 400)) })
        activityController.visible()
        view.requestFocus()

        lock.digit(fruits, 2, claude = true, view::sendRaw)
        assertTrue("its own keys aren't other input", lock.holds.isEmpty())
        view.sendSpecial(SpecialKey.UP)
        assertEquals(1, lock.holds.size)
        lock.digit(fruits, 1, claude = true, view::sendRaw)
        assertEquals(listOf("2", "\u001b[A"), output)
    }

    private val yesNo = prompt("❯ 1. Yes", "  2. Yes, and always", "  3. No")
    private fun PromptOptions.asking(what: String, cut: Boolean = false) = copy(asks = PromptAsks(what, cut))
    private fun PromptOptions.focusOn(number: Int) = copy(options = options.map { it.copy(focused = it.number == number) })
    private fun PromptOptions.toggled(number: Int) =
        copy(options = options.map { if (it.number == number) it.copy(checked = it.checked != true) else it })

    private fun sends(expected: Boolean, tap: AnswerLock.() -> Boolean) {
        assertEquals(expected, AnswerLock { 0L }.tap())
        assertEquals(if (expected) 1 else 0, sent.size)
        sent.clear()
    }

    @Test fun aDigitOnlyGoesOutForTheOptionShownInThePromptShown() {
        val shown = yesNo.asking("touch a")
        sends(true) { digit(shown, 3, true, shown, send) }
        sends(true) { digit(shown.focusOn(3), 3, true, shown, send) }
        sends(false) { digit(prompt("❯ 1. Cancel", "  2. Yes, and always", "  3. Delete everything").asking("touch a"), 3, true, shown, send) }
        sends(false) { digit(yesNo.asking("wc a"), 1, true, shown, send) }
        sends(false) { digit(yesNo, 1, true, shown, send) }
        sends(false) { digit(PromptOptions(), 1, true, shown, send) }
        // The label turned out to go on, or could end differently.
        val more = shown.copy(options = shown.options.map { if (it.number == 2) it.copy(partial = true) else it })
        sends(false) { digit(more, 2, true, shown, send) }
        // Ending alike isn't enough for a tap.
        sends(false) { digit(yesNo.asking("rm a && touch a", cut = false), 1, true, yesNo.asking("touch a", cut = true), send) }
    }

    @Test fun aToggleOnlyGoesOutForTheStateShown() {
        sends(true) { digit(fruits.toggled(1), 2, true, fruits, send) }
        sends(false) { digit(fruits.toggled(2), 2, true, fruits, send) }
    }

    @Test fun nextOnlyGoesOutForTheAnswersShown() {
        sends(true) { advance(fruits, fruits, send) }
        sends(true) { advance(fruits.focusOn(2), fruits, send) }
        sends(true) { advance(fruits.toggled(1), fruits.toggled(1), send) }
        sends(false) { advance(fruits.toggled(1), fruits, send) }
        sends(false) { advance(fruits.copy(advance = AdvanceRow("Submit")), fruits, send) }
        sends(false) { advance(fruits.asking("one"), fruits.asking("another"), send) }
    }

    @Test fun aHalfDrawnFrameWithoutTheLastOptionDoesNotReleaseTheHold() {
        lock.digit(yesNo, 1, claude = true, send)
        lock.observe(yesNo.copy(options = yesNo.options.take(2)))
        lock.digit(yesNo, 1, claude = true, send)
        assertEquals(listOf("1"), sent)
        lock.observe(PromptOptions())
        time = AdvancePendingMillis - 1
        lock.digit(yesNo, 1, claude = true, send)
        assertEquals(listOf("1"), sent)
        // Another question does, also with fewer options, and so does the deadline.
        lock.observe(prompt("❯ 1. Yes", "  2. No"))
        lock.digit(yesNo, 1, claude = true, send)
        assertEquals(listOf("1", "1"), sent)
        time += AdvancePendingMillis
        lock.digit(yesNo, 1, claude = true, send)
        assertEquals(listOf("1", "1", "1"), sent)
    }

    @Test fun aHalfDrawnFrameWithoutNextDoesNotReleaseItsHold() {
        lock.advance(fruits, send)
        lock.observe(fruits.copy(options = fruits.options.take(3), advance = null))
        lock.advance(fruits, send)
        assertEquals(listOf(next), sent)
    }
}
