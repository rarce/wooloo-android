package dev.herdroid.ui.terminal

import org.junit.Assert.assertTrue
import androidx.compose.runtime.remember
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onRoot
import dev.herdroid.terminal.PromptAsks
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dev.herdroid.herdr.*
import dev.herdroid.terminal.TerminalModel
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalPresentationTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val touches = TouchesArriveAtOnce()

    @Test fun finalReviewButtonsSendTheNumberOfTheChosenOption() {
        val keys = mutableListOf<String>()
        val options = parsePromptOptions(sequenceOf(" ❯ 1. Submit answers", "   2. Cancel"))
        compose.setContent { WoolooMobileTheme { QuickAnswers(options) { keys.add(it) } } }
        compose.readQuestion()
        compose.onNodeWithText("3").assertDoesNotExist()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Submit answers").performClick()
        assertEquals(listOf("2", "1"), keys)
    }

    @Test fun watchingBarSaysWhoHasControlAndWhatTakingItDoes() {
        var moved by mutableStateOf(true)
        var taken = 0
        compose.setContent { WoolooMobileTheme { WatchingBar(moved, onTakeControl = { taken++ }) } }
        compose.onNodeWithText("Another screen took control").assertExists()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).assertExists()
        compose.onNodeWithText("Taking control resizes the pane to fit this phone.").assertExists()
        compose.onNodeWithText("Take control").performClick()
        moved = false
        compose.onNodeWithText("Watching only").assertExists()
        compose.runOnIdle { assertEquals(1, taken) }
    }

    @Test fun aZoomedPaneIsSizedToTheWholeTab() {
        val left = PaneLayoutPane("p1", focused = true, rect = PaneLayoutRect(0, 0, 100, 50))
        val right = PaneLayoutPane("p2", rect = PaneLayoutRect(100, 0, 100, 50))
        val tiled = PaneLayoutSnapshot("w", "t", zoomed = false, area = PaneLayoutRect(0, 0, 200, 50),
            focusedPaneId = "p1", panes = listOf(left, right))
        assertEquals(PaneLayoutRect(0, 0, 100, 50), paneRectIn(tiled, "p1"))
        val zoomed = tiled.copy(zoomed = true)
        assertEquals(PaneLayoutRect(0, 0, 200, 50), paneRectIn(zoomed, "p1"))
        assertEquals("other panes keep their rect", PaneLayoutRect(100, 0, 100, 50), paneRectIn(zoomed, "p2"))
        val noArea = zoomed.copy(area = PaneLayoutRect(0, 0, 0, 0))
        assertEquals("bounding box without an area", PaneLayoutRect(0, 0, 200, 50), paneRectIn(noArea, "p1"))
        assertNull(paneRectIn(zoomed, "p9"))
        assertNull(paneRectIn(null, "p1"))
    }

    @Test fun fitScreenIsOfferedOnlyForAWideScreen() {
        assertNull(fitScreenMenu(oversizeFrame = false, fitScreen = false))
        assertNull(fitScreenMenu(oversizeFrame = false, fitScreen = true))
        assertEquals(false, fitScreenMenu(oversizeFrame = true, fitScreen = false))
        assertEquals(true, fitScreenMenu(oversizeFrame = true, fitScreen = true))

        var fit by mutableStateOf<Boolean?>(null)
        var toggled = 0
        compose.setContent {
            WoolooMobileTheme {
                TerminalTopBar(
                    pane = PaneInfo("p", workspaceId = "w", tabId = "t"), snapshot = null,
                    agentName = null, agentStatus = null, agentLabel = null, onBack = {},
                    menu = true, onMenu = {}, readOnly = true, onToggleReadOnly = {},
                    onFont = {}, onCopy = {}, onZoom = {}, onSplit = {}, onRename = {},
                    onClosePane = {}, onReconnect = {}, fitScreen = fit, onFitScreen = { toggled++ },
                )
            }
        }
        compose.onNodeWithText("Fit to screen").assertDoesNotExist()
        fit = false
        compose.onNodeWithText("Fit to screen").performClick()
        fit = true
        compose.onNodeWithText("Actual size").assertExists()
        compose.runOnIdle { assertEquals(1, toggled) }
    }

    @Test fun everyParsedOptionGetsAButtonInView() {
        val keys = mutableListOf<String>()
        val options = parsePromptOptions(sequenceOf(
            "❯ 1. Postgres", "  2. MySQL", "  3. SQLite", "  4. DuckDB", "  5. Type something.", "  6. Submit",
        ))
        compose.setContent { WoolooMobileTheme { QuickAnswers(options) { keys.add(it) } } }
        compose.readQuestion()
        (1..6).forEach { compose.onNodeWithText(it.toString()).assertExists() }
        compose.onNodeWithText("6").assertIsDisplayed().performClick()
        compose.onNodeWithText("5").assertIsDisplayed().performClick()
        compose.onNodeWithText("1").assertIsDisplayed().assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Highlighted in the prompt"))
            .performClick()
        compose.onNodeWithText("2").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertIsNotSelected()
        assertEquals(listOf("6", "5", "1"), keys)
    }

    private fun headerKeepsMetricsToOneLine(fontScale: Float): String {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                WoolooMobileTheme {
                    Column(Modifier.fillMaxWidth()) {
                        Box(Modifier.testTag("header")) {
                            TerminalTopBar(
                                pane = PaneInfo("p", workspaceId = "w", tabId = "t", title = "Review fixture", cwd = "/tmp/review"),
                                snapshot = SessionSnapshot(workspaces = listOf(WorkspaceInfo("w", label = "Workspace")),
                                    tabs = listOf(TabInfo("t", "w", label = "Shell"))),
                                agentName = "Claude", agentStatus = AgentStatus.BLOCKED, agentLabel = "blocked", onBack = {},
                                menu = false, onMenu = {}, readOnly = false, onToggleReadOnly = {},
                                onFont = {}, onCopy = {}, onZoom = {}, onSplit = {}, onRename = {},
                                onClosePane = {}, onReconnect = {},
                                metrics = {
                                    PaneMetricsContent(
                                        HostStats(HostSample("fixture", memoryUsed = 50, memoryTotal = 100,
                                            gpus = listOf(GpuSample("gpu", utilization = 0.37))), 0.25),
                                        "Claude 5H 80% left",
                                    )
                                },
                            )
                        }
                        Box(Modifier.testTag("below").fillMaxWidth().height(10.dp))
                    }
                }
            }
        }
        if (System.getProperty("herdroid.screenshots") == "true") {
            compose.onRoot().captureRoboImage("build/screenshots/terminal-header-font${(fontScale * 100).toInt()}.png")
        }
        val header = compose.onNodeWithTag("header").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("Workspace › Shell › review").assertDoesNotExist()
        val title = compose.onNodeWithText("Workspace").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(compose.onNodeWithText("blocked").fetchSemanticsNode().boundsInRoot.top >= title.bottom)
        // One metrics line beside the title, never a row of its own: whatever fits, whole.
        val metrics = compose.onAllNodes(hasText("%", substring = true)).fetchSemanticsNodes()
        assertEquals(1, metrics.size)
        val node = metrics.single()
        val text = node.config[SemanticsProperties.Text].joinToString()
        val bounds = node.boundsInRoot
        assertTrue(text, bounds.top >= header.top && bounds.bottom <= header.bottom && bounds.right <= header.right)
        assertTrue(text, bounds.left > title.left)
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText(text)).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertEquals(text, 1, layout.lineCount)
        assertFalse(text, layout.isLineEllipsized(0))
        // Whole: the line's ink fits the node, nothing clipped.
        assertTrue(text, layout.getLineRight(0) - layout.getLineLeft(0) <= bounds.width + 1f)
        // The header is only as tall as its title, pill and buttons.
        assertEquals(header.bottom, compose.onNodeWithTag("below").fetchSemanticsNode().boundsInRoot.top, 0.5f)
        return text
    }

    @Test fun headerMetricsAreOneLineAtNormalText() {
        // The agent's remaining quota first, then what else fits.
        assertTrue(headerKeepsMetricsToOneLine(1f).contains("Claude 5H 80% left"))
    }

    @Test fun headerMetricsAreOneLineAtOneAndAHalfText() { headerKeepsMetricsToOneLine(1.5f) }

    @Test fun headerMetricsAreOneLineAtDoubleText() { headerKeepsMetricsToOneLine(2f) }

    @Test fun metricsKeepTheirOrderAndDropByPriority() {
        val stats = HostStats(HostSample("h", memoryUsed = 50, memoryTotal = 100, gpus = listOf(GpuSample("g", utilization = 0.37))), 0.25)
        val segments = metricSegments(stats, "Codex 5H 70% left")
        assertEquals("CPU 25% · RAM 50% · GPU 37% · Codex 5H 70% left", fitMetrics(segments) { true })
        assertEquals("Codex 5H 70% left", fitMetrics(segments) { it.length <= 20 })
        assertEquals("CPU 25% · Codex 5H 70% left", fitMetrics(segments) { it.length <= 30 })
        assertEquals(null, fitMetrics(segments) { false })
        // A quota that is only "off" goes before the host readings.
        val noGpu = HostStats(HostSample("h", memoryUsed = 50, memoryTotal = 100), 0.25)
        assertEquals("CPU 25% · RAM 50%", fitMetrics(metricSegments(noGpu, "Claude quota off")) { it.length <= 18 })
    }

    @Test fun onlyShortensSpaceNamesAtASeparator() {
        assertEquals("auth-refactor", paneSwitcherLabel("API / auth-refactor", "api"))
        assertEquals("main", paneSwitcherLabel("api-main", "api"))
        assertEquals("api", paneSwitcherLabel("api", "api"))
        assertEquals("api-", paneSwitcherLabel("api-", "api"))
        assertEquals("apiculture", paneSwitcherLabel("apiculture", "api"))
        assertEquals("server", paneSwitcherLabel("server", "api"))
    }

    @Test fun transcriptIsStableUntilRefreshAndHistoryFailureIsRetryable() {
        val model = TerminalModel().apply { applyFrame(80, 24, true, "first output".toByteArray()) }
        var calls = 0
        var dismissed = false
        compose.setContent {
            WoolooMobileTheme {
                TerminalTextDialog(model, loadHistory = {
                    calls++
                    if (calls == 1) Result.failure(Exception("Offline fixture")) else Result.success(dev.herdroid.connection.PaneText("older output", 400))
                }, onDismiss = { dismissed = true })
            }
        }
        compose.onNodeWithText("first output", substring = true).assertExists()
        compose.runOnIdle { model.applyFrame(80, 24, true, "refreshed fixture".toByteArray()) }
        compose.onNodeWithText("refreshed fixture", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Refresh screen").performClick()
        compose.onNodeWithText("refreshed fixture", substring = true).assertExists()
        compose.onNodeWithText("Read recent output (400 lines)").performClick()
        compose.onNodeWithText("Offline fixture").assertIsDisplayed()
        compose.onNodeWithText("refreshed fixture", substring = true).assertExists()
        compose.onNodeWithText("Read recent output (400 lines)").performClick()
        compose.onNodeWithText("older output").assertExists()
        compose.onNodeWithText("Close").performClick()
        compose.runOnIdle { assertTrue(dismissed) }
    }

    @Test fun coreModeTopBarHidesTuiOnlyLayoutMenuItems() {
        compose.setContent {
            WoolooMobileTheme {
                TerminalTopBar(
                    pane = PaneInfo("p", workspaceId = "w", tabId = "t"),
                    snapshot = null,
                    agentName = "lead",
                    agentStatus = AgentStatus.WORKING,
                    agentLabel = "working",
                    onBack = {},
                    menu = true,
                    onMenu = {},
                    readOnly = false,
                    onToggleReadOnly = {},
                    onFont = {},
                    onCopy = {},
                    onZoom = null,
                    onSplit = null,
                    onRename = null,
                    onClosePane = null,
                    onReconnect = {},
                )
            }
        }
        compose.onNodeWithText("Read terminal text").assertExists()
        compose.onNodeWithText("Copy screen").assertExists()
        compose.onNodeWithText("Watch only").assertExists()
        compose.onNodeWithText("Reconnect pane").assertExists()
        compose.onNodeWithText("Toggle zoom").assertDoesNotExist()
        compose.onNodeWithText("Split right").assertDoesNotExist()
        compose.onNodeWithText("Split down").assertDoesNotExist()
        compose.onNodeWithText("Rename pane").assertDoesNotExist()
        compose.onNodeWithText("Close pane").assertDoesNotExist()
    }

    @Test fun aTapOnAnAnswerTheScreenNoLongerOffersSendsNothing() {
        val keys = mutableListOf<String>()
        val shown = parsePrompt(sequenceOf("❯ 1. Yes", "  2. No"))
        var latest = parsePrompt(sequenceOf("❯ 1. Cancel", "  2. Delete everything"))
        compose.setContent { WoolooMobileTheme { QuickAnswers(shown.options, current = { latest }) { keys.add(it) } } }
        compose.readQuestion()
        compose.onNodeWithText("No").performClick()
        assertEquals(emptyList<String>(), keys)
        latest = shown
        compose.onNodeWithText("No").performClick()
        assertEquals(listOf("2"), keys)
    }

    /** A finger down on [text], up after [change]. */
    private fun press(text: String, change: () -> Unit) {
        val at = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.center
        compose.onRoot().performTouchInput { down(at) }
        compose.runOnIdle(change)
        compose.waitForIdle()
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
    }

    @Test fun aPressAnswersOnlyWhatItBeganOn() {
        val keys = mutableListOf<String>()
        var prompt by mutableStateOf(PromptOptions())
        var time = 0L
        compose.setContent {
            WoolooMobileTheme { QuickAnswers(prompt.options, prompt.advance, prompt.asks, prompt.appearance, lock = remember { AnswerLock { time } }) { keys.add(it) } }
        }
        fun pressed(on: String, from: PromptOptions, to: PromptOptions): List<String> {
            keys.clear()
            compose.runOnIdle { prompt = from }
            compose.runOnIdle { time += AdvancePendingMillis }
            press(on) { prompt = to }
            return keys.toList()
        }
        val whole = parsePrompt(sequenceOf("❯ 1. Yes", "  2. No"))
        val partial = whole.copy(options = whole.options.map { if (it.number == 2) it.copy(label = "N", partial = true) else it })
        assertEquals("the label went on", emptyList<String>(), pressed("N …", partial, whole))
        assertEquals("only its end is known now", emptyList<String>(), pressed("No", whole, whole.copy(options = whole.options.map { it.copy(partial = true) })))
        assertEquals("the focus moved", listOf("2"), pressed("No", whole, whole.copy(options = whole.options.map { it.copy(focused = it.number == 2) })))
        val form = parsePrompt(sequenceOf("❯ 1. [ ] Apple", "  2. [ ] Pear", "     Next"))
        val checked = form.copy(options = form.options.map { it.copy(checked = true) })
        assertEquals("other answers checked", emptyList<String>(), pressed("Next", form, checked))
        assertEquals("another question", emptyList<String>(), pressed("Next", form, form.copy(asks = PromptAsks("another"))))
        assertEquals("a box checked meanwhile", emptyList<String>(), pressed("Pear", form, checked))
        assertEquals("the same question again", emptyList<String>(), pressed("Next", form, form.copy(appearance = 1)))
        assertEquals("the same prompt again", emptyList<String>(), pressed("No", whole, whole.copy(appearance = 1)))
        assertEquals(1, pressed("Next", form, form.copy()).size)
    }

    @Test fun anAnswerIsHeldUntilTheLocksOwnClockSaysSo() {
        // Slower than the timers: the first one is early.
        val lock = AnswerLock { compose.mainClock.currentTime / 2 }
        val keys = mutableListOf<String>()
        val yesNo = parsePromptOptions(sequenceOf("❯ 1. Yes", "  2. No"))
        compose.setContent { WoolooMobileTheme { QuickAnswers(yesNo, claude = true, lock = lock) { keys.add(it) } } }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(2 * NewQuestionMillis)
        compose.onNodeWithText("No").performClick()
        // The timer starts with the held buttons.
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(AdvancePendingMillis + 100)
        assertTrue(lock.held)
        compose.mainClock.advanceTimeBy(2 * AdvancePendingMillis)
        compose.waitForIdle()
        assertTrue(lock.holds.isEmpty())
        compose.onNodeWithText("No").performClick()
        assertEquals(listOf("2", "2"), keys)
    }
}
