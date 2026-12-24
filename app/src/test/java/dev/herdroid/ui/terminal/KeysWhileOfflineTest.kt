package dev.herdroid.ui.terminal

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import dev.herdroid.WoolooMobileApp
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.terminal.TerminalView
import dev.herdroid.terminal.TerminalViewListener
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The key bar of the terminal's screen, on the demo machine, as its connection goes and comes back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class KeysWhileOfflineTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp
    private lateinit var connection: HerdrConnection

    @Before fun openAShell() {
        val host = app.hosts.demo().id
        connection = app.connections.connect(host)!!
        compose.waitUntil(20_000) { connection.status.value == ConnectionStatus.Connected && connection.snapshot.value != null }
        val snapshot = connection.snapshot.value!!
        val pane = snapshot.panes.first { snapshot.agentFor(it.paneId) == null }.paneId
        compose.setContent { TerminalScreen(host, pane, {}, {}, { _, _ -> }, {}) }
        untilLive()
    }

    @After fun tearDown() = app.connections.disconnectAll()

    private fun key(name: String) = compose.onNodeWithContentDescription(name)

    private fun terminal(): TerminalView {
        fun find(view: View): TerminalView? = view as? TerminalView
            ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
        return find(compose.activity.window.decorView)!!
    }

    /** Only a live terminal gives a keyboard something to type in. */
    private fun untilLive() = compose.waitUntil(20_000) {
        // The pane opens after a delay on Android's own clock.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        terminal().inputEnabled
    }

    @Suppress("UNCHECKED_CAST")
    private fun status(status: ConnectionStatus) {
        val flow = HerdrConnection::class.java.getDeclaredField("_status").apply { isAccessible = true }
            .get(connection) as MutableStateFlow<ConnectionStatus>
        compose.runOnUiThread { flow.value = status }
        compose.waitForIdle()
    }

    private fun drop() = status(ConnectionStatus.Reconnecting(1, "Connection lost", Long.MAX_VALUE))

    private fun comeBack() {
        status(ConnectionStatus.Connected)
        untilLive()
        compose.waitForIdle()
    }

    @Test fun theKeysAreOffUntilTheTerminalIsBack() {
        listOf("Escape", "Enter", "Control C", "Paste", "Slash").forEach { key(it).assertIsEnabled() }
        key("Toggle keyboard").assertIsEnabled()
        drop()
        listOf("Escape", "Enter", "Control C", "Paste", "Slash", "Toggle keyboard").forEach { key(it).assertIsNotEnabled() }
        key("Compose prompt").assertIsEnabled()
        key("Terminal input mode").assertIsEnabled()
        comeBack()
        listOf("Escape", "Enter", "Control C", "Paste", "Slash", "Toggle keyboard").forEach { key(it).assertIsEnabled() }
    }

    @Test fun aModifierArmedBeforeDoesNotReachTheFirstKeyAfter() {
        key("Control").performScrollTo().performClick()
        key("Control").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "On for next key"))
        drop()
        comeBack()
        key("Control").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Off"))
    }

    @Test fun aHeldArrowStopsAndDoesNotGoOnByItself() {
        key("Left arrow").performTouchInput { down(center) }
        fun hold() { compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle() }
        val sent = mutableListOf<String>()
        fun listen() = compose.runOnUiThread {
            val listener = terminal().listener!!
            terminal().listener = object : TerminalViewListener by listener {
                override fun onInput(data: String) { sent += data }
            }
        }
        listen()
        hold()
        assertTrue("held: $sent", sent.size > 3)
        drop()
        comeBack()
        listen()
        sent.clear()
        hold()
        assertEquals(emptyList<String>(), sent)
        key("Left arrow").performTouchInput { up() }
    }
}
