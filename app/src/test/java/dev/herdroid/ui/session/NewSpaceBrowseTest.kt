package dev.herdroid.ui.session

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.test.core.app.ApplicationProvider
import org.robolectric.Shadows.shadowOf
import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.ui.components.KEYBOARD_GONE_MS
import dev.herdroid.ui.components.unstartedConnection
import dev.herdroid.ui.components.windowFocus
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/**
 * New space's directory browser opens once the keyboard is down. A sheet whose opening met the keyboard closing was
 * left off the screen on a device, its window still covering the dialog.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h640dp", application = Application::class)
class NewSpaceBrowseTest {
    @get:Rule val temporary = TemporaryFolder()
    @get:Rule val compose = createComposeRule()
    private var showing by mutableStateOf(true)

    @Before fun setUp() {
        val connection = unstartedConnection(temporary.newFolder())
        connection.javaClass.getDeclaredField("_status").apply { isAccessible = true }.let {
            @Suppress("UNCHECKED_CAST") (it.get(connection) as MutableStateFlow<ConnectionStatus>).value = ConnectionStatus.Connected
        }
        compose.setContent {
            WoolooMobileTheme { if (showing) NewSpaceDialog(connection, onDismiss = { showing = false }) { _, _ -> } }
        }
        compose.runOnUiThread<Unit> { ShadowDialog.getLatestDialog().windowFocus(true) }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private val dialog = lazy { ShadowDialog.getLatestDialog() }

    /** The keyboard as New space's window sees it. */
    private fun keyboard(bottom: Int) {
        compose.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(dialog.value.window!!.decorView, WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, bottom))
                .setVisible(WindowInsetsCompat.Type.ime(), bottom > 0).build())
        }
        compose.waitForIdle()
    }

    private fun frames(count: Int) = repeat(count) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
    private fun sheets() = compose.onAllNodesWithContentDescription("Parent directory").fetchSemanticsNodes().size
    private fun browse() { compose.onNodeWithContentDescription("Browse directories").performClick(); compose.waitForIdle() }

    @Test fun itWaitsForTheKeyboardToCloseThenOpensWhole() {
        keyboard(300)
        browse()
        frames(10)
        assertEquals("not while the keyboard is up", 0, sheets())
        keyboard(120)
        frames(2)
        assertEquals("nor while it goes", 0, sheets())
        keyboard(0)
        frames(90)
        assertEquals(1, sheets())
        val use = compose.onNodeWithText("Use", substring = true).fetchSemanticsNode()
        assertEquals(628f, use.positionInRoot.y + use.size.height)
    }

    @Test fun withoutAKeyboardItOpensAtOnce() {
        keyboard(0)
        browse()
        frames(1)
        assertEquals(1, sheets())
    }

    @Test fun twoTapsDuringTheWaitOpenOneSheet() {
        keyboard(300)
        browse()
        frames(2)
        browse()
        keyboard(0)
        frames(90)
        assertEquals(1, sheets())
        assertEquals(1, ShadowDialog.getShownDialogs().count { it.isShowing && it.javaClass.name.contains("ModalBottomSheet") })
    }

    @Test fun leavingTheDialogDuringTheWaitOpensNothing() {
        keyboard(300)
        browse()
        frames(2)
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        keyboard(0)
        frames((KEYBOARD_GONE_MS / 16 + 30).toInt())
        assertEquals(false, showing)
        assertEquals(0, sheets())
    }

    @Test fun aKeyboardThatStaysStillLetsItOpenInTime() {
        keyboard(300)
        browse()
        frames((KEYBOARD_GONE_MS / 16 - 5).toInt())
        assertEquals(0, sheets())
        frames(10)
        assertEquals(1, sheets())
    }

    @Test fun theBrowserStartsFromTheTypedDirectory() {
        compose.onNode(hasSetTextAction() and hasText("Directory")).performTextInput("~/src/api")
        compose.waitForIdle()
        keyboard(300)
        browse()
        keyboard(0)
        frames(90)
        compose.onNode(hasSetTextAction() and hasText("~/src/api")).assertExists()
        assertEquals("the field, and the browser's place", 2, compose.onAllNodesWithText("~/src/api").fetchSemanticsNodes().size)
    }

    /** It asks for the keyboard to go, and doesn't only wait for that: the field gives up its focus too. */
    @Test fun itClosesTheKeyboardItWaitsFor() {
        val field = hasSetTextAction() and hasText("Directory")
        compose.onNode(field).performClick()
        compose.waitForIdle()
        val imm = ApplicationProvider.getApplicationContext<Context>().getSystemService(InputMethodManager::class.java)
        assertEquals(true, shadowOf(imm).isSoftInputVisible)
        compose.onNode(field).assertIsFocused()
        keyboard(300)
        browse()
        frames(2)
        assertEquals("the keyboard was asked to go", false, shadowOf(imm).isSoftInputVisible)
        compose.onNode(field).assertIsNotFocused()
    }
}
