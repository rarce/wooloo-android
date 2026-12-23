package dev.herdroid.ui.components

import android.app.Application
import android.app.Dialog
import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import dev.herdroid.connection.UserPrompt
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/**
 * The password dialog's keyboard opens by itself. Focused before the dialog's window had focus, the field's request
 * for the keyboard was sometimes dropped on a device (Android 10 emulator under load: 4 of 60 dialogs without a
 * keyboard; focused once the window was, none of 60). Robolectric drops nothing, so this holds the order instead: no
 * focus, and so no request, until the window has focus.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = Application::class)
class PasswordKeyboardTest {
    @get:Rule val temporary = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private val keyboard get() = shadowOf(
        RuntimeEnvironment.getApplication().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    )

    @Test fun theFieldIsFocusedOnlyOnceTheDialogsWindowIs() {
        val connection = unstartedConnection(temporary.newFolder())
        val prompt = UserPrompt.Password("test@dev.example.test", CompletableDeferred())
        compose.mainClock.autoAdvance = false
        compose.setContent { WoolooMobileTheme { ConnectionPrompts(connection, prompt) } }
        // The dialog is up, its window not focused yet: what a device shows for a moment.
        val dialog = ShadowDialog.getLatestDialog()
        repeat(5) { compose.mainClock.advanceTimeByFrame() }
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).assertIsNotFocused()
        assertFalse("keyboard asked for before the window had focus", keyboard.isSoftInputVisible)

        compose.runOnUiThread { dialog.windowFocus(true) }
        repeat(5) { compose.mainClock.advanceTimeByFrame() }
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).assertIsFocused()
        assertTrue("the keyboard should open by itself", keyboard.isSoftInputVisible)
    }
}

/**
 * Gives or takes a dialog's window focus as Android does, through its root. Robolectric never focuses a dialog's window
 * by itself, where a device does as soon as it is shown.
 */
internal fun Dialog.windowFocus(focused: Boolean) {
    val root = window!!.decorView.parent
    root.javaClass.getMethod("windowFocusChanged", Boolean::class.javaPrimitiveType).invoke(root, focused)
    shadowOf(android.os.Looper.getMainLooper()).idle()
}
