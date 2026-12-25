package dev.herdroid.ui.session

import dev.herdroid.connection.PaneKeys
import dev.herdroid.connection.PaneLook
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.KeysNotSentException
import dev.herdroid.herdr.KeysUnconfirmedException
import dev.herdroid.ui.components.PromptChangedException
import dev.herdroid.ui.components.QuickReply
import dev.herdroid.ui.components.UncheckedReplyException
import dev.herdroid.ui.terminal.NewQuestionMillis
import dev.herdroid.ui.terminal.QuestionGuard
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Boxes of a multi-select ticked quickly from a space, against an agent that takes a moment to draw each. */
@OptIn(ExperimentalCoroutinesApi::class)
class QuickTicksTest {
    /** What the agent has ticked, and what its screen shows of it so far. */
    private var ticked = setOf<Int>()
    private var drawn = setOf<Int>()
    private var question = "Which ones?"
    private var tabs = "  Ask · Pick"
    private var turn = PanePrompt.Turn(AgentStatus.BLOCKED, 7)
    private var drawsAfter = 250L
    private var draws = true
    private val got = mutableListOf<String>()
    /** Of each press, in order; then they arrive. */
    private val outcomes = ArrayDeque<Result<Unit>>()

    private fun screen(): String {
        fun box(number: Int) = if (number in drawn) "[✔]" else "[ ]"
        return listOf("─".repeat(50), if (drawn.isEmpty()) tabs else tabs.replace('☐', '☒'), "", "  $question", "  ❯ 1. ${box(1)} Red", "         red", "    2. ${box(2)} Blue", "         blue",
            "    3. ${box(3)} Lime", "         lime", "    4. ${box(4)} Gold", "         gold", "    5. ${box(5)} Type something else", "       Submit", "", "  ↑/↓ to navigate · space to toggle · esc to cancel").joinToString("\n")
    }

    private val prompt = PanePrompt({ 50 }, { turn }) { delay(30); Result.success(screen()) }
    private val shown get() = prompt.state as? PanePrompt.State.Shown ?: prompt.old
    private fun boxes() = shown!!.screen.prompt.options.filter { it.checked == true }.map { it.number }.toSet()

    private fun TestScope.open(): suspend (suspend (PaneKeys) -> Result<Unit>) -> Result<Unit> = { use ->
        delay(80)
        use(PaneKeys({ delay(30); Result.success(PaneLook(screen())) }) { input, _ ->
            delay(40)
            val outcome = outcomes.removeFirstOrNull() ?: Result.success(Unit)
            if (outcome.isSuccess || outcome.exceptionOrNull() is KeysUnconfirmedException) {
                got += input
                input.toIntOrNull()?.let { ticked = if (it in ticked) ticked - it else ticked + it }
                val now = ticked
                if (draws) backgroundScope.launch { delay(drawsAfter); drawn = now }
            }
            outcome
        })
    }

    private val results = mutableMapOf<Int, Result<Unit>>()

    /** A tap on box [number] of what is on the screen by now, as the sheet does it. */
    private fun TestScope.tap(number: Int, seen: PanePrompt.State.Shown? = shown) {
        val tap = results.size
        results[tap] = Result.failure(IllegalStateException("on its way"))
        launch {
            results[tap] = prompt.send(QuickReply("$number", "$number", ticks = number), seen, { true }, claude = true, open = open())
            prompt.settle()
        }
    }

    private fun succeeded() = results.toSortedMap().values.map { it.isSuccess }

    @Test fun everyTickArrivesInOrderAndShows() = runTest {
        for (gap in listOf(0L, 50L, 200L, 500L, 900L)) {
            ticked = emptySet(); drawn = emptySet(); got.clear(); results.clear()
            prompt.refresh()
            for (number in listOf(3, 1, 4, 2)) { tap(number); delay(gap) }
            advanceUntilIdle()
            assertEquals("$gap ms apart", listOf("3", "1", "4", "2"), got)
            assertEquals(listOf(true, true, true, true), succeeded())
            assertEquals(setOf(1, 2, 3, 4), boxes())
            assertTrue(prompt.state is PanePrompt.State.Shown && !prompt.ticking)
        }
    }

    @Test fun theSameBoxTwiceIsTickedAndUnticked() = runTest {
        prompt.refresh()
        tap(2); delay(150); tap(2)
        advanceUntilIdle()
        assertEquals(listOf("2", "2"), got)
        assertEquals(emptySet<Int>(), boxes())
    }

    /** The tabs over a form with several questions mark the ones answered. */
    @Test fun aFormWithSeveralQuestionsIsStillTheSame() = runTest {
        tabs = "←  ☐ Colors  ☐ Sizes  ✔ Submit  →"
        prompt.refresh()
        val first = shown!!.asked()
        for (number in 1..3) { tap(number); delay(200) }
        advanceUntilIdle()
        assertEquals(listOf("1", "2", "3"), got)
        assertEquals("nothing to read anew", first.prompt.asks to first.prompt.appearance, shown!!.asked().prompt.let { it.asks to it.appearance })
    }

    @Test fun moreCanBeTickedWhileTheyGoOutButNothingAnswered() = runTest {
        prompt.refresh()
        val seen = shown
        val submit = QuickReply("Submit", "\u001b[B\r")
        tap(1)
        advanceTimeBy(100)
        assertTrue(prompt.ticking)
        val early = prompt.send(submit, seen, { true }, claude = true, open = open())
        assertTrue("it saw none ticked", early.isFailure)
        tap(2)
        advanceUntilIdle()
        assertEquals(listOf("1", "2"), got)
        assertFalse(prompt.ticking)
        assertTrue(prompt.send(submit, shown, { true }, claude = true, open = open()).isSuccess)
        assertEquals(listOf("1", "2", submit.input), got)
        tap(3, seen = shown)
        advanceUntilIdle()
        assertEquals("the answered one takes no more", 3, got.size)
    }

    @Test fun afterOneThatFailsTheRestDoNotGoOut() = runTest {
        prompt.refresh()
        outcomes += listOf(Result.success(Unit), Result.failure(KeysNotSentException("not connected.")))
        for (number in 1..4) { tap(number); delay(20) }
        advanceUntilIdle()
        assertEquals(listOf("1"), got)
        assertEquals(listOf(true, false, false, false), succeeded())
        for (dropped in 2..3) assertTrue(results.getValue(dropped).exceptionOrNull() is UncheckedReplyException)
        assertEquals("what the agent has", setOf(1), boxes())
        tap(3)
        advanceUntilIdle()
        assertEquals("a new one goes", listOf("1", "3"), got)
    }

    @Test fun norDoesTheFirstOneFailingKeepNewOnesFromGoing() = runTest {
        prompt.refresh()
        outcomes += Result.failure(KeysNotSentException("not connected."))
        tap(1); tap(2)
        advanceUntilIdle()
        assertEquals(emptyList<String>(), got)
        tap(2)
        advanceUntilIdle()
        assertEquals(listOf("2"), got)
        assertEquals(setOf(2), boxes())
    }

    @Test fun oneThatIsNotConfirmedIsNotRepeated() = runTest {
        prompt.refresh()
        outcomes += Result.failure(KeysUnconfirmedException())
        tap(1); tap(1); tap(2)
        advanceUntilIdle()
        assertEquals("it did arrive", listOf("1"), got)
        assertEquals(listOf(false, false, false), succeeded())
        assertEquals("what the agent has", setOf(1), boxes())
    }

    @Test fun anotherQuestionGetsNone() = runTest {
        prompt.refresh()
        val before = shown!!.asked()
        tap(1); tap(2); tap(3)
        advanceTimeBy(160)
        assertEquals(listOf("1"), got)
        question = "And of these?"
        advanceUntilIdle()
        assertEquals(listOf("1"), got)
        assertTrue(results.getValue(1).exceptionOrNull() is PromptChangedException)
        assertTrue("And of these?" in shown!!.screen.question)
        assertNotEquals("to be read before it takes an answer", before.prompt.appearance, shown!!.asked().prompt.appearance)
    }

    /** Also when it reads the same: the agent's status tells. */
    @Test fun norDoesOneThatReadsTheSame() = runTest {
        prompt.refresh()
        tap(1); tap(2)
        advanceTimeBy(160)
        turn = turn.copy(seq = 9)
        advanceUntilIdle()
        assertEquals(listOf("1"), got)
    }

    @Test fun norOneWhoseBoxesSomeoneElseChanged() = runTest {
        prompt.refresh()
        tap(1); tap(2)
        advanceTimeBy(160)
        ticked = setOf(1, 4)
        drawsAfter = 0
        drawn = ticked
        advanceUntilIdle()
        assertEquals(listOf("1"), got)
        assertEquals(setOf(1, 4), boxes())
    }

    @Test fun aTickThatNeverShowsStopsTheNext() = runTest {
        draws = false
        prompt.refresh()
        tap(1); tap(2)
        advanceUntilIdle()
        assertEquals(listOf("1"), got)
        assertTrue(results.getValue(1).exceptionOrNull() is UncheckedReplyException)
    }

    /** Only the last one is followed by a read, which would take the boxes not drawn yet for another question. */
    @Test fun noneIsLostToAnAgentThatDrawsSlowly() = runTest {
        drawsAfter = 1_400
        prompt.refresh()
        tap(1); delay(50); tap(2); delay(350); tap(3)
        advanceUntilIdle()
        assertEquals(listOf("1", "2", "3"), got)
        assertEquals(setOf(1, 2, 3), boxes())
    }

    @Test fun aReadFromOutsideAmongThemLeavesNothingUnread() = runTest {
        prompt.refresh()
        tap(1); tap(2)
        advanceTimeBy(100)
        launch { prompt.refresh() }
        tap(3)
        advanceUntilIdle()
        assertTrue(prompt.state is PanePrompt.State.Shown && !prompt.ticking)
        assertEquals(ticked, boxes())
        assertEquals(got.size, succeeded().count { it })
    }

    /** Which would ignore the next taps. */
    @Test fun aTickMakesNoNewQuestion() = runTest {
        prompt.refresh()
        var time = 0L
        val guard = QuestionGuard { time }
        guard.show(shown!!.asked())
        time = NewQuestionMillis
        tap(1)
        advanceUntilIdle()
        assertTrue("its descriptions show, so the boxes do too", "[✔] Red" in shown!!.screen.question)
        guard.show(shown!!.asked())
        assertTrue(guard.press())
    }
}
