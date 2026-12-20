package dev.herdroid.ui.hosts

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class BusyBackTest {
    @get:Rule val compose = createComposeRule()

    @Test fun backDuringASaveStaysAndSaysWhy() {
        val edits = BackgroundEdit()
        val release = CountDownLatch(1)
        lateinit var dispatcher: OnBackPressedDispatcher
        lateinit var scope: CoroutineScope
        var leftScreen = 0
        compose.setContent {
            WoolooMobileTheme {
                dispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
                scope = rememberCoroutineScope()
                // What the navigation host would do when back reaches it.
                androidx.activity.compose.BackHandler { leftScreen++ }
                BusyBackHandler(edits)
                EditSnackbarHost(edits, remember { SnackbarHostState() })
            }
        }
        try {
            compose.runOnIdle {
                edits.holdBack()
                assertEquals("Idle edits have nothing to hold", 0, edits.heldBacks)
                edits.submit(scope, "failure", work = { assertTrue(release.await(5, TimeUnit.SECONDS)) })
            }
            compose.runOnIdle { dispatcher.onBackPressed() }
            compose.onNodeWithText(HELD_BACK_MESSAGE).assertExists()
            compose.runOnIdle {
                assertEquals(0, leftScreen)
                assertEquals(1, edits.heldBacks)
            }
            release.countDown()
            compose.waitUntil(5000) { !edits.busy }
            compose.runOnIdle { dispatcher.onBackPressed() }
            compose.runOnIdle { assertEquals(1, leftScreen) }
        } finally {
            release.countDown()
        }
    }

    @Test fun dialogStatusExplainsAHeldBack() {
        val edits = BackgroundEdit()
        val release = CountDownLatch(1)
        val second = CountDownLatch(1)
        lateinit var scope: CoroutineScope
        compose.setContent {
            WoolooMobileTheme {
                scope = rememberCoroutineScope()
                BusyStatus(edits, "Importing…")
            }
        }
        try {
            compose.runOnIdle { edits.submit(scope, "failure", work = { assertTrue(release.await(5, TimeUnit.SECONDS)) }) }
            compose.onNodeWithText("Importing…").assertExists()
            compose.runOnIdle { edits.holdBack() }
            compose.onNodeWithText(HELD_BACK_MESSAGE).assertExists()
            release.countDown()
            compose.waitUntil(5000) { !edits.busy }
            compose.onNodeWithText(HELD_BACK_MESSAGE).assertDoesNotExist()

            // A back press during the last operation says nothing about the next one.
            compose.runOnIdle { edits.submit(scope, "failure", work = { assertTrue(second.await(5, TimeUnit.SECONDS)) }) }
            compose.onNodeWithText("Importing…").assertExists()
            compose.onNodeWithText(HELD_BACK_MESSAGE).assertDoesNotExist()
            second.countDown()
            compose.waitUntil(5000) { !edits.busy }
        } finally {
            release.countDown()
            second.countDown()
        }
    }
}
