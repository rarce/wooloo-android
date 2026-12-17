package dev.herdroid.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RoutesTest {
    @Test fun routeArgumentsRoundTripSpecialCharacters() {
        val samples = listOf(
            "100%done",
            "c++",
            "%0",
            "a/b c",
            "café 🚀",
            "__unfiled__",
        )
        for (sample in samples) {
            val spaceArg = Routes.space("host-1", sample).substringAfterLast("/")
            assertEquals(sample, Routes.decodeArg(spaceArg))

            val terminalArg = Routes.terminal("host-1", sample).substringAfterLast("/")
            assertEquals(sample, Routes.decodeArg(terminalArg))
        }
        assertEquals("", Routes.decodeArg(null))
        assertEquals("", Routes.decodeArg(""))
    }
}
