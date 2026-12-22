package dev.herdroid.ui.components

import dev.herdroid.ui.backInDialog
import dev.herdroid.ui.tapOutsideDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.herdroid.connection.UserPrompt
import dev.herdroid.ssh.HostKeyChallenge
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
class HostKeyDialogTest {
    @get:Rule val compose = createComposeRule()

    private val answers = mutableListOf<Boolean>()

    private fun dialog(previous: String?) = compose.setContent {
        WoolooMobileTheme {
            HostKeyDialog(UserPrompt.HostKey(
                HostKeyChallenge("dev.example.test", 22, "ssh-ed25519", "SHA256:new", previous), CompletableDeferred(),
            )) { answers += it }
        }
    }

    private fun left(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.left

    @Test fun aChangedKeyPutsCancelInThePrimaryPlace() {
        dialog(previous = "SHA256:old")
        assertTrue("Cancel is last, where the primary action goes", left("Cancel") > left("Trust new key"))
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Trust new key").performClick()
        assertEquals(listOf(false, true), answers)
    }

    @Test fun backAndOutsideTapsRejectAChangedKey() {
        dialog(previous = "SHA256:old")
        compose.tapOutsideDialog()
        // Asked on the finger's way down and up: the same answer, to the same prompt.
        compose.runOnIdle { assertEquals(listOf(false), answers.distinct()); answers.clear() }
        compose.backInDialog()
        compose.runOnIdle { assertEquals(listOf(false), answers) }
    }

    @Test fun aFirstKeyKeepsTrustAsThePrimaryAction() {
        dialog(previous = null)
        assertTrue(left("Trust & connect") > left("Cancel"))
        compose.onNodeWithText("Trust & connect").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf(true, false), answers)
    }
}
