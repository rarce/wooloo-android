package dev.herdroid.terminal

import android.os.SystemClock

/**
 * Where the prompt a program waits on is: the row [start] that opens it, or null when it can't be told,
 * and what it [asks], which tells it from the next one. Null when nothing of that is on the screen.
 */
data class PromptPlace(val start: Int?, val asks: PromptAsks?)

/**
 * What a prompt asks, as [text]: only the end of it when the program [cut] its top off to fit. The next one
 * can read the same, all of it or what fits, so [turn] counts the times the program was seen past a prompt.
 */
data class PromptAsks(val text: String, val cut: Boolean = false, val turn: Int = 0) {
    /** Whether both can be the same prompt, which shows more or less of its top as it scrolls or resizes. */
    fun isSame(other: PromptAsks): Boolean = turn == other.turn &&
        if (cut || other.cut) text.endsWith(other.text) || other.text.endsWith(text) else text == other.text
}

/**
 * Something the user left as it is for one prompt, such as a scroll position: another prompt gets a new
 * one from [create]. Frames can catch the screen half redrawn, several in a row, reading as other prompts or
 * none, so one left less than [HALF_DRAWN_MILLIS] ago is back with its prompt.
 */
class PerPrompt<T>(private val now: () -> Long = SystemClock::uptimeMillis, private val create: () -> T) {
    private class Left<T>(val asks: PromptAsks, val value: T, val at: Long)

    private var asks: PromptAsks? = null
    private val left = ArrayDeque<Left<T>>()
    var value: T = create()
        private set

    /** [value] for the prompt that asks [next]; without one, still the last prompt's. */
    fun at(next: PromptAsks?): T {
        val last = asks
        if (next == null || next == last) return value
        if (last != null && !last.isSame(next)) {
            val time = now()
            left.removeAll { time - it.at >= HALF_DRAWN_MILLIS }
            val back = left.lastOrNull { it.asks.isSame(next) }
            if (back != null) left.remove(back)
            left += Left(last, value, time)
            value = if (back != null) back.value else create()
        }
        asks = next
        return value
    }

    fun clear() { asks = null; left.clear(); value = create() }

    private companion object { const val HALF_DRAWN_MILLIS = 250L }
}

/**
 * Thread-safe owner of a [TerminalEmulator]: frames are applied on an IO thread while the
 * view reads the grid on the UI thread.
 */
class TerminalModel {
    val lock = Any()
    val emulator = TerminalEmulator()

    /** The prompt on the screen as it is now. Set with every frame, holding [lock]. */
    var prompt: PromptPlace? = null
        set(value) {
            if (value?.asks != field?.asks) promptChanges++
            field = value
        }

    /**
     * Everything read of that prompt (its options, the focus, the ticks, its appearance), to tell it changed
     * though it asks the same. Set with every frame, holding [lock].
     */
    var promptRead: Any? = null
        set(value) {
            if (value != field) promptChanges++
            field = value
        }

    /** How many times [prompt] or [promptRead] changed, a change and its way back counted twice. */
    var promptChanges = 0L
        private set

    @Volatile
    var listener: (() -> Unit)? = null

    fun applyFrame(width: Int, height: Int, full: Boolean, bytes: ByteArray) {
        synchronized(lock) {
            if (width > 0 && height > 0 && (width != emulator.cols || height != emulator.rows)) {
                emulator.resize(width, height)
            }
            if (full) emulator.reset()
            emulator.feed(bytes)
        }
        listener?.invoke()
    }

    fun screenText(): String = synchronized(lock) { emulator.screenText() }
    fun linkAt(x: Int, y: Int): String? = synchronized(lock) { emulator.linkAt(x, y) }
    fun imageAt(x: Int, y: Int): KittyImage? = synchronized(lock) { emulator.imageAt(x, y) }
    fun rowText(y: Int): String = synchronized(lock) {
        if (y in 0 until emulator.rows) emulator.rowText(y) else ""
    }
}
