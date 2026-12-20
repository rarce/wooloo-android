package dev.herdroid.ui.session

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.herdroid.connection.ConnectionDeps
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.connection.Notifier
import dev.herdroid.data.HostProfile
import dev.herdroid.data.HostRepository
import dev.herdroid.data.KnownHostsStore
import dev.herdroid.data.SecretStore
import dev.herdroid.data.SshKeyManager
import dev.herdroid.herdr.AgentInfo
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
class QuickReplyFailureTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temporary = TemporaryFolder()

    private val agent = AgentInfo("p1", workspaceId = "w1", tabId = "t1", agent = "claude",
        name = "reviewer", agentStatus = AgentStatus.BLOCKED)

    /** Never started: the overlays only need it for their defaults. */
    private fun connection(): HerdrConnection {
        val context = RuntimeEnvironment.getApplication()
        val directory = temporary.newFolder()
        val secrets = SecretStore(context)
        val hosts = HostRepository(File(directory, "hosts.json"))
        val profile = HostProfile(label = "Demo machine", hostname = "demo", demo = true).also(hosts::upsert)
        return HerdrConnection(profile, ConnectionDeps(
            hosts, SshKeyManager(File(directory, "keys.json"), secrets), secrets,
            KnownHostsStore(File(directory, "known-hosts.json")), Notifier(context),
        ))
    }

    private fun openComposer(reply: CompletableDeferred<Result<Unit>>, sent: MutableList<String>): SessionUi {
        val connection = connection()
        lateinit var ui: SessionUi
        compose.setContent {
            WoolooMobileTheme {
                val screen = remember { SnackbarHostState() }
                ui = remember { SessionUi(screen) { _, _ -> } }
                SnackbarHost(screen)
                SessionOverlays(ui, connection, onOpenPane = {}) { _, input ->
                    sent += input
                    reply.await()
                }
            }
        }
        compose.runOnIdle { ui.composeFor = agent }
        compose.onNodeWithText("Esc").performClick()
        compose.runOnIdle { assertEquals(listOf("\u001b"), sent) }
        return ui
    }

    @Test fun failureAfterTheSheetClosesShowsOnTheScreen() {
        val reply = CompletableDeferred<Result<Unit>>()
        val ui = openComposer(reply, mutableListOf())
        compose.runOnIdle { ui.composeFor = null }
        compose.waitForIdle()
        compose.runOnIdle { reply.complete(Result.failure(IllegalStateException("connection lost"))) }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTextCount("Send failed: connection lost") == 1
        }
    }

    @Test fun failureWhileTheSheetIsOpenShowsInTheSheet() {
        val reply = CompletableDeferred<Result<Unit>>()
        val ui = openComposer(reply, mutableListOf())
        compose.runOnIdle { reply.complete(Result.failure(IllegalStateException("connection lost"))) }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTextCount("Send failed: connection lost") == 1
        }
        // Still in the sheet: the screen's host, behind the sheet, shows nothing.
        compose.runOnIdle { assertEquals(agent, ui.composeFor) }
        compose.runOnIdle { assertEquals(null, ui.screenSnackbar.currentSnackbarData) }
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text), useUnmergedTree = true).fetchSemanticsNodes().size
}
