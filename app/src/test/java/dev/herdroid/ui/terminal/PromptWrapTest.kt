package dev.herdroid.ui.terminal

import dev.herdroid.demo.DemoScreen
import dev.herdroid.demo.Line
import dev.herdroid.demo.Style
import dev.herdroid.demo.text
import dev.herdroid.terminal.TerminalModel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Labels wrapped to a narrow terminal (large text on a phone) are read whole, and text that only
 * sits under the items (descriptions, hints, footers, the Next row) stays out of them.
 */
class PromptWrapTest {
    /** The demo's permission prompt for Claude, laid out and wrapped as [dev.herdroid.demo.DemoHerdr] does. */
    private fun demoPrompt(cols: Int): PromptOptions {
        val rule = text("─".repeat(cols), Style.DIM)
        val footer: List<Line> = listOf(
            rule,
            text(" Bash", Style.BOLD),
            text("   npm run migrate -- --env staging"),
            text(" Do you want to proceed?"),
            text(" ❯ 1. Yes", Style.BLUE),
            text("   2. Yes, and don't ask again"),
            text("   3. No, and tell Claude what to do"),
            rule,
        )
        val rows = footer.flatMap { DemoScreen.wrap(it, cols) }
        val height = 30
        val screen = List(height - rows.size) { emptyList<dev.herdroid.demo.Span>() } + rows
        val model = TerminalModel()
        model.applyFrame(cols, height, true, DemoScreen(screen, 0, 0).ansi())
        return parsePrompt((0 until height).asSequence().map(model::rowText))
    }

    private val demoLabels = listOf("Yes", "Yes, and don't ask again", "No, and tell Claude what to do")

    @Test fun theDemoPromptIsReadWholeAtEveryWidth() {
        // 26 columns: a 412dp phone's terminal at font scale 2.0 ("2. Yes, and don't ask / again").
        for (cols in listOf(80, 40, 30, 26, 24, 20)) {
            val prompt = demoPrompt(cols)
            assertEquals("at $cols columns", demoLabels, prompt.options.map { it.label })
            assertEquals("at $cols columns", listOf(true, false, false), prompt.options.map { it.focused })
        }
    }

    @Test fun theNarrowDemoPromptReallyWraps() {
        // What the case above relies on: at 26 columns both long answers take two rows.
        assertEquals(2, DemoScreen.wrap(text("   2. Yes, and don't ask again"), 26).size)
        assertEquals(2, DemoScreen.wrap(text("   3. No, and tell Claude what to do"), 26).size)
    }

    @Test fun aWrappedLabelContinuesAtItsOwnColumnToo() {
        // Wrapped by the program (Ink), not the terminal: the rest lines up with the label.
        val rows = sequenceOf(
            "Do you want to make this edit to a very long file name?",
            "─".repeat(32),
            "❯ 1. Yes",
            "  2. Yes, allow all edits during",
            "     this session (shift+tab)",
            "  3. No, and tell Claude what to",
            "     do differently (esc)",
            "─".repeat(32),
        )
        assertEquals(listOf("Yes", "Yes, allow all edits during this session (shift+tab)",
            "No, and tell Claude what to do differently (esc)"), parsePromptOptions(rows).map { it.label })
    }

    @Test fun hintsAndFootersUnderShortItemsAreNotPartOfALabel() {
        val rows = sequenceOf(
            "─".repeat(40),
            "Do you want to proceed?",
            "❯ 1. Yes",
            "  2. No",
            "Esc to cancel · Tab to amend",
            "─".repeat(40),
        )
        assertEquals(listOf("Yes", "No"), parsePromptOptions(rows).map { it.label })
    }

    @Test fun descriptionsUnderItemsStayTheirOwnRows() {
        val rows = sequenceOf(
            "─".repeat(40),
            "Pick a color",
            "❯ 1. Red",
            "     Warm and loud",
            "  2. Blue",
            "     Calm",
            "─".repeat(40),
            "Enter to select · ↑/↓ to navigate · Esc to cancel",
        )
        assertEquals(listOf("Red", "Blue"), parsePromptOptions(rows).map { it.label })
    }

    @Test fun aFullRowFollowedByARuleOrABlankEndsTheLabel() {
        val rows = sequenceOf(
            "─".repeat(24),
            "❯ 1. Yes",
            "  2. Yes, and don't ask again",
            "",
            "Esc to cancel",
            "─".repeat(24),
        )
        assertEquals(listOf("Yes", "Yes, and don't ask again"), parsePromptOptions(rows).map { it.label })
    }
}
