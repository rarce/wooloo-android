package dev.herdroid.ui.terminal

import android.os.SystemClock

/** How long the answers of a question that has just appeared ignore taps, and again after each of those. */
internal const val NewQuestionMillis = 500L

/**
 * Null if a press at [time] counts, where there had been none since [quietSince]. If not, since when there have
 * been none now: the wait starts again. The press can be from before [quietSince].
 */
internal fun quietAfterPress(quietSince: Long, time: Long): Long? =
    if (time - quietSince >= NewQuestionMillis) null else maxOf(quietSince, time)

/**
 * What a place with answers shows: [prompt], asked in the agent's [turn] if its status tells of it.
 * [answered] is the [PromptOptions.appearance] of the last one the app answered, if any.
 */
internal class AskedQuestion(val prompt: PromptOptions, val turn: Long? = null, val answered: Int? = null)

/**
 * Ignores the taps on a question nobody can have read yet: quick repeated taps on the one before would answer it.
 * Each ignored tap starts the wait again, so they never do while they go on; one after a pause does.
 * One for each place that shows answers, kept while they are gone: the same question, drawn again, scrolled
 * or resized, goes on from when it first appeared.
 */
internal class QuestionGuard(private val now: () -> Long = SystemClock::uptimeMillis) {
    /** [first]: its appearance when it came up, at [since]. [quietSince]: then, or the last ignored tap. */
    private class Shown(var asked: AskedQuestion, val since: Long) {
        val first = asked.prompt.appearance
        var quietSince = since
    }

    private var shown: Shown? = null
    // A frame can catch the screen half redrawn, reading as another question for a moment.
    private var before: Shown? = null
    private var leftAt = 0L

    /** A tap that started [ago] milliseconds ago. Whether it counts. */
    fun press(ago: Long = 0): Boolean {
        val question = shown ?: return false
        question.quietSince = quietAfterPress(question.quietSince, now() - ago) ?: return true
        return false
    }

    /**
     * The answers come back into view after being hidden (a selection held the screen): whatever question they are
     * for, taps wait again as for a new one.
     */
    fun quiet() {
        val time = now()
        shown?.quietSince = time
        before?.quietSince = time
    }

    /** The answers on screen are those of [asked]. */
    fun show(asked: AskedQuestion) {
        val time = now()
        val last = shown
        if (last != null && last.isStill(asked, time)) return last.goOn(asked)
        val back = before?.takeIf { time - leftAt < HALF_DRAWN_MILLIS && it.isStill(asked, time) }
        before = last
        leftAt = time
        shown = back?.also { it.goOn(asked) } ?: Shown(asked, time)
    }

    private fun Shown.goOn(next: AskedQuestion) {
        asked = AskedQuestion(next.prompt, next.turn ?: asked.turn, next.answered)
    }

    private fun Shown.isStill(next: AskedQuestion, time: Long): Boolean {
        val answered = next.answered
        if (answered != null && answered in first until next.prompt.appearance) return false
        // The status comes after the screen: soon after the question appeared, it only tells of the same one.
        val turn = asked.turn
        if (turn != null && next.turn != null && turn != next.turn && time - since >= STATUS_LATE_MILLIS) return false
        return asked.prompt.canBe(next.prompt)
    }

    /** Whether both can be the same question, either one half drawn or with its top cut off. */
    private fun PromptOptions.canBe(other: PromptOptions): Boolean {
        val here = asks
        val there = other.asks
        if (here != null && there != null && !here.isSame(there)) return false
        if (advance != null && other.advance != null && advance.label != other.advance.label) return false
        val both = options.mapNotNull { a -> other.options.firstOrNull { it.number == a.number }?.let { a.label to it.label } }
        return both.all { (a, b) -> a.startsWith(b) || b.startsWith(a) } && (both.isNotEmpty() || here != null && there != null)
    }

    private companion object {
        const val HALF_DRAWN_MILLIS = 250L
        const val STATUS_LATE_MILLIS = 1500L
    }
}
