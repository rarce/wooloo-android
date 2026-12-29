package dev.herdroid.ui.terminal

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
 * A tap on a link opens its sheet and leaves the keyboard as it was: raised by the tap first, it came up under the
 * sheet, which then opened over a moving keyboard.
 *
 * Nor does a quick tap meant for the answers that were there: the next ones would type on the keyboard.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // the terminal's cells have their size
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class TerminalLinkTapTest {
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
    private fun screen(question: Boolean, link: String? = null) =
        screen(if (question) listOf("Yes", "Yes, and don't ask again", "No, and tell Claude what to do") else emptyList(), link)

    private fun screen(answers: List<String>, link: String? = null) {
        compose.runOnUiThread {
            val controller = field<TerminalController>(terminal().listener!!, "\$controller")
            val rule = text("─".repeat(60), Style.DIM)
            val rows = listOfNotNull(
                text(" pressed line"),
                link?.let { listOf(dev.herdroid.demo.Span("\u001b]8;;$it\u001b\\open me\u001b]8;;\u001b\\")) },
            ) + if (answers.isNotEmpty()) listOf(
                rule, text(" Bash", Style.BOLD), text("   npm run migrate"), text(" Do you want to proceed?"),
            ) + answers.mapIndexed { i, label -> text(if (i == 0) " ❯ 1. $label" else "   ${i + 1}. $label") } + listOf(rule) else listOf(text(" ❯ "))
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

    /** A tap on an image shows it large, without the keyboard; closed, the terminal is as it was. */
    @Test fun aTapOnAnImageShowsItLarge() {
        screen(question = false)
        keyboard(0)
        val png = java.io.ByteArrayOutputStream().also {
            android.graphics.Bitmap.createBitmap(40, 20, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val cell = "\udbfb\udeee"
        compose.runOnUiThread {
            val controller = field<TerminalController>(terminal().listener!!, "\$controller")
            val bytes = "\u001b_Ga=T,U=1,q=2,f=100,i=7,c=4,r=1;${java.util.Base64.getEncoder().encodeToString(png)}\u001b\\" +
                "\u001b[6;3H\u001b[38;5;7m$cell\u0305\u0305$cell$cell$cell\u001b[0m"
            controller.applyFrame(field(controller, "generation"), TerminalEvent.Frame(2, 60, 20, false, bytes.toByteArray()))
        }
        frames(1)
        tap(3, 5)
        val image = androidx.compose.ui.test.hasContentDescription("Terminal image, 40 by 20 pixels")
        for (i in 0 until 100) {
            frames(1)
            if (compose.onAllNodes(image).fetchSemanticsNodes().isNotEmpty()) break
            Thread.sleep(20) // decoded off the UI thread
        }
        compose.onNode(image).assertExists()
        assertFalse(keyboardUp())
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Close image")).performClick()
        frames(5)
        compose.onNode(image).assertDoesNotExist()
        tap(10, 5)
        frames(2)
        assertTrue("beside it, as before", keyboardUp())
        compose.onNode(image).assertDoesNotExist()
    }

    /** Over the history the question isn't in view, so its answers aren't offered until the live screen is back. */
    @Test fun theHistoryHidesTheAnswersUntilBackToLive() {
        screen(listOf("Yes", "No"))
        later(1_000)
        compose.onNodeWithText("Yes", useUnmergedTree = true).assertExists()
        fun history() = compose.runOnUiThread {
            TerminalView::class.java.getDeclaredField("historyWanted").apply { isAccessible = true }.setFloat(terminal(), 3f)
            val tall = dev.herdroid.terminal.TerminalEmulator(60, 40).apply { feed("old line") }
            field<TerminalController>(terminal().listener!!, "\$controller").onHistory!!(tall)
        }
        history()
        frames(2)
        assertTrue(terminal().showingHistory)
        compose.onNodeWithText("Yes", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Back to live").performClick()
        frames(2)
        assertFalse(terminal().showingHistory)
        compose.onNodeWithText("Yes", useUnmergedTree = true).assertExists()
        history()
        frames(2)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        frames(2)
        assertFalse("Back returns to the live screen first", terminal().showingHistory)
        compose.onNodeWithText("Back to live").assertDoesNotExist()
    }

    /** Tapping in history checks the history screen, never an image that only sits on the live screen. */
    @Test fun aTapInHistoryDoesNotOpenALiveImage() {
        screen(question = false)
        keyboard(0)
        val png = java.io.ByteArrayOutputStream().also {
            android.graphics.Bitmap.createBitmap(40, 20, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val cell = "\udbfb\udeee"
        var tapAt = 0 to 0
        compose.runOnUiThread {
            val view = terminal()
            val controller = field<TerminalController>(view.listener!!, "\$controller")
            val bytes = "\u001b_Ga=T,U=1,q=2,f=100,i=7,c=4,r=1;${java.util.Base64.getEncoder().encodeToString(png)}\u001b\\" +
                "\u001b[6;3H\u001b[38;5;7m$cell\u0305\u0305$cell$cell$cell\u001b[0m"
            controller.applyFrame(field(controller, "generation"), TerminalEvent.Frame(2, 60, 20, false, bytes.toByteArray()))
            tapAt = (0 until view.height step 4).asSequence().flatMap { y -> (0 until view.width step 4).asSequence().map { it to y } }
                .first { (x, y) -> view.cellAt(x + 0.5f, y + 0.5f) == 3 to 5 }
            TerminalView::class.java.getDeclaredField("historyWanted").apply { isAccessible = true }.setFloat(view, 3f)
            val tall = dev.herdroid.terminal.TerminalEmulator(60, 40).apply { feed("old line") }
            controller.onHistory!!(tall)
        }
        frames(2)
        assertTrue(terminal().showingHistory)
        compose.runOnUiThread {
            val view = terminal()
            val t = android.os.SystemClock.uptimeMillis()
            view.onTouchEvent(android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, tapAt.first + 2f, tapAt.second + 2f, 0))
            view.onTouchEvent(android.view.MotionEvent.obtain(t, t + 40, android.view.MotionEvent.ACTION_UP, tapAt.first + 2f, tapAt.second + 2f, 0))
        }
        frames(5)
        val image = androidx.compose.ui.test.hasContentDescription("Terminal image, 40 by 20 pixels")
        compose.onNode(image).assertDoesNotExist()
    }

    private val five = List(5) { "Do part ${it + 1} of the plan as it was written" }

    /** Both clocks: the taps', and the one that keeps the answers for a moment after a frame without them. */
    private fun later(ms: Long) = repeat((ms / 50).toInt()) {
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(50))
        compose.mainClock.advanceTimeBy(50)
        compose.waitForIdle()
    }

    private fun touch(action: Int, y: Float) = compose.runOnUiThread {
        val now = android.os.SystemClock.uptimeMillis()
        val root = compose.activity.window.decorView
        android.view.MotionEvent.obtain(now, now, action, root.width / 2f, y, 0).let {
            it.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            root.dispatchTouchEvent(it)
            it.recycle()
        }
    }

    /** A quick tap [y] pixels down the window. Whether it raised the keyboard, which is down again afterwards. */
    private fun raisesTheKeyboard(y: Float): Boolean {
        touch(android.view.MotionEvent.ACTION_DOWN, y)
        touch(android.view.MotionEvent.ACTION_UP, y)
        compose.waitForIdle()
        return keyboardUp().also { compose.runOnUiThread { terminal().hideKeyboard() } }
    }

    private fun middleOf(label: String) =
        compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().boundsInWindow.center.y

    @Test fun quickTapsGoOnWhereTheAnswersWere() {
        screen(five)
        later(5_000)
        val first = middleOf(five.first())
        val last = middleOf(five.last())
        screen(listOf("Yes", "No"))
        frames(2)
        assertEquals("the new answers are where the last one was", last, middleOf("Yes"), 20f)
        repeat(8) { assertFalse("tap $it after they shrank", raisesTheKeyboard(first)); later(150) }
        assertTrue("above them", raisesTheKeyboard(first - 250))
        later(5_000)
        assertTrue("after a pause", raisesTheKeyboard(first))

        later(5_000)
        screen(emptyList())
        later(PromptGapMillis)
        frames(2)
        compose.onNodeWithText("Yes", useUnmergedTree = true).assertDoesNotExist()
        repeat(8) { assertFalse("tap $it after the last ones went", raisesTheKeyboard(last)); later(150) }
        assertTrue("where only the first ones were", raisesTheKeyboard(first))
        later(5_000)
        assertTrue("after a pause", raisesTheKeyboard(last))
    }

    /** Too short to leave a wait of their own, they must not end the one before. */
    @Test fun tapsOnAnswersThatComeBackBrieflyKeepTheWait() {
        screen(five)
        later(5_000)
        val y = middleOf(five.last())
        fun tap(why: String) = assertFalse(why, raisesTheKeyboard(y))
        fun shown() = compose.onAllNodesWithText(five.last(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        screen(emptyList())
        repeat(6) { later(100); tap("tap $it as they go") }
        assertFalse(shown())
        // In a single frame, which the terminal then keeps for a moment.
        screen(five)
        frames(2)
        screen(emptyList())
        later(50)
        assertTrue(shown())
        tap("on them, back")
        // Now, or the taps' clock would be ahead by more than a moment.
        compose.mainClock.advanceTimeBy(PromptGapMillis)
        frames(2)
        assertFalse(shown())
        repeat(4) { later(300); assertFalse(shown()); tap("tap $it after they went again") }
    }

    /** Answers that come up with fewer than the ones long before cover nothing more. */
    @Test fun newAnswersDoNotHoldWhereOlderOnesWere() {
        screen(five)
        later(5_000)
        val first = middleOf(five.first())
        screen(emptyList())
        later(5_000)
        screen(listOf("Yes", "No"))
        frames(2)
        assertTrue(raisesTheKeyboard(first))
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
