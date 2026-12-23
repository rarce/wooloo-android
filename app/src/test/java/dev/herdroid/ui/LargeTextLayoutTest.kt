package dev.herdroid.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.herdroid.herdr.AgentInfo
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.ui.components.ComposerSheet
import dev.herdroid.ui.components.ListRowPosition
import dev.herdroid.ui.components.QuickReply
import dev.herdroid.ui.session.AgentRow
import dev.herdroid.ui.session.Meter
import dev.herdroid.ui.session.MiniMeter
import dev.herdroid.ui.session.StatsCard
import dev.herdroid.ui.terminal.QuickAnswers
import dev.herdroid.ui.terminal.composerAnswers
import dev.herdroid.ui.terminal.parsePromptOptions
import dev.herdroid.ui.terminal.PromptOption
import dev.herdroid.ui.terminal.PromptOptions
import dev.herdroid.ui.theme.MonoSmall
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A 412dp phone at font scale 1.0 and 2.0: the composer's and the terminal's answers, the host
 * meters and a blocked agent's reason all show whole, without sideways scrolling or broken words.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp", application = android.app.Application::class)
class LargeTextLayoutTest {
    @get:Rule val compose = createComposeRule()
    private val ScreenWidth = 412.dp

    // Claude Code's permission prompt, as the demo's blocked auth-refactor shows it.
    private val claudePrompt = parsePromptOptions(sequenceOf(
        "Do you want to proceed?",
        "❯ 1. Yes",
        "  2. Yes, and don't ask again for npm run commands in /src/api",
        "  3. No, and tell Claude what to do differently (esc)",
    ))
    private val labels = listOf("1 Yes", "2 Yes, and don't ask again for npm run commands in /src/api",
        "3 No, and tell Claude what to do differently (esc)")

    private fun scaled(fontScale: Float, content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            WoolooMobileTheme { content() }
        }
    }

    private fun SemanticsNodeInteraction.layout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single()
    }

    private fun SemanticsNodeInteraction.assertWholeAndOnScreen() {
        assertIsDisplayed()
        val layout = layout()
        // Not ellipsized and not out of lines. (Width overflow is left out: a softWrap label is
        // checked by height below, and native text reports sub-pixel width overflow on short words.)
        val cut = layout.multiParagraph.didExceedMaxLines || layout.didOverflowHeight ||
            (0 until layout.lineCount).any { layout.isLineEllipsized(it) }
        assertFalse("${layout.layoutInput.text} is cut short (${layout.lineCount} lines)", cut)
        val bounds = getBoundsInRoot()
        assertTrue("${layout.layoutInput.text} runs off screen", bounds.right <= ScreenWidth && bounds.left >= 0.dp)
    }

    private fun assertNoHorizontalScroll() {
        fun walk(node: androidx.compose.ui.semantics.SemanticsNode) {
            val range = node.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)
            assertTrue("Something scrolls sideways", range == null || range.maxValue() == 0f)
            node.children.forEach(::walk)
        }
        compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)
    }

    // F1: the composer.

    // The sheet is its own window, with the configuration's density: scale the font there.
    private fun composer(fontScale: Float) = run { RuntimeEnvironment.setFontScale(fontScale) }.let { compose.setContent { WoolooMobileTheme {
        ComposerSheet("Message auth-refactor", AgentStatus.BLOCKED, true, onDismiss = {}, onQuickReply = {},
            onSend = { _, _, _ -> Result.success(Unit) },
            answers = composerAnswers(PromptOptions(claudePrompt), claude = true))
    } } }

    private fun composerShowsEveryAnswerWhole(fontScale: Float) {
        composer(fontScale)
        // The scale reached the sheet: at 2.0 the long answer needs more than two lines.
        val long = compose.onNodeWithText(labels[1]).layout()
        assertTrue(if (fontScale > 1f) long.lineCount > 2 else long.lineCount <= 2)
        labels.forEach { compose.onNodeWithText(it).assertWholeAndOnScreen() }
        // The other keys are still offered, wrapped below.
        listOf("⏎ Enter", "Esc", "Ctrl‑C").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        assertNoHorizontalScroll()
    }

    @Test fun composerShowsEveryAnswerWholeAtNormalText() = composerShowsEveryAnswerWhole(1f)

    private fun composerPutsAnswersBeforeKeys(fontScale: Float) {
        composer(fontScale)
        val answers = labels.map { compose.onNodeWithText(it).getBoundsInRoot() }
        val heading = compose.onNodeWithText("Keys").assertIsDisplayed().getBoundsInRoot()
        val keys = listOf("⏎ Enter", "Esc", "⇧Tab").map { compose.onNodeWithText(it).getBoundsInRoot() }
        // The answers' group ends above the labelled keys: no key shares a line with them.
        assertTrue(answers.all { it.bottom <= heading.top })
        assertTrue(keys.all { it.top >= heading.bottom })
    }

    @Test fun composerPutsAnswersBeforeKeysAtNormalText() = composerPutsAnswersBeforeKeys(1f)
    @Test fun composerPutsAnswersBeforeKeysAtDoubleText() = composerPutsAnswersBeforeKeys(2f)

    @Test fun composerTitleIsPinnedAboveWhatScrolls() {
        composer(2f)
        val title = compose.onNodeWithText("Message auth-refactor").assertIsDisplayed().fetchSemanticsNode()
        var node = title.parent
        while (node != null) {
            assertTrue("The title scrolls away", node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) == null)
            node = node.parent
        }
        // The answers do sit in the scrolling part.
        var answer = compose.onNodeWithText(labels[0]).fetchSemanticsNode().parent
        var scrolls = false
        while (answer != null) { if (answer.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null) scrolls = true; answer = answer.parent }
        assertTrue(scrolls)
    }
    @Test fun composerShowsEveryAnswerWholeAtDoubleText() = composerShowsEveryAnswerWhole(2f)

    // F3: the terminal's answer bar.

    private fun quickAnswersWhole(fontScale: Float) {
        val keys = mutableListOf<String>()
        scaled(fontScale) { Column(Modifier.fillMaxWidth()) { QuickAnswers(claudePrompt) { keys += it; true } } }
        claudePrompt.forEach { option ->
            compose.onNodeWithText(option.label, useUnmergedTree = true).assertWholeAndOnScreen()
        }
        assertNoHorizontalScroll()
        compose.onNodeWithText("3", useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText("❯", useUnmergedTree = true).fetchSemanticsNodes().let {
            assertEquals("Only the prompt's own selection is marked", 1, it.size)
        }
    }

    @Test fun terminalAnswersShowWholeAtNormalText() = quickAnswersWhole(1f)
    @Test fun terminalAnswersShowWholeAtDoubleText() = quickAnswersWhole(2f)

    @Test fun aWrappedAnswerKeepsItsNumberOnItsFirstLine() {
        val prompt = parsePromptOptions(sequenceOf(
            "  1. Yes",
            "❯ 2. Yes, and don't ask again for npm run commands in /src/api",
        ))
        scaled(2f) { Column(Modifier.fillMaxWidth()) { QuickAnswers(prompt) { true } } }
        val label = compose.onNodeWithText(prompt[1].label, useUnmergedTree = true).getBoundsInRoot()
        val number = compose.onNodeWithText("2", useUnmergedTree = true).getBoundsInRoot()
        val marker = compose.onNodeWithText("❯", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("label should wrap at 2x: $label", (label.bottom - label.top) > (number.bottom - number.top) * 1.5f)
        // Number and marker sit on the label's first line, not halfway down it.
        assertEquals(label.top.value, number.top.value, 2f)
        assertEquals(label.top.value, marker.top.value, 2f)
    }

    @Test fun shortAnswersShareOneRowWithEqualWidths() {
        val prompt = parsePromptOptions(sequenceOf("❯ 1. Yes", "  2. No", "  3. Skip"))
        scaled(1f) { Column(Modifier.fillMaxWidth()) { QuickAnswers(prompt) { true } } }
        val bounds = prompt.map { compose.onNodeWithText(it.label, useUnmergedTree = true).getBoundsInRoot() }
        // Side by side on one line.
        assertEquals(1, bounds.map { it.top }.distinct().size)
        assertTrue(bounds.zipWithNext().all { (a, b) -> a.left < b.left })
    }

    @Test fun aStandingPermissionIsNeverCutShort() {
        val grant = "Yes, and allow /home/tester access and mkdir -p /home/tester/second-dir, cp /etc/hostname " +
            "/home/tester/second-dir/copy-232, and touch /home/tester/nothing-here commands"
        val prompt = listOf(PromptOption(1, "Yes", focused = true), PromptOption(2, grant), PromptOption(3, "No, and always", partial = true))
        scaled(2f) { Column(Modifier.fillMaxWidth()) { QuickAnswers(prompt) { true } } }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(grant, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        assertTrue("${layouts[0].lineCount}", layouts[0].lineCount > 4)
        assertFalse(layouts[0].hasVisualOverflow)
        // One that may go on says so.
        compose.onNodeWithText("No, and always …", useUnmergedTree = true).assertExists()
    }

    @Test fun theFallbackAnswersMarkNoneAsTheDefault() {
        scaled(1f) { Column(Modifier.fillMaxWidth()) { QuickAnswers { true } } }
        assertEquals(0, compose.onAllNodesWithText("❯", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun theComposerOffersTheTerminalsAnswersInTheSameOrder() {
        val composer = composerAnswers(PromptOptions(claudePrompt), claude = true).map { it.label }
        assertEquals(labels, composer)
        assertEquals(claudePrompt.map { "${it.number} ${it.label}" }, composer)
    }

    // F2: host meters. Labels never wrap: a one-letter label, which can't, gives the same height.

    private fun height(tag: String) = compose.onNodeWithTag(tag).getBoundsInRoot().let { (it.bottom - it.top).value }

    private fun meterLabelsNeverWrap(fontScale: Float) {
        val long = "123.4 GB / 456.7 GB in use on every one of the many volumes here"
        val labels = listOf("CPU", "MEM", "DISK", "GPU", "GPU2")
        scaled(fontScale) {
            Column {
                Box(Modifier.width(380.dp).testTag("C")) { Meter("C", 0.5, "1") }
                labels.forEach { Box(Modifier.width(380.dp).testTag(it)) { Meter(it, 0.5, long) } }
                Box(Modifier.width(120.dp).testTag("mini C")) { MiniMeter("C", 1.0, Modifier) }
                listOf("CPU", "MEM", "GPU").forEach { Box(Modifier.width(120.dp).testTag("mini $it")) { MiniMeter(it, 1.0, Modifier) } }
            }
        }
        labels.forEach { assertEquals("$it wrapped, or its value did", height("C"), height(it), 0.5f) }
        listOf("CPU", "MEM", "GPU").forEach { assertEquals("mini $it wrapped", height("mini C"), height("mini $it"), 0.5f) }
    }

    @Test fun meterLabelsNeverWrapAtNormalText() = meterLabelsNeverWrap(1f)
    @Test fun meterLabelsNeverWrapAtDoubleText() = meterLabelsNeverWrap(2f)

    @Test fun cardTitleIsWholeNextToTheUptimeAtDoubleText() {
        scaled(2f) {
            // As in the spaces list: inset by its 16dp margins, the uptime in the card's mono style.
            Box(Modifier.padding(horizontal = 16.dp)) {
                StatsCard("demo-machine", androidx.compose.ui.graphics.Color.Green to "ok", collapsed = false, onToggle = {},
                    what = "host details", trailing = { Text("up 3d 4h", style = MonoSmall) }) { Text("body") }
            }
        }
        compose.onNodeWithText("demo-machine", useUnmergedTree = true).assertWholeAndOnScreen()
        compose.onNodeWithText("up 3d 4h", useUnmergedTree = true).assertWholeAndOnScreen()
    }

    // F8: a blocked agent's reason in the space's list.

    private fun agentRow(agent: AgentInfo, fontScale: Float) = scaled(fontScale) {
        AgentRow(agent, ListRowPosition(), canReply = true, onOpen = {}, onReply = {}, onLongClick = null)
    }

    @Test fun aBlockedAgentsReasonIsWholeAtDoubleText() {
        val agent = AgentInfo("p1", workspaceId = "w", tabId = "t", name = "auth-refactor",
            agentStatus = AgentStatus.BLOCKED, title = "Wants to run: npm run migrate")
        agentRow(agent, 2f)
        val reason = compose.onNodeWithText("Wants to run: npm run migrate", useUnmergedTree = true)
        reason.assertWholeAndOnScreen()
        assertTrue(reason.layout().lineCount in 2..3)
    }

    @Test fun atDefaultTextABlockedAgentsRowStaysCompact() {
        // One line, as every other state: blocked to done must not resize or move the list's rows.
        val agent = AgentInfo("p1", workspaceId = "w", tabId = "t", name = "auth-refactor",
            agentStatus = AgentStatus.BLOCKED, title = "Waiting to run the database migration and then the seed scripts")
        agentRow(agent, 1f)
        assertEquals(1, compose.onNodeWithText(agent.title!!, useUnmergedTree = true).layout().lineCount)
    }

    @Test fun otherAgentsKeepOneSubtitleLine() {
        val agent = AgentInfo("p1", workspaceId = "w", tabId = "t", name = "api",
            agentStatus = AgentStatus.WORKING, title = "Running the whole integration test suite against staging")
        agentRow(agent, 2f)
        assertEquals(1, compose.onNodeWithText(agent.title!!, useUnmergedTree = true).layout().lineCount)
    }
}
