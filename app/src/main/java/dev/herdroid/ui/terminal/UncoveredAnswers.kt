package dev.herdroid.ui.terminal

import android.os.SystemClock

/**
 * Where the quick answers just were, over the terminal: taps meant for them must not land on it when they
 * shrink, move or go away. A press there doesn't count until [NewQuestionMillis] after they left, and after the
 * last one that didn't count, as on a new question (see [QuestionGuard]). The rest of the terminal isn't affected,
 * nor is a place where they only showed for a moment ([BLINK_MILLIS]). Positions are pixels down the window.
 */
internal class UncoveredAnswers(private val now: () -> Long = SystemClock::uptimeMillis) {
    /** The answers were from [top] until [bottom] since [from], and until [until] if they aren't now. */
    private class Cover(val top: Int, val bottom: Int, val from: Long) {
        var until: Long? = null
        /** [until], or the last press there or elsewhere under the answers that didn't count. */
        var quietSince = 0L
        operator fun contains(y: Int) = y in top until bottom
    }

    /** Oldest first; only the last one can be there still. */
    private val covers = ArrayDeque<Cover>()

    fun cover(top: Int, bottom: Int) {
        val last = covers.lastOrNull()?.takeIf { it.until == null }
        if (last != null && last.top == top && last.bottom == bottom) return
        gone()
        covers += Cover(top, bottom, now())
    }

    fun gone() {
        val time = now()
        covers.lastOrNull()?.takeIf { it.until == null }?.let { it.until = time; it.quietSince = time }
        // Not at once: a busy app gets late to presses from before.
        covers.removeAll { it.until != null && time - it.quietSince > KEPT_MILLIS }
    }

    /** A press at [y] that began [ago] milliseconds ago. Whether it counts. */
    fun press(y: Int, ago: Long = 0): Boolean {
        val time = now() - ago
        val waiting = covers.filter { it.until != null && quietAfterPress(it.quietSince, time) != null }
        if (waiting.none { y in it && it.lastedAt(y) }) return true
        for (cover in waiting) cover.quietSince = quietAfterPress(cover.quietSince, time) ?: cover.quietSince
        return false
    }

    /** Whether the answers were at [y] for longer than a blink when this one ended, whatever their shape and with gaps no longer. */
    private fun Cover.lastedAt(y: Int): Boolean {
        var start = from
        for (earlier in covers.subList(0, covers.indexOf(this)).asReversed()) {
            if (y in earlier && start - (earlier.until ?: start) < BLINK_MILLIS) start = earlier.from
        }
        return (until ?: return false) - start >= BLINK_MILLIS
    }

    private companion object {
        /** A half drawn frame can read as a question for an instant, which [steadyPrompt] shows for [PromptGapMillis]. */
        const val BLINK_MILLIS = PromptGapMillis + 100
        const val KEPT_MILLIS = 5_000L
    }
}
