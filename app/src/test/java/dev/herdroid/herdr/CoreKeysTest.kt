package dev.herdroid.herdr

import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import dev.herdroid.connection.PaneKeys
import dev.herdroid.connection.PaneLook
import dev.herdroid.ui.components.AgentKeyReplies
import dev.herdroid.ui.components.CancelInputs
import dev.herdroid.ui.components.PromptChangedException
import dev.herdroid.ui.components.QuickReply
import dev.herdroid.ui.session.PanePrompt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

class CoreKeysTest {
    /** `hc connect`, as far as attaching for keys goes. Logs each request and frame it gets. */
    private class Hc(
        val automatic: Boolean = true, val refuse: String? = null, val closing: ByteArray? = byteArrayOf(), val hold: CountDownLatch? = null, val screen: String = "the screen",
        val turn: Int? = 9, val turnNow: Int? = turn, val status: String? = """{"state":"blocked"}""", val statusNow: String? = status,
        val getFirst: Boolean = false, val refuseGet: Boolean = false, val on: (String) -> Unit = {},
    ) : RemoteShell {
        val log = CopyOnWriteArrayList<String>()
        @Volatile var closed = false
        override val isConnected = true
        override fun close() = Unit

        override suspend fun exec(command: String): CommandChannel {
            val toApp = PipedOutputStream()
            val fromApp = PipedInputStream(1 shl 16)
            val channel = object : CommandChannel {
                override val stdout = PipedInputStream(toApp, 1 shl 16)
                override val stdin = PipedOutputStream(fromApp)
                override val stderr = byteArrayOf().inputStream()
                override val isOpen get() = !closed
                override fun close() { closed = true; toApp.close() }
            }
            Thread { try { serve(DataInputStream(fromApp), DataOutputStream(toApp)) } catch (_: IOException) { } finally { runCatching { toApp.close() } } }
                .apply { isDaemon = true }.start()
            return channel
        }

        private fun record(turn: Int?, status: String?) =
            listOfNotNull(""""cols":80,"rows":24""", turn?.let { """"turn":$it""" }, status?.let { """"status":$it""" }).joinToString(",", "{", "}")

        private fun DataOutputStream.frame(channel: Int, kind: Int, bytes: ByteArray) {
            writeInt(Integer.reverseBytes(channel)); writeByte(kind); writeInt(Integer.reverseBytes(bytes.size)); write(bytes); flush()
        }

        /** Sent once both came: the app waits for neither before it asks for the other. */
        private val replies = mutableListOf<String>()

        private fun serve(input: DataInputStream, output: DataOutputStream) {
            while (input.readUnsignedByte() != 10) { }
            output.writeBytes("""{"id":1,"result":{"generation":1,"framed":true,"features":[${if (automatic) "\"automatic_input\"" else ""}]}}""" + "\n")
            output.flush()
            while (true) {
                val channel = Integer.reverseBytes(input.readInt())
                val kind = input.readUnsignedByte()
                val bytes = ByteArray(Integer.reverseBytes(input.readInt())).also(input::readFully)
                if (channel != 0) {
                    log += "$kind ${if (kind == 1) "credit" else bytes.decodeToString()}"
                    if (kind == 2) { hold?.await(); output.frame(5, 2, closing ?: throw EOFException()) }
                    continue
                }
                val request = bytes.decodeToString()
                log += request.substringAfter("\"method\":")
                on(request.substringAfter("terminal.").substringBefore("\""))
                if ("terminal.attach" in request) {
                    if (refuse != null) { output.frame(0, 0, """{"id":2,"error":{"message":"$refuse"}}""".toByteArray()); continue }
                    output.frame(0, 0, """{"id":2,"result":{"channel":5,"automatic_input":$automatic,"terminal":${record(turn, status)}}}""".toByteArray())
                    output.frame(5, 0, "the first paint".toByteArray())
                } else {
                    val id = Regex(""""id":(\d+)""").find(request)!!.groupValues[1].toInt()
                    val reply = if ("terminal.read" in request) buildJsonObject { put("id", id); putJsonObject("result") { put("text", screen) } }.toString()
                        else if (refuseGet) """{"id":$id,"error":{"message":"no"}}"""
                        else """{"id":$id,"result":${record(turnNow, statusNow)}}"""
                    replies += reply
                    if (replies.size == 2) {
                        // Someone else's, which is no reply to either.
                        (listOf("""{"id":99,"result":{"text":"another"}}""") + if (getFirst) replies.reversed() else replies)
                            .forEach { output.frame(0, 0, it.toByteArray()) }
                        replies.clear()
                    }
                }
            }
        }
    }

    private suspend fun Hc.press(input: String, answers: Boolean = true) = CoreSession(this, "mobile").keys("t1") { it.press(input, answers) }

    @Test(timeout = 20_000) fun aLastLookThenTheKeysThenCoreHasThem(): Unit = runBlocking {
        val hc = Hc()
        CoreSession(hc, "mobile").keys("t1") {
            val look = it.look()
            assertEquals(listOf("the screen", 9L, true), listOf(look.text, look.turn, look.blocked))
            it.press("\u001b[B\u001b[B\r", answers = true)
        }
        assertEquals(listOf(
            // No size: the terminal keeps its own.
            """"terminal.attach","params":{"terminal":"t1","cols":0,"rows":0,"history":0,"observe":false,"resumed":true}}""",
            // The screen alone, never scrolled.
            """"terminal.read","params":{"terminal":"t1","lines":0}}""",
            """"terminal.get","params":{"terminal":"t1"}}""",
            // With Enter, as typed: see answerKind.
            "1 credit", "0 \u001b[B\u001b[B\r", "2 ",
        ), hc.log.toList())
        assertTrue(hc.closed)
    }

    /** Never through terminal.send, which pastes and presses Enter, nor terminal.keys, which can press them later. */
    @Test(timeout = 20_000) fun everyKeyGoesAsItIsAndOnce(): Unit = runBlocking {
        for (input in AgentKeyReplies.map { it.input } + "1") {
            for ((automatic, answers) in listOf(true to true, true to false, false to true)) {
                val kind = if (automatic && answers && '\r' !in input) 6 else 0
                val hc = Hc(automatic)
                hc.press(input, answers)
                assertEquals(listOf("$kind $input", "2 "), hc.log.filter { it != "1 credit" }.drop(1))
            }
        }
    }

    @Test(timeout = 20_000) fun withoutAnAttachNothingIsPressedAndItSaysSo(): Unit = runBlocking {
        val gone = Hc(refuse = "t1 has finished")
        var used = false
        val refused = runCatching { CoreSession(gone, "mobile").keys("t1") { used = true } }.exceptionOrNull()
        assertTrue("$refused", refused is KeysNotSentException && "t1 has finished" in refused.message!!)
        val offline = object : RemoteShell {
            override val isConnected = false
            override fun close() = Unit
            override suspend fun exec(command: String): CommandChannel = throw IOException("offline")
        }
        val failed = runCatching { CoreSession(offline, "mobile").keys("t1") { used = true } }.exceptionOrNull()
        assertTrue("$failed", failed is KeysNotSentException && failed.message!!.startsWith("Not sent: "))
        assertTrue(!used && gone.closed)
    }

    @Test(timeout = 20_000) fun withoutCoresReplyTheKeysAreUnconfirmed(): Unit = runBlocking {
        // Cut off, or the terminal ended by itself.
        for (closing in listOf(null, """{"reason":"exited"}""".toByteArray())) {
            val hc = Hc(closing = closing)
            assertTrue(runCatching { hc.press("1") }.exceptionOrNull() is KeysUnconfirmedException)
            assertEquals("once", 1, hc.log.count { it == "6 1" })
        }
    }

    /** The screen can go away right after the tap: a channel closed before Core took the key would lose it. */
    @Test(timeout = 20_000) fun aKeyOnItsWayIsNotCutOff(): Unit = runBlocking {
        val hold = CountDownLatch(1)
        val hc = Hc(hold = hold)
        val done = CompletableDeferred<Boolean>()
        val tap = CoroutineScope(Dispatchers.IO).launch {
            CoreSession(hc, "mobile").keys("t1") { it.press("1", answers = true); done.complete(!hc.closed) }
        }
        while ("2 " !in hc.log) Thread.sleep(2)
        tap.cancel()
        Thread.sleep(50)
        assertTrue("still open", !hc.closed)
        hold.countDown()
        tap.join()
        assertTrue(hc.closed)
    }

    /** Synthetic. */
    private fun asking(command: String) = "${"─".repeat(60)}\n Bash command\n   $command\n Do you want to proceed?\n" +
        " ❯ 1. Yes\n   2. No\n\n Esc to cancel"

    /** Another question can come at any step, and each way to know of it is enough. */
    @Test(timeout = 20_000) fun aChangeAtAnyStepBeforeTheKeysHoldsThem(): Unit = runBlocking {
        val asked = asking("npm test")
        suspend fun tap(screen: String = asked, turn: Int = 9, turnNow: Int = turn, getFirst: Boolean = false, changesOn: String? = null): Pair<Result<Unit>, List<String>> {
            var seq = 9L
            val prompt = PanePrompt({ 50 }, { PanePrompt.Turn(AgentStatus.BLOCKED, seq) }) { Result.success(asked) }
            prompt.refresh()
            val shown = prompt.state as PanePrompt.State.Shown
            if (changesOn == "tap") seq++
            val hc = Hc(screen = screen, turn = turn, turnNow = turnNow, getFirst = getFirst, on = { if (it == changesOn) seq++ })
            val result = prompt.send(QuickReply("1 Yes", "1"), shown, { true }, claude = true) { use ->
                runCatching {
                    CoreSession(hc, "mobile").keys("t1") { keys ->
                        use(keys.asPaneKeys()).getOrThrow()
                    }
                }
            }
            return result to hc.log.filter { it != "1 credit" }.map { it.substringAfter("terminal.").substringBefore("\"") }
        }
        for (getFirst in listOf(false, true)) assertEquals(listOf("attach", "read", "get", "6 1", "2 "), tap(getFirst = getFirst).also { assertTrue(it.first.isSuccess) }.second)
        val held = mapOf(
            "before the tap" to tap(changesOn = "tap"), "while attaching" to tap(changesOn = "attach"), "while reading" to tap(changesOn = "read"),
            "known to the server" to tap(turn = 10),
            "asked in the same words since the attach" to tap(turnNow = 10), "the same, told before the text" to tap(turnNow = 10, getFirst = true),
            "on the screen" to tap(screen = asking("rm a")),
        )
        for ((step, tapped) in held) {
            assertTrue(step, tapped.first.exceptionOrNull() is PromptChangedException)
            assertTrue("$step: ${tapped.second}", tapped.second.all { it == "attach" || it == "read" || it == "get" })
        }
    }

    /** Answered elsewhere: until the agent ends its turn, neither that nor maybe the screen has changed. */
    @Test(timeout = 20_000) fun anAgentThatWentOnGetsNoAnswer(): Unit = runBlocking {
        val asked = asking("npm test")
        val blocked = """{"state":"blocked"}"""
        val working = """{"state":"working"}"""
        suspend fun tap(status: AgentStatus, attached: String?, now: String?): Pair<Boolean, Boolean> {
            val prompt = PanePrompt({ 50 }, { PanePrompt.Turn(status, 9) }) { Result.success(asked) }
            prompt.refresh()
            val hc = Hc(screen = asked, status = attached, statusNow = now)
            val result = prompt.send(QuickReply("1 Yes", "1"), prompt.state as PanePrompt.State.Shown, { status == AgentStatus.BLOCKED }, claude = true) { use ->
                runCatching { CoreSession(hc, "mobile").keys("t1") { use(it.asPaneKeys()).getOrThrow() } }
            }
            val pressed = hc.log.any { it == "0 1" || it == "6 1" }
            assertEquals(pressed, result.isSuccess)
            if (!pressed) assertTrue(result.exceptionOrNull() is PromptChangedException)
            return pressed to (prompt.state is PanePrompt.State.Shown)
        }
        assertEquals("then it can be tapped again", false to true, tap(AgentStatus.BLOCKED, blocked, working))
        assertEquals("known from the attach only", false to true, tap(AgentStatus.BLOCKED, working, null))
        assertEquals("asked since the attach", true, tap(AgentStatus.BLOCKED, working, blocked).first)
        assertEquals("a status that isn't known", true, tap(AgentStatus.BLOCKED, null, null).first)
        // A question that its status doesn't tell of, found by a key.
        assertEquals("busy all along", true, tap(AgentStatus.WORKING, working, working).first)
    }

    private fun CoreKeys.asPaneKeys() = PaneKeys({ _ -> runCatching { look().let { PaneLook(it.text, it.turn, it.blocked, it.working) } } }) { input, answers ->
        runCatching { press(input, answers) }
    }

    /** As typed by a person (0), except what a question known to be up takes for sure (6). */
    @Test(timeout = 20_000) fun whatEachKeyGoesInAs(): Unit = runBlocking {
        val asked = asking("npm test")
        suspend fun kind(key: QuickReply, blocked: Boolean): String {
            val prompt = PanePrompt({ 50 }) { Result.success(asked) }
            if (blocked) prompt.refresh()
            val hc = Hc(screen = if (blocked) asked else "$ ", status = if (blocked) """{"state":"blocked"}""" else null)
            assertTrue(prompt.send(key, prompt.state as? PanePrompt.State.Shown, { blocked }, claude = true) { use ->
                runCatching { CoreSession(hc, "mobile").keys("t1") { use(it.asPaneKeys()).getOrThrow() } }
            }.isSuccess)
            return hc.log.single { it.endsWith(" ${key.input}") }.substringBefore(" ")
        }
        for (key in AgentKeyReplies) {
            assertEquals(key.label, "0", kind(key, blocked = false))
            assertEquals(key.label, if (key.input in CancelInputs || '\r' in key.input) "0" else "6", kind(key, blocked = true))
        }
        assertEquals("6", kind(QuickReply("1 Yes", "1"), blocked = true))
    }

    /**
     * Only typed input moves Core's draft, and a typed Enter sends it: a Submit under text typed in the terminal goes as
     * typed, or the text would hold the next message a minute. Without Enter an answer leaves no draft.
     */
    @Test(timeout = 20_000) fun anAnswerWithEnterGoesAsTypedAndOneWithoutDoesNot(): Unit = runBlocking {
        for ((input, kind) in listOf("\u001b[B\r" to 0, "\r" to 0, "1" to 6, "\u001b[A2" to 6, "\u001b[B\u001b[B" to 6)) {
            val hc = Hc(true)
            hc.press(input)
            assertEquals(input, listOf("$kind $input", "2 "), hc.log.filter { it != "1 credit" }.drop(1))
        }
    }

    @Test(timeout = 20_000) fun withoutAFreshTurnTheAttachsCounts(): Unit = runBlocking {
        suspend fun turn(hc: Hc) = CoreSession(hc, "mobile").keys("t1") { it.look().turn }
        assertEquals(9L, turn(Hc(turnNow = null)))
        assertEquals(9L, turn(Hc(refuseGet = true)))
        assertEquals(10L, turn(Hc(turn = null, turnNow = 10)))
        assertEquals(null, turn(Hc(turn = null)))
    }

    /** The app heard of no question, and the pane shows none that it knows. */
    @Test(timeout = 20_000) fun anAgentThatSaysItWaitsGetsNoKeyThatCouldAnswer(): Unit = runBlocking {
        val blocked = """{"state":"blocked","app":"claude"}"""
        suspend fun tap(key: QuickReply, status: String?, statusNow: String? = status, refuseGet: Boolean = false): Pair<Result<Unit>, List<String>> {
            val hc = Hc(screen = "Continue? (y/n)", status = status, statusNow = statusNow, refuseGet = refuseGet)
            val prompt = PanePrompt({ 50 }) { error("read elsewhere") }
            val result = prompt.send(key, null, { false }, claude = true) { use -> runCatching { CoreSession(hc, "mobile").keys("t1") { use(it.asPaneKeys()).getOrThrow() } } }
            return result to hc.log.filter { it.startsWith("0 ") || it.startsWith("6 ") }
        }
        assertEquals(listOf("\r", "\u001b", "\u0003", "y", "n", "\u001b[Z").sorted(), AgentKeyReplies.map { it.input }.sorted())
        for (key in AgentKeyReplies) {
            val goes = listOf("0 ${key.input}")
            for (tapped in listOf(tap(key, blocked), tap(key, blocked, refuseGet = true), tap(key, null, blocked), tap(key, blocked, null), tap(key, """{"state":"idle"}""", blocked))) {
                assertEquals(key.label, if (key.input in CancelInputs) goes else emptyList<String>(), tapped.second)
                if (key.input !in CancelInputs) assertEquals(key.label, "Not sent: the agent is waiting on a question you can't see here.", tapped.first.exceptionOrNull()?.message)
            }
            // Missing, unknown, or not in a form that this app knows.
            for (status in listOf(null, "null", """{"state":"pondering"}""", """{"state":"idle"}""", "[]", "7")) assertEquals("${key.label} $status", goes, tap(key, status).second)
            // It waited when attached, and no longer.
            for (state in listOf("idle", "working")) assertEquals("${key.label} $state", goes, tap(key, blocked, """{"state":"$state"}""").second)
        }
    }
}
