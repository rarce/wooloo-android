package dev.herdroid.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which presses count where the quick answers just were. The terminal goes down to 1000 here. */
class UncoveredAnswersTest {
    private var time = 10_000L
    private val answers = UncoveredAnswers { time }

    private fun show(top: Int, forMillis: Long, bottom: Int = 1000) { answers.cover(top, bottom); time += forMillis }
    private fun assertPress(why: String, counts: Boolean, y: Int, ago: Long = 0) = assertEquals(why, counts, answers.press(y, ago))

    @Test fun everythingCountsWithoutAnswers() {
        assertPress("never any", true, 900)
        answers.gone()
        assertPress("none that went", true, 900)
    }

    @Test fun onlyTheUncoveredPartWaits() {
        show(400, 5_000)
        show(800, 100)
        assertPress("above them", true, 399)
        assertPress("their old top", false, 400)
        assertPress("the last of it", false, 799)
    }

    @Test fun itCountsAgainAfterAPause() {
        show(400, 5_000)
        answers.gone()
        time += NewQuestionMillis - 1
        assertPress("499 ms after they left", false, 500)
        repeat(20) { time += NewQuestionMillis - 1; assertPress("tap $it", false, 500) }
        time += NewQuestionMillis
        assertPress("after a pause", true, 500)
        time += 1
        assertPress("and from then on", true, 500)
        assertPress("everywhere there", true, 999)
    }

    @Test fun aPressCountsFromWhenItBegan() {
        show(400, 5_000)
        answers.gone()
        time += 700
        assertPress("300 ms after they left", false, 500, ago = 400)
        time += 99
        assertPress("499 ms after that one", false, 500)
        time += 2_000
        assertPress("a second late, from before they left", false, 500, ago = 3_000)
    }

    @Test fun anOlderPlaceDoesNotWaitAgain() {
        show(400, 5_000)
        show(800, 2_000)
        answers.gone()
        assertPress("the last ones", false, 900)
        assertPress("uncovered two seconds ago", true, 500)
    }

    @Test fun quickTapsThroughSeveralQuestionsWaitInAllTheirPlaces() {
        show(400, 5_000)
        show(800, 0)
        repeat(10) { time += 150; assertPress("tap $it", false, 500) }
        answers.gone()
        assertPress("the last ones", false, 900)
        assertPress("the first ones", false, 500)
    }

    @Test fun tapsOnTheLastAnswersKeepTheFirstOnesPlaceWaiting() {
        show(400, 5_000)
        show(800, 400)
        answers.gone()
        repeat(10) { assertPress("tap $it", false, 900); time += 150 }
        assertPress("the first ones", false, 500)
    }

    @Test fun whereThereAreAnswersNowTheyDecide() {
        show(400, 5_000)
        show(600, 100, bottom = 800)
        assertPress("on the new ones", true, 700)
        assertPress("under them", false, 900)
        answers.gone()
        assertPress("once those went too", false, 700)
    }

    @Test fun answersThatComeBackBrieflyDoNotEndTheWaitUnderTaps() {
        show(400, 5_000)
        answers.gone()
        repeat(4) { time += 150; assertPress("tap $it while they are gone", false, 500) }
        answers.cover(400, 1000)
        repeat(2) { time += 170; assertPress("tap $it on them", true, 500) }
        // Too soon for a wait of their own, and by the next tap the one before would be over.
        answers.gone()
        repeat(4) { time += 170; assertPress("tap $it after they went again", false, 500) }
    }

    /** Whatever the answers do, once they were read, taps without a pause only ever count on them. */
    @Test fun noHistoryOfTheAnswersLetsATapThroughWithoutAPause() {
        for (seed in 0 until 3_000) {
            val random = kotlin.random.Random(seed)
            val answers = UncoveredAnswers { time }
            answers.cover(400, 1000)
            time += 1_000
            answers.gone()
            var there = false
            var quiet = 0L
            repeat(60) {
                val step = random.nextLong(1, 200)
                quiet += step
                time += step
                if (random.nextInt(3) == 0) {
                    there = !there
                    if (there) answers.cover(random.nextInt(400, 501), 1000) else answers.gone()
                }
                if (quiet > 299 || random.nextBoolean()) {
                    quiet = 0
                    assertEquals("seed $seed, step $it", there, answers.press(500))
                }
            }
        }
    }

    @Test fun redrawsDoNotStartAgain() {
        show(400, 5_000)
        show(800, 0)
        repeat(5) { time += 100; answers.cover(800, 1000) }
        assertPress("500 ms after they shrank", true, 500)
    }

    @Test fun answersThatOnlyBlinkedLeaveNothing() {
        // What a single wrong frame shows: the prompt it reads as, and that one's gap.
        show(400, PromptGapMillis + 50)
        answers.gone()
        assertPress("at once", true, 500)
        show(400, PromptGapMillis + 100)
        answers.gone()
        assertPress("longer ones", false, 500)
    }

    @Test fun blinksNeitherExtendNorEndTheWait() {
        show(400, 5_000)
        answers.gone()
        time += 200
        show(400, 16)
        answers.gone()
        assertPress("they were there again for a frame", false, 500)
        time += NewQuestionMillis
        show(400, 16)
        answers.gone()
        assertPress("a frame, long after", true, 500)
    }

    @Test fun aChangeOfShapeJustBeforeTheyLeaveIsStillTheSamePlace() {
        show(400, 5_000)
        show(410, 200)
        answers.gone()
        time += 400
        assertPress("covered all along", false, 500)
        assertPress("uncovered 600 ms ago", true, 405)
    }

    @Test fun answersThatMoveLeaveTheirOldPlace() {
        show(300, 5_000, bottom = 500)
        show(800, 5)
        assertPress("where they were", false, 400)
        assertPress("between both", true, 600)
    }

    /** With the keyboard, a frame at a time. */
    @Test fun answersThatSlideAwayLeaveOnlyWhereTheyStayed() {
        show(300, 5_000, bottom = 500)
        for (top in 340..800 step 20) show(top, 16, bottom = top + 200)
        assertPress("where they were", false, 310)
        assertPress("on their way", true, 700)
    }
}
