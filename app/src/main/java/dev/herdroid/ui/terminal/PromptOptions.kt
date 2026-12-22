package dev.herdroid.ui.terminal

import androidx.compose.runtime.Immutable
import dev.herdroid.terminal.KeyEncoder
import dev.herdroid.terminal.SpecialKey

/**
 * One numbered choice of the agent's active prompt; [number] is the key that selects it. [checked]
 * is the state of a multi-select checkbox item ("[ ]", "[✔]"), and null for an ordinary item.
 */
@Immutable
data class PromptOption(val number: Int, val label: String, val focused: Boolean = false, val checked: Boolean? = null)

/**
 * Claude Code's unnumbered "Next" or "Submit" row right under a multi-select question's checkboxes:
 * no digit reaches it, only moving the focus onto it and pressing Enter.
 */
@Immutable
data class AdvanceRow(val label: String, val focused: Boolean = false)

/** The active prompt: its numbered [options] and, for a multi-select question, its [advance] row. */
@Immutable
data class PromptOptions(val options: List<PromptOption> = emptyList(), val advance: AdvanceRow? = null) {
    /**
     * What activates [advance] from the current focus: Enter when it has the focus, otherwise the
     * arrows that move the focus onto it first (one step per item: checkbox items above it, items
     * such as "Chat about this" below it). Null without an advance row.
     */
    val advanceInput: String? get() {
        val row = advance ?: return null
        val enter = KeyEncoder.special(SpecialKey.ENTER)
        if (row.focused) return enter
        val last = options.lastOrNull { it.checked != null }?.number ?: return null
        val focused = options.firstOrNull { it.focused }?.number ?: return null
        val (key, steps) = if (focused <= last) SpecialKey.DOWN to last - focused + 1 else SpecialKey.UP to focused - last
        return KeyEncoder.special(key).repeat(steps) + enter
    }

    /**
     * What sends digit [number]. In a [claude] multi-select question the last checkbox item is a
     * free-text field ("Type something"): with the focus there a digit is typed into it, so the focus
     * moves up out of it first (Up keeps the typed text; the digit then toggles or answers as usual).
     * Elsewhere, in single-select prompts and for other agents, just the digit.
     */
    fun digitInput(number: Int, claude: Boolean): String {
        val field = options.lastOrNull { it.checked != null }
        return if (claude && field?.focused == true) KeyEncoder.special(SpecialKey.UP) + number else number.toString()
    }

    /**
     * Which question this is, regardless of focus and checked states: its labels and advance row. A
     * focus moving onto Next keeps it; the next question, the review menu or another prompt changes it.
     */
    val question: Any get() = options.map { it.label } to advance?.label
}

/** Shown for a blocked agent whose prompt couldn't be read from the screen. */
internal val FallbackAnswers = listOf(PromptOption(1, "", focused = true), PromptOption(2, ""), PromptOption(3, ""))

// "❯ 1. Yes", "  2) No": an optional focus marker, a single-key number and a label.
private val promptItem = Regex("""(?:([❯›>])\s*)?([1-9])[.)]\s+(\S.*?)""")
// Claude Code's multi-select items: "[ ] Option", "[✔] Option".
private val checkbox = Regex("""^\[([ ✔✓xX×])]\s+""")
// Its "Next"/"Submit" row under the checkboxes, focusable like an item but without a number.
private val advanceItem = Regex("""(?:([❯›>])\s*)?(Next|Submit)""")
private val submitLabel = Regex("""Submit (?:answers|responses)""", RegexOption.IGNORE_CASE)

/**
 * The most non-blank rows below a prompt's last item, not counting rows indented under it: Claude's
 * separator, "Chat about this" and a footer wrapped at phone width fit; a numbered list further up
 * is history.
 */
private const val MAX_ROWS_BELOW_PROMPT = 8

/** What a rule across the screen, or a box's top or bottom edge, is drawn with. */
private const val RULE_CHARS = "─━╌┄╭╮╰╯┌┐└┘"

/** A focus marker and its space ("❯ "): how far it can push an item's number right. */
private const val MARKER_WIDTH = 2

/**
 * The options of the active numbered prompt in [rows] (top to bottom): the last run of consecutive
 * items with exactly one focus marker, ending near the bottom of the screen. Runs start at 1, except
 * the first item on screen, whose prompt may have scrolled off the top. Lines between items
 * (descriptions, wrapped labels, numbered lines indented deeper than the run's items) are allowed;
 * box borders are ignored. A numbered list without a focus marker is ordinary output, and any
 * numbered list below a prompt means that prompt is no longer the active one.
 */
internal fun parsePromptOptions(rows: Sequence<String>): List<PromptOption> = parsePrompt(rows).options

/**
 * [parsePromptOptions] plus a multi-select question's [AdvanceRow]: the "Next"/"Submit" row right
 * after a checkbox item, which can hold the run's one focus marker instead of an item.
 */
internal fun parsePrompt(rows: Sequence<String>): PromptOptions = locatePrompt(rows).prompt

/** A prompt and where it sits: the rows of its first item and of its last item's end, or -1 without one. */
private class LocatedPrompt(val prompt: PromptOptions, val firstRow: Int = -1, val lastRow: Int = -1)

/** [unwrapped]: the terminal's own line wraps are already joined, so a row can be wider than the screen. */
private fun locatePrompt(rows: Sequence<String>, unwrapped: Boolean = false): LocatedPrompt {
    val raw = rows.toList()
    val lines = raw.map(::unboxed)
    // The screen's width, from the rules Claude draws across it (and the demo too). Without one the
    // width is unknown and no label is joined. A row inside a box ends at its border.
    val columns = raw.filter { row -> row.isNotBlank() && row.trim().all { it in RULE_CHARS } }
        .maxOfOrNull { it.trimEnd().length }
    fun limit(row: Int): Int? {
        val text = raw[row].trimEnd()
        return if (text.endsWith("│")) text.length - 2 else columns
    }
    // Rows that continue the label above them, wrapped to the screen width: not prompt rows of their own.
    val joined = HashSet<Int>()
    // The run's last item's row or its last continuation, while a wrapped label can still continue.
    var wrapFrom = -1
    // Where a wrapped label's text continues: at the item's label or, for a checkbox, after "[ ] ".
    var textColumn = 0
    var last = PromptOptions()
    var lastRow = -1
    var lastStart = -1
    var lastIndent = 0
    var run = ArrayList<PromptOption>()
    var runAdvance: AdvanceRow? = null
    // Whether only rows under the run's last item (indented deeper, not blank) have passed since it.
    var underLastItem = false
    var runIndent = 0
    // Where the run's last item's text starts, after "N. " (its "[" for a checkbox).
    var labelColumn = 0
    var runEnd = -1
    var runStart = -1
    var runFromTop = false
    var seenItem = false
    fun close(broken: Boolean = false) {
        // An out-of-sequence item means the screen moved on from any earlier prompt.
        if (broken || run.size >= 2) {
            val focus = run.count { it.focused } + if (runAdvance?.focused == true) 1 else 0
            last = if (!broken && focus == 1) PromptOptions(run, runAdvance) else PromptOptions()
            lastRow = runEnd
            lastStart = runStart
            lastIndent = runIndent
        }
        run = ArrayList()
        runAdvance = null
    }
    fun start(option: PromptOption, indent: Int, fromTop: Boolean) {
        run = arrayListOf(option)
        runAdvance = null
        runIndent = indent
        runFromTop = fromTop
    }
    for ((row, body) in lines.withIndex()) {
        val trimmed = body.trimStart()
        val match = promptItem.matchEntire(trimmed)
        if (match == null && wrapFrom >= 0 && isWrapOf(lines[wrapFrom], limit(wrapFrom), body, setOf(0, labelColumn, textColumn), unwrapped)) {
            val item = run.last()
            run[run.lastIndex] = item.copy(label = item.label + " " + trimmed)
            joined += row
            wrapFrom = row
            continue
        }
        wrapFrom = -1
        if (match == null) {
            // Only under a checkbox item (past its wrapped label), and only once: elsewhere "Submit"
            // is ordinary text.
            val advance = advanceItem.matchEntire(trimmed)
            // Claude draws it exactly at the items' text column; wrapped text sits elsewhere.
            val column = advance?.let { body.length - trimmed.length + it.groups[2]!!.range.first }
            if (advance != null && column == labelColumn && underLastItem && runAdvance == null &&
                run.lastOrNull()?.checked != null
            ) {
                runAdvance = AdvanceRow(advance.groupValues[2], focused = advance.groupValues[1].isNotEmpty())
            } else if (trimmed.isEmpty() || body.length - trimmed.length <= runIndent) {
                underLastItem = false
            }
            continue
        }
        val indent = body.length - trimmed.length + match.groups[2]!!.range.first
        // "     2. Then run migrations" under item 1 is its description, not item 2. A focus marker
        // written before the digit ("│ ❯ 2." under "│ 1.") shifts it by up to its own width.
        if (run.isNotEmpty() && indent > runIndent + MARKER_WIDTH) continue
        val (marker, digit, label) = match.destructured
        val box = checkbox.find(label)
        val option = PromptOption(
            digit.toInt(), if (box == null) label else label.substring(box.range.last + 1),
            focused = marker.isNotEmpty(), checked = box?.let { it.groupValues[1] != " " },
        )
        val next = (run.lastOrNull()?.number ?: 0) + 1
        when {
            // The top line was a scrolled-off item's description: the prompt's items start here.
            runFromTop && run.size == 1 && indent < runIndent - MARKER_WIDTH -> start(option, indent, fromTop = true)
            // A checkbox under the advance row would put that row between items: not Claude's layout.
            option.number == next && run.isNotEmpty() -> { run.add(option); if (option.checked != null) runAdvance = null }
            option.number == 1 || !seenItem -> { close(); start(option, indent, fromTop = !seenItem) }
            else -> close(broken = true)
        }
        if (run.lastOrNull() === option) {
            runEnd = row
            if (run.size == 1) runStart = row
            underLastItem = true
            labelColumn = body.length - trimmed.length + match.groups[3]!!.range.first
            textColumn = labelColumn + (box?.range?.last?.plus(1) ?: 0)
            wrapFrom = row
        }
        seenItem = true
    }
    close()
    if (last.options.isEmpty()) return LocatedPrompt(last)
    // Rows indented under the last item (its description, wrapped lines) belong to the prompt.
    val below = (lastRow + 1 until lines.size).count { row ->
        val line = lines[row]
        if (row in joined) return@count false
        line.isNotBlank() && line.length - line.trimStart().length <= lastIndent
    }
    if (below > MAX_ROWS_BELOW_PROMPT) return LocatedPrompt(PromptOptions())
    var end = lastRow
    while (end + 1 in joined) end++
    return LocatedPrompt(last, lastStart, end)
}

/**
 * Whether [next] carries on [previous]'s text, wrapped at [limit] columns: it starts at one of the
 * label's [columns] (column 0 when the terminal wrapped it, the label's column when the program did),
 * isn't an item, and its first word wouldn't have fit at the end of [previous]. A description, hint or
 * footer under a short item is its own row; a rule or a "Next" row is never a continuation.
 */
private fun isWrapOf(previous: String, limit: Int?, next: String, columns: Set<Int>, unwrapped: Boolean): Boolean {
    if (limit == null) return false
    val text = next.trimStart()
    if (text.isEmpty() || (next.length - text.length) !in columns) return false
    if (advanceItem.matchEntire(text) != null) return false
    val word = text.substringBefore(' ')
    if (word.none { it.isLetterOrDigit() }) return false
    val length = previous.trimEnd().length
    // Of a joined row, only what was its last row on screen counts.
    val end = if (unwrapped && length > limit) (length - 1) % limit + 1 else length
    return end + 1 + word.length > limit
}

/** [line] without trailing spaces and box borders; a leading border counts as indentation. */
private fun unboxed(line: String): String {
    val text = line.trimEnd().trimEnd('│').trimEnd()
    val lead = text.length - text.trimStart().length
    return if (text.startsWith("│", lead)) text.replaceRange(lead, lead + 1, " ") else text
}

/** A prompt read as text: its options and the [question] above them, with what it is about (the command). */
@Immutable
internal data class ScreenPrompt(val prompt: PromptOptions, val question: String)

/** How far above the options the question's start is looked for. */
private const val MAX_QUESTION_ROWS = 40

/** What an agent's output, or an input line, starts with: below a prompt, they mean it was answered. */
private const val OUTPUT_MARKS = "●⏺•⎿✻>❯›$"

/**
 * The prompt an agent is waiting on, from its pane's recent [text] (`pane.read`: history, then the
 * screen, with the terminal's line wraps joined). Read as [parsePrompt] reads the screen, but null
 * whenever the whole prompt isn't there: options cut off the top, no question to show, or output
 * after it, which means it is history.
 */
internal fun parseScreenPrompt(text: String): ScreenPrompt? {
    val rows = text.replace('\u00a0', ' ').lines()
    val located = locatePrompt(rows.asSequence(), unwrapped = true)
    if (located.prompt.options.firstOrNull()?.number != 1) return null
    val movedOn = rows.drop(located.lastRow + 1).any { row ->
        val line = unboxed(row).trimStart()
        line.isNotEmpty() && line[0] in OUTPUT_MARKS && advanceItem.matchEntire(line) == null
    }
    if (movedOn) return null
    val question = questionAbove(rows, located.firstRow)
    return if (question.isBlank()) null else ScreenPrompt(located.prompt, question)
}

/** The text above the prompt's [item] row, up to the rule that opens the prompt, or else its nearest paragraph. */
private fun questionAbove(rows: List<String>, item: Int): String {
    val above = rows.subList(maxOf(0, item - MAX_QUESTION_ROWS), item).map(::unboxed)
    fun isRule(row: Int) = above[row].isNotBlank() && above[row].trim().all { it in RULE_CHARS }
    var end = above.size
    while (end > 0 && (above[end - 1].isBlank() || isRule(end - 1))) end--
    val top = (end - 1 downTo 0).firstOrNull { isRule(it) } ?: (end - 1 downTo 0).firstOrNull { above[it].isBlank() } ?: -1
    return above.subList(top + 1, end).filter { it.isNotBlank() }.joinToString("\n").trimIndent()
}

/** Whether any of an agent's [names] says it is Claude Code, whose prompts take some keys their own way. */
internal fun isClaudeAgent(vararg names: String?): Boolean = names.any { it?.contains("claude", ignoreCase = true) == true }

/** Claude Code's final review of a multi-question form: "1. Submit answers", "2. Cancel". */
internal fun isSubmitMenu(options: List<PromptOption>): Boolean =
    options.size == 2 && submitLabel.matches(options[0].label) && options[1].label.equals("Cancel", ignoreCase = true)

internal fun hasSubmitMenu(rows: Sequence<String>): Boolean = isSubmitMenu(parsePromptOptions(rows))
