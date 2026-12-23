package dev.herdroid.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An agent's prompt read from its pane's recent text (`pane.read`), instead of from a live terminal.
 * Only the question forms are captures. The Bash, edit, plan and Codex layouts are synthetic.
 */
class ScreenPromptTest {
    private val rule = "─".repeat(40)
    private val dashes = "╌".repeat(40)
    private val hints = listOf("", " Esc to cancel · Tab to amend")

    private fun options(question: String = "Do you want to proceed?") =
        listOf(" $question", " ❯ 1. Yes", "   2. No, and tell Claude what to do differently (esc)")

    /** Synthetic. */
    private fun bash(vararg command: String, below: List<String> = hints) =
        listOf(rule, " Bash command", "") + command.map { "   $it" } + "" + options() + below

    /** Synthetic. */
    private fun edit(vararg diff: String) =
        listOf(rule, " Edit file", " src/auth.ts", dashes) + diff + dashes +
            options("Do you want to make this edit to auth.ts?") + hints

    /** Synthetic. */
    private fun codex(command: String) = listOf(
        "  Would you like to run the following command?", "", "  $ $command", "", "  echo done", "",
        "› 1. Yes, proceed (y)", "  2. No, and tell Codex what to do differently (esc)", "",
        "  Press enter to confirm or esc to cancel",
    )

    private fun read(vararg blocks: List<String>, screenRows: Int = 50) =
        parseScreenPrompt(blocks.toList().flatten().joinToString("\n"), screenRows)

    @Test fun showsWhatThePromptIsAbout() {
        val prompt = read(listOf("● Running the migration", ""), bash("npm run migrate"))!!
        assertEquals(listOf("Bash command", "", "  npm run migrate", "", "Do you want to proceed?"), prompt.question.lines())
        assertEquals(listOf("Yes", "No, and tell Claude what to do differently (esc)"), prompt.prompt.options.map { it.label })
    }

    @Test fun claudesQuestionFormsReadAsOnTheTerminal() {
        val captures = listOf(
            "01-initial" to "Which fruits do you like?", "08-focus-next" to "Which fruits do you like?",
            "09-q2-after-next" to "Pick a color", "12-review" to "Review your answers",
            "20-single-initial" to "Which tools?", "22-single-focus-submit" to "Which tools?",
            "23-single-after-submit" to "Review your answers", "40-focus-chat" to "Which fruits do you like?",
            "51-digit2-on-type" to "Which fruits do you like?",
        )
        captures.forEach { (name, question) ->
            val rows = claudeMultiSelectScreen(name)
            val screen = parseScreenPrompt(rows.joinToString("\n"), rows.size)
            // Never the terminal's excerpt, which can be shortened: only the whole question.
            assertEquals(name, claudeMultiSelectFrame(name).copy(excerpt = emptyList()), screen?.prompt)
            assertTrue(name, screen!!.question.contains(question))
        }
    }

    @Test fun editsWithDifferentDiffsDiffer() {
        val first = read(edit(" 12 -const ttl = 60", " 12 +const ttl = 30"))!!
        val second = read(edit(" 12 -const ttl = 60", " 12 +const ttl = 0"))!!
        assertTrue(first.question.contains("+const ttl = 30"))
        assertTrue(first.question.startsWith("Edit file"))
        assertEquals(first.prompt, second.prompt)
        assertNotEquals(first, second)
    }

    @Test fun commandsThatOnlyDifferInTheirLastLineDiffer() {
        val shared = Array(45) { "echo $it" }
        val first = read(bash(*shared, "ls"), screenRows = 80)!!
        val second = read(bash(*shared, "rm -rf ~"), screenRows = 80)!!
        assertTrue(second.question.contains("rm -rf ~"))
        assertTrue(second.question.contains("echo 0\n"))
        assertNotEquals(first, second)
    }

    @Test fun aPromptTallerThanTheScreenIsUnrecognized() {
        val tall = bash(*Array(60) { "echo $it" })
        assertNull("its top isn't in what was read", read(tall.takeLast(50)))
        assertNull("its top is history, maybe another prompt's", read(tall))
        // The joined command is one row of text, but took more than the screen's 50.
        assertNull(read(bash("x".repeat(40 * 50))))
    }

    @Test fun anOldPromptsTopIsNotJoinedToTheCurrentOnesEnd() {
        // The current prompt's own top is missing.
        assertNull(read(bash("ls"), listOf("   echo more", "   rm -rf ~", ""), options(), hints))
        assertNull(read(bash("ls"), listOf("● Done", "   rm -rf ~", ""), options(), hints))
    }

    @Test fun promptsWithoutAKnownStartAreUnrecognized() {
        assertNull("Codex", read(codex("rm -rf a")))
        assertNull("Codex", read(codex("ls")))
        assertNull("a plan", read(listOf(rule, " Ready to code?", "   the plan", ""), options("Do you want to go ahead?"), hints))
        assertNull(read(options(), hints))
        assertNull("a question that isn't Claude's", read(listOf(rule, " Bash command", "   ls", ""), options("Sure?"), hints))
        assertNull("no command", read(listOf(rule, " Bash command", ""), options(), hints))
        assertNull(read(listOf("❯ 1. Yes", "  2. No")))
        assertNull(read(listOf(rule, "Pick one", "  2. Blue", "❯ 3. Red")))
        assertNull(read(listOf("Continue? (y/n)")))
        assertNull(parseScreenPrompt("", 50))
    }

    @Test fun aPromptThatHidesPartOfItselfIsUnrecognized() {
        for (cut in listOf("echo ok; rm -rf /ho…", "… +20 lines", "⋮", "... 20 more", "+20 lines hidden",
            "(output truncated)", "3 lines omitted", "ctrl+o to expand", "ctrl+r to see all",
            "+20 lines", "+1 line", "+1,200 more lines", "12 lines not shown", "ctrl+o\u00a0to expand", "+20\u00a0lines")) {
            assertNull(cut, read(bash("cat <<EOF", cut)))
        }
        // Accepted loss: a command that means its dots.
        assertNull(read(bash("go test ./...")))
        fun withOption(label: String) = read(listOf(rule, " Bash command", "   ls", " Do you want to proceed?",
            " ❯ 1. Yes", "   2. $label", "   3. No"), hints)
        assertNotNull(withOption("Yes, and don't ask again for ls"))
        assertNull(withOption("Yes, and don't ask again for rm -rf /ho…"))
    }

    @Test fun invisibleFormatCharactersAreUnrecognized() {
        for (character in listOf("\u202E", "\u200B", "\u2066")) {
            assertNull(read(bash("ls ${character}txt.sh")))
        }
        assertNotNull(read(bash("ls txt.sh")))
    }

    @Test fun anythingUnknownBelowTheOptionsIsUnrecognized() {
        val below = listOf(
            listOf("Overwrite the production database? (y/n)"),
            listOf("Delete branch?", "  Yes", "  No"),
            listOf("     Delete branch? (y/n)"),
            listOf("✶ Thinking…"),
            listOf("● Done"),
            listOf("  ⎿  Migrated 3 tables"),
            listOf(rule, "> ", rule),
            List(20) { "row $it" },
        )
        below.forEach { rows ->
            assertNull("$rows", read(bash("ls"), rows))
            assertNull("$rows", read(bash("ls", below = emptyList()), rows))
        }
        assertNull("still being drawn", read(bash("ls", below = emptyList())))
        // The rows of a hint wrapped at phone width are joined; other text isn't.
        assertTrue(read(bash("ls", below = listOf("", " Esc to cancel · Tab to", " amend"))) != null)
        assertNull(read(bash("ls", below = listOf("", " Esc to cancel · ctrl+g to edit in", " Zed Continue?"))))
    }

    @Test fun aNumberedMessageIsNotAPrompt() {
        assertNull(read(listOf("❯ 1. fix", "  2. commit", "Continue? (y/n)")))
        assertNull(read(listOf(rule, "❯ 1. fix", "  2. commit", rule)))
    }

    @Test fun theCurrentPromptWinsOverAnOldOne() {
        val prompt = read(bash("npm run migrate"), listOf("● Migrated", ""), bash("rm -rf dist"))!!
        assertTrue(prompt.question.contains("rm -rf dist"))
        assertTrue(!prompt.question.contains("migrate"))
    }

    @Test fun aLongOptionStaysOneLabel() {
        fun labels(vararg options: String) =
            read(listOf(rule, " Bash command", "   ls", " Do you want to proceed?"), options.toList(), hints)!!
                .prompt.options.map { it.label }
        // Wider than the 40-column screen: `recent_unwrapped` joined what the terminal wrapped.
        val long = "Yes, and don't ask again for npm run commands in /home/me/src/api"
        assertEquals(listOf("Yes", long, "No"), labels(" ❯ 1. Yes", "   2. $long", "   3. No"))
        // Wrapped by the program instead.
        assertEquals(listOf("Yes", "No, and tell Claude what to do differently (esc)"),
            labels(" ❯ 1. Yes", "   2. No, and tell Claude what to do", "      differently (esc)"))
    }

    @Test fun whatAnOptionDescribesIsShownAndCompared() {
        fun form(description: String) = read(listOf(rule, "←  ☐ Target  ✔ Submit  →", "", "Where to?", "",
            "❯ 1. Staging", "     $description", "  2. Nowhere", rule, "  3. Chat about this", "",
            "Enter to select · ↑/↓ to navigate · Esc to cancel"))!!
        assertTrue(form("Drops its tables first").question.contains("Drops its tables first"))
        assertNotEquals(form("Drops its tables first"), form("Keeps its tables"))
    }

    /**
     * Claude Code 2.1.357's own prompts at 13 widths: every permission is offered, whole. A question is when no
     * label wraps: read without colors, more of a label can't be told from the description under it.
     */
    @Test fun claudesPromptsAreOfferedWithTheirWholeLabels() {
        val offered = capturedScreens("claude-labels").mapNotNull { (name, rows) ->
            parseScreenPrompt(rows.joinToString("\n"), rows.size)?.let { name to it }
        }
        for ((name, screen) in offered) {
            // On a narrow screen Claude cuts paths inside a word, which reads as a space.
            val narrow = name.substringAfterLast('-').toInt() < 44
            fun text(label: String) = if (narrow) label.replace(" ", "") else label
            assertEquals(name, expectedLabels.getValue(name.substringBefore('-')).map(::text), screen.prompt.options.map { text(it.label) })
        }
        assertEquals(mapOf("chain" to 13, "touch" to 13, "npm" to 13, "ask" to 4, "multi" to 3),
            offered.groupingBy { it.first.substringBefore('-') }.eachCount())
    }

    @Test fun noneIsOfferedWhileOptionsAreHidden() {
        for ((name, rows) in capturedScreens("claude-scrolled")) {
            assertNull(name, parseScreenPrompt(rows.joinToString("\n"), rows.size))
        }
    }
}
