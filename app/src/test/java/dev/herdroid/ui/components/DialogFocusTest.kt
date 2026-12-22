package dev.herdroid.ui.components

import android.app.Application
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import dev.herdroid.ui.session.NewSpaceDialog
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Form dialogs open ready to type in their first field. The password prompt is in [ConnectionPromptsTest]. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = Application::class)
class DialogFocusTest {
    @get:Rule val temporary = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private fun assertFocused(label: String) {
        compose.onNode(hasSetTextAction() and hasText(label)).assertIsFocused()
    }

    @Test fun aFormFocusesItsFirstField() {
        compose.setContent {
            WoolooMobileTheme {
                FormDialog("Rename", listOf(FieldSpec("Label"), FieldSpec("Directory")), "Save", onDismiss = {}) {}
            }
        }
        assertFocused("Label")
    }

    @Test fun aNewSpaceFocusesItsDirectory() {
        val connection = unstartedConnection(temporary.newFolder())
        compose.setContent { WoolooMobileTheme { NewSpaceDialog(connection, onDismiss = {}) { _, _ -> } } }
        assertFocused("Directory")
    }
}
