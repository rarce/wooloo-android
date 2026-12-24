package dev.herdroid.ui.session

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.herdroid.connection.PaneKeys
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.KeysNotSentException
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
        class Shown(val screen: ScreenPrompt, val turn: Turn?) : State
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
     * Presses [reply] in the pane that [open] gives. With a prompt [shown] to the user, only if the pane still shows
     * that one: otherwise nothing is sent, and [state] has the new one. The keys that cancel always
     * go. The others, without a prompt shown, only if the agent isn't [blocked] on one, nor its pane
     * may show one its status doesn't tell of yet: then it is [found]. [claude]: its prompts are Claude Code's.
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
                return open { it.press(reply.input, false) }
            }
            if (shown == null) return if (blocked()) Result.failure(UnseenPromptException.Waiting()) else sendUnlessAsked(reply.input, blocked, claude, open)
        }
        return lock.withLock {
            // Answered already (a second tap), or replaced since the tap.
            if (shown == null || state !== shown) return@withLock Result.failure(PromptChangedException())
            suspend fun ifStill(keys: PaneKeys?): Result<Unit> {
                val at = turn()
                val current = readScreen(keys).getOrElse { return Result.failure(it) }
                // Being read anew: asked meanwhile, maybe in the same words.
                if (state !== shown) return Result.failure(PromptChangedException())
                // The status tells of another prompt before the state does, and the server before that.
                val sameTurn = turn() == shown.turn && (keys?.seq == null || shown.turn == null || keys.seq == shown.turn.seq)
                if (keys != null && sameTurn && current == shown.screen) return keys.press(reply.input, blocked())
                show(current, at)
                return Result.failure(PromptChangedException())
            }
            // Read in another turn: only looked at again, for the next tap.
            if (turn() != shown.turn) return@withLock ifStill(null)
            open { ifStill(it) }.onSuccess {
                answered = shown.screen
                state = State.Reading
                found = false
            }
        }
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
                        if (unseen == null) keys.press(input, false) else Result.failure(unseen)
                    }
                } finally { slow.cancel() }
            }
        } finally { end() }
    }

    /** Null without a prompt: the key [own] can go. */
    private suspend fun findUnseen(keys: PaneKeys, own: Any, blocked: () -> Boolean, claude: Boolean): Exception? {
        val rows = screenRows()
        val at = turn()
        val text = withTimeoutOrNull(CHECK_LIMIT_MS) { (keys.read ?: read)(rows.takeIf { it > 0 } ?: UNKNOWN_SCREEN_ROWS) }
        // The status can be ahead of what was read.
        if (blocked()) return UnseenPromptException.Waiting()
        if (check !== own) return UncheckedReplyException("something else came first.")
        if (text == null) return UncheckedReplyException("the pane couldn't be read in time.")
        val screen = text.getOrElse { return if (it is KeysNotSentException) it else UncheckedReplyException("the pane couldn't be read (${it.message}).") }
        found = false
        if (!mayShowPrompt(screen, claude)) return null
        val known = if (rows > 0) parseScreenPrompt(screen, rows) else null
        show(known, at)
        found = true
        return if (known != null) UnseenPromptException.Found() else UnseenPromptException.Possible()
    }

    /** The key being checked, if any, must not go out any more. */
    fun abandonCheck() {
        check = null
        checking = false
    }

    private suspend fun readScreen(keys: PaneKeys? = null): Result<ScreenPrompt?> {
        val rows = screenRows()
        if (rows <= 0) return Result.success(null)
        return (keys?.read ?: read)(rows).map { parseScreenPrompt(it, rows) }
    }

    private fun show(screen: ScreenPrompt?, turn: Turn?) {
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
