package dev.herdroid.ui.session

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.herdroid.ui.components.AgentKeyReplies
import dev.herdroid.ui.components.CancelInputs
import dev.herdroid.ui.components.PromptChangedException
import dev.herdroid.ui.components.QuickReply
import dev.herdroid.ui.components.UncheckedReplyException
import dev.herdroid.ui.components.UnseenPromptException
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
 * agent's status and how often it changed, as known by now: another one can mean another prompt.
 */
@Stable
internal class PanePrompt(private val screenRows: () -> Int, private val turn: () -> Any? = { null }, private val read: suspend (lines: Int) -> Result<String>) {
    sealed interface State {
        data object Reading : State
        /** The pane couldn't be read, or shows no prompt whose question and options are known. */
        data object Unrecognized : State
        /** [screen] as read once, in [turn]: not equal to a later one, whose prompt can be another that reads the same. */
        class Shown(val screen: ScreenPrompt, val turn: Any?) : State
    }

    var state by mutableStateOf<State>(State.Reading)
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

    // The key waiting for that, if any.
    private var check: Any? = null

    private val lock = Mutex()
    // The prompt just answered, which the pane may still show for a moment.
    private var answered: ScreenPrompt? = null

    /** Reads the prompt, giving the pane a moment to draw it. */
    suspend fun refresh() {
        // What it is about to show can be what that key would answer.
        abandonCheck()
        state = State.Reading
        found = false
        lock.withLock {
            var screen: ScreenPrompt? = null
            val at = turn()
            for (attempt in 1..READS) {
                screen = readScreen().getOrNull()
                if (screen != null && screen != answered) break
                if (attempt < READS) delay(READ_INTERVAL_MS)
            }
            answered = null
            show(screen, at)
        }
    }

    /** The agent's status changed and tells of no prompt: one [found] before is over. */
    fun forget() { found = false }

    /**
     * Sends [reply] with [deliver]. With a prompt [shown] to the user, only if the pane still shows
     * that one: otherwise nothing is sent, and [state] has the new one. The keys that cancel always
     * go. The others, without a prompt shown, only if the agent isn't [blocked] on one, nor its pane
     * may show one its status doesn't tell of yet: then it is [found]. [claude]: its prompts are Claude Code's.
     *
     * Reading takes time, and what the user saw can be over by its end: nothing may be decided before it only.
     */
    suspend fun send(
        reply: QuickReply, shown: State.Shown?, blocked: () -> Boolean, claude: Boolean = false, deliver: suspend (String) -> Result<Unit>,
    ): Result<Unit> {
        if (reply in AgentKeyReplies) {
            if (reply.input in CancelInputs) {
                abandonCheck()
                return deliver(reply.input)
            }
            if (shown == null) {
                val unseen = if (blocked()) UnseenPromptException.Waiting() else findUnseen(blocked, claude)
                return if (unseen == null) deliver(reply.input) else Result.failure(unseen)
            }
        }
        return lock.withLock {
            // Answered already (a second tap), or replaced since the tap.
            fun over() = shown == null || state !== shown || turn() != shown.turn
            if (shown == null || over()) return@withLock Result.failure(PromptChangedException())
            val at = turn()
            val current = readScreen().getOrElse { return@withLock Result.failure(it) }
            // Asked anew meanwhile, maybe in the same words. The status tells before the state does.
            if (over()) return@withLock Result.failure(PromptChangedException())
            if (current != shown.screen) {
                show(current, at)
                return@withLock Result.failure(PromptChangedException())
            }
            deliver(reply.input).onSuccess {
                answered = shown.screen
                state = State.Reading
                found = false
            }
        }
    }

    /** Reads the pane for a prompt the agent's status doesn't tell of. Null without one: a key can go. */
    private suspend fun findUnseen(blocked: () -> Boolean, claude: Boolean): Exception? {
        if (check != null) return UncheckedReplyException("still checking the last key.")
        val own = Any()
        check = own
        try {
            val rows = screenRows()
            val at = turn()
            val text = coroutineScope {
                val slow = launch { delay(CHECK_SHOWN_MS); if (check === own) checking = true }
                try { withTimeoutOrNull(CHECK_LIMIT_MS) { read(rows.takeIf { it > 0 } ?: UNKNOWN_SCREEN_ROWS) } } finally { slow.cancel() }
            }
            // The status can be ahead of what was read.
            if (blocked()) return UnseenPromptException.Waiting()
            if (check !== own) return UncheckedReplyException("something else came first.")
            if (text == null) return UncheckedReplyException("the pane couldn't be read in time.")
            val screen = text.getOrElse { return UncheckedReplyException("the pane couldn't be read (${it.message}).") }
            found = false
            if (!mayShowPrompt(screen, claude)) return null
            val known = if (rows > 0) parseScreenPrompt(screen, rows) else null
            show(known, at)
            found = true
            return if (known != null) UnseenPromptException.Found() else UnseenPromptException.Possible()
        } finally {
            if (check === own) { check = null; checking = false }
        }
    }

    /** The key being checked, if any, must not go out any more. */
    fun abandonCheck() {
        check = null
        checking = false
    }

    private suspend fun readScreen(): Result<ScreenPrompt?> {
        val rows = screenRows()
        if (rows <= 0) return Result.success(null)
        return read(rows).map { parseScreenPrompt(it, rows) }
    }

    private fun show(screen: ScreenPrompt?, turn: Any?) {
        state = if (screen == null) State.Unrecognized else State.Shown(screen, turn)
    }

    private companion object {
        const val READS = 4
        const val READ_INTERVAL_MS = 400L
        const val CHECK_SHOWN_MS = 500L
        const val CHECK_LIMIT_MS = 5_000L
        /** Read of a pane whose height isn't known: a prompt at its end fits. */
        const val UNKNOWN_SCREEN_ROWS = 60
    }
}
