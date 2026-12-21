package dev.herdroid.ui.hosts

import android.os.Looper
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import org.robolectric.Shadows.shadowOf

/**
 * [BackgroundEdit] finishes on the main thread. Under Robolectric the test runs on that paused looper,
 * so drain it while waiting, or a completion posted by the IO work would never run.
 */
internal fun ComposeContentTestRule.waitUntilMain(timeoutMillis: Long = 5000, condition: () -> Boolean) =
    waitUntil(timeoutMillis) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }
