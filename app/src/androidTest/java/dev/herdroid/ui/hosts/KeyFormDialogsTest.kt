package dev.herdroid.ui.hosts

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Rule
import org.junit.Test

/** The form settles in a real dialog window, which Robolectric only imitates. Creates no key. */
class KeyFormDialogsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun theGenerateFormTakesANameAndCancels() {
        compose.setContent { WoolooMobileTheme { KeysScreen(onBack = {}) } }
        // The same label with and without saved keys; not a tap, as the empty screen may have to scroll to it.
        compose.onNodeWithText("Generate key").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Generate a key").assertExists()
        compose.onNode(hasSetTextAction() and hasText("Name")).performTextReplacement("work phone")
        compose.onNode(hasSetTextAction() and hasText("work phone")).assertExists()
        compose.onNodeWithText("Generate").assertIsEnabled()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Generate a key").assertDoesNotExist()
    }
}
