package dev.herdroid.ui.terminal

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isNotSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import dev.herdroid.WoolooMobileApp
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.data.KeyPress
import dev.herdroid.data.PressedKey
import dev.herdroid.data.TerminalKeys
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
import org.robolectric.annotation.GraphicsMode

/** The key bar of the terminal's screen, on the demo machine, as its connection goes and comes back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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
        // With another pane in its space to switch to.
        val pane = snapshot.panes.first { shell ->
            snapshot.agentFor(shell.paneId) == null && snapshot.panes.count { it.workspaceId == shell.workspaceId } > 1
        }.paneId
        compose.setContent { TerminalScreen(host, pane, {}, {}, { _, _ -> }, {}, onEditKeys = { edits++ }) }
        untilLive()
    }

    private var edits = 0

    @After fun tearDown() {
        app.preferences.setTerminalKeys(TerminalKeys())
        app.connections.disconnectAll()
    }

    @Test fun theUsersKeysGoToThePaneLikeTheOthers() {
        app.preferences.setTerminalKeys(TerminalKeys().add(KeyPress(PressedKey.R, ctrl = true), "find").move("own-1", 0).hide("esc"))
        compose.waitForIdle()
        key("Escape").assertDoesNotExist()
        val sent = mutableListOf<String>()
        compose.runOnUiThread {
            val listener = terminal().listener!!
            terminal().listener = object : TerminalViewListener by listener {
                override fun onInput(data: String) { sent += data }
            }
        }
        key("find, Ctrl-R").performClick()
        compose.waitForIdle()
        assertEquals(listOf("\u0012"), sent)
        key("Edit keys").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(1, edits)
        drop()
        key("find, Ctrl-R").assertIsNotEnabled()
        key("Edit keys").assertIsEnabled()
    }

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

    /** The colors across the Enter key. */
    private fun look(): List<Int> {
        val bounds = key("Enter").fetchSemanticsNode().boundsInWindow
        return compose.runOnUiThread {
            val window = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
            window.draw(Canvas(bitmap))
            (bounds.left.toInt() until bounds.right.toInt()).map { bitmap.getPixel(it, bounds.center.y.toInt()) }
        }
    }

    /** The other pane opens only as Android's clock goes on, which it does here in [untilLive]. */
    @Test fun aPaneSwitchDoesNotMakeTheKeysBlink() {
        val on = look()
        val before = terminal()
        compose.onAllNodes(isNotSelected() and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).onFirst().performClick()
        compose.waitForIdle()
        assertTrue("another pane", terminal() !== before)
        key("Enter").assertIsNotEnabled()
        assertEquals(on, look())
        untilLive()
        compose.waitForIdle()
        key("Enter").assertIsEnabled()
    }
}
