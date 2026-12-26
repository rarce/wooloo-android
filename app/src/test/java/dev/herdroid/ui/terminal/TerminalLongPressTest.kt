package dev.herdroid.ui.terminal

import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.herdroid.WoolooMobileApp
import dev.herdroid.connection.ConnectionDeps
import dev.herdroid.connection.ConnectionManager
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.data.HostProfile
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.PaneInfo
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.herdr.TabInfo
import dev.herdroid.herdr.WorkspaceInfo
import dev.herdroid.terminal.TerminalView
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A long press selects on the screen it held: its bar's Copy and More act on what was under the finger, even when the
 * pane has moved on meanwhile, and so does the sheet More opens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class TerminalLongPressTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp
    private val profile = HostProfile(label = "Fake", hostname = "fake", demo = true)
    private lateinit var connection: HerdrConnection

    private fun <T> field(owner: Any, name: String): T {
        @Suppress("UNCHECKED_CAST")
        return owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner) as T
    }

    @Before fun setUp() {
        connection = HerdrConnection(profile, field<ConnectionDeps>(app.connections, "deps"))
        field<MutableStateFlow<ConnectionStatus>>(connection, "_status").value = ConnectionStatus.Connected
        field<MutableStateFlow<Map<String, HerdrConnection>>>(app.connections as ConnectionManager, "_connections").value =
            mapOf(profile.id to connection)
    }

    @After fun tearDown() = connection.shutdown()

    private fun publish(status: AgentStatus) {
        field<MutableStateFlow<SessionSnapshot?>>(connection, "_snapshot").value = SessionSnapshot(
            workspaces = listOf(WorkspaceInfo("w1", 1, "api", activeTabId = "t1")),
            tabs = listOf(TabInfo("t1", "w1", 1)),
            panes = listOf(PaneInfo("p1", "p1", "w1", "t1", agentStatus = status)),
        )
        compose.waitForIdle()
    }

    private fun terminal(): TerminalView {
        fun find(view: View): TerminalView? = view as? TerminalView
            ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
        return find(compose.activity.window.decorView)!!
    }

    private fun screen(text: String) {
        compose.runOnUiThread { terminal().model.applyFrame(40, 6, true, text.toByteArray()) }
        compose.waitForIdle()
    }

    private fun link(url: String, text: String) = "\u001b]8;;$url\u001b\\$text\u001b]8;;\u001b\\"

    private fun clipboard() = (app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
        .primaryClip!!.getItemAt(0).text.toString()

    private fun select(column: Int, row: Int) {
        compose.runOnUiThread { terminal().selectWordAt(column, row) }
        compose.waitForIdle()
    }

    @Test fun copyTakesWhatWasHighlightedWhateverCameSince() {
        publish(AgentStatus.IDLE)
        compose.setContent { TerminalScreen(profile.id, "p1", {}, {}, { _, _ -> }, {}) }
        compose.waitForIdle()
        screen("pressed line\r\nsecond")
        select(9, 0)
        screen("scrolled in\r\nother")
        publish(AgentStatus.WORKING)
        compose.onNodeWithContentDescription("Copy selected text").performClick()
        compose.waitForIdle()
        assertEquals("line", clipboard())
        assertEquals(false, terminal().selecting)
        compose.onNodeWithText("Copy").assertDoesNotExist()
    }

    @Test fun theSheetKeepsThePressedLineAndLinkWhenTheScreenScrolls() {
        publish(AgentStatus.IDLE)
        compose.setContent { TerminalScreen(profile.id, "p1", {}, {}, { _, _ -> }, {}) }
        compose.waitForIdle()
        screen("pressed line\r\n" + link("https://pressed.example/", "open me"))
        select(2, 1)
        // The output scrolls on before More, and something else makes the screen compose again.
        screen("scrolled in\r\n" + link("https://other.example/", "not me"))
        compose.onNodeWithContentDescription("More copy options").performClick()
        compose.waitForIdle()
        assertEquals(false, terminal().selecting)
        publish(AgentStatus.WORKING)

        compose.onNodeWithText("https://pressed.example/").assertExists()
        compose.onNodeWithText("Copy link").performClick()
        compose.waitForIdle()
        assertEquals("https://pressed.example/", clipboard())

        select(2, 0)
        compose.onNodeWithText("More").performClick()
        compose.waitForIdle()
        screen("another line\r\n")
        publish(AgentStatus.IDLE)
        compose.onNodeWithText("Copy line").performClick()
        compose.waitForIdle()
        assertEquals("scrolled in", clipboard().trimEnd())
    }

    private fun selectRows(from: dev.herdroid.terminal.Cell, to: dev.herdroid.terminal.Cell) {
        select(from.col, from.row)
        compose.runOnUiThread {
            val view = terminal()
            val emu = view.javaClass.getDeclaredField("held").apply { isAccessible = true }.get(view) as dev.herdroid.terminal.TerminalEmulator
            view.javaClass.getDeclaredField("selection").apply { isAccessible = true }
                .set(view, dev.herdroid.terminal.TerminalSelection.of(emu, from, to))
        }
        compose.waitForIdle()
    }

    @Test fun moreOffersOneLineForSeveralRowsAndTheHeldScreen() {
        publish(AgentStatus.IDLE)
        compose.setContent { TerminalScreen(profile.id, "p1", {}, {}, { _, _ -> }, {}) }
        compose.waitForIdle()
        // A command a program broke over rows itself, 40 columns wide.
        screen("  \$ curl -fsSL\r\n     'https://example.com/a/long/path/to\r\n     /file' -o out")
        selectRows(dev.herdroid.terminal.Cell(0, 2), dev.herdroid.terminal.Cell(2, 39))
        screen("something else entirely")
        compose.onNodeWithContentDescription("More copy options").performClick()
        compose.waitForIdle()
        // Shown before it is copied.
        compose.onNodeWithText("\$ curl -fsSL 'https://example.com/a/long/path/to/file' -o out").assertExists()
        compose.onNodeWithText("Copy as one line").performClick()
        compose.waitForIdle()
        assertEquals("\$ curl -fsSL 'https://example.com/a/long/path/to/file' -o out", clipboard())

        // The screen it held, not the live one.
        selectRows(dev.herdroid.terminal.Cell(0, 4), dev.herdroid.terminal.Cell(1, 6))
        compose.onNodeWithContentDescription("More copy options").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Copy screen").performClick()
        compose.waitForIdle()
        assertEquals("something else entirely", clipboard())

        // One row: nothing to join.
        screen("one row only")
        select(2, 0)
        compose.onNodeWithContentDescription("More copy options").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Copy as one line").assertDoesNotExist()
        compose.onNodeWithText("Select from history").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Select from history").assertExists()
        compose.onNodeWithText("Close").performClick()
        compose.waitForIdle()
    }
}
