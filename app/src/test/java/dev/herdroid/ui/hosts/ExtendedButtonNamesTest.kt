package dev.herdroid.ui.hosts

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import android.content.Context
import dev.herdroid.WoolooMobileApp
import dev.herdroid.data.SecretStore
import dev.herdroid.data.SshKeyManager
import java.io.File
import javax.crypto.spec.SecretKeySpec
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Once a machine or a key is saved, Add machine and Generate key are extended FABs. Material clears
 * their text's semantics, so without a description on the icon TalkBack found a button with no name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = WoolooMobileApp::class)
class ExtendedButtonNamesTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp

    /** TalkBack reads [name] once, on the button itself, and a tap reaches it. */
    private fun assertNamedButton(name: String, clicked: () -> Int) {
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithContentDescription(name).fetchSemanticsNodes().size)
        val button = compose.onNodeWithContentDescription(name).fetchSemanticsNode()
        assertTrue("the named node is the button", hasClickAction().matches(button))
        // What TalkBack reads: the description once, and no text alongside it.
        assertEquals(listOf(name), button.config[SemanticsProperties.ContentDescription])
        assertNull(button.config.getOrNull(SemanticsProperties.Text))
        compose.onNodeWithContentDescription(name).performClick()
        compose.runOnIdle { assertEquals(1, clicked()) }
    }

    @Test fun addMachineHasItsNameReadOnce() {
        app.hosts.demo()
        var added = 0
        compose.setContent {
            WoolooMobileTheme { HostsScreen({}, { _, _ -> }, { added++ }, {}, {}, {}, {}) }
        }
        assertNamedButton("Add machine") { added }
    }

    @Test fun generateKeyHasItsNameReadOnce() {
        // Robolectric has no Android Keystore: a manager whose secrets use a fixed key stands in for the app's.
        val secrets = SecretStore(app.getSharedPreferences("test-keys", Context.MODE_PRIVATE)) {
            SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
        }
        val keys = SshKeyManager(File(app.filesDir, "test-keys.json"), secrets).apply { generateEd25519("phone") }
        WoolooMobileApp::class.java.getDeclaredField("keys").apply { isAccessible = true }.set(app, keys)
        compose.setContent { WoolooMobileTheme { KeysScreen(onBack = {}) } }
        // Its tap opens the generate form.
        assertNamedButton("Generate key") { compose.onAllNodesWithText("Generate").fetchSemanticsNodes().size }
    }
}
