package dev.herdroid.ui.terminal

import androidx.compose.ui.test.junit4.ComposeTestRule
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** Until the answers on screen take taps: those of a question that has just appeared don't. */
internal fun ComposeTestRule.readQuestion() {
    waitForIdle()
    ShadowSystemClock.advanceBy(Duration.ofMillis(NewQuestionMillis))
}
