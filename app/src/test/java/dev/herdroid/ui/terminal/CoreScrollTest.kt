package dev.herdroid.ui.terminal

import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.herdr.CoreTerminalStream
import dev.herdroid.herdr.MouseAction
import dev.herdroid.herdr.TerminalEvent
import dev.herdroid.herdr.TerminalStream
import dev.herdroid.terminal.KittyImage
import dev.herdroid.terminal.KittySnapshot
import dev.herdroid.terminal.TerminalEmulator
import dev.herdroid.terminal.corePaint
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** A scroll gesture on a pane whose server can't scroll it (herdr-core) types only what the app asked for. */
@OptIn(ExperimentalCoroutinesApi::class)
class CoreScrollTest {
    private val connection = FakeConnection()
    private lateinit var controller: TerminalController

    @Before fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        controller = TerminalController(connection, "pane")
    }

    @After fun tearDown() {
        controller.dispose()
        Dispatchers.resetMain()
    }

    private suspend fun live(serverScroll: Boolean = false, observe: Boolean = false, screen: String = ""): FakeStream {
        connection.serverScroll = serverScroll
        if (observe) controller.setObserveOnly(true)
        controller.onGridSize(80, 24, 8, 16)
        await { connection.opened.isNotEmpty() }
        val stream = connection.opened.last()
        stream.frames.send(TerminalEvent.Frame(1, 80, 24, true, screen.toByteArray()))
        await { controller.state == PaneState.Live }
        return stream
    }

    @Test(timeout = 10_000) fun theAlternateScreenWithoutAlternateScrollGetsNoKeys(): Unit = runBlocking {
        val stream = live(screen = "\u001b[?1049h")
        controller.scroll(up = true, lines = 3, column = 0, row = 0)
        delay(50)
        assertEquals(emptyList<String>(), stream.sent)
    }

    @Test(timeout = 10_000) fun alternateScrollGetsCursorKeys(): Unit = runBlocking {
        val stream = live(screen = "\u001b[?1049h\u001b[?1007h")
        controller.scroll(up = true, lines = 2, column = 0, row = 0)
        assertEquals(listOf("\u001b[A\u001b[A"), stream.sent)
    }

    @Test(timeout = 10_000) fun mouseTrackingGetsWheelEvents(): Unit = runBlocking {
        val stream = live(screen = "\u001b[?1049h\u001b[?1002h\u001b[?1006h")
        controller.scroll(up = false, lines = 1, column = 4, row = 7)
        assertEquals(listOf("\u001b[<65;5;8M"), stream.sent)
    }

    @Test(timeout = 10_000) fun watchingSendsNothing(): Unit = runBlocking {
        val stream = live(observe = true, screen = "\u001b[?1049h\u001b[?1007h\u001b[?1000h")
        controller.scroll(up = true, lines = 1, column = 0, row = 0)
        delay(50)
        assertEquals(emptyList<String>(), stream.sent)
    }

    @Test(timeout = 10_000) fun classicHerdrStillScrollsOnTheServer(): Unit = runBlocking {
        val stream = live(serverScroll = true, screen = "\u001b[?1049h")
        controller.scroll(up = true, lines = 3, column = 2, row = 1)
        assertEquals(listOf(Triple(true, 3, 2 to 1)), stream.scrolls)
        assertTrue(stream.sent.isEmpty())
    }

    /** As Antigravity's chat: on the primary screen, without the mouse. */
    @Test(timeout = 10_000) fun aDragUpOnThePrimaryScreenReadsItsHistoryOnce(): Unit = runBlocking {
        val shown = mutableListOf<TerminalEmulator>()
        controller.onHistory = { shown += it }
        val stream = live(screen = "\u001b[?1049h\u001b[?1049l> ")
        controller.scroll(up = false, lines = 1, column = 0, row = 0)
        assertEquals("down there is nothing", 0, connection.reads)
        val history = CompletableDeferred<TerminalEmulator?>()
        connection.history = { history.await() }
        repeat(5) { controller.scroll(up = true, lines = 1, column = 0, row = 0) }
        assertTrue(controller.historyLoading)
        val tall = TerminalEmulator(80, 40)
        history.complete(tall)
        await { !controller.historyLoading }
        assertEquals(1, connection.reads)
        assertEquals(listOf(tall), shown)
        assertEquals("nothing is typed", emptyList<String>(), stream.sent)
    }

    @Test(timeout = 10_000) fun watchingReadsTheHistoryToo(): Unit = runBlocking {
        live(observe = true)
        controller.scroll(up = true, lines = 1, column = 0, row = 0)
        assertEquals(1, connection.reads)
    }

    @Test(timeout = 10_000) fun aPaneWithoutHistoryIsNotAskedAgainAtOnce(): Unit = runBlocking {
        controller.onHistory = { error("nothing to show") }
        live()
        repeat(5) { controller.scroll(up = true, lines = 1, column = 0, row = 0) }
        assertEquals(1, connection.reads)
    }

    @Test(timeout = 10_000) fun typingCallsOffAHistoryOnItsWay(): Unit = runBlocking {
        controller.onHistory = { error("over what is typed") }
        live()
        val history = CompletableDeferred<TerminalEmulator?>()
        connection.history = { history.await() }
        controller.scroll(up = true, lines = 1, column = 0, row = 0)
        controller.input("a")
        await { !controller.historyLoading }
        history.complete(TerminalEmulator(80, 40))
        delay(50)
    }

    @Test(timeout = 10_000) fun aFailedReadIsTold(): Unit = runBlocking {
        var failed = 0
        controller.onHistoryFailed = { failed++ }
        connection.history = { throw java.io.IOException("no") }
        live()
        controller.scroll(up = true, lines = 1, column = 0, row = 0)
        assertEquals(1, failed)
    }

    @Test(timeout = 10_000) fun theHistoryIsReadFromTheFirstPaintOfAStream(): Unit = runBlocking {
        fun stream(paint: ByteArray) = FakeStream(true, false).apply {
            frames.trySend(TerminalEvent.Frame(1, 20, 5, true, byteArrayOf()))
            frames.trySend(TerminalEvent.Frame(2, 0, 0, false, paint.copyOf(30)))
            frames.trySend(TerminalEvent.Frame(3, 0, 0, false, paint.copyOfRange(30, paint.size)))
        }
        val opened = stream(corePaint(List(30) { "line $it" }, 5))
        val tall = CoreTerminalStream.readHistory(opened)!!
        assertEquals(List(30) { "line $it" }, (0 until tall.rows).map(tall::rowText))
        assertTrue(opened.isClosed)
        assertEquals(null, CoreTerminalStream.readHistory(stream(corePaint(List(5) { "line $it" }, 5))))
        assertEquals("a full-screen program is up", null, CoreTerminalStream.readHistory(
            stream(String(corePaint(List(30) { "line $it" }, 5)).replace("\u001b[?9001l", "\u001b[?1049h\u001b[?9001l").toByteArray())))
    }

    @Test(timeout = 10_000) fun readHistoryPreservesKittyImages(): Unit = runBlocking {
        val snapshot = KittySnapshot(
            listOf(KittyImage(42, KittyImage.Format.PNG, byteArrayOf(1, 2, 3), 8, 8)),
            mapOf(42 to (2 to 1)),
        )
        val cell = "\udbfb\udeee"
        val placeholderLine = "\u001b[38;5;42m$cell\u0305\u0305$cell\u001b[0m"
        val paint = corePaint(listOf(placeholderLine) + List(10) { "line $it" }, 5)
        val stream = FakeStream(true, false).apply {
            frames.trySend(TerminalEvent.Frame(1, 20, 5, true, paint))
        }
        val tall = CoreTerminalStream.readHistory(stream, snapshot)!!
        assertEquals(42, tall.imageAt(0, 0)?.id)
    }

    @Test(timeout = 10_000) fun readHistoryClosesStreamOnCancel(): Unit = runBlocking {
        val stream = FakeStream(true, false)
        stream.frames.trySend(TerminalEvent.Frame(1, 20, 5, true, byteArrayOf()))
        val job = launch { CoreTerminalStream.readHistory(stream) }
        delay(50)
        job.cancel()
        job.join()
        assertTrue(stream.isClosed)
    }

    @Test(timeout = 10_000) fun aPaneThatClosedIsNotPainted(): Unit = runBlocking {
        val stream = live()
        delay(1_100)
        assertTrue(controller.painted)
        stream.frames.send(TerminalEvent.Closed("pane exited"))
        await { controller.state is PaneState.Closed }
        assertFalse(controller.painted)
    }

    /** Its first paint counts from its first frame, however long the stream took to bring it. */
    @Test(timeout = 10_000) fun aFirstFrameLateAfterTheOpenStillWaitsForThePaint(): Unit = runBlocking {
        controller.onGridSize(80, 24, 8, 16)
        await { connection.opened.isNotEmpty() }
        delay(1_100)
        connection.opened.last().frames.send(TerminalEvent.Frame(1, 80, 24, true, byteArrayOf()))
        await { controller.state == PaneState.Live }
        assertFalse(controller.painted)
    }

    /** It reopens at the pane's new size while it stays Live: what the pane shows waits for its new paint. */
    @Test(timeout = 10_000) fun aWatchersQuietReopenWaitsForItsPaintAgain(): Unit = runBlocking {
        live(observe = true)
        delay(1_100)
        assertTrue(controller.painted)
        val opened = connection.opened.size
        controller.setPaneSize(100, 30)
        await { connection.opened.size > opened }
        assertEquals(PaneState.Live, controller.state)
        assertFalse(controller.painted)
    }

    private suspend fun await(condition: () -> Boolean) = withTimeout(3000) {
        while (!condition()) delay(5)
    }

    private class FakeConnection : TerminalConnection {
        override val status = MutableStateFlow<ConnectionStatus>(ConnectionStatus.Connected)
        override val isLive get() = true
        val opened = CopyOnWriteArrayList<FakeStream>()
        var serverScroll = false
        var reads = 0
        var history: suspend () -> TerminalEmulator? = { null }
        override suspend fun readHistory(paneId: String, cols: Int, rows: Int, images: KittySnapshot?): TerminalEmulator? {
            reads++; return history()
        }
        override suspend fun openTerminal(paneId: String, cols: Int, rows: Int, takeover: Boolean,
                                          readOnly: Boolean, scope: CoroutineScope): TerminalStream =
            FakeStream(readOnly, serverScroll).also { opened += it }
    }

    private class FakeStream(override val readOnly: Boolean, override val supportsServerScroll: Boolean) : TerminalStream {
        val frames = Channel<TerminalEvent>(Channel.UNLIMITED)
        val sent = CopyOnWriteArrayList<String>()
        val scrolls = CopyOnWriteArrayList<Triple<Boolean, Int, Pair<Int?, Int?>>>()
        override var isClosed = false
        override val events get() = frames.receiveAsFlow()
        override fun input(text: String) { sent += text }
        override fun tryInput(text: String): Boolean { sent += text; return true }
        override fun inputBytes(bytes: ByteArray) { sent += String(bytes, Charsets.ISO_8859_1) }
        override fun resize(cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) = Unit
        override fun scroll(up: Boolean, lines: Int, column: Int?, row: Int?) { scrolls += Triple(up, lines, column to row) }
        override fun mouse(action: MouseAction, column: Int, row: Int, button: String) = Unit
        override fun click(column: Int, row: Int) = Unit
        override fun close() { isClosed = true }
    }
}
