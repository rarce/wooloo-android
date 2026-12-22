package dev.herdroid.ui.hosts

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Rule
import org.junit.Test

/** Both forms on a real dialog window: Robolectric's needs help to settle with a text field in it. */
class KeyFormDialogsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun theEmptyScreenOpensTheGenerateForm() {
        compose.setContent { WoolooMobileTheme { KeysScreen(onBack = {}) } }
        compose.onNodeWithText("Generate key").performScrollTo().performClick()
        compose.onNodeWithText("Generate a key").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Generate a key").assertDoesNotExist()
        compose.onNodeWithText("No keys yet").assertExists()
    }

    @Test fun theEmptyScreenOpensTheImportForm() {
        compose.setContent { WoolooMobileTheme { KeysScreen(onBack = {}) } }
        compose.onNodeWithText("Import key").performScrollTo().performClick()
        compose.onNodeWithText("Choose file").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Choose file").assertDoesNotExist()
        compose.onNodeWithText("No keys yet").assertExists()
    }
}
