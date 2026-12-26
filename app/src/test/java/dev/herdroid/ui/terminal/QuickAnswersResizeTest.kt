package dev.herdroid.ui.terminal

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.herdroid.WoolooMobileApp
import dev.herdroid.connection.ConnectionDeps
import dev.herdroid.connection.ConnectionManager
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.data.HostProfile
import dev.herdroid.demo.DemoChannel
import dev.herdroid.herdr.AgentInfo
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.PaneInfo
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.herdr.TabInfo
import dev.herdroid.herdr.WorkspaceInfo
import dev.herdroid.herdr.herdrJson
import dev.herdroid.herdr.string
import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import dev.herdroid.terminal.TerminalView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The quick answers over the whole terminal screen, against a pane that folds its options when it
 * gets fewer rows, as Claude Code does: their bar must never change the size the pane is given.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp")
class QuickAnswersResizeTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @get:Rule val touches = TouchesArriveAtOnce()

    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp
    private val shell = FoldingShell()
    private lateinit var connection: HerdrConnection
    private var height by mutableStateOf(851.dp)
    private var width by mutableStateOf(393.dp)
    private var fontScale by mutableStateOf(1f)

    @After fun tearDown() { if (::connection.isInitialized) connection.shutdown() }

    private fun <T> field(owner: Any, name: String): T {
        @Suppress("UNCHECKED_CAST")
        return owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner) as T
    }

    private fun snapshot(status: AgentStatus) = SessionSnapshot(
        workspaces = listOf(WorkspaceInfo("w1", 1, "api", activeTabId = "t1")),
        tabs = listOf(TabInfo("t1", "w1", 1)),
        panes = listOf("p1", "p2").map { PaneInfo(it, it, "w1", "t1", agent = "claude", agentStatus = status) },
        agents = listOf(
            AgentInfo("p1", "p1", "w1", "t1", status, agent = "claude", name = "reviewer"),
            AgentInfo("p2", "p2", "w1", "t1", AgentStatus.IDLE, agent = "claude", name = "builder"),
        ),
    )

    private fun status(status: AgentStatus) {
        field<MutableStateFlow<SessionSnapshot?>>(connection, "_snapshot").value = snapshot(status)
        settle()
    }

    /** The real screen over a connection whose transport is [shell]. */
    private fun show(prompt: Prompt?) {
        shell.prompt = prompt
        val profile = HostProfile(label = "Fake", hostname = "fake", demo = true)
        connection = HerdrConnection(profile, field<ConnectionDeps>(app.connections, "deps"))
        val transport = Class.forName(HerdrConnection::class.java.name + "\$ActiveTransport")
            .declaredConstructors.first { it.parameterCount == 2 }.apply { isAccessible = true }.newInstance(shell, profile)
        HerdrConnection::class.java.getDeclaredField("transport").apply { isAccessible = true }.set(connection, transport)
        field<MutableStateFlow<SessionSnapshot?>>(connection, "_snapshot").value = snapshot(AgentStatus.BLOCKED)
        field<MutableStateFlow<ConnectionStatus>>(connection, "_status").value = ConnectionStatus.Connected
        field<MutableStateFlow<Map<String, HerdrConnection>>>(app.connections as ConnectionManager, "_connections").value =
            mapOf(profile.id to connection)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                Box(Modifier.requiredWidth(width).height(height)) {
                    TerminalScreen(profile.id, "p1", {}, {}, { _, _ -> }, {})
                }
            }
        }
        settle()
    }

    /**
     * Runs the main thread's timers for [ms]. What the pane drew before it, or because of it, is on the
     * screen's model by then, however long its own threads take.
     */
    private fun settle(ms: Long = 1_500, each: () -> Unit = {}) {
        await { frameArrived() }
        run(ms, each)
        if (!frameArrived()) { await { frameArrived() }; run(100, each) }
    }

    /** Waits in real time, which the screen's clocks don't see. */
    private fun await(done: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000
        while (!done() && System.nanoTime() < deadline) Thread.sleep(2)
    }

    private fun frameArrived(): Boolean {
        val model = findTerminal()?.model ?: return true
        val drawn = shell.drawn
        return drawn.isEmpty() || synchronized(model.lock) {
            val grid = model.emulator
            grid.cols to grid.rows == sizes.last() &&
                (0 until grid.rows).all { grid.rowText(it).trimEnd() == drawn.getOrElse(it) { "" }.take(grid.cols).trimEnd() }
        }
    }

    private fun assertSent(vararg input: String) {
        await { shell.input.size >= input.size }
        assertEquals(input.toList(), shell.input.toList())
    }

    private fun run(ms: Long, each: () -> Unit) {
        var left = ms
        while (left > 0) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            compose.mainClock.advanceTimeBy(50)
            Thread.sleep(4)
            compose.waitForIdle()
            each()
            left -= 50
        }
    }

    private fun texts(): List<String> = compose.onAllNodes(answerNode, useUnmergedTree = false).fetchSemanticsNodes()
        .map { node -> node.config[SemanticsProperties.Text].map { it.text }.filter { it != "❯" }.joinToString(" ") }

    // What a tap on it does tells an answer from everything else on the screen.
    private val answerNode = SemanticsMatcher("a quick answer") { node ->
        node.config.getOrNull(SemanticsActions.OnClick)?.label?.startsWith("Answer ") == true
    }

    private fun terminal(): TerminalView = findTerminal()!!

    private fun findTerminal(): TerminalView? {
        fun find(view: View): TerminalView? = view as? TerminalView
            ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
        return find(compose.activity.window.decorView)
    }

    private val sizes get() = shell.sizes.toList()

    /** Nothing resized, and every answer of [prompt] stayed, for as long as the loop took to show. */
    private fun assertSteady(prompt: Prompt) {
        val before = sizes.size
        val expected = prompt.labels.mapIndexed { i, label -> "${i + 1} $label" }
        val seen = LinkedHashSet<List<String>>()
        settle(3_000) { seen += texts() }
        assertEquals("resizes ${sizes.drop(before)}", 0, sizes.size - before)
        assertEquals(setOf(expected), seen)
    }

    @Test fun aLongQuestionNeverResizesThePane() {
        show(LongQuestion)
        assertEquals("resizes after opening: $sizes", 1, sizes.size)
        assertSteady(LongQuestion)
    }

    @Test fun aPermissionPromptSettlesWithTheKeyboardOpen() {
        show(BashPrompt)
        height = 480.dp
        settle()
        assertEquals("the keyboard resizes once: $sizes", 2, sizes.size)
        assertSteady(BashPrompt)
        height = 851.dp
        settle()
        assertEquals("and once back: $sizes", 3, sizes.size)
        assertEquals(sizes.first(), sizes.last())
        assertSteady(BashPrompt)
    }

    @Test fun answersComeAndGoWithThePromptWithoutResizing() {
        show(null)
        status(AgentStatus.WORKING)
        val opened = sizes.size
        assertEquals(emptyList<String>(), texts())
        shell.prompt = BashPrompt
        status(AgentStatus.BLOCKED)
        assertSteady(BashPrompt)
        shell.prompt = LongQuestion
        settle()
        assertSteady(LongQuestion)
        // Dismissed with Esc: nothing of the old question stays, nor numbers that wouldn't say what they answer.
        shell.prompt = null
        settle()
        assertEquals(emptyList<String>(), texts())
        assertEquals(0, covered)
        status(AgentStatus.WORKING)
        assertEquals(emptyList<String>(), texts())
        assertEquals("$sizes", opened, sizes.size)
    }

    @Test fun aFoldedQuestionHasNoButtonsAndNeverResizesThePane() {
        show(LongQuestion)
        assertEquals(LongQuestion.labels.size, texts().size)
        // Over the keyboard only its first answer fits.
        height = 480.dp
        settle()
        assertTrue(shell.drawn.any { "4 more" in it })
        val before = sizes.size
        val seen = LinkedHashSet<List<String>>()
        settle(3_000) { seen += texts() }
        assertEquals(setOf(emptyList<String>()), seen)
        assertEquals(0, covered)
        height = 851.dp
        settle()
        assertEquals(LongQuestion.labels.size, texts().size)
        assertEquals("$sizes", before + 1, sizes.size)
        assertSteady(LongQuestion)
    }

    @Test fun aDragOnAFoldedListDoesNotReachItAndOneElsewhereScrolls() {
        // As Claude Code 2.1.357 draws it in 14 rows: there the wheel moves the selection.
        val folded = Prompt(listOf("❯ which one?", "", "─".repeat(40), "  Ask · Split", "", "  How should this be done?",
            "  ❯ 1. Three", "       a", "  ↓ 2. One", "       b", "  +2 more options", "  ↑/↓ to navigate · enter to select"),
            emptyList(), above = 0, footer = emptyList())
        show(folded)
        fun yOf(text: String) = (0 until terminal().height).first { rowAt(it.toFloat()) == drawnRow(text) } + 3f
        touch(yOf("1. Three"), yOf("     b"))
        touch(yOf("     b"), yOf("1. Three"))
        assertEquals(0, sent("terminal.scroll").size)
        touch(yOf("Ask · Split"), yOf("which one?"))
        await { sent("terminal.scroll").isNotEmpty() }
        assertTrue(sent("terminal.scroll").isNotEmpty())
    }

    @Test fun aDragOnAFoldedPermissionDoesNotReachIt() {
        show(Prompt(listOf(" touch made", "╌".repeat(40), " Do you want to proceed?", " ❯ 1. Yes", "   2. Yes, and allow access",
            "      to /home/tester", " ↓ 3. Yes, and switch to auto mode", "      from now on", " ↑ 3 more lines"), emptyList(), above = 0, footer = emptyList()))
        fun yOf(text: String) = (0 until terminal().height).first { rowAt(it.toFloat()) == drawnRow(text) } + 3f
        touch(yOf("from now on"), yOf("1. Yes"))
        assertEquals(0, sent("terminal.scroll").size)
        touch(yOf("Do you want"), yOf("touch made"))
        await { sent("terminal.scroll").isNotEmpty() }
        assertTrue(sent("terminal.scroll").isNotEmpty())
    }

    @Test fun aDragOnAWholePromptStillScrolls() {
        show(BashPrompt)
        val y = (0 until terminal().height).first { rowAt(it.toFloat()) == drawnRow("4. No") } + 3f
        touch(y, y - 60f)
        await { sent("terminal.scroll").isNotEmpty() }
        assertTrue(sent("terminal.scroll").isNotEmpty())
    }

    @Test fun aHalfDrawnFrameNeitherBlinksTheAnswersNorSendsOne() {
        show(BashPrompt)
        val before = sizes.size
        val answers = texts()
        val bar = covered
        shell.prompt = null
        settle(100) { assertEquals(answers, texts()); assertEquals(bar, covered) }
        // The screen no longer offers it.
        compose.onNodeWithText("No").performClick()
        shell.prompt = BashPrompt
        settle(1_000) { assertEquals(answers, texts()); assertEquals(bar, covered) }
        assertEquals(emptyList<String>(), shell.input.toList())
        assertEquals(before, sizes.size)
        compose.onNodeWithText("No").performClick()
        settle(200)
        assertSent("4")
    }

    @Test fun answersGoWhenTheStreamCloses() {
        show(BashPrompt)
        assertEquals(4, texts().size)
        shell.close("pane exited")
        settle()
        assertEquals(emptyList<String>(), texts())
    }

    @Test fun answersGoWhenThePaneIsSwitched() {
        show(BashPrompt)
        assertEquals(4, texts().size)
        compose.onNodeWithText("builder").performClick()
        settle()
        assertEquals(emptyList<String>(), texts())
    }

    @Test fun answersGoWhenWatching() {
        show(BashPrompt)
        assertEquals(4, texts().size)
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Pane actions"))).performClick()
        settle(300)
        compose.onNodeWithText("Watch only").performClick()
        settle()
        assertEquals(emptyList<String>(), texts())
        assertTrue(terminal().panWide)
    }

    @Test fun answeringStillSendsTheDigit() {
        show(BashPrompt)
        compose.onNodeWithText("No").performClick()
        settle(200)
        assertSent("4")
    }

    /** Core takes a typed digit for a draft and holds the next message: the bar's answer goes as one, what is typed doesn't. */
    @Test fun aQuickAnswerGoesAsAnAnswerAndTypingDoesNot() {
        show(BashPrompt)
        val listener = terminal().listener!!
        val controller = listener.javaClass.declaredFields.first { it.type == TerminalController::class.java }
            .apply { isAccessible = true }.get(listener) as TerminalController
        val streamField = TerminalController::class.java.getDeclaredField("stream").apply { isAccessible = true }
        val real = streamField.get(controller) as dev.herdroid.herdr.TerminalStream
        val answers = CopyOnWriteArrayList<String>()
        val typed = CopyOnWriteArrayList<String>()
        streamField.set(controller, object : dev.herdroid.herdr.TerminalStream by real {
            override fun tryAnswer(text: String): Boolean { answers += text; return real.tryAnswer(text) }
            override fun input(text: String) { typed += text; real.input(text) }
            override fun tryInput(text: String): Boolean { typed += text; return real.tryInput(text) }
        })
        compose.onNodeWithText("No").performClick()
        settle(200)
        assertSent("4")
        assertEquals(listOf("4"), answers.toList())
        assertEquals(emptyList<String>(), typed.toList())
        terminal().sendRaw("x")
        assertEquals(listOf("4"), answers.toList())
        assertEquals(listOf("x"), typed.toList())
    }

    /** The bar's height, from the terminal's bottom edge up. */
    private val covered get() = terminal().coveredBottom

    private fun rowAt(y: Float) = terminal().cellAt(20f, y).second

    private fun touch(fromY: Float, toY: Float = fromY) {
        val view = terminal()
        val t = SystemClock.uptimeMillis()
        fun send(action: Int, y: Float, at: Long) = view.onTouchEvent(MotionEvent.obtain(t, t + at, action, 20f, y, 0))
        compose.runOnIdle {
            send(MotionEvent.ACTION_DOWN, fromY, 0)
            // Ends at rest: no fling.
            if (toY != fromY) for (i in 1..20) send(MotionEvent.ACTION_MOVE, fromY + (toY - fromY) * minOf(i, 10) / 10, i * 40L)
            send(MotionEvent.ACTION_UP, toY, if (toY != fromY) 840 else 20)
        }
        settle(200)
    }

    private fun sent(type: String) = shell.records.map { herdrJson.parseToJsonElement(it).jsonObject }.filter { it.string("type") == type }

    private fun drawnRow(text: String) = shell.drawn.indexOfFirst { text in it }

    /** The row drawn last above the answers. */
    private fun lastVisibleRow() = terminal().let { rowAt(it.height - covered - it.paddingBottom - 2f) }

    private fun assertVisible(text: String) {
        val row = drawnRow(text)
        assertTrue("'$text' on row $row, showing ${rowAt(6f)}..${lastVisibleRow()}", row >= 0 && row in rowAt(6f)..lastVisibleRow())
    }

    @Test fun aPromptThatDoesNotFitShowsWhatItAsksAndTapsLandOnTheRowDrawnThere() {
        show(BashPrompt)
        height = 480.dp
        settle()
        assertEquals("starts at its rule", drawnRow("────"), rowAt(6f))
        assertVisible("Bash command")
        assertVisible("touch made-by-agent")
        assertTrue("rows are hidden below", lastVisibleRow() < shell.drawn.lastIndex)
        val view = terminal()
        val y = (0 until view.height).first { rowAt(it.toFloat()) == drawnRow("touch made-by-agent") } + 3f
        touch(y)
        await { sent("terminal.mouse").isNotEmpty() }
        assertEquals(drawnRow("touch made-by-agent"), sent("terminal.mouse").first().getValue("row").jsonPrimitive.int)
    }

    @Test fun aRuleInTheCommandShowsTheLastRowsAndADragReachesWhatIsAboveIt() {
        show(Prompt(BashPrompt.header.flatMap { if ("touch" in it) listOf(" rm -rf y", "─".repeat(40), " ls") else listOf(it) }, BashPrompt.labels))
        height = 480.dp
        settle()
        assertEquals("all of it is on the pane", 4, texts().size)
        assertEquals("esc to cancel", shell.drawn.lastIndex, lastVisibleRow())
        assertTrue(rowAt(6f) > drawnRow("rm -rf y"))
        touch(10f, 70f)
        assertVisible("rm -rf y")
        assertEquals(0, sent("terminal.scroll").size)
    }

    @Test fun aLongQuestionShowsWhatItAsks() {
        show(LongQuestion)
        height = 700.dp
        settle()
        assertEquals(LongQuestion.labels.size, texts().size)
        assertVisible("How do you want me to split the work?")
        assertTrue(lastVisibleRow() < shell.drawn.lastIndex)
    }

    @Test fun aPromptWithoutAKnownStartShowsItsLastRows() {
        show(Prompt(BashPrompt.header.drop(1), BashPrompt.labels))
        height = 480.dp
        settle()
        assertEquals("esc to cancel", shell.drawn.lastIndex, lastVisibleRow())
    }

    @Test fun dragsReachBothEndsAndNeverScrollThePaneMeanwhile() {
        show(BashPrompt)
        height = 480.dp
        settle()
        val before = sizes.size
        val start = rowAt(6f)
        assertTrue(start > 0)
        touch(100f, 80f)
        assertTrue(rowAt(6f) > start)
        touch(200f, 0f)
        assertEquals("the last rows", shell.drawn.lastIndex, lastVisibleRow())
        touch(10f, 400f)
        assertEquals("the first row", 0, rowAt(6f))
        assertEquals(0, sent("terminal.scroll").size)
        touch(50f, 150f)
        await { sent("terminal.scroll").isNotEmpty() }
        assertTrue("the next drag scrolls the pane", sent("terminal.scroll").isNotEmpty())
        assertEquals("$sizes", before, sizes.size)
    }

    @Test fun aRedrawKeepsThePositionAndAnotherPromptStartsAtItsOwn() {
        show(BashPrompt)
        height = 480.dp
        settle()
        val start = rowAt(6f)
        shell.prompt = BashPrompt
        settle(200)
        assertEquals(start, rowAt(6f))
        touch(100f, 40f)
        val dragged = rowAt(6f)
        assertTrue(dragged > start)
        // Redrawn, also with a frame that caught it half done.
        shell.prompt = BashPrompt
        settle(200)
        assertEquals(dragged, rowAt(6f))
        shell.prompt = null
        settle(100)
        shell.prompt = BashPrompt
        settle(200)
        assertEquals(dragged, rowAt(6f))
        // The same answers to another command.
        shell.prompt = Prompt(BashPrompt.header.map { it.replace("touch", "rm") }, BashPrompt.labels)
        settle(200)
        assertEquals(start, rowAt(6f))
    }

    /** A phone on its side: 13 or 14 rows. */
    private fun landscape(to: Dp = 380.dp) {
        width = 800.dp
        height = to
        settle()
        assertTrue("${terminal().currentGrid()}", terminal().currentGrid().second in 13..14)
    }

    private fun assertOneRowReachingEveryAnswer(prompt: Prompt) {
        val size = sizes.size
        val tops = compose.onAllNodes(answerNode).fetchSemanticsNodes().map { it.positionInRoot.y }
        assertEquals(prompt.labels.size, tops.size)
        assertEquals("one row", 1, tops.toSet().size)
        assertTrue("${covered}px of ${terminal().height}", covered <= 54)
        prompt.labels.forEachIndexed { i, label ->
            shell.input.clear()
            compose.onNodeWithText(label).performScrollTo().assertIsDisplayed().performClick()
            settle(200)
            assertSent("${i + 1}")
            // Another question ends the hold after an answer.
            shell.prompt = Prompt(prompt.header, listOf("Red", "Blue"), above = prompt.above)
            settle(200)
            shell.prompt = prompt
            settle(NewQuestionMillis)
        }
        assertEquals("$sizes", size, sizes.size)
    }

    @Test
    @Config(qualifiers = "w800dp-h420dp-land")
    fun onItsSideTheCommandShowsAboveOneRowOfAnswers() {
        val prompt = Prompt(BashPrompt.header, LongLabels, above = 0)
        show(prompt)
        landscape()
        assertEquals(drawnRow("────"), rowAt(6f))
        assertVisible("touch made-by-agent")
        assertSteady(prompt)
        assertOneRowReachingEveryAnswer(prompt)
    }

    @Test
    @Config(qualifiers = "w800dp-h420dp-land")
    fun onItsSideTheCommandShowsWithThePromptsTopDropped() {
        // What Claude Code leaves of it in 13 rows.
        val dropped = Prompt(listOf(" Create a marker file", "", "╌".repeat(40), " touch made-by-agent && ls -la", "╌".repeat(40), "",
            " Do you want to proceed?"), LongLabels, above = 0, footer = listOf(" ↑ 2 more lines", " esc to cancel"))
        show(dropped)
        landscape()
        assertEquals(0, rowAt(6f))
        assertVisible("touch made-by-agent")
        assertSteady(dropped)
        assertOneRowReachingEveryAnswer(dropped)
    }

    private fun Prompt.asking(command: String) =
        Prompt(header.map { it.replace("touch made-by-agent", command) }, labels, description, above, footer)

    private fun onScreen(label: String) = compose.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.let { it.width > 0 && it.height > 0 }

    /** [prompt] redrawn, also half way: without its answers, then without its command. Never as long as [PerPrompt] waits. */
    private fun redraw(prompt: Prompt) {
        for (frame in listOf(null, prompt, prompt.asking(""), prompt)) { shell.prompt = frame; settle(100) }
        settle(400)
    }

    @Test
    @Config(qualifiers = "w800dp-h420dp-land")
    fun onItsSideAnotherCommandStartsAtItsFirstAnswer() {
        val prompt = Prompt(BashPrompt.header, LongLabels, above = 0)
        show(prompt)
        landscape()
        compose.onNodeWithText("No").performScrollTo()
        settle(100)
        assertFalse(onScreen("Yes"))
        redraw(prompt)
        assertFalse("the same prompt stays where it was", onScreen("Yes"))
        assertTrue(onScreen("No"))
        shell.prompt = prompt.asking("rm")
        settle(200)
        assertTrue(onScreen("Yes"))
    }

    @Test fun atLargeTextAnotherCommandStartsAtItsFirstAnswer() {
        fontScale = 2f
        val prompt = Prompt(BashPrompt.header, LongLabels)
        show(prompt)
        height = 480.dp
        settle()
        compose.onNodeWithText("No").performScrollTo()
        settle(100)
        assertFalse(onScreen("Yes"))
        redraw(prompt)
        assertFalse(onScreen("Yes"))
        shell.prompt = prompt.asking("rm")
        settle(200)
        assertTrue(onScreen("Yes"))
    }

    @Test
    @Config(qualifiers = "w800dp-h420dp-land")
    fun withItsTopDroppedAnotherCommandStartsAtTheFirstRow() {
        val prompt = Prompt(listOf(" Create a marker file", "", "╌".repeat(40), " touch made-by-agent && ls -la", "╌".repeat(40), "",
            " Do you want to proceed?"), LongLabels, above = 0, footer = listOf(" ↑ 2 more lines", " esc to cancel"))
        show(prompt)
        landscape()
        assertEquals(0, rowAt(6f))
        touch(150f, 20f)
        val dragged = rowAt(6f)
        assertTrue("$dragged", dragged > 0)
        redraw(prompt)
        assertEquals("the same prompt stays where it was", dragged, rowAt(6f))
        shell.prompt = prompt.asking("rm")
        settle(200)
        assertEquals(0, rowAt(6f))
    }

    @Test fun turningThePhoneAndBackResizesOncePerTurn() {
        show(BashPrompt)
        val upright = covered
        val before = sizes.size
        landscape()
        assertTrue(covered < upright)
        width = 393.dp
        height = 851.dp
        settle()
        assertEquals("stacked again", upright, covered)
        assertEquals("$sizes", before + 2, sizes.size)
        assertSteady(BashPrompt)
    }

    @Test fun uprightTheAnswersStayStacked() {
        show(BashPrompt)
        // What they took before the single row existed.
        assertEquals(196, covered)
    }

    @Test fun inATallTerminalManyAnswersTakeTwoThirdsAndAreAllReachable() {
        val many = Prompt(BashPrompt.header.takeLast(1), List(8) { "Answer number ${it + 1} that is too long to share a row" })
        show(many)
        height = 480.dp
        settle()
        assertTrue("${terminal().currentGrid()}", terminal().currentGrid().second >= 18)
        val share = covered / terminal().height.toFloat()
        assertTrue("$share", share in 0.6f..0.67f)
        many.labels.forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
    }

    @Test fun atLargeTextEveryAnswerAndTheCommandShowTogether() {
        fontScale = 2f
        show(Prompt(BashPrompt.header, LongLabels))
        // The answers just fit in two thirds of it.
        height = 600.dp
        settle()
        assertVisible("touch made-by-agent")
        val shown = compose.onAllNodes(answerNode).fetchSemanticsNodes().map { it.boundsInRoot.height }
        assertEquals(4, shown.size)
        assertTrue("one is cut: $shown", shown.all { it >= 48f })
    }

    @Test
    @Config(qualifiers = "w800dp-h420dp-land")
    fun onItsSideAtLargeTextTheAnswersAreStillOneRow() {
        fontScale = 2f
        // Few enough for the pane not to fold them away.
        val short = Prompt(listOf(" Do you want to proceed?"), BashPrompt.labels.drop(1), above = 0)
        show(short)
        width = 800.dp
        height = 400.dp
        settle()
        val before = sizes.size
        val answers = compose.onAllNodes(answerNode).fetchSemanticsNodes()
        assertEquals("${terminal().currentGrid()}", short.labels.size, answers.size)
        assertEquals(1, answers.map { it.positionInRoot.y }.toSet().size)
        short.labels.forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
        assertEquals(before, sizes.size)
    }

    @Test fun atLargeTextTheAnswersLeavePartOfTheTerminalAndScroll() {
        fontScale = 2f
        show(BashPrompt)
        height = 560.dp
        settle()
        val view = terminal()
        val share = covered / view.height.toFloat()
        assertTrue("the answers are capped at two thirds: $share", share in 0.6f..0.67f)
        assertVisible("touch made-by-agent")
        assertSteady(BashPrompt)
        compose.onNodeWithText("No").performScrollTo().performClick()
        settle(200)
        assertSent("4")
    }

    /** A finger down on [on], up once the pane has drawn each of [frames]. What went out, and nothing moved the pane. */
    private fun press(on: String, vararg frames: Prompt?): List<String> {
        val before = sizes.size
        val at = compose.onNodeWithText(on).performScrollTo().fetchSemanticsNode().boundsInRoot.center
        compose.onRoot().performTouchInput { down(at) }
        for (frame in frames) { shell.prompt = frame; settle(100) }
        compose.onRoot().performTouchInput { up() }
        settle(200)
        assertEquals("$sizes", before, sizes.size)
        return shell.input.toList()
    }

    private val deleting = Prompt(BashPrompt.header.map { it.replace("touch", "wc") },
        listOf("Cancel", "Keep it all for now, please", "Ask me again in a while later", "Delete everything"))

    @Test fun aPressThatEndsOnAnotherPromptSendsNothing() {
        show(BashPrompt)
        assertEquals(emptyList<String>(), press("No", deleting))
        assertEquals("4 Delete everything", texts().last())
        shell.prompt = BashPrompt; settle()
        assertEquals("the same answers to another command", emptyList<String>(), press("No", BashPrompt.asking("wc")))
        shell.prompt = BashPrompt; settle()
        assertEquals("after a gap", emptyList<String>(), press("No", null, deleting))
        // The button itself still works.
        settle(NewQuestionMillis)
        compose.onNodeWithText("Delete everything").performClick()
        settle(200)
        assertSent("4")
    }

    @Test
    @Config(qualifiers = "w800dp-h420dp-land")
    fun onItsSideAPressThatEndsOnAnotherPromptSendsNothing() {
        show(Prompt(BashPrompt.header, BashPrompt.labels, above = 0))
        landscape()
        assertEquals(emptyList<String>(), press("No", Prompt(deleting.header, deleting.labels, above = 0)))
        assertEquals("4 Delete everything", texts().last())
    }

    @Test fun aPressOverRedrawsOfTheSamePromptAnswersIt() {
        show(BashPrompt)
        val bar = covered
        assertEquals(listOf("4"), press("No", BashPrompt, BashPrompt).also { assertEquals(bar, covered) })
    }

    @Test fun aPressOverAHalfDrawnFrameSendsNothingAndTheNextTapAnswers() {
        show(BashPrompt)
        assertEquals("it could be another prompt", emptyList<String>(), press("No", null, BashPrompt))
        compose.onNodeWithText("No").performClick()
        assertSent("4")
    }

    /** What Claude Code leaves of a long command's prompt in 13 rows: another that ends alike looks the same. */
    private val dropped = Prompt(listOf(" echo step 6", " echo step 7", " echo step 8", " echo step 9", "╌".repeat(40), "", " Do you want to proceed?"), LongLabels, above = 0,
        footer = listOf(" ↑ 12 more lines", " esc to cancel"))

    /** [prompt] answered elsewhere, and one that looks the same: Claude's screen between them is up for some 10 ms. */
    private fun replaceWithATwin(prompt: Prompt) {
        shell.prompt = Prompt(listOf("✽ Hashing…", "─".repeat(40), "❯\u00a0", "─".repeat(40)), emptyList(), footer = listOf("  ⏸ manual mode on"))
        shell.prompt = prompt
        settle(200)
    }

    private fun down(on: String) = compose.onNodeWithText(on).performScrollTo().fetchSemanticsNode().boundsInRoot.center
        .let { compose.onRoot().performTouchInput { down(it) } }

    private fun up() { compose.onRoot().performTouchInput { up() }; settle(200) }

    private fun assertAPressDoesNotAnswerATwin(prompt: Prompt) {
        for (label in listOf("Yes", "No")) {
            down(label)
            replaceWithATwin(prompt)
            up()
            assertEquals(label, emptyList<String>(), shell.input.toList())
            settle(NewQuestionMillis)
        }
        compose.onNodeWithText("Yes").performScrollTo().performClick()
        settle(200)
        assertSent("1")
    }

    @Test
    @Config(qualifiers = "w800dp-h420dp-land")
    fun onItsSideAPressDoesNotAnswerThePromptThatLooksTheSame() {
        show(dropped)
        landscape()
        assertAPressDoesNotAnswerATwin(dropped)
    }

    @Test fun atLargeTextAPressDoesNotAnswerThePromptThatLooksTheSame() {
        fontScale = 2f
        show(dropped)
        assertAPressDoesNotAnswerATwin(dropped)
    }

    @Test fun aPressDoesNotOutliveTheStream() {
        show(BashPrompt)
        val opens = shell.opens
        down("No")
        shell.drop()
        // The answers too: the grid keeps the old stream's screen, so only they tell that the new one drew its own.
        await { run(50) {}; shell.opens > opens && texts().size == 4 }
        assertEquals("the same prompt is back", 4, texts().size)
        up()
        assertEquals(emptyList<String>(), shell.input.toList())
        compose.onNodeWithText("No").performClick()
        assertSent("4")
    }

    @Test fun aPressDoesNotOutliveTheAgentsStatus() {
        // The frame between the prompts was missed, but not that the agent went on.
        show(BashPrompt)
        val blocked = snapshot(AgentStatus.BLOCKED)
        val current = field<MutableStateFlow<SessionSnapshot?>>(connection, "_snapshot")
        down("No")
        current.value = blocked.copy(agents = blocked.agents.map { it.copy(stateChangeSeq = it.stateChangeSeq + 2) })
        settle(100)
        up()
        compose.onNodeWithText("No").performClick()
        settle(100)
        assertEquals("and what it asks now is new", emptyList<String>(), shell.input.toList())
        settle(NewQuestionMillis)
        compose.onNodeWithText("No").performClick()
        assertSent("4")
    }

    @Test fun quickTapsAnswerOnlyTheQuestionThatWasThere() {
        show(BashPrompt)
        val at = compose.onNodeWithText("No").fetchSemanticsNode().boundsInRoot.center
        fun tap() { compose.onRoot().performTouchInput { down(at); up() }; settle(100) }
        tap()
        assertSent("4")
        shell.prompt = deleting
        settle(100)
        assertEquals("4 Delete everything", texts().last())
        repeat(3) { tap() }
        assertEquals("on the next question", listOf("4"), shell.input.toList())
        settle(NewQuestionMillis)
        tap()
        assertSent("4", "4")
    }

    @Test fun theComposersAnswersIgnoreTapsAsItOpens() {
        show(BashPrompt)
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Compose prompt"))).performClick()
        compose.onNodeWithText("4 No").performClick()
        settle(100)
        assertEquals("read in the terminal, not here", emptyList<String>(), shell.input.toList())
        settle(NewQuestionMillis)
        compose.onNodeWithText("4 No").performClick()
        assertSent("4")
        // Another one that comes up behind it.
        settle(100)
        shell.prompt = deleting
        settle(100)
        compose.onNodeWithText("4 Delete everything").performClick()
        settle(NewQuestionMillis)
        assertEquals(listOf("4"), shell.input.toList())
        compose.onNodeWithText("4 Delete everything").performClick()
        assertSent("4", "4")
    }

    @Test fun aGapInTheDrawingDoesNotMakeAQuestionNew() {
        show(BashPrompt)
        // Longer than its answers stay without it.
        shell.prompt = null
        settle(400)
        assertEquals(emptyList<String>(), texts())
        shell.prompt = BashPrompt
        settle(100)
        compose.onNodeWithText("No").performClick()
        assertSent("4")
    }

    @Test fun turningThePhoneDoesNotMakeAQuestionNew() {
        show(BashPrompt)
        val texts = texts()
        width = 420.dp
        height = 700.dp
        run(100) {}
        assertEquals(texts, texts())
        compose.onNodeWithText("No").performScrollTo().performClick()
        assertSent("4")
    }

    @Test
    @Config(qualifiers = "w800dp-h420dp-land")
    fun aPromptThatLooksTheSameStartsAtItsFirstAnswerAndRow() {
        show(dropped)
        landscape()
        compose.onNodeWithText("No").performScrollTo()
        touch(150f, 20f)
        val dragged = rowAt(6f)
        assertTrue("$dragged", dragged > 0)
        redraw(dropped)
        assertEquals("the same prompt stays where it was", dragged, rowAt(6f))
        assertFalse(onScreen("Yes"))
        replaceWithATwin(dropped)
        assertEquals(0, rowAt(6f))
        assertTrue(onScreen("Yes"))
    }

    // ---- A selection holding the screen -----------------------------------------------------

    private fun select(text: String) {
        compose.runOnIdle { terminal().selectWordAt(2, drawnRow(text)) }
        compose.waitForIdle()
    }

    private fun endSelection() {
        compose.runOnIdle { terminal().clearSelection() }
        compose.waitForIdle()
    }

    @Test fun aSelectionHidesTheAnswersMovingNothingAndTheyWaitWhenBack() {
        show(BashPrompt)
        height = 480.dp
        settle()
        val bar = covered
        val top = rowAt(6f)
        select("touch made")
        settle(200)
        assertEquals(emptyList<String>(), texts())
        compose.onNodeWithText("Copy").assertExists()
        assertEquals("the held screen stays where it was", top, rowAt(6f))
        endSelection()
        assertEquals(4, texts().size)
        assertEquals(bar, covered)
        assertEquals(top, rowAt(6f))
        // The same question, but back in view: a tap at once doesn't count.
        compose.onNodeWithText("No").performClick()
        compose.waitForIdle()
        assertEquals(emptyList<String>(), shell.input.toList())
        compose.readQuestion()
        compose.onNodeWithText("No").performClick()
        settle(200)
        assertSent("4")
    }

    @Test fun aQuestionThatCameWhileHeldWaitsFromWhenItIsShown() {
        show(null)
        select("work on it 1")
        shell.prompt = BashPrompt
        settle()
        assertEquals("not over the held screen", emptyList<String>(), texts())
        endSelection()
        assertEquals(4, texts().size)
        compose.onNodeWithText("No").performClick()
        compose.waitForIdle()
        assertEquals(emptyList<String>(), shell.input.toList())
        compose.readQuestion()
        compose.onNodeWithText("No").performClick()
        settle(200)
        assertSent("4")
    }

    @Test fun keysForAPromptThatChangedUnderTheSelectionAreNotSent() {
        show(BashPrompt)
        select("touch made")
        shell.prompt = LongQuestion
        settle()
        compose.runOnIdle { terminal().sendText("1") }
        settle(200)
        compose.onNodeWithText("The prompt changed, so nothing was sent.").assertExists()
        assertEquals(emptyList<String>(), shell.input.toList())
        assertFalse(terminal().selecting)
    }

    @Test fun backEndsTheSelection() {
        show(BashPrompt)
        select("touch made")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertFalse(terminal().selecting)
        compose.onNodeWithText("Copy").assertDoesNotExist()
    }

    private fun selectionInput() = shell.records.filter { "terminal.input" in it || "terminal.mouse" in it || "terminal.scroll" in it }

    private fun assertNothingSentFor(what: String) {
        assertEquals(what, emptyList<String>(), shell.input.toList())
        compose.onNodeWithText("The prompt changed, so nothing was sent.").assertExists()
        assertFalse(terminal().selecting)
    }

    @Test fun enterIsNotSentWhenTheFocusMovedUnderTheSelection() {
        show(BashPrompt)
        select("touch made")
        shell.prompt = Prompt(BashPrompt.header, BashPrompt.labels, focus = 1)
        settle()
        compose.runOnIdle { terminal().sendSpecial(dev.herdroid.terminal.SpecialKey.ENTER) }
        settle(200)
        assertNothingSentFor("held, 1 had the focus; live, 2 has it")
    }

    @Test fun theNoticeComesBackWhileTypingIsStillDroppedAfterItWent() {
        show(BashPrompt)
        select("touch made")
        shell.prompt = Prompt(BashPrompt.header, BashPrompt.labels, focus = 1)
        settle()
        val notice = "The prompt changed, so nothing was sent."
        var shown = 0
        var up = false
        // Typing on, never 500 ms apart, for longer than a notice stays.
        repeat(40) {
            compose.runOnIdle { terminal().sendText("x") }
            run(150) {
                val now = compose.onAllNodesWithText(notice).fetchSemanticsNodes().isNotEmpty()
                if (now && !up) shown++
                up = now
            }
        }
        assertEquals(emptyList<String>(), shell.input.toList())
        assertEquals("one notice, then another once it went", 2, shown)
    }

    /** Rows [from] to [to] of the screen it holds, selected whole. */
    private fun selectRows(from: Int, to: Int) {
        compose.runOnIdle { terminal().selectWordAt(2, from) }
        compose.runOnIdle {
            val view = terminal()
            val held = TerminalView::class.java.getDeclaredField("held").apply { isAccessible = true }.get(view) as dev.herdroid.terminal.TerminalEmulator
            TerminalView::class.java.getDeclaredField("selection").apply { isAccessible = true }
                .set(view, dev.herdroid.terminal.TerminalSelection.of(held, dev.herdroid.terminal.Cell(from, 0), dev.herdroid.terminal.Cell(to, held.cols - 1)))
        }
        compose.waitForIdle()
    }

    @Test fun nothingTypedReachesTheTerminalUnderTheHistoryView() {
        show(null)
        settle()
        select("work on it 1")
        compose.onNodeWithContentDescription("More copy options").performClick()
        settle(300)
        compose.onNodeWithText("Select from history").performClick()
        settle(300)
        compose.onNodeWithText("Select from history").assertExists()
        assertFalse("the view takes no input under it", terminal().inputEnabled)
        compose.onNodeWithText("Close").performClick()
        settle(300)
        assertTrue(terminal().inputEnabled)
    }

    @Test fun copyAsOneLineShowsAndCopiesTheTerminalsOwnWrapsAsTheyWere() {
        show(null)
        settle()
        val cols = sizes.last().first
        // Broken at the edge right after a space: by the look of it, a program's break, which drops the space.
        val line = "x".repeat(cols - 2) + "a b" + "c".repeat(5)
        shell.output = listOf(line.take(cols), line.drop(cols))
        settle()
        shell.read = (shell.drawn.take(drawnRow(line.take(cols))) + line).joinToString("\n")
        // The pane's text is read over the API bridge.
        HerdrConnection::class.java.getDeclaredField("api").apply { isAccessible = true }
            .set(connection, dev.herdroid.herdr.HerdrApi({ shell.exec("herdr remote-api-bridge") }, "default", null))
        selectRows(drawnRow(line.take(cols)), drawnRow(line.take(cols)) + 1)
        compose.onNodeWithContentDescription("More copy options").performClick()
        settle(1_200)
        compose.onNodeWithText(line).assertExists()
        compose.onNodeWithText("Copy as one line").performClick()
        settle(300)
        val clip = compose.activity.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertEquals(line, clip)
    }

    /** Four full rows, by the look of them one line run on: what Copy as one line shows of them. */
    private fun oneLinePreviewOfLongRows(read: Boolean): Pair<String, List<String>> {
        show(null)
        settle()
        val cols = sizes.last().first
        val line = (0 until 4 * cols).map { "abcdefghij"[it % 10] }.joinToString("").chunked(7).joinToString(" ").take(4 * cols)
        shell.output = line.chunked(cols)
        settle()
        if (read) {
            shell.read = (shell.drawn.take(drawnRow(line.take(cols))) + line).joinToString("\n")
            HerdrConnection::class.java.getDeclaredField("api").apply { isAccessible = true }
                .set(connection, dev.herdroid.herdr.HerdrApi({ shell.exec("herdr remote-api-bridge") }, "default", null))
        }
        selectRows(drawnRow(line.take(cols)), drawnRow(line.take(cols)) + 3)
        compose.onNodeWithContentDescription("More copy options").performClick()
        settle(1_200)
        val texts = compose.onAllNodes(hasText("abcdefg", substring = true)).fetchSemanticsNodes()
            .flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() } }.map { it.text }
        return line to texts
    }

    /** Rows that ended short of the edge, as an agent breaks a command itself: no read, and still a guess. */
    @Test fun aLongOneLineOfRowsThatEndedThemselvesShowsWhole() {
        show(null)
        settle()
        val rows = List(4) { "step-$it --flag value-$it && echo part-$it of the command" }
        shell.output = rows
        settle()
        selectRows(drawnRow(rows[0]), drawnRow(rows[3]))
        compose.onNodeWithContentDescription("More copy options").performClick()
        settle(1_200)
        val texts = compose.onAllNodes(hasText("step-0", substring = true)).fetchSemanticsNodes()
            .flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() } }.map { it.text }
        assertTrue(texts.toString(), texts.any { "step-0" in it && "step-3" in it && " … " !in it && it.length > 143 })
    }

    @Test fun aLongOneLineThatIsAGuessShowsWhole() {
        val (line, texts) = oneLinePreviewOfLongRows(read = false)
        assertTrue("${line.length}", line.length > 143)
        assertTrue(texts.toString(), texts.any { "abcdefg" in it && " … " !in it && it.length > 143 })
    }

    @Test fun aLongOneLineTheReadSettledShowsItsEnds() {
        val (line, texts) = oneLinePreviewOfLongRows(read = true)
        assertTrue(texts.toString(), line.take(70) + " … " + line.takeLast(70) in texts)
    }

    @Test fun aDigitIsNotSentWhenTheOptionsChangedUnderTheSamePrompt() {
        show(BashPrompt)
        select("touch made")
        shell.prompt = Prompt(BashPrompt.header, listOf("Yes", "No"))
        settle()
        compose.runOnIdle { terminal().sendText("2") }
        settle(200)
        assertNothingSentFor("held, 2 always allows; live, 2 is No")
    }

    @Test fun aDigitIsNotSentWhenThePromptWasAnsweredAndAskedAgain() {
        show(BashPrompt)
        select("touch made")
        shell.prompt = null
        settle()
        status(AgentStatus.WORKING)
        shell.prompt = BashPrompt
        status(AgentStatus.BLOCKED)
        compose.runOnIdle { terminal().sendText("1") }
        settle(200)
        assertNothingSentFor("the same prompt, asked again")
    }

    @Test fun withoutAPromptTypingAfterASelectionGoesWhileOutputStreams() {
        show(null)
        select("work on it 1")
        for (i in 1..6) { shell.output = List(i) { "streamed line $it" }; run(100) {} }
        settle(200)
        compose.runOnIdle { terminal().sendText("x") }
        settle(200)
        assertSent("x")
        assertFalse(terminal().selecting)
    }

    @Test fun aDoubleTapOnCopyDoesNotReachTheTerminal() {
        show(BashPrompt)
        select("touch made")
        settle(300)
        val root = compose.activity.window.decorView
        val copy = compose.onNodeWithText("Copy").fetchSemanticsNode().boundsInWindow
        val before = selectionInput().size
        fun tap() = compose.runOnUiThread {
            val t = android.os.SystemClock.uptimeMillis()
            root.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, copy.center.x, copy.center.y, 0))
            root.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t + 30, android.view.MotionEvent.ACTION_UP, copy.center.x, copy.center.y, 0))
        }
        tap()
        run(100) {}
        assertFalse(terminal().selecting)
        tap()
        run(500) {}
        val imm = compose.activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        assertEquals("no click, no keys", emptyList<String>(), selectionInput().drop(before))
        assertFalse("the keyboard", shadowOf(imm).isSoftInputVisible)
    }

    @Test fun theComposerOpeningEndsTheSelection() {
        show(BashPrompt)
        select("touch made")
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Compose prompt"))).performClick()
        compose.waitForIdle()
        assertFalse(terminal().selecting)
        compose.onNodeWithText("Copy").assertDoesNotExist()
    }

    @Test fun thePaneClosingEndsTheSelectionAndABriefDropKeepsIt() {
        show(BashPrompt)
        select("touch made")
        val opens = shell.opens
        shell.drop()
        await { run(50) {}; shell.opens > opens }
        settle()
        assertTrue("a brief drop keeps it", terminal().selecting)
        shell.close("pane exited")
        settle()
        compose.onNodeWithText("Copy").assertDoesNotExist()
    }

    /** Core behind the connection from now on, with the lines of each terminal.read it got. */
    private fun coreReads(): List<Int> {
        val asked = java.io.ByteArrayOutputStream()
        // A reply for each request on the channel, whichever it is.
        val reply = (1..10).joinToString("") { """{"jsonrpc":"2.0","id":$it,"result":{"text":"the screen","complete":true,"how":"screen"}}""" + "\n" }
        val core = object : RemoteShell {
            override val isConnected = true
            override fun close() = Unit
            override suspend fun exec(command: String) = object : CommandChannel {
                override val stdout = reply.byteInputStream()
                override val stderr = byteArrayOf().inputStream()
                override val stdin = asked
                override val isOpen = true
                override fun close() = Unit
            }
        }
        @Suppress("UNCHECKED_CAST")
        (HerdrConnection::class.java.getDeclaredField("_core").apply { isAccessible = true }.get(connection) as MutableStateFlow<dev.herdroid.herdr.CoreSession?>)
            .value = dev.herdroid.herdr.CoreSession(core, "mobile")
        return object : AbstractList<Int>() {
            fun all() = Regex(""""method":"terminal.read".*?"lines":(\d+)""").findAll(asked.toString()).map { it.groupValues[1].toInt() }.toList()
            override val size get() = all().size
            override fun get(index: Int) = all()[index]
        }
    }

    private fun copyRecentOutput() {
        select("work on it 1")
        compose.onNodeWithContentDescription("More copy options").performClick()
        settle(300)
        compose.onNodeWithText("Copy recent output (400 lines)").performClick()
        await { run(50) {}; compose.onAllNodesWithText("Copied", substring = true).fetchSemanticsNodes().isNotEmpty() }
        settle(300)
    }

    @Test fun recentOutputHasItsHistoryOnlyOnThePrimaryScreen() {
        show(null)
        settle()
        // Its first paint in, in real time.
        Thread.sleep(1_100)
        val reads = coreReads()
        copyRecentOutput()
        assertEquals(listOf(400), reads.toList())
        shell.alternate = true
        settle()
        copyRecentOutput()
        assertEquals("a full-screen program: its screen alone, not to scroll it", listOf(400, 0), reads.toList())
    }

    /** On a large attach, a full-screen program's switch can come in a later frame of the first paint. */
    @Test fun recentOutputRightAfterThePaneOpensHasNoHistory() {
        show(null)
        settle()
        // The first stream's paint long in: what counts is the new one's.
        Thread.sleep(1_100)
        val opens = shell.opens
        shell.drop()
        await { run(20) {}; shell.opens > opens && frameArrived() }
        // Only now: with Core there already, the pane would reopen through it.
        val reads = coreReads()
        copyRecentOutput()
        assertEquals("its first paint may not be all in", listOf(0), reads.toList())
        // In real time, which the pane's first paint is given.
        Thread.sleep(1_100)
        settle(200)
        copyRecentOutput()
        assertEquals(listOf(0, 400), reads.toList())
    }

    @Test fun recentOutputOfAPaneNotShownYetHasNoHistory() {
        show(null)
        settle()
        // Long enough that only its state tells it isn't shown.
        Thread.sleep(1_100)
        select("work on it 1")
        shell.stalled = true
        val opens = shell.opens
        shell.drop()
        await { run(50) {}; terminal().selecting && shell.opens == opens }
        settle(500)
        val reads = coreReads()
        compose.onNodeWithContentDescription("More copy options").performClick()
        settle(300)
        compose.onNodeWithText("Copy recent output (400 lines)").performClick()
        await { run(50) {}; reads.isNotEmpty() }
        settle(300)
        assertEquals("what the pane shows isn't known", listOf(0), reads.toList())
    }

    private fun boxes(vararg ticked: Int) = Prompt(listOf("─".repeat(40), " Which ones?"),
        listOf("Red", "Blue", "Green", "Type something").mapIndexed { i, label -> "[${if (i + 1 in ticked) "✔" else " "}] $label" },
        footer = listOf("      Submit", "", " esc to cancel"))

    /** The answers are gone while a selection holds the screen, and so is what watches their holds. */
    @Test fun aBoxTickedJustBeforeASelectionLeavesTheNextTickFree() {
        show(boxes())
        compose.onNodeWithText("Red").performClick()
        run(150) {}
        shell.prompt = boxes(1)
        run(150) {}
        select("Which ones?")
        compose.onNodeWithText("Copy").assertExists()
        run(300) {}
        compose.runOnIdle { terminal().clearSelection() }
        // Back in view, the answers wait as for a new question.
        settle(700)
        compose.onNodeWithText("Blue").performClick()
        settle(300)
        assertEquals(listOf("1", "2"), shell.input.toList())
        compose.onNodeWithText("The prompt changed, so nothing was sent.").assertDoesNotExist()
    }

    /** A tap on answers that changed, and input dropped in the same frame: one notice. */
    @Test fun aDropAndARefusedTapInTheSameFrameSayItOnce() {
        show(boxes())
        compose.mainClock.autoAdvance = false
        // The boxes change on screen; the answers still show them as they were.
        shell.prompt = boxes(2)
        await { frameArrived() && terminal().model.screenText().contains("[✔] Blue") }
        val submit = compose.onNodeWithText("Submit").fetchSemanticsNode()
        compose.runOnUiThread {
            submit.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action!!.invoke()
            terminal().listener!!.onInputDropped()
        }
        compose.mainClock.autoAdvance = true
        val notice = "The prompt changed, so nothing was sent."
        // Each one shown, even right after another.
        val shown = mutableSetOf<Int>()
        repeat(80) {
            run(150) { compose.onAllNodesWithText(notice).fetchSemanticsNodes().forEach { shown += it.id } }
        }
        assertEquals(emptyList<String>(), shell.input.toList())
        assertEquals(1, shown.size)
    }

    /** The sheet closed as its space did, for this terminal. */
    @Test fun boxesDroppedOnTheWayHereAreTold() {
        show(BashPrompt)
        compose.runOnUiThread { dev.herdroid.ui.session.PaneLines.of(connection).droppedTicks() }
        settle(300)
        compose.onAllNodes(hasText("Not all boxes were ticked: the sheet closed first.")).assertCountEquals(1)
    }

    /** The finger is down on Submit as another box gets ticked. */
    @Test fun aSubmitRefusedAsTheBoxesChangedSaysSo() {
        fun form(vararg ticked: Int) = Prompt(listOf("─".repeat(40), " Which ones?"),
            listOf("Red", "Blue", "Type something").mapIndexed { i, label -> "[${if (i + 1 in ticked) "✔" else " "}] $label" },
            footer = listOf("      Submit", "", " esc to cancel"))
        show(form(1))
        val notice = hasText("The prompt changed, so nothing was sent.")
        compose.onNodeWithText("Submit").performTouchInput { down(center) }
        shell.prompt = form(1, 2)
        settle(300)
        compose.onAllNodes(notice).assertCountEquals(0)
        compose.onNodeWithText("Submit").performTouchInput { up() }
        settle(300)
        compose.onAllNodes(notice).assertCountEquals(1)
        assertEquals(emptyList<String>(), shell.input.toList())
    }

    class Prompt(val header: List<String>, val labels: List<String>, val description: List<String> = emptyList(), val above: Int = 4,
        val footer: List<String> = listOf("", " esc to cancel"), val focus: Int = 0)

    private companion object {
        val BashPrompt = Prompt(
            listOf("─".repeat(40), " Bash command", " Create a marker file", "╌".repeat(40), " touch made-by-agent && ls -la",
                "╌".repeat(40), " Do you want to proceed?"),
            listOf("Yes", "Yes, and always allow access", "Yes, and switch to auto mode", "No"),
        )
        /** Too wide together for a phone on its side. */
        val LongLabels = listOf("Yes", "Yes, and allow access to /home/tester and touch /home/tester/made-by-agent commands",
            "Yes, and switch to auto mode · auto mode handles these prompts for you", "No")
        val LongQuestion = Prompt(
            listOf("─".repeat(40), " Split", "", " How do you want me to split the work?"),
            listOf("Three pull requests", "One with three commits", "Connection layer first", "Behind a flag", "Type something else"),
            List(5) { "     a description line that goes on" },
        )
    }

    /** A machine whose panes draw [prompt], folding the options that don't fit ("↓ 3 more"). */
    private class FoldingShell : RemoteShell {
        override val isConnected = true
        override fun close() = Unit
        val sizes = CopyOnWriteArrayList<Pair<Int, Int>>()
        val input = CopyOnWriteArrayList<String>()
        val records = CopyOnWriteArrayList<String>()
        private var channel: DemoChannel? = null
        private var size = 0 to 0
        @Volatile var drawn = emptyList<String>()
        @Volatile var opens = 0
        /** A full-screen program is up: its frames switch to the alternate screen. */
        @Volatile var alternate = false
            set(value) { field = value; draw() }
        /** Panes opened from now on draw nothing, as one still opening. */
        @Volatile var stalled = false
        /** Output under the work lines, as an agent streams it. */
        var output = emptyList<String>()
            set(value) { field = value; draw() }

        var prompt: Prompt? = null
            set(value) { field = value; draw() }

        /** What pane.read gives, if anything: the pane's unwrapped text. */
        @Volatile var read: String? = null

        override suspend fun exec(command: String): CommandChannel {
            val channel = DemoChannel()
            if ("remote-api-bridge" in command) {
                channel.onInput = { line ->
                    val text = read
                    val id = Regex(""""id":("[^"]*"|\d+)""").find(line)?.groupValues?.get(1)
                    if ("pane.read" in line && text != null && id != null) channel.send("""{"id":$id,"result":{"read":{"text":${JsonPrimitive(text)}}}}""")
                    channel.end()
                }
                return channel
            }
            val open = Regex("""terminal session (?:control|observe) .*--cols '?(\d+)'? --rows '?(\d+)""").find(command)
            if (open == null) return channel.also { it.end() }
            val pane = if ("p2" in command) "p2" else "p1"
            channel.onInput = { line -> record(line) }
            if (stalled) return channel
            synchronized(this) {
                this.channel = channel
                if (pane == "p2") prompt = null
                opens++
                resize(open.groupValues[1].toInt(), open.groupValues[2].toInt())
            }
            return channel
        }

        private fun record(line: String) {
            val record = herdrJson.parseToJsonElement(line).jsonObject
            records += line
            when (record.string("type")) {
                "terminal.resize" -> resize(record.getValue("cols").jsonPrimitive.int, record.getValue("rows").jsonPrimitive.int)
                "terminal.input" -> record.string("text")?.let { input += it }
            }
        }

        private fun resize(cols: Int, rows: Int) {
            sizes += cols to rows
            size = cols to rows
            draw()
        }

        /** The channel dies, as it does when the network does. */
        fun drop() { channel?.end() }

        fun close(reason: String) {
            channel?.send(buildJsonObject { put("type", "terminal.closed"); put("reason", reason) }.toString())
            channel?.end()
        }

        @Synchronized private fun draw() {
            val (cols, rows) = size
            val channel = channel ?: return
            val lines = ArrayList<String>()
            lines += List(prompt?.above ?: 4) { "> work on it $it" }
            lines += output
            prompt?.let { p ->
                val items = p.labels.mapIndexed { i, label ->
                    listOf((if (i == p.focus) " ❯ " else "   ") + "${i + 1}. $label") + p.description.takeIf { i < p.labels.lastIndex }.orEmpty()
                }
                lines += p.header
                val whole = lines.size + items.sumOf { it.size } + 2
                if (whole <= rows) items.forEach { lines += it } else {
                    var shown = 0
                    while (shown < items.size && lines.size + items[shown].size + 3 <= rows) lines += items[shown++]
                    lines += "   ↓ ${items.size - shown} more"
                }
                lines += p.footer
            }
            drawn = lines.take(rows)
            val screen = buildString {
                append(if (alternate) "\u001b[?1049h" else "\u001b[?1049l")
                append("\u001b[?25l\u001b[0m\u001b[2J")
                drawn.forEachIndexed { i, line -> append("\u001b[${i + 1};1H").append(line.take(cols)) }
            }
            channel.send(buildJsonObject {
                put("type", "terminal.frame"); put("width", cols); put("height", rows); put("full", true)
                put("bytes", Base64.getEncoder().encodeToString(screen.toByteArray()))
            }.toString())
        }
    }
}
