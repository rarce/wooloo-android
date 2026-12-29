package dev.herdroid.herdr

import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import dev.herdroid.ssh.closeBounded
import dev.herdroid.terminal.KittySnapshot
import dev.herdroid.terminal.TerminalEmulator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/**
 * A live `herdr-core` terminal stream backed by [CoreAttachment] framed RPC over SSH.
 */
class CoreTerminalStream private constructor(
    private val channel: CommandChannel,
    private val scope: CoroutineScope,
    private val target: String,
    private val initialCols: Int,
    private val initialRows: Int,
    override val readOnly: Boolean,
    history: Int = 0,
) : TerminalStream {
    private val attachment = CoreAttachment(channel, observing = readOnly, history = history)
    private val _events = Channel<TerminalEvent>(capacity = 32)
    private val seq = AtomicLong(0)
    private val resizeLock = Any()

    @Volatile private var closedReason: String? = null
    @Volatile private var explicitClose = false
    @Volatile private var ready = false
    private var pendingResize: Pair<Int, Int>? = null
    private var readerJob: Job? = null

    override val supportsServerScroll: Boolean = false

    @Volatile
    override var isClosed = false
        private set

    override val events: Flow<TerminalEvent> = flow {
        for (event in _events) emit(event)
        emit(TerminalEvent.Closed(closedReason, interrupted = !explicitClose))
    }

    private fun start() {
        readerJob = scope.launch(Dispatchers.IO) {
            var gotInitialSize = false
            var negotiatedSize = initialCols to initialRows
            try {
                attachment.run(
                    terminal = target,
                    cols = initialCols,
                    rows = initialRows,
                    onSize = { c, r ->
                        if (!validSize(c, r)) {
                            throw IOException("Unsupported terminal size (${c}x$r)")
                        }
                        if (!gotInitialSize) {
                            gotInitialSize = true
                            negotiatedSize = c to r
                            _events.send(
                                TerminalEvent.Frame(
                                    seq = seq.incrementAndGet(),
                                    width = c,
                                    height = r,
                                    full = true,
                                    bytes = byteArrayOf(),
                                ),
                            )
                        } else {
                            _events.send(
                                TerminalEvent.Frame(
                                    seq = seq.incrementAndGet(),
                                    width = c,
                                    height = r,
                                    full = false,
                                    bytes = byteArrayOf(),
                                ),
                            )
                        }
                    },
                    onData = { bytes ->
                        if (bytes.isNotEmpty()) {
                            _events.send(
                                TerminalEvent.Frame(
                                    seq = seq.incrementAndGet(),
                                    width = 0,
                                    height = 0,
                                    full = false,
                                    bytes = bytes,
                                ),
                            )
                        }
                    },
                    onReady = {
                        val pending = synchronized(resizeLock) {
                            ready = true
                            pendingResize.also { pendingResize = null }
                        }
                        if (pending != null && pending != negotiatedSize && !readOnly && !isClosed) {
                            attachment.resize(pending.first, pending.second)
                        }
                    },
                    // The local screen follows what the server is told, not what was asked for: a size
                    // replaced before it was sent changes nothing there, so nothing would redraw here.
                    // A full queue only makes the writer wait: what empties it never waits for the writer.
                    onResize = { c, r ->
                        _events.send(
                            TerminalEvent.Frame(
                                seq = seq.incrementAndGet(),
                                width = c,
                                height = r,
                                full = false,
                                bytes = byteArrayOf(),
                            ),
                        )
                    },
                )
                explicitClose = true
                closedReason = "Terminal closed"
            } catch (e: CoreAttachRejectedException) {
                explicitClose = true
                closedReason = e.message
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (!explicitClose) closedReason = closedReason ?: t.message
            } finally {
                isClosed = true
                channel.closeBounded()
                _events.close()
            }
        }
    }

    override fun input(text: String) {
        tryInput(text)
    }

    override fun tryInput(text: String): Boolean {
        if (text.isEmpty()) return true
        if (readOnly || isClosed || !ready) return false
        return attachment.type(text)
    }

    override fun tryAnswer(text: String): Boolean {
        if (text.isEmpty()) return true
        if (readOnly || isClosed || !ready) return false
        return attachment.answer(text)
    }

    override fun inputBytes(bytes: ByteArray) {
        if (bytes.isEmpty() || readOnly || isClosed || !ready) return
        attachment.writeBytes(bytes)
    }

    override fun reply(bytes: ByteArray) {
        if (bytes.isEmpty() || readOnly || isClosed || !ready) return
        attachment.reply(bytes)
    }

    override fun resize(cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) {
        if (readOnly || isClosed || !validSize(cols, rows)) return
        synchronized(resizeLock) {
            if (ready) attachment.resize(cols, rows) else pendingResize = cols to rows
        }
    }

    override fun scroll(up: Boolean, lines: Int, column: Int?, row: Int?) = Unit

    override fun mouse(action: MouseAction, column: Int, row: Int, button: String) = Unit

    override fun click(column: Int, row: Int) = Unit

    override fun close() {
        explicitClose = true
        isClosed = true
        readerJob?.cancel()
        scope.launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                withTimeoutOrNull(500) { readerJob?.join() }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    channel.closeBounded()
                    readerJob?.cancel()
                }
            }
        }
    }

    companion object {
        private const val MAX_DIM = 2048
        private const val MAX_CELLS = 262_144L

        private fun validSize(cols: Int, rows: Int): Boolean =
            cols in 1..MAX_DIM && rows in 1..MAX_DIM && cols.toLong() * rows <= MAX_CELLS

        internal fun fromChannel(
            channel: CommandChannel,
            scope: CoroutineScope,
            target: String,
            cols: Int,
            rows: Int,
            readOnly: Boolean = false,
            history: Int = 0,
        ): CoreTerminalStream =
            CoreTerminalStream(channel, scope, target, cols, rows, readOnly, history).also { it.start() }

        /** How many lines above the screen [readHistory] asks for: some 100 KB, a second or two on a slow line. */
        internal const val HISTORY_LINES = 1_000
        private const val HISTORY_MS = 10_000L

        /**
         * The primary screen that [stream] paints with the history above it ([TerminalEmulator.withHistory]), or null
         * without any: nothing scrolled off, or a full-screen program is up. Takes only the first paint, and closes it.
         */
        internal suspend fun readHistory(stream: TerminalStream, images: KittySnapshot? = null): TerminalEmulator? = try {
            // Room for the blank row the paint ends the history with.
            val emulator = TerminalEmulator(historyLimit = HISTORY_LINES + 1).apply {
                images?.let(graphics::restore)
            }
            withTimeout(HISTORY_MS) {
                stream.events.first { event ->
                    if (event !is TerminalEvent.Frame) throw IOException("the terminal closed")
                    if (event.width > 0 && event.height > 0) emulator.resize(event.width, event.height)
                    if (event.full) emulator.reset()
                    emulator.feed(event.bytes)
                    emulator.painted
                }
            }
            if (emulator.alternateScreen) null else emulator.withHistory().takeIf { it.rows > emulator.rows }
        } catch (e: TimeoutCancellationException) {
            throw IOException("no answer", e)
        } finally {
            stream.close()
        }

        suspend fun open(
            ssh: RemoteShell,
            scope: CoroutineScope,
            session: String,
            target: String,
            cols: Int,
            rows: Int,
            readOnly: Boolean,
            history: Int = 0,
        ): CoreTerminalStream {
            val channel = try {
                ssh.exec(RemoteCommand.coreConnect(session))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw TerminalOpenException(e.message ?: "Couldn't open the pane stream", e)
            }
            return fromChannel(channel, scope, target, cols, rows, readOnly, history)
        }
    }
}
