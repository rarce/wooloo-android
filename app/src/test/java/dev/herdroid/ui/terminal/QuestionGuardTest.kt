package dev.herdroid.ui.terminal

import dev.herdroid.terminal.PromptAsks
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which questions are new, for [QuestionGuard] to ignore taps on them at first. */
class QuestionGuardTest {
    private var time = 10_000L
    private val guard = QuestionGuard { time }

    private fun prompt(vararg labels: String, asks: String? = "Run ls?", turn: Int = 0, appearance: Int = 1) =
        PromptOptions(labels.mapIndexed { i, label -> PromptOption(i + 1, label) }, asks = asks?.let { PromptAsks(it, turn = turn) }, appearance = appearance)

    private val yesNo = prompt("Yes", "No")

    private fun show(prompt: PromptOptions, turn: Long? = null, answered: Int? = null) = guard.show(AskedQuestion(prompt, turn, answered))

    /** Shows [first] until it was read, then [next]: whether that starts anew. */
    private fun restarts(first: PromptOptions, next: PromptOptions, turn: Long? = null, nextTurn: Long? = null, answered: Int? = null, after: Long = 5_000): Boolean {
        val guard = QuestionGuard { time }
        guard.show(AskedQuestion(first, turn))
        time += after
        guard.show(AskedQuestion(next, nextTurn, answered))
        return !guard.press()
    }

    @Test fun itOpensHalfASecondAfterTheQuestionAppeared() {
        assertEquals(false, guard.press())
        show(yesNo)
        time += NewQuestionMillis - 1
        show(yesNo)
        time += 1
        assertEquals(true, guard.press())
        assertEquals("from then on", true, guard.press())
    }

    @Test fun everyIgnoredTapStartsTheWaitAgain() {
        show(yesNo)
        repeat(20) {
            time += NewQuestionMillis - 1
            assertEquals(false, guard.press())
            show(yesNo)
        }
        time += NewQuestionMillis
        assertEquals(true, guard.press())
        time += 1
        assertEquals("one that counts doesn't", true, guard.press())
    }

    /** As measured on a busy emulator. */
    @Test fun aTapCountsFromWhenItBeganNotFromWhenTheAppGotToIt() {
        show(yesNo)
        time += 300
        assertEquals("from before the question", false, guard.press(ago = 350))
        time += 199
        assertEquals("499 ms", false, guard.press(ago = 0))
        time += 526
        assertEquals("421 ms after the last one", false, guard.press(ago = 105))
        time += 395
        assertEquals("500 ms after that one began", true, guard.press())
    }

    @Test fun ignoredTapsDoNotChangeHowLateAStatusCanBe() {
        show(yesNo, turn = 5)
        repeat(4) { time += 400; assertEquals(false, guard.press()) }
        time += 100
        show(yesNo, turn = 7)
        time += 400
        assertEquals("another question, 400 ms ago", false, guard.press())
    }

    @Test fun theSameQuestionGoesOn() {
        assertEquals("drawn again after a frame without it", false, restarts(yesNo, prompt("Yes", "No", appearance = 4)))
        val focused = yesNo.copy(options = yesNo.options.map { it.copy(focused = it.number == 2, checked = true) })
        assertEquals("its focus and boxes", false, restarts(yesNo, focused))
        assertEquals("less of it", false, restarts(yesNo, prompt("Yes")))
        assertEquals("more of a label", false, restarts(prompt("Yes", "N"), yesNo))
        assertEquals("its top scrolled away", false, restarts(yesNo, yesNo.copy(options = yesNo.options.drop(1))))
        assertEquals("its text can't be read", false, restarts(yesNo, prompt("Yes", "No", asks = null)))
        assertEquals("the same status", false, restarts(yesNo, yesNo, turn = 5, nextTurn = 5))
        assertEquals("the status is known now", false, restarts(yesNo, yesNo, nextTurn = 5))
        assertEquals("the status came after the screen", false, restarts(yesNo, yesNo, turn = 5, nextTurn = 7, after = 1_000))
        assertEquals("the answer was to the one before", false, restarts(prompt("Yes", "No", appearance = 3), prompt("Yes", "No", appearance = 5), answered = 2))
    }

    @Test fun anotherQuestionStartsAnew() {
        assertEquals("another command", true, restarts(yesNo, prompt("Yes", "No", asks = "Run rm?")))
        assertEquals("other answers", true, restarts(yesNo, prompt("Yes", "Delete everything")))
        assertEquals("nothing in common", true, restarts(prompt("Yes", asks = null), PromptOptions(listOf(PromptOption(2, "No")))))
        assertEquals("another row to go on", true, restarts(yesNo.copy(advance = AdvanceRow("Next")), yesNo.copy(advance = AdvanceRow("Submit"))))
    }

    @Test fun soDoesTheSameTextAskedAgain() {
        assertEquals("the agent was at its input box", true, restarts(yesNo, prompt("Yes", "No", turn = 1)))
        assertEquals("the agent went on meanwhile", true, restarts(yesNo, yesNo, turn = 5, nextTurn = 7))
        assertEquals("it was answered here", true, restarts(yesNo, prompt("Yes", "No", appearance = 2), answered = 1))
        assertEquals("answered, but not yet gone", false, restarts(yesNo, yesNo, answered = 1))
    }

    @Test fun answersBackInViewWaitAgainEvenIfAHalfDrawnFrameWasUpThen() {
        show(yesNo)
        time += 5_000
        // The answers come back (a selection ended) while a frame caught the screen half redrawn.
        show(prompt("Yes, and always", "No", asks = "Run rm?"))
        guard.quiet()
        time += 100
        show(yesNo)
        assertEquals("100 ms after they came back", false, guard.press())
    }

    @Test fun aHalfDrawnFrameThatReadsAsAnotherQuestionChangesNothing() {
        show(yesNo)
        time += 5_000
        show(prompt("Red", "Blue", asks = "Which?"))
        time += 100
        show(yesNo)
        assertEquals(true, guard.press())
        show(prompt("Red", "Blue", asks = "Which?"))
        time += 1_000
        show(yesNo)
        assertEquals("it was another", false, guard.press())
    }
}
