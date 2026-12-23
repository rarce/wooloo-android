package dev.herdroid.ui.components

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import dev.herdroid.ui.session.NewSpaceDialog
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/**
 * Form dialogs open ready to type in their first field, focused once the dialog's window has focus: focused before,
 * the keyboard sometimes didn't open by itself ([PasswordKeyboardTest], which also covers the password prompt).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = Application::class)
class DialogFocusTest {
    @get:Rule val temporary = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private fun frames() {
        repeat(5) { compose.mainClock.advanceTimeByFrame() }
        compose.waitForIdle()
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    private fun assertFocusedOnceTheWindowIs(label: String, dialog: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { WoolooMobileTheme { dialog() } }
        frames()
        field(label).assertIsNotFocused()
        compose.runOnUiThread { ShadowDialog.getLatestDialog().windowFocus(true) }
        frames()
        field(label).assertIsFocused()
    }

    /** A field the user chose before the window had focus keeps it: the first one doesn't take it then. */
    private fun assertChoiceKept(first: String, chosen: String, dialog: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { WoolooMobileTheme { dialog() } }
        frames()
        field(chosen).performClick()
        frames()
        field(chosen).assertIsFocused()
        compose.runOnUiThread { ShadowDialog.getLatestDialog().windowFocus(true) }
        frames()
        field(chosen).assertIsFocused()
        field(first).assertIsNotFocused()
    }

    @Test fun aFormFocusesItsFirstField() = assertFocusedOnceTheWindowIs("Label") {
        FormDialog("Rename", listOf(FieldSpec("Label"), FieldSpec("Directory")), "Save", onDismiss = {}) {}
    }

    @Test fun aFieldChosenInAFormKeepsTheFocus() = assertChoiceKept("Label", "Directory") {
        FormDialog("Rename", listOf(FieldSpec("Label"), FieldSpec("Directory")), "Save", onDismiss = {}) {}
    }

    @Test fun aFieldChosenInANewSpaceKeepsTheFocus() {
        val connection = unstartedConnection(temporary.newFolder())
        assertChoiceKept("Directory", "Name (optional)") { NewSpaceDialog(connection, onDismiss = {}) { _, _ -> } }
    }

    @Test fun aNewSpaceFocusesItsDirectory() {
        val connection = unstartedConnection(temporary.newFolder())
        assertFocusedOnceTheWindowIs("Directory") { NewSpaceDialog(connection, onDismiss = {}) { _, _ -> } }
    }
}
