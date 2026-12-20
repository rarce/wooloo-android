package dev.herdroid.herdr

import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import dev.herdroid.ssh.closeBounded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
) : TerminalStream {
    private val attachment = CoreAttachment(channel, observing = readOnly)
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
                            if (attachment.resize(pending.first, pending.second)) {
                                _events.send(
                                    TerminalEvent.Frame(
                                        seq = seq.incrementAndGet(),
                                        width = pending.first,
                                        height = pending.second,
                                        full = false,
                                        bytes = byteArrayOf(),
                                    ),
                                )
                            }
                        }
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
        val emit = synchronized(resizeLock) {
            if (!ready) {
                pendingResize = cols to rows
                return
            }
            attachment.resize(cols, rows)
        }
        if (emit) {
            val frame = TerminalEvent.Frame(
                seq = seq.incrementAndGet(),
                width = cols,
                height = rows,
                full = false,
                bytes = byteArrayOf(),
            )
            if (_events.trySend(frame).isFailure && !isClosed) {
                scope.launch(Dispatchers.IO) { runCatching { _events.send(frame) } }
            }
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
        ): CoreTerminalStream =
            CoreTerminalStream(channel, scope, target, cols, rows, readOnly).also { it.start() }

        suspend fun open(
            ssh: RemoteShell,
            scope: CoroutineScope,
            session: String,
            target: String,
            cols: Int,
            rows: Int,
            readOnly: Boolean,
        ): CoreTerminalStream {
            val channel = try {
                ssh.exec(RemoteCommand.coreConnect(session))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw TerminalOpenException(e.message ?: "Couldn't open the pane stream", e)
            }
            return fromChannel(channel, scope, target, cols, rows, readOnly)
        }
    }
}
