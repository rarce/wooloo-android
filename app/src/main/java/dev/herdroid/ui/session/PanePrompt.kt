package dev.herdroid.ui.session

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.herdroid.ui.components.AgentKeyReplies
import dev.herdroid.ui.components.CancelInputs
import dev.herdroid.ui.components.PromptChangedException
import dev.herdroid.ui.components.QuickReply
import dev.herdroid.ui.components.UnseenPromptException
import dev.herdroid.ui.terminal.ScreenPrompt
import dev.herdroid.ui.terminal.mayShowPrompt
import dev.herdroid.ui.terminal.parseScreenPrompt
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The prompt a blocked agent waits on, for a composer without a terminal behind it: read from the
 * pane's recent output with [read], and read again right before anything answers it. [screenRows] is
 * the pane's height, or 0 while it isn't known: then nothing tells its screen from its history.
 */
@Stable
internal class PanePrompt(private val screenRows: () -> Int, private val read: suspend (lines: Int) -> Result<String>) {
    sealed interface State {
        data object Reading : State
        /** The pane couldn't be read, or shows no prompt whose question and options are known. */
        data object Unrecognized : State
        /** [screen] as read once: not equal to a later one, whose prompt can be another that reads the same. */
        class Shown(val screen: ScreenPrompt) : State
    }

    var state by mutableStateOf<State>(State.Reading)
        private set

    private val lock = Mutex()
    // The prompt just answered, which the pane may still show for a moment.
    private var answered: ScreenPrompt? = null

    /** Reads the prompt, giving the pane a moment to draw it. */
    suspend fun refresh() {
        state = State.Reading
        lock.withLock {
            var screen: ScreenPrompt? = null
            for (attempt in 1..READS) {
                screen = readScreen().getOrNull()
                if (screen != null && screen != answered) break
                if (attempt < READS) delay(READ_INTERVAL_MS)
            }
            answered = null
            show(screen)
        }
    }

    /**
     * Sends [reply] with [deliver]. With a prompt [shown] to the user, only if the pane still shows
     * that one: otherwise nothing is sent, and [state] has the new one. The keys that cancel always
     * go. The others, without a prompt shown, only if the agent isn't [blocked] on one now, nor its pane
     * may show one its status doesn't tell of yet.
     */
    suspend fun send(
        reply: QuickReply, shown: State.Shown?, blocked: Boolean, deliver: suspend (String) -> Result<Unit>,
    ): Result<Unit> {
        if (reply in AgentKeyReplies) {
            if (reply.input in CancelInputs) return deliver(reply.input)
            if (shown == null) {
                if (blocked) return Result.failure(UnseenPromptException())
                val text = read(screenRows().takeIf { it > 0 } ?: UNKNOWN_SCREEN_ROWS).getOrElse { return Result.failure(it) }
                if (mayShowPrompt(text)) return Result.failure(UnseenPromptException())
                return deliver(reply.input)
            }
        }
        return lock.withLock {
            // Answered already (a second tap), or replaced since the tap.
            if (shown == null || state !== shown) return@withLock Result.failure(PromptChangedException())
            val current = readScreen().getOrElse { return@withLock Result.failure(it) }
            if (current != shown.screen) {
                show(current)
                return@withLock Result.failure(PromptChangedException())
            }
            deliver(reply.input).onSuccess {
                answered = shown.screen
                state = State.Reading
            }
        }
    }

    private suspend fun readScreen(): Result<ScreenPrompt?> {
        val rows = screenRows()
        if (rows <= 0) return Result.success(null)
        return read(rows).map { parseScreenPrompt(it, rows) }
    }

    private fun show(screen: ScreenPrompt?) {
        state = if (screen == null) State.Unrecognized else State.Shown(screen)
    }

    private companion object {
        const val READS = 4
        const val READ_INTERVAL_MS = 400L
        /** Read of a pane whose height isn't known: a prompt at its end fits. */
        const val UNKNOWN_SCREEN_ROWS = 60
    }
}
