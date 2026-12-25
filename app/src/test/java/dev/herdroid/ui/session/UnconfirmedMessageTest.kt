package dev.herdroid.ui.session

import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.herdroid.WoolooMobileApp
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.herdr.AgentInfo
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.HerdrApi
import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ui.hosts.waitUntilMain
import dev.herdroid.ui.terminal.TerminalScreen
import dev.herdroid.ui.theme.WoolooMobileTheme
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A message to an agent on classic herdr, whose reply is lost, from both screens that send one. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp", application = WoolooMobileApp::class)
class UnconfirmedMessageTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp
    private val host by lazy { app.hosts.demo().id }
    private val connection by lazy { app.connections.connect(host)!! }
    private val requests = CopyOnWriteArrayList<ByteArrayOutputStream>()

    @After fun tearDown() = app.connections.disconnectAll()

    private fun show(screen: @Composable (AgentInfo) -> Unit) {
        compose.waitUntilMain(10_000) { connection.status.value == ConnectionStatus.Connected && connection.snapshot.value != null }
        val agent = connection.snapshot.value!!.agents.first { it.agentStatus == AgentStatus.IDLE || it.agentStatus == AgentStatus.DONE }
        compose.setContent { WoolooMobileTheme { screen(agent) } }
        compose.waitForIdle()
        // From here on herdr takes every request, and no reply comes back.
        HerdrConnection::class.java.getDeclaredField("api").apply { isAccessible = true }.set(connection, HerdrApi({
            object : CommandChannel {
                override val stdin = ByteArrayOutputStream().also(requests::add)
                override val stdout = "".byteInputStream()
                override val stderr = "".byteInputStream()
                override val isOpen = true
                override fun close() = Unit
            }
        }, "default", null))
    }

    private fun sent(method: String) = requests.map { it.toString() }.filter { "\"$method\"" in it }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun sendAndCheck() {
        compose.onNode(hasSetTextAction()).performTextInput("fix the test")
        compose.onNodeWithContentDescription("Send").performClick()
        waitFor(UNCONFIRMED)
        compose.onNode(hasSetTextAction()).assertTextContains("fix the test")
        assertEquals("${sent("agent.prompt")}", 1, sent("agent.prompt").size)
    }

    @Test fun fromTheTerminal() {
        show { TerminalScreen(host, it.paneId, {}, {}, { _, _ -> }, {}) }
        compose.onNodeWithContentDescription("Compose prompt").performClick()
        sendAndCheck()
    }

    @Test fun fromTheSpace() {
        show { SpaceScreen(host, it.workspaceId, {}, {}, {}) }
        openTheSheet()
        sendAndCheck()
    }

    @Test fun aKeyFromTheSpace() {
        show { SpaceScreen(host, it.workspaceId, {}, {}, {}) }
        openTheSheet()
        compose.onNodeWithText("Esc").performClick()
        waitFor(UNCONFIRMED)
        assertEquals("${sent("pane.send_text")}", 1, sent("pane.send_text").size)
    }

    private fun openTheSheet() {
        val agent = connection.snapshot.value!!.agents.first { it.agentStatus == AgentStatus.IDLE || it.agentStatus == AgentStatus.DONE }
        compose.onNodeWithContentDescription("Message ${agent.displayName}").performClick()
        compose.waitForIdle()
    }

    private companion object {
        const val UNCONFIRMED = "Delivery unconfirmed. Check the terminal output before sending again."
    }
}
