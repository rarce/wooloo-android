package dev.herdroid.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PerPromptTest {
    private var time = 0L
    private var made = 0
    private val place = PerPrompt({ time }) { ++made }
    private fun at(asks: String?, after: Long = 20) = place.at(asks?.let { PromptAsks(it) }).also { time += after }

    @Test fun itIsKeptOverSeveralHalfDrawnFrames() {
        val own = at("touch a")
        for (frames in listOf(listOf("touch"), listOf("tou", "touch"), listOf("tou", null, "touch", "to", "touch "))) {
            frames.forEach(::at)
            assertEquals("$frames", own, at("touch a"))
        }
    }

    @Test fun anotherPromptGetsItsOwnAndTheFirstIsOverAfterAMoment() {
        val first = at("touch a", after = 1_000)
        val second = at("rm a", after = 300)
        assertNotEquals(first, second)
        assertNotEquals("too late", first, at("touch a"))
        assertEquals("not too late", second, at("rm a"))
    }

    @Test fun nothingIsBackOnceCleared() {
        val own = at("touch a")
        at("touch")
        place.clear()
        assertNotEquals(own, at("touch a"))
    }
}
