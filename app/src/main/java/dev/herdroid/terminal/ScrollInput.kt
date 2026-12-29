package dev.herdroid.terminal

/**
 * What a scroll gesture sends to a pane whose server can't scroll it (herdr-core): only what the
 * running app asked for. Wheel events when it tracks the mouse, cursor keys when it is in the
 * alternate screen with alternate scroll (DECSET 1007) on, and otherwise nothing: a swipe must never
 * type keys the app didn't ask for (an agent's prompt would walk its history).
 * What scrolled off the primary screen is shown by the app itself (`TerminalController.scroll`).
 */
object ScrollInput {
    const val MAX_LINES = 32
    private const val X10_MAX = 223

    /**
     * The bytes for scrolling [lines] lines at the cell ([column], [row]), zero-based; null cells fall
     * back to the middle of the screen. Null when nothing should be sent. Bytes, not text: legacy X10
     * coordinates past 95 are single bytes above 0x7f. Call with the model's lock held.
     */
    fun encode(emulator: TerminalEmulator, up: Boolean, lines: Int, column: Int?, row: Int?, watching: Boolean): ByteArray? {
        if (watching || lines <= 0) return null
        val count = lines.coerceAtMost(MAX_LINES)
        // Mode 9 (X10) reports presses only, never the wheel.
        val wheel = emulator.mouseTracking.let { it == 1000 || it == 1002 || it == 1003 }
        return when {
            wheel -> {
                val x = (column ?: (emulator.cols / 2)).coerceIn(0, emulator.cols - 1) + 1
                val y = (row ?: (emulator.rows / 2)).coerceIn(0, emulator.rows - 1) + 1
                val button = if (up) 64 else 65
                val event = if (emulator.mouseSgr) {
                    "\u001b[<$button;$x;${y}M".toByteArray()
                } else {
                    byteArrayOf(0x1b, '['.code.toByte(), 'M'.code.toByte(), (32 + button).toByte(),
                        (32 + x.coerceAtMost(X10_MAX)).toByte(), (32 + y.coerceAtMost(X10_MAX)).toByte())
                }
                repeat(event, count)
            }
            emulator.alternateScreen && emulator.alternateScroll ->
                repeat((if (up) "\u001b[A" else "\u001b[B").toByteArray(), count)
            else -> null
        }
    }

    private fun repeat(event: ByteArray, count: Int): ByteArray {
        val out = ByteArray(event.size * count)
        for (i in 0 until count) event.copyInto(out, i * event.size)
        return out
    }
}
