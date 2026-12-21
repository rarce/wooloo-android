package dev.herdroid.terminal

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollInputTest {
    private fun emulator(vararg sequences: String, cols: Int = 80, rows: Int = 24) =
        TerminalEmulator(cols, rows).apply { sequences.forEach { feed(it) } }

    private fun scroll(emu: TerminalEmulator, up: Boolean = true, lines: Int = 1, column: Int? = 9, row: Int? = 4,
                       watching: Boolean = false) = ScrollInput.encode(emu, up, lines, column, row, watching)

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test fun theEmulatorTracksEachMouseModeAndAlternateScroll() {
        for (mode in listOf(9, 1000, 1002, 1003)) {
            val emu = emulator("\u001b[?${mode}h")
            assertEquals(mode, emu.mouseTracking)
            emu.feed("\u001b[?${mode}l")
            assertEquals(0, emu.mouseTracking)
        }
        val emu = emulator("\u001b[?1000h\u001b[?1002h")
        assertEquals("The last mode wins", 1002, emu.mouseTracking)
        emu.feed("\u001b[?1000l")
        assertEquals("Resetting another mode leaves the current one", 1002, emu.mouseTracking)
        emu.feed("\u001b[?1006;1007h")
        assertTrue(emu.mouseSgr)
        assertTrue(emu.alternateScroll)
        emu.feed("\u001b[?1006;1007l")
        assertFalse(emu.mouseSgr)
        assertFalse(emu.alternateScroll)
    }

    @Test fun aResetClearsEveryMode() {
        val emu = emulator("\u001b[?1049h\u001b[?1003h\u001b[?1006h\u001b[?1007h")
        emu.feed("\u001bc")
        assertFalse(emu.alternateScreen)
        assertEquals(0, emu.mouseTracking)
        assertFalse(emu.mouseSgr)
        assertFalse(emu.alternateScroll)
    }

    @Test fun thePrimaryScreenGetsNothing() {
        assertNull(scroll(emulator()))
        assertNull("1007 only applies to the alternate screen", scroll(emulator("\u001b[?1007h")))
    }

    @Test fun theAlternateScreenGetsNoKeysUnlessTheAppAskedForThem() {
        // Claude Code's prompt, a REPL or a shell would walk its history on ↑.
        assertNull(scroll(emulator("\u001b[?1049h"), lines = 3))
    }

    @Test fun alternateScrollTurnsTheWheelIntoCursorKeys() {
        val emu = emulator("\u001b[?1049h\u001b[?1007h")
        assertEquals("\u001b[A\u001b[A\u001b[A", String(scroll(emu, up = true, lines = 3)!!))
        assertEquals("\u001b[B", String(scroll(emu, up = false, lines = 1)!!))
    }

    @Test fun mouseTrackingGetsSgrWheelEventsAtTheTouchedCell() {
        val emu = emulator("\u001b[?1000h\u001b[?1006h")
        assertEquals("\u001b[<64;10;5M\u001b[<64;10;5M", String(scroll(emu, up = true, lines = 2)!!))
        assertEquals("\u001b[<65;10;5M", String(scroll(emu, up = false)!!))
        // Mouse reports win over alternate scroll.
        emu.feed("\u001b[?1049h\u001b[?1007h")
        assertEquals("\u001b[<64;10;5M", String(scroll(emu)!!))
    }

    @Test fun mouseTrackingWithoutSgrGetsX10WheelEvents() {
        val emu = emulator("\u001b[?1002h")
        assertArrayEquals(bytes(0x1b, '['.code, 'M'.code, 32 + 64, 32 + 10, 32 + 5), scroll(emu, up = true))
        assertArrayEquals(bytes(0x1b, '['.code, 'M'.code, 32 + 65, 32 + 10, 32 + 5), scroll(emu, up = false))
    }

    @Test fun x10CoordinatesAreClampedAndStaySingleBytes() {
        val emu = emulator("\u001b[?1000h", cols = 300, rows = 250)
        val event = scroll(emu, column = 299, row = 249)!!
        assertEquals(6, event.size)
        assertEquals(255, event[4].toInt() and 0xff)
        assertEquals(255, event[5].toInt() and 0xff)
    }

    @Test fun anUnknownCellIsTheMiddleOfTheScreen() {
        val emu = emulator("\u001b[?1003h\u001b[?1006h")
        assertEquals("\u001b[<64;41;13M", String(scroll(emu, column = null, row = null)!!))
    }

    @Test fun x10PressOnlyTrackingGetsNoWheel() {
        assertNull(scroll(emulator("\u001b[?9h")))
        assertEquals("\u001b[A", String(scroll(emulator("\u001b[?9h\u001b[?1049h\u001b[?1007h"))!!))
    }

    @Test fun watchingSendsNothing() {
        assertNull(scroll(emulator("\u001b[?1000h\u001b[?1006h"), watching = true))
        assertNull(scroll(emulator("\u001b[?1049h\u001b[?1007h"), watching = true))
    }

    @Test fun aFlingStaysBounded() {
        val emu = emulator("\u001b[?1049h\u001b[?1007h")
        assertEquals(ScrollInput.MAX_LINES * 3, scroll(emu, lines = 500)!!.size)
        assertNull(scroll(emu, lines = 0))
    }
}
