package dev.herdroid.ui.session

import android.app.Application
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import dev.herdroid.ui.components.unstartedConnection
import dev.herdroid.ui.components.windowFocus
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** New space's Directory field is typed as is: what the keyboard is told when it opens there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = Application::class)
class NewSpaceDirectoryKeyboardTest {
    @get:Rule val temporary = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private fun keyboardFor(label: String): EditorInfo {
        val connection = unstartedConnection(temporary.newFolder())
        compose.setContent { WoolooMobileTheme { NewSpaceDialog(connection, onDismiss = {}) { _, _ -> } } }
        compose.runOnUiThread<Unit> { ShadowDialog.getLatestDialog().windowFocus(true) }
        compose.onNode(hasSetTextAction() and hasText(label)).performClick()
        compose.waitForIdle()
        return compose.runOnUiThread<EditorInfo> {
            val focused: View = ShadowDialog.getLatestDialog().window!!.decorView.findFocus()
            EditorInfo().also { focused.onCreateInputConnection(it) }
        }
    }

    @Test fun theDirectoryIsAPathWithNoCorrectionsOrCapitals() {
        val type = keyboardFor("Directory").inputType
        assertEquals(InputType.TYPE_CLASS_TEXT, type and InputType.TYPE_MASK_CLASS)
        assertEquals(InputType.TYPE_TEXT_VARIATION_URI, type and InputType.TYPE_MASK_VARIATION)
        val unwanted = InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        assertEquals("flags %08X".format(type), 0, type and unwanted)
    }

    /** The name is words: the keyboard helps there as before. */
    @Test fun theNameStillGetsCorrections() {
        val type = keyboardFor("Name (optional)").inputType
        assertEquals(InputType.TYPE_TEXT_VARIATION_NORMAL, type and InputType.TYPE_MASK_VARIATION)
        assertEquals(InputType.TYPE_TEXT_FLAG_AUTO_CORRECT, type and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
    }
}
