package dev.herdroid.ui.terminal

import dev.herdroid.connection.ConnectionDeps
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.connection.Notifier
import dev.herdroid.data.HostProfile
import dev.herdroid.data.HostRepository
import dev.herdroid.data.KnownHostsStore
import dev.herdroid.data.SecretStore
import dev.herdroid.data.SshKeyManager
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.TerminalEvent
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** What counts as the prompt changing for a screen a selection holds: every read of it that differs, not only its text. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class HeldPromptChangesTest {
    @get:Rule val temporary = TemporaryFolder()
    private lateinit var connection: HerdrConnection
    private lateinit var controller: TerminalController

    private fun controller(): TerminalController {
        val context = RuntimeEnvironment.getApplication()
        val directory = temporary.newFolder()
        val secrets = SecretStore(context)
        connection = HerdrConnection(HostProfile(hostname = "example", username = "alice"), ConnectionDeps(
            HostRepository(File(directory, "hosts.json")), SshKeyManager(File(directory, "keys.json"), secrets), secrets,
            KnownHostsStore(File(directory, "known-hosts.json")), Notifier(context),
        ))
        return TerminalController(connection, "pane").also { controller = it }
    }

    @After fun close() { controller.dispose(); connection.shutdown() }

    private fun draw(rows: List<String>) = controller.applyFrame(0, TerminalEvent.Frame(1, 60, 20, true,
        rows.mapIndexed { i, row -> "\u001b[${i + 1};1H$row" }.joinToString("").toByteArray()))

    private val bash = listOf("─".repeat(60), " Bash command", " Create a marker", "", " touch marker", "",
        " Do you want to proceed?", " ❯ 1. Yes", "   2. Yes, and always allow", "   3. No", "", " esc to cancel")

    private fun changes() = synchronized(controller.model.lock) { controller.model.promptChanges }

    @Test fun theAgentAskingAgainIsAChangeThoughTheScreenIsTheSame() {
        controller()
        controller.agentStatus(AgentStatus.WORKING, 4)
        draw(bash)
        assertNotNull(controller.promptOptions.asks)
        val before = changes()
        controller.agentStatus(AgentStatus.IDLE, 5)
        controller.agentStatus(AgentStatus.BLOCKED, 6)
        assertNotEquals("a new turn, read as a new prompt", before, changes())
    }

    @Test fun aPromptIsReadAnewAfterTheStreamClosed() {
        controller()
        draw(bash)
        val before = changes()
        controller.dispose()
        assertNotEquals("what the stream showed is gone with it", before, changes())
    }
}
