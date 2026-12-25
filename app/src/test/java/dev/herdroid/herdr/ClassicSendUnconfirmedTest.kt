package dev.herdroid.herdr

import dev.herdroid.ssh.CommandChannel
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** What is said about a message, or keys, for classic herdr when its reply is lost: the pane may have them. */
class ClassicSendUnconfirmedTest {
    private var asked = 0

    private fun failures(open: () -> CommandChannel): List<Throwable> = runBlocking {
        val api = HerdrApi({ asked++; open() }, "default", null)
        listOf(runCatching { api.promptAgent("w1:p1", "fix the test") }, runCatching { api.sendText("w1:p1", "1") })
            .map { checkNotNull(it.exceptionOrNull()) { "It went through" } }
    }

    private fun answering(reply: String) = failures {
        object : CommandChannel {
            override val stdin = ByteArrayOutputStream()
            override val stdout = reply.byteInputStream()
            override val stderr = "".byteInputStream()
            override val isOpen = true
            override fun close() = Unit
        }
    }

    private fun refusing(code: String, message: String = "no") = answering("""{"id":"1","error":{"code":"$code","message":"$message"}}""")

    @Test(timeout = 10_000) fun aLostReplyLeavesItUnconfirmedAndIsNotRetried() {
        val (message, keys) = answering("")
        assertTrue("$message", message is MessageUnconfirmedException)
        assertTrue("$keys", keys is KeysUnconfirmedException)
        assertEquals("Delivery unconfirmed. Check the terminal output before sending again.", message.message)
        assertEquals(message.message, keys.message)
        assertEquals("one request each", 2, asked)
    }

    /** herdr gives these for a message also when the text, or part of it, was typed. */
    @Test(timeout = 10_000) fun anErrorFromWhileItTypedLeavesAMessageUnconfirmed() {
        for (code in listOf("agent_prompt_failed", "timeout", "server_unavailable")) {
            val (message, _) = refusing(code)
            assertTrue("$code: $message", message is MessageUnconfirmedException)
        }
    }

    @Test(timeout = 10_000) fun herdrsRefusalIsAFailure() {
        for (code in listOf("agent_blocked", "agent_not_ready", "agent_not_found")) {
            assertEquals(code, (refusing(code)[0] as? HerdrApiException)?.code)
        }
        // Given only before anything is typed.
        assertEquals("pane_send_failed", (refusing("pane_send_failed")[1] as? HerdrApiException)?.code)
        refusing("server_unavailable", "server is shutting down").forEach { assertTrue("$it", it is HerdrApiException) }
    }

    @Test(timeout = 10_000) fun beforeItIsSentItJustFailed() =
        failures { throw IOException("No channel") }.forEach { assertEquals("No channel", it.message) }
}
