package dev.herdroid.ui.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.ui.terminal.ScreenPrompt
import kotlinx.coroutines.sync.Mutex
import java.util.WeakHashMap

/**
 * What the composers over one pane share, one after another: an answer that a closed one still has on its way ends
 * before the next one reads what is asked. Only for the main thread.
 */
internal class PaneLine(private val now: () -> Long = { 0L }) {
    /** Held while the prompt is read, and while an answer to it goes out. */
    val lock = Mutex()
    /** The prompt just answered, which the pane may still show for a moment. */
    var answered: ScreenPrompt? = null
        set(value) { field = value; answeredAt = now() }
    private var answeredAt = 0L
    /** Whether that was a box ticked. */
    var ticked = false
    /** Whether an answer is being written. */
    var writing = false
    /** How many composers are open over it. */
    internal var open = 0

    /** Nothing to wait for. */
    internal fun idle() = open == 0 && !lock.isLocked && (answered == null || now() - answeredAt >= DRAWN_WITHIN_MS)

    private companion object {
        /** An answer that isn't drawn by then won't be. */
        const val DRAWN_WITHIN_MS = 5_000L
    }
}

/** The [PaneLine]s of one connection. They outlive the screens, which can go while an answer is on its way. */
internal class PaneLines(private val now: () -> Long = android.os.SystemClock::uptimeMillis) {
    private val lines = mutableMapOf<String, PaneLine>()

    /** Set as a composer closed with boxes that didn't go out: for the screen that is up now, or the next one. */
    var dropped by mutableStateOf<Dropped?>(null)
        private set

    class Dropped(internal val at: Long)

    internal val size get() = lines.size

    /** For a composer that opens over [paneId], until it [leave]s. */
    fun enter(paneId: String): PaneLine {
        lines.values.removeAll { it.idle() }
        return lines.getOrPut(paneId) { PaneLine(now) }.also { it.open++ }
    }

    fun leave(paneId: String) {
        lines[paneId]?.let { it.open-- }
        lines.values.removeAll { it.idle() }
    }

    fun droppedTicks() { dropped = Dropped(now()) }

    /** Whether to tell of it, once: not on a screen that opens much later. */
    fun takeDropped(): Boolean {
        val at = dropped?.at ?: return false
        dropped = null
        return now() - at < TELL_WITHIN_MS
    }

    companion object {
        private const val TELL_WITHIN_MS = 5_000L
        private val shared = WeakHashMap<HerdrConnection, PaneLines>()
        fun of(connection: HerdrConnection): PaneLines = shared.getOrPut(connection) { PaneLines() }
    }
}
