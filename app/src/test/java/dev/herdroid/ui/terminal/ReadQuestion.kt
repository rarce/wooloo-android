package dev.herdroid.ui.terminal

import androidx.compose.ui.test.junit4.ComposeTestRule
import org.junit.rules.ExternalResource
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** Until the answers on screen take taps: those of a question that has just appeared don't. */
internal fun ComposeTestRule.readQuestion() {
    waitForIdle()
    ShadowSystemClock.advanceBy(Duration.ofMillis(NewQuestionMillis))
}

/**
 * Compose's tests date their touches by a clock of their own, close to the device's: that would read as the
 * delay of a busy app. Hours apart, each touch is taken as of when it arrives.
 */
class TouchesArriveAtOnce : ExternalResource() {
    override fun before() = ShadowSystemClock.advanceBy(Duration.ofHours(1))
}
