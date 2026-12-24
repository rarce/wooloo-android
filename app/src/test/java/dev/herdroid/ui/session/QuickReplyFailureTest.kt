package dev.herdroid.ui.session

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.herdroid.connection.ConnectionDeps
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.connection.PaneKeys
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
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** A quick reply can fail after its sheet closed: the failure must reach a host that is shown. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
class QuickReplyFailureTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temporary = TemporaryFolder()

    private val reviewer = AgentInfo("p1", workspaceId = "w1", tabId = "t1", agent = "claude",
        name = "reviewer", agentStatus = AgentStatus.BLOCKED)
    private val builder = AgentInfo("p2", workspaceId = "w1", tabId = "t1", agent = "codex",
        name = "builder", agentStatus = AgentStatus.BLOCKED)
    private val reply = CompletableDeferred<Result<Unit>>()
    private val failure = "Send to reviewer failed: connection lost"
    private lateinit var ui: SessionUi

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

    /** Opens the reviewer's composer and taps a quick reply that is still in flight. */
    private fun replyToReviewer() {
        val connection = connection()
        val sent = mutableListOf<String>()
        compose.setContent {
            WoolooMobileTheme {
                val screen = remember { SnackbarHostState() }
                ui = remember { SessionUi(screen) { _, _ -> } }
                SnackbarHost(screen)
                SessionOverlays(ui, connection, onOpenPane = {}) { _, use ->
                    use(PaneKeys { input, _ -> sent += input; reply.await() })
                }
            }
        }
        open(reviewer)
        compose.onNodeWithText("Esc").performClick()
        compose.runOnIdle { assertEquals(listOf("\u001b"), sent) }
    }

    private fun open(agent: AgentInfo?) {
        compose.runOnIdle { ui.composeFor = agent }
        compose.waitForIdle()
    }

    private fun fail() {
        compose.runOnIdle { reply.complete(Result.failure(IllegalStateException("connection lost"))) }
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText(failure), useUnmergedTree = true).fetchSemanticsNodes().size == 1
        }
    }

    @Test fun failureWhileTheSheetIsOpenShowsInTheSheet() {
        replyToReviewer()
        fail()
        compose.runOnIdle {
            assertEquals(reviewer, ui.composeFor)
            // The screen's host sits behind the sheet: it must stay empty.
            assertNull(ui.screenSnackbar.currentSnackbarData)
        }
    }

    @Test fun failureAfterTheSheetClosesShowsOnTheScreen() {
        replyToReviewer()
        open(null)
        fail()
        compose.runOnIdle { assertEquals(failure, ui.screenSnackbar.currentSnackbarData?.visuals?.message) }
    }

    @Test fun failureAfterTheSameSheetReopensShowsInTheReopenedSheet() {
        replyToReviewer()
        open(null)
        open(reviewer)
        fail()
        compose.runOnIdle {
            assertEquals(reviewer, ui.composeFor)
            assertNull(ui.screenSnackbar.currentSnackbarData)
        }
    }

    @Test fun failureWhileAnotherAgentsSheetIsOpenShowsThereNamingTheAgent() {
        replyToReviewer()
        open(null)
        open(builder)
        fail()
        compose.runOnIdle {
            assertEquals(builder, ui.composeFor)
            assertNull(ui.screenSnackbar.currentSnackbarData)
        }
    }
}
