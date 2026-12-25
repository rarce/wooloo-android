package dev.herdroid.ui.session

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.herdroid.connection.PaneKeys
import dev.herdroid.connection.PaneLook
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.KeysNotSentException
import dev.herdroid.herdr.KeysUnconfirmedException
import dev.herdroid.ui.components.AgentKeyReplies
import dev.herdroid.ui.components.CancelInputs
import dev.herdroid.ui.components.AnsweredAlreadyException
import dev.herdroid.ui.components.PromptChangedException
import dev.herdroid.ui.components.QuickReply
import dev.herdroid.ui.components.UncheckedReplyException
import dev.herdroid.ui.components.UnseenPromptException
import dev.herdroid.ui.terminal.AskedQuestion
import dev.herdroid.ui.terminal.ScreenPrompt
import dev.herdroid.ui.terminal.mayShowPrompt
import dev.herdroid.ui.terminal.parseScreenPrompt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The prompt a blocked agent waits on, for a composer without a terminal behind it: read from the
 * pane's recent output with [read], and read again right before anything answers it. [screenRows] is
 * the pane's height, or 0 while it isn't known: then nothing tells its screen from its history. [turn] is the
 * agent's, as known by now: another one can mean another prompt.
 */
@Stable
internal class PanePrompt(private val screenRows: () -> Int, private val turn: () -> Turn? = { null }, private val read: suspend (lines: Int) -> Result<String>) {
    /** An agent's status, and how often it changed. */
    data class Turn(val status: AgentStatus, val seq: Long)

    sealed interface State {
        data object Reading : State
        /** The pane couldn't be read, or shows no prompt whose question and options are known. */
        data object Unrecognized : State
        /** [screen] as read once, in [turn]: not equal to a later one, whose prompt can be another that reads the same. */
        class Shown(val screen: ScreenPrompt, val turn: Turn?, private val answersBefore: Int = 0, internal val form: Any? = null) : State {
            /** To tell it from the one before, answered here, even if that reads the same. */
            fun asked() = AskedQuestion(
                screen.prompt.copy(asks = screen.asks, appearance = answersBefore),
                turn?.takeIf { it.status == AgentStatus.BLOCKED }?.seq, answered = answersBefore - 1,
            )
        }
    }

    var state by mutableStateOf<State>(State.Reading)
        private set

    /**
     * While it is [State.Reading], the prompt it showed until then, for its answers to stay where they are, though
     * they can't be given: gone, they would move everything else. None once the agent didn't wait in between, or
     * the pane can't be read.
     */
    var old by mutableStateOf<State.Shown?>(null)
        private set

    /**
     * The pane may show a prompt that the agent's status didn't tell of: the one in [state], if it is known.
     * Otherwise the next key looks again, as it may be gone or never have been one.
     */
    var found by mutableStateOf(false)
        private set

    /** Whether it is taking a while to tell if a key would answer something. */
    var checking by mutableStateOf(false)
        private set

    /** Whether boxes were ticked here and it isn't known yet what the pane made of it: more can be, but nothing else sent. */
    var ticking by mutableStateOf(false)
        private set

    /** One question while only ticks from here change it. [screen]: as they must have left it, and [before] the last one. */
    private class Form(val turn: Turn?, var screen: ScreenPrompt) {
        var before: ScreenPrompt? = null
        /** Why the ticks after one that failed don't go out. */
        var failure: Exception? = null
    }

    // That of the one in [state], or in [old].
    private var form: Form? = null
    // How many ticks are waiting to go out, or on their way.
    private var ticksWaiting = 0
    // Whether [settle] has something to read.
    private var unsettled = false

    // The key waiting for that, if any.
    private var check: Any? = null

    private val lock = Mutex()
    // The prompt just answered, which the pane may still show for a moment.
    private var answered: ScreenPrompt? = null
    // The one in [state] when it was answered.
    private var retired: State.Shown? = null
    // How many answers went out, or may have.
    private var answers = 0
    // Goes up as a key goes out, and again once it has arrived or failed. Not for an answer, which no [refresh] overlaps.
    private var keysOut = 0
    // How often the agent went on without a prompt, and that number when the read of the one in [state] began.
    private var wentOn = 0
    private var readAt = 0

    /**
     * Reads the prompt, giving the pane a moment to draw it. If it can't be read at the end, what it showed last still
     * counts, unless a key went out since: an answer to it is checked again before it goes. [find]: it is [found], as the
     * agent's status doesn't tell of it.
     */
    suspend fun refresh(find: Boolean = false) {
        // What it is about to show can be what that key would answer.
        abandonCheck()
        reread()
        ticking = false
        lock.withLock { read(find) }
    }

    /** Reads what the ticks sent left, after the last one of them. [find] as for [refresh]. */
    suspend fun settle(find: Boolean = false) = lock.withLock { if (unsettled && ticksWaiting == 0) read(find, TICK_READS) }

    private suspend fun read(find: Boolean, reads: Int = READS) {
        var screen: ScreenPrompt? = null
        var keysOutThen = keysOut
        val at = turn()
        val since = wentOn
        for (attempt in 1..reads) {
            val keysOutBefore = keysOut
            val look = readScreen().onFailure { old = null }.getOrNull()
            if (look != null) { screen = look.prompt; keysOutThen = keysOutBefore }
            else if (keysOut != keysOutThen || wentOn != since) screen = null
            if (screen != null && screen != answered) break
            if (attempt < reads) delay(READ_INTERVAL_MS)
        }
        answered = null
        show(screen, at, since)
        if (find && screen != null && since == wentOn) found = true
    }

    /** The agent's status changed and tells of no prompt: one [found] before is over. */
    fun forget() {
        found = false
        wentOn++
        old = null
        form = null
        ticking = false
    }

    private fun reread() {
        putAside()
        found = false
    }

    private fun putAside() {
        (state as? State.Shown)?.let { old = it.takeIf { readAt == wentOn } }
        state = State.Reading
    }

    /**
     * Presses [reply] in the pane that [open] gives. With a prompt [shown] to the user, only if the pane still shows
     * that one: otherwise nothing is sent, and [state] has the new one. The keys that cancel always
     * go. The others, without a prompt shown, only if the agent isn't [blocked] on one, nor its pane
     * may show one its status doesn't tell of yet: then it is [found]. Nor if the server says that it is blocked
     * before the app heard. [claude]: its prompts are Claude Code's.
     *
     * Opening and reading take time, and what the user saw can be over by the end: everything is checked right
     * before the key, whatever was checked earlier.
     */
    suspend fun send(
        reply: QuickReply, shown: State.Shown?, blocked: () -> Boolean, claude: Boolean = false,
        open: suspend (suspend (PaneKeys) -> Result<Unit>) -> Result<Unit>,
    ): Result<Unit> {
        if (reply in AgentKeyReplies) {
            if (reply.input in CancelInputs) {
                abandonCheck()
                return open { it.pressRaw(reply.input) }
            }
            if (shown == null) return if (blocked()) Result.failure(UnseenPromptException.Waiting()) else sendUnlessAsked(reply.input, blocked, claude, open)
        }
        if (reply.ticks != null && shown != null) return tick(reply.ticks, shown, blocked, claude, open)
        return lock.withLock {
            // Answered already (a second tap), or replaced since the tap.
            if (shown != null && shown === retired) return@withLock Result.failure(AnsweredAlreadyException())
            if (shown == null || state !== shown) return@withLock Result.failure(PromptChangedException())
            suspend fun ifStill(keys: PaneKeys?): Result<Unit> {
                val at = turn()
                val since = wentOn
                val look = readScreen(keys).getOrElse { return Result.failure(it) }
                val current = look.prompt
                // Being read anew: asked meanwhile, maybe in the same words.
                if (state !== shown) return Result.failure(PromptChangedException())
                // The status tells of another prompt before the state does, and the server before that.
                val sameTurn = turn() == shown.turn && (look.seq == null || shown.turn == null || look.seq == shown.turn.seq)
                // Nor does the turn change as the agent goes on after an answer given elsewhere, still drawn or not.
                val goneOn = look.working && shown.turn?.status != AgentStatus.WORKING
                if (keys != null && sameTurn && !goneOn && current == shown.screen) return keys.press(reply.input, blocked())
                show(current, at, since)
                return Result.failure(PromptChangedException())
            }
            // Read in another turn: only looked at again, for the next tap.
            if (turn() != shown.turn) return@withLock ifStill(null)
            open { ifStill(it) }.also {
                // It may have arrived: then another tap would answer what comes next.
                if (it.isSuccess || it.exceptionOrNull() is KeysUnconfirmedException) {
                    answered = shown.screen
                    retired = shown
                    form = null
                    answers++
                    reread()
                }
            }
        }
    }

    /**
     * Ticks or unticks box [number] of the question [shown], after the ticks before it. The pane must show that question,
     * with the boxes as those left them, which also tells that they arrived: it can take a moment to draw the last one.
     * If one fails or isn't confirmed, those after it don't go out.
     */
    private suspend fun tick(
        number: Int, shown: State.Shown, blocked: () -> Boolean, claude: Boolean, open: suspend (suspend (PaneKeys) -> Result<Unit>) -> Result<Unit>,
    ): Result<Unit> {
        val form = form
        if (form == null || shown.form !== form) return Result.failure(PromptChangedException())
        ticksWaiting++
        ticking = true
        try {
            return lock.withLock {
                if (this.form !== form) return@withLock Result.failure(form.failure ?: PromptChangedException())
                open { keys -> pressTick(number, form, keys, blocked, claude) }.also {
                    val failure = it.exceptionOrNull() ?: return@also
                    if (failure !is PromptChangedException) form.failure = UncheckedReplyException("a box ticked before it failed.")
                    if (this.form === form) giveUp(form, failure is KeysUnconfirmedException)
                }
            }
        } finally { ticksWaiting-- }
    }

    /** The ticks after one that failed don't count any more, but new ones do, on what the pane shows. */
    private fun giveUp(form: Form, unconfirmed: Boolean) {
        ticking = false
        if (unconfirmed) {
            answers++
            putAside()
        }
        val shown = state as? State.Shown
        unsettled = shown == null
        this.form = shown?.let { Form(form.turn, it.screen) }
        if (shown != null) state = State.Shown(shown.screen, shown.turn, answers, this.form)
    }

    private suspend fun pressTick(number: Int, form: Form, keys: PaneKeys, blocked: () -> Boolean, claude: Boolean): Result<Unit> {
        for (attempt in 1..DRAWN_READS) {
            val at = turn()
            val since = wentOn
            val look = readScreen(keys).getOrElse { return Result.failure(it) }
            if (this.form !== form) return Result.failure(PromptChangedException())
            val sameTurn = turn() == form.turn && (look.seq == null || form.turn == null || look.seq == form.turn.seq)
            val goneOn = look.working && form.turn?.status != AgentStatus.WORKING
            val current = look.prompt
            if (current != null && sameTurn && !goneOn) {
                if (current.isSameForm(form.screen)) {
                    val pressed = keys.press(current.prompt.digitInput(number, claude), blocked())
                    // Unconfirmed, it may have arrived and not be drawn yet.
                    if (pressed.isSuccess || pressed.exceptionOrNull() is KeysUnconfirmedException) answered = current
                    if (pressed.isSuccess) {
                        form.before = current
                        form.screen = current.ticked(number)
                        ticking = true
                        unsettled = true
                        putAside()
                    }
                    return pressed
                }
                if (form.before?.let(current::isSameForm) == true) {
                    if (attempt < DRAWN_READS) delay(DRAWN_INTERVAL_MS)
                    continue
                }
            }
            show(current, at, since)
            return Result.failure(PromptChangedException())
        }
        return Result.failure(UncheckedReplyException("the last box ticked hasn't changed yet."))
    }

    /** Presses [input] unless the pane shows a prompt the agent's status doesn't tell of. */
    private suspend fun sendUnlessAsked(
        input: String, blocked: () -> Boolean, claude: Boolean, open: suspend (suspend (PaneKeys) -> Result<Unit>) -> Result<Unit>,
    ): Result<Unit> {
        if (check != null) return Result.failure(UncheckedReplyException("still checking the last key."))
        val own = Any()
        check = own
        fun end() { if (check === own) { check = null; checking = false } }
        try {
            return coroutineScope {
                val slow = launch { delay(CHECK_SHOWN_MS); if (check === own) checking = true }
                try {
                    open { keys ->
                        val unseen = findUnseen(keys, own, blocked, claude)
                        end()
                        if (unseen == null) keys.pressRaw(input) else Result.failure(unseen)
                    }
                } finally { slow.cancel() }
            }
        } finally { end() }
    }

    /** Null without a prompt: the key [own] can go. */
    private suspend fun findUnseen(keys: PaneKeys, own: Any, blocked: () -> Boolean, claude: Boolean): Exception? {
        val rows = screenRows()
        val at = turn()
        val since = wentOn
        val read = withTimeoutOrNull(CHECK_LIMIT_MS) { look(keys, rows.takeIf { it > 0 } ?: UNKNOWN_SCREEN_ROWS) }
        // The status can be ahead of what was read.
        if (blocked()) return UnseenPromptException.Waiting()
        if (check !== own) return UncheckedReplyException("something else came first.")
        if (read == null) return UncheckedReplyException("the pane couldn't be read in time.")
        val look = read.getOrElse { return if (it is KeysNotSentException) it else UncheckedReplyException("the pane couldn't be read (${it.message}).") }
        found = false
        if (!mayShowPrompt(look.text, claude)) return if (look.blocked) UnseenPromptException.Waiting() else null
        val known = if (rows > 0) parseScreenPrompt(look.text, rows) else null
        show(known, at, since)
        found = true
        return if (known != null) UnseenPromptException.Found() else UnseenPromptException.Possible()
    }

    /** The key being checked, if any, must not go out any more. */
    fun abandonCheck() {
        check = null
        checking = false
    }

    /** Presses a key that is no answer. A read that began while it was on its way can still show what it ended. */
    private suspend fun PaneKeys.pressRaw(input: String): Result<Unit> {
        keysOut++
        try { return press(input, false) } finally { keysOut++ }
    }

    private class Look(val prompt: ScreenPrompt?, val seq: Long?, val working: Boolean)

    private suspend fun readScreen(keys: PaneKeys? = null): Result<Look> {
        val rows = screenRows()
        if (rows <= 0) return Result.success(Look(null, null, false))
        return look(keys, rows).map { Look(parseScreenPrompt(it.text, rows), it.seq, it.working) }
    }

    private suspend fun look(keys: PaneKeys?, rows: Int): Result<PaneLook> = keys?.look?.invoke(rows) ?: read(rows).map { PaneLook(it) }

    /** [since]: [wentOn] as its read began. */
    private fun show(screen: ScreenPrompt?, turn: Turn?, since: Int) {
        val last = form
        if (screen == null || last == null || turn != last.turn || since != wentOn || !screen.isSameForm(last.screen)) {
            // Another question, for all that is known: its answers wait to be read.
            if (last?.before != null) answers++
            form = screen?.let { Form(turn, it) }
        }
        state = if (screen == null) State.Unrecognized else State.Shown(screen, turn, answers, form)
        old = null
        ticking = false
        unsettled = false
        readAt = since
    }

    private companion object {
        const val READS = 4
        const val READ_INTERVAL_MS = 400L
        /** After a tick, which is waited for as long as before the next one. */
        const val TICK_READS = 6
        /** How long the pane has to draw a tick before the next one goes. */
        const val DRAWN_READS = 15
        const val DRAWN_INTERVAL_MS = 100L
        const val CHECK_SHOWN_MS = 500L
        const val CHECK_LIMIT_MS = 5_000L
        /** Read of a pane whose height isn't known: a prompt at its end fits. */
        const val UNKNOWN_SCREEN_ROWS = 60
    }
}
