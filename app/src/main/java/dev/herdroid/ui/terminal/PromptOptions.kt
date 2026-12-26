package dev.herdroid.ui.terminal

import androidx.compose.runtime.Immutable
import dev.herdroid.terminal.CharWidth
import dev.herdroid.terminal.KeyEncoder
import dev.herdroid.terminal.PromptAsks
import dev.herdroid.terminal.PromptPlace
import dev.herdroid.terminal.SpecialKey

/**
 * One numbered choice of the agent's active prompt; [number] is the key that selects it. [checked]
 * is the state of a multi-select checkbox item ("[ ]", "[✔]"), and null for an ordinary item. [partial]
 * when there may be more of the label than was read: the next row can't be told from it, or the screen
 * ends there.
 */
@Immutable
data class PromptOption(
    val number: Int, val label: String, val focused: Boolean = false, val checked: Boolean? = null, val partial: Boolean = false,
) {
    /** The [label] to show, which never looks complete when it may not be: what it grants could be in the rest. */
    val shownLabel: String get() = if (partial) "$label …" else label

    /** Whether choosing it grants a standing permission ("Yes, and don't ask again"); see [isStandingGrant]. */
    val grantsStanding: Boolean get() = isStandingGrant(label)
}

// "don't ask again", "don’t ask me again", "do not ask again", "never ask again".
private val askAgain = Regex("""\b(?:don['’]?t|do not|never) ask(?: me)? again\b""", RegexOption.IGNORE_CASE)
// "Always allow", "Allow always".
private val alwaysAllow = Regex("""\b(?:always allow|allow always)\b""", RegexOption.IGNORE_CASE)
// The whole label is "Always", "Yes, always" or "Always approve …": not "Always on top".
private val alwaysAnswer = Regex("""^(?:yes[,.]?\s+(?:and\s+)?)?always(?:\s+(?:allow|approve)\b.*)?$""", RegexOption.IGNORE_CASE)
// Claude Code's "Yes, allow all edits during this session".
private val allowSession = Regex("""\ballow all\b.*\b(?:this|the) session\b""", RegexOption.IGNORE_CASE)

/**
 * Whether an answer labelled [label] grants a standing permission, so later requests go ahead
 * without asking: "Yes, and don't ask again", "Always allow", "Yes, allow all edits during this
 * session". Conservative: only those phrasings, never an answer starting with "No", and false when
 * unsure, which keeps an answer's ordinary style.
 */
internal fun isStandingGrant(label: String): Boolean {
    val text = label.trim()
    if (text.isEmpty() || Regex("""^no\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)) return false
    return askAgain.containsMatchIn(text) || alwaysAllow.containsMatchIn(text) ||
        alwaysAnswer.matches(text) || allowSession.containsMatchIn(text)
}

/**
 * Claude Code's unnumbered "Next" or "Submit" row right under a multi-select question's checkboxes:
 * no digit reaches it, only moving the focus onto it and pressing Enter.
 */
@Immutable
data class AdvanceRow(val label: String, val focused: Boolean = false)

/**
 * The active prompt: its numbered [options] and, for a multi-select question, its [advance] row.
 * [excerpt] is what it asks, as drawn above its first item ("Bash command", the command indented
 * under it, "Do you want to proceed?"), and empty when that couldn't be read. It can be shortened, so
 * it is only for the terminal's own composer, which has the prompt right behind it: anywhere else an
 * answer needs the whole question, [ScreenPrompt.question]. [asks] tells it from another prompt with the
 * same answers, for one read from the terminal's screen; null when that isn't known. [appearance] is
 * another number whenever it may be another prompt, even one that reads the same (see [PromptAppearance]).
 */
@Immutable
data class PromptOptions(
    val options: List<PromptOption> = emptyList(),
    val advance: AdvanceRow? = null,
    val excerpt: List<String> = emptyList(),
    val asks: PromptAsks? = null,
    val appearance: Int = 0,
) {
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
     * Whether digit [number] only ticks or unticks a box. Not that of a [claude] question's free-text field, which
     * moves the focus into it.
     */
    fun ticks(number: Int, claude: Boolean): Boolean {
        val boxes = options.filter { it.checked != null }
        return boxes.any { it.number == number } && !(claude && number == boxes.last().number)
    }

    /**
     * Which question this is, regardless of focus and checked states: its labels and advance row. A
     * focus moving onto Next keeps it; the next question, the review menu or another prompt changes it.
     */
    val question: Any get() = options.map { it.label } to advance?.label

    /** Whether [other] can have the same answers in the same state, one of them half drawn. The [excerpt] only illustrates them. */
    fun sameAnswers(other: PromptOptions): Boolean = sameQuestion(other) &&
        (advance == null || other.advance == null || advance == other.advance) &&
        shared(other).all { (a, b) -> a.focused == b.focused && a.checked == b.checked }

    /** Whether [other] can be the same [question], one of them half drawn: short of a label's end, the last options or the advance row. */
    fun sameQuestion(other: PromptOptions): Boolean = options.isEmpty() == other.options.isEmpty() &&
        (advance == null || other.advance == null || advance.label == other.advance.label) &&
        shared(other).all { (a, b) -> a.number == b.number && (a.label.startsWith(b.label) || b.label.startsWith(a.label)) }

    private fun shared(other: PromptOptions) = options.zip(other.options)

    /** Whether [current] is surely this prompt, and not one that replaced it. */
    fun isStill(current: PromptOptions): Boolean = appearance == current.appearance && asks == current.asks

    /**
     * Whether option [number] is, on the screen's [current] prompt, still what this one showed when it was
     * tapped: in the same prompt, whole, and as checked. The focus can have moved. False when in doubt.
     */
    fun stillOffers(number: Int, current: PromptOptions): Boolean {
        val shown = options.firstOrNull { it.number == number } ?: return false
        return isStill(current) && current.options.any { it.copy(focused = shown.focused) == shown }
    }

    /** The same for the [advance] row, which takes every answer as it is checked. */
    fun stillAdvances(current: PromptOptions): Boolean = isStill(current) && advance != null &&
        advance.label == current.advance?.label && options.map { it.copy(focused = false) } == current.options.map { it.copy(focused = false) }
}

/**
 * Tells a prompt from the next one on the same screen when both read the same, as two commands that end
 * alike do once Claude drops their start to fit. Between them it draws its screen without a prompt, if only
 * for some 10 ms, so this has to [read] every frame; the agent's status says it too, a little later.
 *
 * An answer must not go to another prompt, so any doubt is a new [PromptOptions.appearance]: a frame without
 * a readable prompt, what it asks reading differently, or a change of status. Where the user scrolled a
 * prompt to should survive its redraws, some of which hide its options, so [PromptAsks.turn] only changes
 * once the agent is back at its input box.
 */
internal class PromptAppearance {
    private var appearance = 0
    private var turn = 0
    private var asks: PromptAsks? = null
    private var gone = true
    private var past = false
    private var status: Any? = null

    /** [prompt] and [place], as read from the screen's [rows], with their numbers. */
    fun read(prompt: PromptOptions, place: PromptPlace?, rows: List<String>): Pair<PromptOptions, PromptPlace?> {
        if (prompt.options.isEmpty()) {
            gone = true
            past = past || endsInInputBox(rows)
            return prompt to place
        }
        if (past) turn++
        val now = place?.asks?.copy(turn = turn)
        if (gone || now != asks) appearance++
        gone = false
        past = false
        asks = now
        return prompt.copy(asks = now, appearance = appearance) to place?.copy(asks = now)
    }

    /** The screen can't be read for now. */
    fun lost() { gone = true }

    /** The agent's [now] status, with what tells it from an equal earlier one. Whether it changed. */
    fun status(now: Any?): Boolean {
        val changed = status != null && now != null && now != status
        if (now != null) status = now
        if (changed) appearance++
        return changed
    }

    /** [prompt], read before the last [status] change, with its new number. */
    fun renumber(prompt: PromptOptions) = if (prompt.options.isEmpty()) prompt else prompt.copy(appearance = appearance)
}

/**
 * Whether [rows] end in Claude's input box, whose draft can read as a prompt's options ("❯ 1. Fix this"): its
 * marker at the edge, where no prompt of Claude's has it, between two rules across the screen with only a
 * footer under them. Claude isn't asking anything then, whatever is above it. False when in doubt, as with a
 * question right above the box, or a prompt's key hints or nothing under it.
 */
internal fun endsInInputBox(rows: List<String>): Boolean {
    val rules = rows.indices.filter { isScreenRule(rows[it].trimEnd()) }
    if (rules.size < 2) return false
    val (top, bottom) = rules.takeLast(2)
    val width = rows[bottom].trimEnd().length
    if (rules.any { rows[it].trimEnd().length > width } || rows[top].trimEnd().length != width) return false
    val draft = rows.subList(top + 1, bottom)
    val footer = rows.drop(bottom + 1).filter { it.isNotBlank() }
    return draft.firstOrNull()?.startsWith("❯") == true && draft.drop(1).all { it.isBlank() || indentOf(it) >= 2 && it.trimStart()[0] != '❯' } &&
        footer.size in 1..MAX_FOOTER_ROWS &&
        footer.none { listedOption.containsMatchIn(it) || promptHint.containsMatchIn(it) || it.trimStart()[0] in "❯↑↓" } &&
        rows.getOrNull(top - 1)?.trimEnd()?.endsWith("?") != true
}

private val promptHint = Regex("""\bto (?:cancel|select|submit|navigate|toggle|amend|confirm|continue|choose)\b""")

/** The most rows of Claude's footer, wrapped on a phone. */
private const val MAX_FOOTER_ROWS = 4

/**
 * Where on the [screen]'s rows Claude lists options without room for all: an arrow stands before an option
 * where the list goes on ("↓ 3. No"), or their count follows it ("+2 more options"). There, unlike anywhere
 * else on its prompts, the mouse wheel moves the selection. Null unless that is at the bottom of the screen.
 */
internal fun foldedOptions(screen: List<String>): IntRange? {
    val rows = aboveScrolledNotice(screen)
    val anchor = rows.indexOfLast(markedOption::containsMatchIn)
    if (anchor < 0) return null
    val column = rows[anchor].indexOfFirst(Char::isDigit)
    fun listed(row: String) = row.isNotBlank() && (indentOf(row) > column || row.indexOfFirst(Char::isDigit) == column &&
        listedOption.containsMatchIn(row))
    val first = (anchor downTo 0).takeWhile { listed(rows[it]) }.last { listedOption.containsMatchIn(rows[it]) }
    val last = (anchor..rows.lastIndex).takeWhile { listed(rows[it]) }.last()
    val folded = (first..last).any { foldedOption.containsMatchIn(rows[it]) } || rows.getOrNull(last + 1)?.let(moreOptions::containsMatchIn) == true
    return (first..last).takeIf { folded && rows.drop(last + 1).count { it.isNotBlank() } <= MAX_ROWS_BELOW_PROMPT }
}

private val listedOption = Regex("""^\s*[❯↑↓]?\s*\d+\.\s""")
private val markedOption = Regex("""^\s*[❯↑↓]\s*\d+\.\s""")
private val foldedOption = Regex("""^\s*[↑↓]\s*\d+\.\s""")
private val moreOptions = Regex("""^\s*\+\d+ more\b""")

/** Drawn by Claude over the end of the last row while its screen is scrolled up. */
private const val SCROLLED_NOTICE = "Waiting for your answer (ctrl+end) ↓"

/** [rows] as far as [SCROLLED_NOTICE], which isn't part of the prompt and hides what is under it. */
private fun aboveScrolledNotice(rows: List<String>): List<String> {
    val last = rows.indexOfLast { it.isNotBlank() }
    if (last < 0 || SCROLLED_NOTICE !in rows[last]) return rows
    val left = rows[last].substringBefore(SCROLLED_NOTICE)
    return rows.take(last) + listOfNotNull(left.takeIf { it.isNotBlank() })
}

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

/** The most rows between a prompt's first item and the rule or box edge above it, blank rows included. */
private const val MAX_EXCERPT_ROWS = 10

/**
 * The most lines of [PromptOptions.excerpt] kept: the first ones (what) and the last ones (the
 * question), with a [EXCERPT_GAP] line between them when some were left out.
 */
private const val MAX_EXCERPT_LINES = 6

/** Stands for the lines left out of a long [PromptOptions.excerpt], so its halves don't read as one block. */
internal const val EXCERPT_GAP = "…"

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
internal fun parsePrompt(rows: Sequence<String>): PromptOptions = readPrompt(rows.toList()).first

/**
 * [parsePrompt] of the screen's [rows], and where that prompt is on it; null without one. [columns] is
 * the screen's width and [color] what tells the color of the cell at a row and column, when known.
 */
internal fun readPrompt(
    rows: List<String>, columns: Int? = null, color: ((row: Int, column: Int) -> Any)? = null,
): Pair<PromptOptions, PromptPlace?> {
    val located = locatePrompt(rows.asSequence(), screenColumns = columns, color = color)
    val prompt = located.prompt.copy(excerpt = excerptAbove(rows, located.firstRow))
    if (prompt.options.isEmpty()) return prompt to null
    // Scrolled past its first option, what it asks isn't on the screen.
    if (prompt.options.first().number != 1) return prompt to PromptPlace(null, null)
    val start = promptStart(rows, located.firstRow)
    val cut = start == null && topWasDropped(rows, located.firstRow)
    // What it asks tells it from the next prompt, whose answers are often the same ("Yes", "No"). Not
    // how it is wrapped, nor what changes while it is answered: a form's ticks, the options' text.
    val top = start ?: if (cut) 0 else null
    val asks = top?.let {
        rows.subList(it, located.firstRow).joinToString("").filterNot { c -> c.isWhitespace() || c in RULE_CHARS || c in FORM_TICKS }
    } ?: prompt.question.toString()
    return prompt to PromptPlace(top, PromptAsks(asks, cut))
}

/**
 * Whether Claude dropped the top of its permission prompt to fit the pane: it says so under the options,
 * and what is left, around the options at row [first], fills the pane from its first row. A solid rule
 * above them could be another prompt's or the command's, so then it can't be told.
 */
private fun topWasDropped(rows: List<String>, first: Int): Boolean =
    rows.drop(first).any(DROPPED_ROWS::containsMatchIn) &&
        rows.take(first).none { isScreenRule(it.trimEnd()) } &&
        rows.take(first).any { isInnerRule(it) && it.trim().length >= MIN_RULE_WIDTH }

/** Claude's count of the rows it dropped, as in " ↑ 2 more lines". */
private val DROPPED_ROWS = Regex("""^\s*↑ \d+ more lines?\b""")

/**
 * The row of the edge that opens the prompt whose first item is at row [first]: the box's top for a
 * boxed one, otherwise the nearest solid rule across the screen. Null when it can't be told, as with no
 * such edge on screen, one that may be part of the command (which Claude puts between two dashed rules),
 * or rows under it that belong to an agent's output: nothing is guessed.
 */
private fun promptStart(rows: List<String>, first: Int): Int? {
    fun boxed(row: String) = row.trim().let { it.length > 1 && it.startsWith("│") && it.endsWith("│") }
    if (boxed(rows[first])) {
        val top = (first - 1 downTo 0).firstOrNull { !boxed(rows[it]) } ?: return null
        val edge = rows[top].trim()
        return top.takeIf { edge.length > 1 && edge.first() in "╭┌" && edge.last() in "╮┐" && edge.all { it in RULE_CHARS } }
    }
    val dashed = (0 until first).filter { isInnerRule(rows[it]) && rows[it].trim().length >= MIN_RULE_WIDTH }
    val top = (first - 1 downTo 0).firstOrNull { isScreenRule(rows[it].trimEnd()) } ?: return null
    // With dashed rules both above and under it, it is part of the command they surround, or it opens
    // this prompt and the ones above are an earlier prompt's. Going further up could show that one's
    // command over this one's answers.
    if (dashed.any { it < top } && dashed.any { it > top }) return null
    val width = rows[top].trimEnd().length
    if (rows.any { row -> row.trimEnd().let { isScreenRule(it) && it.length > width } }) return null
    val body = rows.subList(top + 1, first)
    val under = dashed.filter { it > top }
    if (under.isNotEmpty()) {
        // The dashed rules' own top may have scrolled off, leaving the command's rows under this one: a
        // title tells them apart.
        val title = body.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (under.size < 2 || permissionTitles.none(title::startsWith)) return null
    }
    // Claude indents what its prompts say; only its question forms start at the edge, under their tabs.
    // What is between the dashed rules isn't Claude's and can look like anything.
    val own = if (under.isEmpty()) body else rows.subList(top + 1, under.first()) + rows.subList(under.last() + 1, first)
    val inside = own.all { it.isBlank() || indentOf(it) > 0 || isInnerRule(it) } || isQuestionForm(body)
    return top.takeIf { inside && own.any { it.isNotBlank() } }
}

/**
 * A prompt and where it sits: the rows of its first item and of its last item's end, or -1 without
 * one, and the rows [joined] to the label above them.
 */
private class LocatedPrompt(
    val prompt: PromptOptions, val firstRow: Int = -1, val lastRow: Int = -1, val joined: Set<Int> = emptySet(),
)

/** [unwrapped]: the terminal's own line wraps are already joined, so a row can be wider than the screen. */
private fun locatePrompt(
    rows: Sequence<String>, unwrapped: Boolean = false, screenColumns: Int? = null, color: ((Int, Int) -> Any)? = null,
): LocatedPrompt {
    val raw = aboveScrolledNotice(rows.toList())
    val lines = raw.map(::unboxed)
    // What the program wraps to: the rules Claude draws across the screen (and the demo too), or else
    // the screen's width. A row inside a box ends at its border.
    val columns = raw.filter { row -> row.isNotBlank() && row.trim().all { it in RULE_CHARS } }
        .maxOfOrNull { it.trimEnd().length } ?: screenColumns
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
    // Whether the run answers Claude's "Do you want to …?", whose options have no descriptions.
    var permission = false
    // Whether the rows since the run's last item can still be its label's, in a permission.
    var tail = false
    var runEnd = -1
    var runStart = -1
    var runFromTop = false
    var seenItem = false
    fun close(broken: Boolean = false) {
        // An out-of-sequence item means the screen moved on from any earlier prompt.
        if (broken || run.size >= 2) {
            val focus = run.count { it.focused } + if (runAdvance?.focused == true) 1 else 0
            last = if (!broken && focus == 1) PromptOptions(run, runAdvance) else PromptOptions()
            lastStart = runStart
            lastRow = runEnd
            lastIndent = runIndent
        }
        run = ArrayList()
        runAdvance = null
    }
    fun start(option: PromptOption, row: Int, indent: Int, fromTop: Boolean) {
        run = arrayListOf(option)
        runStart = row
        runAdvance = null
        runIndent = indent
        runFromTop = fromTop
    }
    for ((row, body) in lines.withIndex()) {
        val trimmed = body.trimStart()
        val match = promptItem.matchEntire(trimmed)
        if (wrapFrom >= 0 && trimmed.isNotEmpty()) {
            val previous = lines[wrapFrom]
            val indent = body.length - trimmed.length
            // There, whatever is under a label is more of it, even "2. …" or "&& …" from a command.
            val wrap = when {
                permission && indent >= labelColumn && !trimmed.all { it in RULE_CHARS } -> true
                match != null -> false
                // A description has its own color, and starts where a wrapped label goes on.
                indent > 0 && color != null && color(wrapFrom, columnsOf(previous.trimEnd()) - 1) != color(row, indent) -> false
                else -> isWrapOf(previous, limit(wrapFrom), body, setOf(0, labelColumn, textColumn), unwrapped,
                    sameColor = color != null)
            }
            val item = run.last()
            if (wrap == true) {
                run[run.lastIndex] = item.copy(label = item.label + " " + trimmed)
                joined += row
                wrapFrom = row
                continue
            }
            if (wrap == null) run[run.lastIndex] = item.copy(partial = true)
            if (indent < labelColumn) tail = false
        } else if (tail && trimmed.isNotEmpty()) {
            // Past a blank row or a rule there is no telling whether it is still the label.
            if (body.length - trimmed.length >= labelColumn) run[run.lastIndex] = run.last().copy(partial = true) else tail = false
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
            runFromTop && run.size == 1 && indent < runIndent - MARKER_WIDTH -> start(option, row, indent, fromTop = true)
            // A checkbox under the advance row would put that row between items: not Claude's layout.
            option.number == next && run.isNotEmpty() -> { run.add(option); if (option.checked != null) runAdvance = null }
            option.number == 1 || !seenItem -> { close(); start(option, row, indent, fromTop = !seenItem) }
            else -> close(broken = true)
        }
        if (run.lastOrNull() === option) {
            runEnd = row
            underLastItem = true
            labelColumn = body.length - trimmed.length + match.groups[3]!!.range.first
            textColumn = labelColumn + (box?.range?.last?.plus(1) ?: 0)
            if (run.size == 1) permission = asksPermission(lines, row)
            tail = permission
            wrapFrom = row
        }
        seenItem = true
    }
    // The screen ends with a label: the rest of it may be further down. Claude's review menu ends there whole.
    if (screenColumns != null && run.isNotEmpty() && wrapFrom == lines.lastIndex && !isSubmitMenu(run)) {
        run[run.lastIndex] = run.last().copy(partial = true)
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
    return LocatedPrompt(last, lastStart, end, joined)
}

/**
 * The text between the prompt's top edge (a rule or a box's top) and its first item at row [first]:
 * what it asks. Empty without such an edge close above, as when the prompt scrolled off the top:
 * nothing is guessed. Blank rows are left out and indentation is kept relative to the least
 * indented line; a long one keeps its first and last lines with a [EXCERPT_GAP] line between them.
 */
private fun excerptAbove(raw: List<String>, first: Int): List<String> {
    if (first <= 0) return emptyList()
    val top = (first - 1 downTo maxOf(0, first - MAX_EXCERPT_ROWS)).firstOrNull { row ->
        val text = raw[row].trim()
        text.isNotEmpty() && text.all { it in RULE_CHARS }
    } ?: return emptyList()
    val rows = (top + 1 until first).map { unboxed(raw[it]).trimEnd() }.filter { it.isNotEmpty() }
    // Kept relative to the least indented line: a command indented under its tool stays indented.
    val indent = rows.minOfOrNull { it.length - it.trimStart().length } ?: 0
    val text = rows.map { it.drop(indent) }
    if (text.size <= MAX_EXCERPT_LINES) return text
    val head = MAX_EXCERPT_LINES / 2
    return text.take(head) + EXCERPT_GAP + text.takeLast(MAX_EXCERPT_LINES - head)
}

/**
 * Whether [next] carries on [previous]'s text, wrapped at [limit] columns: it starts at one of the
 * label's [columns] (column 0 when the terminal wrapped it, the label's column when the program did),
 * isn't an item, and its first word wouldn't have fit at the end of [previous]. A description, hint or
 * footer under a short item is its own row; a rule or a "Next" row is never a continuation. Null when it
 * can't be told: the word would have fit, but the row is known to have the label's color ([sameColor]).
 */
private fun isWrapOf(
    previous: String, limit: Int?, next: String, columns: Set<Int>, unwrapped: Boolean, sameColor: Boolean,
): Boolean? {
    val text = next.trimStart()
    val indent = next.length - text.length
    if (text.isEmpty() || indent !in columns || text.all { it in RULE_CHARS }) return false
    if (advanceItem.matchEntire(text) != null) return false
    val unsure = if (sameColor && indent > 0) null else false
    if (limit == null) return unsure
    val word = text.substringBefore(' ')
    if (word.none { it.isLetterOrDigit() }) return unsure
    val length = previous.trimEnd().length
    // Of a joined row, only what was its last row on screen counts.
    val end = if (unwrapped && length > limit) (length - 1) % limit + 1 else length
    return if (end + 1 + word.length > limit - (if (indent > 0) FORM_MARGIN else 0)) true else unsure
}

/** The columns Claude leaves free at the right of its question forms. */
private const val FORM_MARGIN = 2
/**
 * Whether the item at [row] answers Claude's "Do you want to …?", right above it and possibly wrapped.
 * Its question forms are indented further, or start at the edge.
 */
private fun asksPermission(lines: List<String>, row: Int): Boolean {
    val asked = (row - 1 downTo 0).asSequence().map(lines::get).dropWhile { it.isBlank() }
        .takeWhile { it.isNotBlank() && indentOf(it) == 1 }.take(3).toList().asReversed().map { it.trim() }
    val from = asked.indexOfLast { it.startsWith("Do you want to ") }
    return from >= 0 && permissionQuestion.matches(asked.drop(from).joinToString(" "))
}

/** How many columns [text] takes. */
private fun columnsOf(text: String) = text.codePoints().map(CharWidth::of).sum()

/** [line] without trailing spaces and box borders; a leading border counts as indentation. */
private fun unboxed(line: String): String {
    val text = line.trimEnd().trimEnd('│').trimEnd()
    val lead = text.length - text.trimStart().length
    return if (text.startsWith("│", lead)) text.replaceRange(lead, lead + 1, " ") else text
}

/**
 * A prompt read as text. [question] is everything it asks about, to show whole; [text] is the prompt
 * from its title to its last option, which tells it from any other.
 */
@Immutable
internal data class ScreenPrompt(val prompt: PromptOptions, val question: String, val text: String) {
    /** What it asks, whatever was answered of it so far: [question] can have the options too. */
    val asks: PromptAsks get() = PromptAsks(question.withoutMarks())

    /** Whether [other] is this prompt with the same boxes ticked. The focus can be elsewhere. */
    fun isSameForm(other: ScreenPrompt): Boolean =
        text.withoutMarks() == other.text.withoutMarks() && prompt.options.map { it.checked } == other.prompt.options.map { it.checked }

    /** As it is once box [number] was ticked or unticked, for [isSameForm]. */
    fun ticked(number: Int) = copy(prompt = prompt.copy(options = prompt.options.map {
        if (it.number == number) it.copy(checked = it.checked?.not()) else it
    }))

    /** Without what is ticked or focused, nor the marks of a form's tabs, in its first row. */
    private fun String.withoutMarks(): String {
        val tabs = substringBefore('\n')
        return (tabs.filterNot { it in FORM_TICKS } + removePrefix(tabs)).lines().joinToString("\n") { boxedItem.replace(it, " $1[ ]") }
    }
}

/** Up to a multi-select item's box: "❯ 1. [✔]". */
private val boxedItem = Regex("""^\s*(?:[❯›>]\s*)?([1-9][.)]\s+)\[[ ✔✓xX×]]""")

/** The shortest full-width rule taken for the top of a dialog. */
private const val MIN_RULE_WIDTH = 20

/** Drawn inside a dialog, around a diff. */
private const val INNER_RULE_CHARS = "╌┄"

/** What Claude Code titles its permission dialogs. Any other title is unrecognized. */
private val permissionTitles = setOf(
    "Bash command", "Edit file", "Create file", "Overwrite file", "Read file", "Fetch", "Tool use", "Edit notebook",
)
private val permissionQuestion = Regex("""Do you want to [^?]+\?""")
/** The tabs over Claude Code's question forms: "←  ☒ Fruits  ☐ Color  ✔ Submit  →". */
private val formTabs = Regex("""←\s+[☐☒✔] \S.*\s→""")
/** What titles a form with a single question: "  Ask · Database". */
private val formTitle = Regex("""  Ask · \S.*""")
/** The marks in them that change as the questions are answered. */
private const val FORM_TICKS = "☐☒✔"
/** What may stand for content that isn't shown, wherever it is: "…", "+20 lines hidden", "ctrl+o to expand". */
private val hiddenContent = Regex(
    """…|⋮|\.\.\.|\b(?:truncated|hidden|omitted|not[\s\p{Z}]+shown)\b|\+\d[\d,]*[\s\p{Z}]+(?:more[\s\p{Z}]+)?lines?\b|\bctrl\+\S+?[\s\p{Z}]+to\b""",
    RegexOption.IGNORE_CASE,
)
private val focusedItem = Regex("""\s*[❯›]\s*[1-9][.)]\s.*""")
/** What an agent's output, or an input line, starts with at the screen's edge. */
private const val OUTPUT_MARKS = "●⏺⎿✻>❯›$"
/** Older versions of Claude Code write the keys' names with a capital. */
private val keyHint = Regex(
    """(?:[Ee]nter|[Ee]sc|[Tt]ab|[Ss]pace|[Tt]ab/[Aa]rrow keys|[Aa]rrow keys|↑/↓|shift\+tab|ctrl\+[a-z]) to """ +
        """(?:select|confirm|navigate|cancel|amend|explain|toggle|edit in \S+(?: \S+)?)""")

/**
 * The prompt an agent is waiting on, from its pane's recent [text] (`pane.read`: history, then the
 * screen of [screenRows] rows, with the terminal's line wraps joined). It fails closed, as an answer
 * may approve a command: null unless the whole prompt is known, from the rule and title that open it
 * through every option to nothing but its key hints, and all of it is on the screen. Rows further up
 * may be what is left of another prompt.
 */
internal fun parseScreenPrompt(text: String, screenRows: Int): ScreenPrompt? {
    val raw = text.removeSuffix("\n").lines().map { it.trimEnd() }
    val rows = raw.map { it.replace('\u00a0', ' ') }
    val located = locatePrompt(rows.asSequence(), unwrapped = true)
    val options = located.prompt.options
    if (options.firstOrNull()?.number != 1 || options.any { it.partial }) return null
    val top = (located.firstRow - 1 downTo 0).firstOrNull { isScreenRule(rows[it]) } ?: return null
    val width = rows[top].length
    if (rows.any { isScreenRule(it) && it.length > width }) return null
    if ((top until rows.size).sumOf { screenRowsOf(rows[it], width) } > screenRows) return null

    val body = rows.subList(top + 1, located.firstRow)
    if (!isPermission(body) && !isQuestionForm(body)) return null
    // Without colors, a question's wrapped label and the description under it look alike.
    if (located.joined.isNotEmpty() && isQuestionForm(body)) return null
    if (body.any(focusedItem::matches)) return null
    if ((top + 1..located.lastRow).any { hiddenContent.containsMatchIn(rows[it]) || hasFormatCharacter(raw[it]) }) return null
    val described = describesOptions(rows, located) ?: return null
    if (!endsAt(rows, located)) return null

    val end = if (described) located.lastRow else located.firstRow - 1
    // Rules as wide as the pane would wrap: shortened, and indented like the text they separate.
    val question = raw.subList(top + 1, end + 1).map { if (isInnerRule(it) || isScreenRule(it)) " " + it.trim().take(4) else it }
    return ScreenPrompt(located.prompt, question.joinToString("\n").trimIndent(),
        raw.subList(top + 1, located.lastRow + 1).joinToString("\n"))
}

/**
 * Whether [text], read as for [parseScreenPrompt], may end in a prompt: also one that isn't known well enough to
 * show it, for a key that would answer it unseen. Only [claude]'s input box is known.
 */
internal fun mayShowPrompt(text: String, claude: Boolean): Boolean {
    val rows = text.removeSuffix("\n").lines().map { it.trimEnd().replace('\u00a0', ' ') }
    if (claude && endsInInputBox(rows)) return false
    return locatePrompt(rows.asSequence(), unwrapped = true).prompt.options.isNotEmpty() || foldedOptions(rows) != null
}

private fun isScreenRule(row: String) = row.length >= MIN_RULE_WIDTH && row.all { it == '─' }

/** Invisible characters, such as a right-to-left override, can make a command read as another. */
private fun hasFormatCharacter(row: String) =
    row.codePoints().anyMatch { Character.getType(it) == Character.FORMAT.toInt() }

private fun isInnerRule(row: String) = row.isNotBlank() && row.trim().all { it in INNER_RULE_CHARS }

private fun indentOf(row: String) = row.length - row.trimStart().length

/** How many rows a joined [row] takes on a screen [width] wide. */
private fun screenRowsOf(row: String, width: Int): Int {
    return maxOf(1, (columnsOf(row) + width - 1) / width)
}

/** A known title, what is to be approved (indented under it), then "Do you want to …?". */
private fun isPermission(body: List<String>): Boolean {
    if (body.firstOrNull()?.trim() !in permissionTitles) return false
    if (body.any { it.isNotEmpty() && indentOf(it) == 0 && !isInnerRule(it) }) return false
    val end = body.indexOfLast { it.isNotBlank() }
    // The question can wrap at phone width.
    for (row in end downTo maxOf(1, end - 3)) {
        if (body[row].isBlank() || isInnerRule(body[row])) return false
        if (!"${body[row].trim()} ".startsWith("Do you want to ")) continue
        val question = body.subList(row, end + 1).joinToString(" ") { it.trim() }
        return permissionQuestion.matches(question) && body.subList(1, row).any { it.isNotBlank() && !isInnerRule(it) }
    }
    return false
}

private fun isQuestionForm(body: List<String>): Boolean =
    body.isNotEmpty() && (formTabs.matches(body[0]) || formTitle.matches(body[0])) && body.drop(1).any { it.isNotBlank() } &&
        body.drop(1).none { it.isNotEmpty() && it[0] in OUTPUT_MARKS }

/**
 * Whether the options say more than their labels, in descriptions under them. Null when a row among
 * them is neither an option nor part of one. Claude's rule above "Chat about this" is.
 */
private fun describesOptions(rows: List<String>, located: LocatedPrompt): Boolean? {
    val numberColumn = rows[located.firstRow].indexOfFirst { it.isDigit() }
    val labels = located.prompt.options.map { it.label }
    var described = false
    for (row in located.firstRow..located.lastRow) {
        val line = rows[row]
        val text = line.trimStart()
        when {
            text.isEmpty() || row in located.joined || advanceItem.matches(text) -> Unit
            isScreenRule(line) -> {
                val next = rows.subList(row + 1, located.lastRow + 1).firstOrNull { it.isNotBlank() }?.trimStart()
                if (next?.let(promptItem::matchEntire)?.groupValues?.get(3) != "Chat about this") return null
            }
            indentOf(line) > numberColumn + 1 -> if (text !in labels) described = true
            !promptItem.matches(text) -> return null
        }
    }
    return described
}

/** Whether nothing but the dialog's closing rule or key hints follows its options. */
private fun endsAt(rows: List<String>, located: LocatedPrompt): Boolean {
    var rest = rows.drop(located.lastRow + 1).filter { it.isNotBlank() }
    // "Submit" under the last checkbox, as the options were read.
    if (located.prompt.advance != null && rest.firstOrNull()?.trim()?.let(advanceItem::matches) == true) rest = rest.drop(1)
    val ruled = rest.firstOrNull()?.let(::isScreenRule) == true
    if (ruled) rest = rest.drop(1)
    if (rest.isEmpty()) return ruled || isSubmitMenu(located.prompt.options)
    // Joined: they wrap at phone width.
    val hints = rest.joinToString(" ") { it.trim() }.split(" · ")
    // An editor's name could be anything, so it can't come last, where other text would join it.
    return hints.all(keyHint::matches) && !hints.last().contains(" to edit in ")
}

/** Whether any of an agent's [names] says it is Claude Code, whose prompts take some keys their own way. */
internal fun isClaudeAgent(vararg names: String?): Boolean = names.any { it?.contains("claude", ignoreCase = true) == true }

/** Claude Code's final review of a multi-question form: "1. Submit answers", "2. Cancel". */
internal fun isSubmitMenu(options: List<PromptOption>): Boolean =
    options.size == 2 && submitLabel.matches(options[0].label) && options[1].label.equals("Cancel", ignoreCase = true)

internal fun hasSubmitMenu(rows: Sequence<String>): Boolean = isSubmitMenu(parsePromptOptions(rows))
