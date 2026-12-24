package dev.herdroid.ui.terminal

import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.herdroid.WoolooMobileApp
import dev.herdroid.connection.ConnectionDeps
import dev.herdroid.connection.ConnectionManager
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.data.HostProfile
import dev.herdroid.demo.DemoScreen
import dev.herdroid.demo.Style
import dev.herdroid.demo.text
import dev.herdroid.herdr.AgentInfo
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.PaneInfo
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.herdr.TabInfo
import dev.herdroid.herdr.TerminalEvent
import dev.herdroid.herdr.WorkspaceInfo
import dev.herdroid.terminal.TerminalView
import dev.herdroid.ui.components.KEYBOARD_GONE_MS
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/**
 * Sheets that open over the terminal while its keyboard is up: one that doesn't take the keyboard over waits until it
 * is down, and the keyboard comes back once it has closed. On a device, a sheet whose opening met the keyboard closing was left off the screen, its window still
 * covering the terminal.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // the terminal's cells have their size
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class TerminalSheetKeyboardTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp
    private val profile = HostProfile(label = "Fake", hostname = "fake", demo = true)
    private lateinit var connection: HerdrConnection
    private val imm get() = app.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    private fun <T> field(owner: Any, name: String): T {
        @Suppress("UNCHECKED_CAST")
        return owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner) as T
    }

    @Before fun setUp() {
        connection = HerdrConnection(profile, field<ConnectionDeps>(app.connections, "deps"))
        field<MutableStateFlow<ConnectionStatus>>(connection, "_status").value = ConnectionStatus.Connected
        field<MutableStateFlow<Map<String, HerdrConnection>>>(app.connections as ConnectionManager, "_connections").value =
            mapOf(profile.id to connection)
        field<MutableStateFlow<SessionSnapshot?>>(connection, "_snapshot").value = SessionSnapshot(
            workspaces = listOf(WorkspaceInfo("w1", 1, "api", activeTabId = "t1")),
            tabs = listOf(TabInfo("t1", "w1", 1)),
            panes = listOf(PaneInfo("p1", "p1", "w1", "t1", agent = "claude", agentStatus = AgentStatus.BLOCKED)),
            agents = listOf(AgentInfo("p1", "p1", "w1", "t1", AgentStatus.BLOCKED, agent = "claude", name = "reviewer")),
        )
        compose.runOnUiThread { androidx.core.view.WindowCompat.setDecorFitsSystemWindows(compose.activity.window, false) }
        compose.setContent { TerminalScreen(profile.id, "p1", {}, {}, { _, _ -> }, {}) }
        compose.waitForIdle()
        // The pane has no stream: past its retries, each of which would clear the screen's question. Frame by frame then.
        compose.mainClock.autoAdvance = false
        repeat(100) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
            compose.mainClock.advanceTimeBy(100)
            compose.waitForIdle()
        }
        // As a pane that streams: one that doesn't takes no keys, and gets no keyboard.
        compose.runOnUiThread {
            val controller = field<TerminalController>(terminal().listener!!, "\$controller")
            field<androidx.compose.runtime.MutableState<PaneState>>(controller, "state\$delegate").value = PaneState.Live
        }
        frames(2)
    }

    @After fun tearDown() = connection.shutdown()

    private fun terminal(): TerminalView {
        fun find(view: View): TerminalView? = view as? TerminalView
            ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
        return find(compose.activity.window.decorView)!!
    }

    /** What the pane shows, as its stream would bring it: through the screen's controller, which reads its prompt. */
    private fun screen(question: Boolean, link: String? = null) {
        compose.runOnUiThread {
            val controller = field<TerminalController>(terminal().listener!!, "\$controller")
            val rule = text("─".repeat(60), Style.DIM)
            val rows = listOfNotNull(
                text(" pressed line"),
                link?.let { listOf(dev.herdroid.demo.Span("\u001b]8;;$it\u001b\\open me\u001b]8;;\u001b\\")) },
            ) + if (question) listOf(
                rule, text(" Bash", Style.BOLD), text("   npm run migrate"), text(" Do you want to proceed?"),
                text(" ❯ 1. Yes", Style.BLUE), text("   2. Yes, and don't ask again"), text("   3. No, and tell Claude what to do"), rule,
            ) else listOf(text(" ❯ "))
            val bytes = DemoScreen(rows + List(20 - rows.size) { emptyList() }, 0, 0).ansi()
            controller.applyFrame(field(controller, "generation"), TerminalEvent.Frame(1, 60, 20, true, bytes))
        }
        frames(1)
    }

    /** The keyboard's height as the screen's window sees it, and whether it is up. */
    private fun keyboard(bottom: Int) {
        compose.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(compose.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0), WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, bottom))
                .setVisible(WindowInsetsCompat.Type.ime(), bottom > 0).build())
            if (bottom > 0 && !shadowOf(imm).isSoftInputVisible) imm.showSoftInput(terminal(), 0)
        }
        frames(1)
    }

    private fun keyboardUp() = shadowOf(imm).isSoftInputVisible
    private fun frames(count: Int) = repeat(count) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
    private fun composerOpen() = compose.onAllNodesWithText("Message reviewer").fetchSemanticsNodes().isNotEmpty()

    private fun compose() {
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Compose prompt").performClick()
        compose.waitForIdle()
    }

    private fun close() {
        compose.onNodeWithContentDescription("Close sheet").performSemanticsAction(SemanticsActions.OnClick)
        frames(60)
    }

    @Test fun overAQuestionTheComposerOpensOnceTheKeyboardIsDownAndGivesItBackAfter() {
        screen(question = true)
        keyboard(300)
        compose()
        frames(5)
        assertFalse("not while the keyboard is up", composerOpen())
        assertFalse("which it closed", keyboardUp())
        assertFalse("and the pane takes no keys meanwhile, so none answers", terminal().inputEnabled)
        keyboard(0)
        frames(60)
        assertTrue(composerOpen())
        close()
        assertFalse(composerOpen())
        assertTrue("the terminal's keyboard is back, as it was", keyboardUp())
        assertTrue(terminal().inputEnabled)
    }

    @Test fun aComposerThatTakesTheKeyboardOverOpensAtOnce() {
        screen(question = false)
        keyboard(300)
        compose()
        frames(1)
        assertTrue(composerOpen())
    }

    @Test fun withoutAKeyboardTheComposerOpensAtOnce() {
        screen(question = true)
        keyboard(0)
        compose()
        frames(1)
        assertTrue(composerOpen())
    }

    @Test fun aKeyboardThatStaysOpensTheComposerInTime() {
        screen(question = true)
        keyboard(300)
        compose()
        frames((KEYBOARD_GONE_MS / 16 - 5).toInt())
        assertFalse(composerOpen())
        frames(10)
        assertTrue(composerOpen())
    }

    /** It opens as it would at that moment: with the question gone, its field takes the keyboard. */
    @Test fun aQuestionThatEndsDuringTheWaitLeavesTheFieldFocused() {
        screen(question = true)
        keyboard(300)
        compose()
        frames(2)
        screen(question = false)
        keyboard(0)
        frames(60)
        assertTrue(composerOpen())
        compose.onNode(hasSetTextAction() and SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)).assertExists()
    }

    @Test fun aLongPressOpensOnceTheKeyboardIsDownWithWhatWasPressed() {
        screen(question = false, link = "https://pressed.example/")
        keyboard(300)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { terminal().listener!!.onLongPress(2, 1) }
        frames(5)
        assertEquals(0, compose.onAllNodesWithText("Copy line").fetchSemanticsNodes().size)
        assertFalse(terminal().inputEnabled)
        screen(question = false, link = "https://other.example/")
        keyboard(0)
        frames(60)
        compose.onNodeWithText("https://pressed.example/").assertExists()
        compose.onNodeWithText("Copy link").performClick()
        frames(60)
        val clip = (app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip!!.getItemAt(0).text
        assertEquals("https://pressed.example/", clip.toString())
        assertTrue("the terminal's keyboard is back", keyboardUp())
    }

    @Test fun aTapOnALinkWaitsTooWithItsLink() {
        screen(question = false, link = "https://pressed.example/")
        keyboard(300)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { terminal().listener!!.onTap(2, 1) }
        frames(5)
        assertEquals(0, compose.onAllNodesWithText("Copy link").fetchSemanticsNodes().size)
        screen(question = false, link = "https://other.example/")
        keyboard(0)
        frames(60)
        compose.onNodeWithText("https://pressed.example/").assertExists()
    }

    /** A tap on a link opens its sheet without raising the keyboard first, which would then close under the sheet. */
    @Test fun aTapOnALinkLeavesADownKeyboardDown() {
        screen(question = false, link = "https://pressed.example/")
        keyboard(0)
        assertFalse(keyboardUp())
        tap(2, 1)
        frames(2)
        assertFalse("the tap didn't raise the keyboard", keyboardUp())
        compose.onNodeWithText("https://pressed.example/").assertExists()
        compose.onNodeWithText("Copy link").performClick()
        frames(60)
        assertFalse("nor did closing the sheet", keyboardUp())
    }

    @Test fun aTapBesideALinkRaisesTheKeyboardAsBefore() {
        screen(question = false, link = "https://pressed.example/")
        keyboard(0)
        tap(30, 5)
        frames(2)
        assertTrue(keyboardUp())
        assertEquals(0, compose.onAllNodesWithText("Copy link").fetchSemanticsNodes().size)
    }

    /** A finger lifted at once on the cell [column], [row] of the terminal. */
    private fun tap(column: Int, row: Int) = compose.runOnUiThread {
        val view = terminal()
        val (x, y) = (0 until view.height step 4).asSequence().flatMap { y -> (0 until view.width step 4).asSequence().map { it to y } }
            .first { (x, y) -> view.cellAt(x + 0.5f, y + 0.5f) == column to row }
        val t = android.os.SystemClock.uptimeMillis()
        view.onTouchEvent(android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x + 2f, y + 2f, 0))
        view.onTouchEvent(android.view.MotionEvent.obtain(t, t + 40, android.view.MotionEvent.ACTION_UP, x + 2f, y + 2f, 0))
    }
}
