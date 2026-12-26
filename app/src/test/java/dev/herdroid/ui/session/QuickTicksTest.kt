package dev.herdroid.ui.session

import dev.herdroid.connection.PaneKeys
import dev.herdroid.connection.PaneLook
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.KeysNotSentException
import dev.herdroid.herdr.KeysUnconfirmedException
import dev.herdroid.ui.components.AnsweredAlreadyException
import dev.herdroid.ui.components.PromptChangedException
import dev.herdroid.ui.components.AgentKeyReplies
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
    /** What it takes to leave the pane after a press. */
    private var leaves = 0L
    private var begun = 0
    private var stuck = false
    private val got = mutableListOf<String>()
    /** Of each press, in order; then they arrive. */
    private val outcomes = ArrayDeque<Result<Unit>>()

    private fun screen(): String {
        fun box(number: Int) = if (number in drawn) "[✔]" else "[ ]"
        return listOf("─".repeat(50), if (drawn.isEmpty()) tabs else tabs.replace('☐', '☒'), "", "  $question", "  ❯ 1. ${box(1)} Red", "         red", "    2. ${box(2)} Blue", "         blue",
            "    3. ${box(3)} Lime", "         lime", "    4. ${box(4)} Gold", "         gold", "    5. ${box(5)} Type something else", "       Submit", "", "  ↑/↓ to navigate · space to toggle · esc to cancel").joinToString("\n")
    }

    private val line = PaneLine()
    /** How often a composer said that boxes were dropped as it closed. */
    private var dropped = 0
    private fun composer() = PanePrompt({ 50 }, { turn }, line, { dropped++ }) { delay(30); Result.success(screen()) }
    private var prompt = composer()
    private val shown get() = prompt.state as? PanePrompt.State.Shown ?: prompt.old
    private fun boxes() = shown!!.screen.prompt.options.filter { it.checked == true }.map { it.number }.toSet()

    private fun TestScope.open(): suspend (suspend (PaneKeys) -> Result<Unit>) -> Result<Unit> = { use ->
        delay(80)
        use(PaneKeys({ delay(30); Result.success(PaneLook(screen())) }) { input, _ ->
            begun++
            delay(40)
            while (stuck && testScheduler.currentTime < 60_000) delay(100)
            val outcome = outcomes.removeFirstOrNull() ?: Result.success(Unit)
            if (outcome.isSuccess || outcome.exceptionOrNull() is KeysUnconfirmedException) {
                got += input
                input.toIntOrNull()?.let { ticked = if (it in ticked) ticked - it else ticked + it }
                val now = ticked
                if (draws) backgroundScope.launch { delay(drawsAfter); drawn = now }
            }
            outcome
        }).also { delay(leaves) }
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

    /** What the user is told of the ticks that didn't go out. */
    private fun told() = results.toSortedMap().values.mapNotNull { it.exceptionOrNull() }.filter { it !is AnsweredAlreadyException }.map { it.message }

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
        assertEquals("told once", listOf("Not sent: not connected."), told())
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
        val before = shown!!.asked()
        outcomes += Result.failure(KeysUnconfirmedException())
        tap(1); tap(1); tap(2)
        advanceUntilIdle()
        assertEquals("it did arrive", listOf("1"), got)
        assertEquals("that one, and once the rest", listOf(KeysUnconfirmedException().message, "Not sent: a box ticked before it failed."), told())
        assertEquals(listOf(false, false, false), succeeded())
        assertEquals("what the agent has", setOf(1), boxes())
        assertNotEquals("to be read before it takes an answer", before.prompt.appearance, shown!!.asked().prompt.appearance)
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
        assertFalse(prompt.ticking)
        assertEquals("once", listOf(PromptChangedException().message), told())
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

    @Test fun boxesTappedAsNextGoesOutAreToldOnce() = runTest {
        prompt.refresh()
        val next = QuickReply("Next", "\u001b[C")
        launch { assertTrue(prompt.send(next, shown, { true }, claude = true, open = open()).isSuccess) }
        delay(50); tap(1); delay(20); tap(2); delay(20); tap(3)
        advanceUntilIdle()
        assertEquals(listOf(next.input), got)
        assertEquals(listOf("The prompt changed, so nothing was sent."), told())
    }

    /** The read after the first one gives up while the others wait: the prompt is still the same. */
    @Test fun aVerySlowAgentIsToldOnce() {
        for (gap in listOf(0L, 200L, 300L, 400L)) runTest {
            ticked = emptySet(); drawn = emptySet(); got.clear(); results.clear()
            drawsAfter = 3_000
            prompt = composer()
            prompt.refresh()
            tap(1); delay(gap); tap(2); delay(20); tap(3); delay(20); tap(4)
            advanceUntilIdle()
            assertEquals("$gap ms after the first", listOf("1"), got)
            assertEquals("$gap ms after the first", listOf("Not sent: the last box ticked hasn't changed yet."), told())
            assertFalse(prompt.ticking)
        }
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

    /** The agent went on and asks the same again, which a server without turns doesn't tell. */
    @Test fun oneThatWentOnInBetweenGetsNoTickOfBefore() = runTest {
        prompt.refresh()
        tap(1); tap(2)
        advanceTimeBy(160)
        assertEquals(listOf("1"), got)
        prompt.forget()
        launch { prompt.refresh() }
        advanceUntilIdle()
        assertEquals(listOf("1"), got)
        assertEquals(setOf(1), boxes())
    }

    /** Submit stays off until then. */
    @Test fun itIsTickingUntilTheLastOneIsShown() = runTest {
        prompt.refresh()
        tap(1); delay(170); tap(2); delay(170); tap(3)
        while (testScheduler.currentTime < 20_000 && results.values.any { it.exceptionOrNull() is IllegalStateException && it.exceptionOrNull()?.message == "on its way" }) {
            assertTrue("after $got", prompt.ticking)
            delay(5)
        }
        advanceUntilIdle()
        assertEquals(listOf("1", "2", "3"), got)
        assertFalse(prompt.ticking)
    }

    private suspend fun TestScope.untilShown(reopened: PanePrompt) {
        val limit = testScheduler.currentTime + 20_000
        while (reopened.state !is PanePrompt.State.Shown) {
            assertTrue("nothing is asked meanwhile", reopened.old == null)
            assertTrue("it never shows", testScheduler.currentTime < limit)
            delay(5)
        }
    }

    /** Closed [after] so many ms with four boxes tapped, and opened again at once: what a new composer then shows first. */
    private suspend fun TestScope.closedAndReopened(after: Long): Set<Int> {
        prompt.refresh()
        for (number in 1..4) tap(number)
        advanceTimeBy(after)
        prompt.close()
        val written = begun
        prompt = composer()
        val seen = prompt
        launch { seen.refresh() }
        untilShown(seen)
        assertEquals("none begun later", written, got.size)
        return boxes()
    }

    @Test fun closingDropsWhatIsNotBeingWrittenAndTheNextComposerWaitsForThat() {
        for (draw in listOf(250L, 1_800L)) for (after in listOf(20L, 100L, 130L, 200L, 400L, 600L, 800L)) runTest {
            ticked = emptySet(); drawn = emptySet(); got.clear(); results.clear(); dropped = 0; begun = 0
            drawsAfter = draw
            prompt = composer()
            val first = closedAndReopened(after)
            assertEquals("closed after $after ms, drawn after $draw", ticked, first)
            assertEquals(1, dropped)
            val before = got.toList()
            advanceUntilIdle()
            assertEquals("none goes out later", before, got)
            assertEquals(ticked, drawn)
            tap(4)
            advanceUntilIdle()
            assertEquals(before + "4", got)
        }
    }

    @Test fun aTickBeingWrittenIsFinishedAndNoneIsMissing() = runTest {
        prompt.refresh()
        tap(1)
        advanceTimeBy(120)
        prompt.close()
        advanceUntilIdle()
        assertEquals(listOf("1"), got)
        assertEquals(listOf(true), succeeded())
        assertEquals("nothing to tell", 0, dropped)
        tap(2)
        advanceUntilIdle()
        assertEquals(listOf("1"), got)
        assertEquals("one tapped as it closed", 1, dropped)
    }

    @Test fun norIsOneThatWasJustWritten() = runTest {
        leaves = 200
        prompt.refresh()
        tap(1)
        advanceTimeBy(250)
        assertEquals(listOf("1"), got)
        prompt.close()
        advanceUntilIdle()
        assertEquals(0, dropped)
    }

    /** Its connection is dead, say. */
    @Test fun aWriteThatDoesNotEndDoesNotKeepTheNextComposerWaiting() = runTest {
        prompt.refresh()
        stuck = true
        tap(1)
        advanceTimeBy(200)
        prompt.close()
        prompt = composer()
        launch { prompt.refresh() }
        advanceTimeBy(9_000)
        assertEquals(PanePrompt.State.Reading, prompt.state)
        advanceTimeBy(2_000)
        assertEquals("which leads to the terminal", PanePrompt.State.Unrecognized, prompt.state)
        stuck = false
        advanceUntilIdle()
        assertTrue("once it ends after all", prompt.state is PanePrompt.State.Shown)
        assertEquals(setOf(1), boxes())
    }

    @Test fun nothingIsKeptOfAPaneOnceNothingIsPending() = runTest {
        var time = 0L
        val lines = PaneLines { time }
        val first = lines.enter("p1")
        assertTrue("shared", lines.enter("p1") === first)
        lines.leave("p1")
        assertEquals(1, lines.size)
        first.lock.lock()
        lines.leave("p1")
        assertTrue("still writing", lines.enter("p1") === first)
        lines.leave("p1")
        prompt.refresh()
        first.answered = shown!!.screen
        first.lock.unlock()
        lines.enter("p2")
        assertEquals("not drawn yet", 2, lines.size)
        time += 5_000
        lines.leave("p2")
        assertEquals(0, lines.size)
    }

    /** Its screen is gone too, and all that ran for it is cancelled. */
    @Test fun aWriteOutlivesItsScreen() = runTest {
        prompt.refresh()
        val gone = prompt
        val screen = launch { gone.send(QuickReply("1", "1", ticks = 1), shown, { true }, claude = true, open = open()) }
        advanceTimeBy(120)
        gone.close()
        screen.cancel()
        prompt = composer()
        launch { prompt.refresh() }
        advanceTimeBy(20)
        assertTrue(line.lock.isLocked)
        assertEquals(PanePrompt.State.Reading, prompt.state)
        untilShown(prompt)
        assertEquals(listOf("1"), got)
        assertEquals("with the box as it was left", setOf(1), boxes())
    }

    /** The agent's status doesn't tell of the question: keys look for one first. */
    @Test fun anotherKeyDoesNotShowTheBoxesTooEarlyEither() = runTest {
        prompt.refresh()
        tap(1)
        advanceTimeBy(120)
        prompt.close()
        prompt = composer()
        prompt.forget()
        val enter = AgentKeyReplies.first()
        assertTrue(prompt.send(enter, null, { false }, claude = true, open = open()).isFailure)
        assertEquals("with the box as it was left", setOf(1), boxes())
        assertEquals(listOf("1"), got)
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
