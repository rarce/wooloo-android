package dev.herdroid.ui.terminal

import dev.herdroid.terminal.Cell
import dev.herdroid.terminal.SelectionCopy
import dev.herdroid.terminal.TerminalEmulator
import dev.herdroid.terminal.TerminalSelection
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class CopyTextTest {
    private val emu = TerminalEmulator(10, 3).apply { feed("\u001b[H\u001b[2J\u001b[1;1H\$ echo htt\u001b[2;1Hps://a.dev") }
    private val copy = SelectionCopy(emu, TerminalSelection.of(emu, Cell(0, 7), Cell(1, 9)))
    private var reads = 0

    @Test fun theReadJoinsTheRows() = runTest {
        assertEquals("https://a.dev", copyText(copy) { reads++; Result.success("\$ echo https://a.dev") })
        assertEquals(1, reads)
    }

    @Test fun aSlowReadLeavesThemOneLineEach() = runTest {
        assertEquals("htt\nps://a.dev", copyText(copy) { delay(CopyReadMillis + 1); Result.success("\$ echo https://a.dev") })
        assertEquals("one just in time counts", "https://a.dev", copyText(copy) { delay(CopyReadMillis - 1); Result.success("\$ echo https://a.dev") })
    }

    @Test fun aFailedReadLeavesThemOneLineEach() = runTest {
        assertEquals("htt\nps://a.dev", copyText(copy) { Result.failure(IllegalStateException("Not connected")) })
    }

    @Test fun rowsThatCanNotRunOnAreNotRead() = runTest {
        val short = TerminalEmulator(10, 3).apply { feed("ab\r\ncd") }
        assertEquals("ab\ncd", copyText(SelectionCopy(short, TerminalSelection.of(short, Cell(0, 0), Cell(1, 9)))) { reads++; Result.success("abcd") })
        assertEquals(0, reads)
    }
}
