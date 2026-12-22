package dev.herdroid.ui.components

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.herdroid.connection.ConnectionDeps
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.connection.Notifier
import dev.herdroid.connection.UserPrompt
import dev.herdroid.data.HostProfile
import dev.herdroid.data.HostRepository
import dev.herdroid.data.KnownHostsStore
import dev.herdroid.data.SecretStore
import dev.herdroid.data.SshKeyManager
import dev.herdroid.ui.RealDialogSize
import dev.herdroid.ui.StuckTestReport
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = Application::class)
class ConnectionPromptsTest {
    @get:Rule(order = 0) val stuck = StuckTestReport()
    @get:Rule(order = 1) val temporary = TemporaryFolder()
    @get:Rule(order = 2) val dialogs = RealDialogSize()
    @get:Rule(order = 3) val compose = createComposeRule()

    /** Never started: it only takes the answers. */
    private fun connection(): HerdrConnection {
        val context = RuntimeEnvironment.getApplication()
        val directory = temporary.newFolder()
        val secrets = SecretStore(context)
        return HerdrConnection(HostProfile(id = "host", hostname = "dev.example.test", username = "test"), ConnectionDeps(
            HostRepository(File(directory, "hosts.json")), SshKeyManager(File(directory, "keys.json"), secrets), secrets,
            KnownHostsStore(File(directory, "known-hosts.json")), Notifier(context),
        ))
    }

    @Test fun aPasswordTypedForOnePromptIsNotSentToTheNext() {
        stuck.skipAfterAStuckTest()
        val connection = connection()
        val first = UserPrompt.Password("test@dev.example.test", CompletableDeferred())
        val second = UserPrompt.Password("test@dev.example.test", CompletableDeferred())
        var prompt by mutableStateOf(first)
        compose.setContent { WoolooMobileTheme { ConnectionPrompts(connection, prompt) } }
        compose.onNode(hasSetTextAction()).performTextInput("one")
        compose.onNodeWithText("Connect").assertIsEnabled()

        compose.runOnIdle { prompt = second }
        // Only a typed password can be sent.
        compose.onNodeWithText("Connect").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("two")
        compose.onNodeWithText("Connect").performClick()
        compose.runOnIdle {
            assertTrue(second.answer.isCompleted)
            assertEquals("two", second.answer.getCompleted()?.password)
            assertFalse(first.answer.isCompleted)
        }
    }
}
