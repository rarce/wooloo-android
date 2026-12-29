package dev.herdroid.ui.terminal

import dev.herdroid.herdr.AgentStatus
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.ui.components.bannerOffersRecovery
import dev.herdroid.herdr.TerminalEvent
import dev.herdroid.herdr.TerminalStream
import dev.herdroid.terminal.Attr
import dev.herdroid.terminal.KeptImages
import dev.herdroid.terminal.KittySnapshot
import dev.herdroid.terminal.ModifierState
import dev.herdroid.terminal.ScrollInput
import dev.herdroid.terminal.TerminalEmulator
import dev.herdroid.terminal.TerminalModel
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

sealed interface PaneState {
    data object WaitingForLayout : PaneState
    data object Opening : PaneState
    data object Live : PaneState
    /** Another client controls this pane; we can take it over. */
    data class Busy(val reason: String, val afterReconnect: Boolean = false) : PaneState
    data object Offline : PaneState
    data class Closed(val reason: String?, val interrupted: Boolean = false) : PaneState
}

/**
 * What the pane overlay shows. The connection banner owns host problems (`Reconnecting`,
 * `Failed`), so the overlay offers actions only while the host is connected: never two
 * competing recovery surfaces. While the host is away the pane waits and reopens by itself.
 */
internal sealed interface PaneRecovery {
    data object None : PaneRecovery
    data object Loading : PaneRecovery
    data class WaitingForHost(val failed: Boolean) : PaneRecovery
    /** A pane-level problem on a healthy host: takeover, watch, reconnect the stream. */
    data class Actions(val state: PaneState) : PaneRecovery
}

internal fun recoveryUi(status: ConnectionStatus, state: PaneState): PaneRecovery {
    val hostAway = status.bannerOffersRecovery
    val waiting = PaneRecovery.WaitingForHost(failed = status is ConnectionStatus.Failed)
    return when (state) {
        PaneState.Live -> PaneRecovery.None
        PaneState.WaitingForLayout, PaneState.Opening -> if (hostAway) waiting else PaneRecovery.Loading
        PaneState.Offline -> if (status == ConnectionStatus.Connected) PaneRecovery.Loading else waiting
        is PaneState.Busy, is PaneState.Closed ->
            if (status == ConnectionStatus.Connected) PaneRecovery.Actions(state) else waiting
    }
}

/**
 * Owns one pane's live terminal stream for the terminal screen: opens it once the view knows
 * its grid size, keeps the remote size in sync, and reopens it after reconnects.
 */
internal interface TerminalConnection {
    val status: StateFlow<ConnectionStatus>
    val isLive: Boolean
    val keptImages: KeptImages? get() = null
    suspend fun openTerminal(paneId: String, cols: Int, rows: Int, takeover: Boolean,
                             readOnly: Boolean, scope: CoroutineScope): TerminalStream
    /** See [HerdrConnection.readHistory]. */
    suspend fun readHistory(paneId: String, cols: Int, rows: Int, images: KittySnapshot? = null): TerminalEmulator? = null
}

class TerminalController internal constructor(
    private val connection: TerminalConnection,
    val paneId: String,
) {
    constructor(connection: HerdrConnection, paneId: String) : this(object : TerminalConnection {
        override val status get() = connection.status
        override val isLive get() = connection.isLive
        override val keptImages get() = connection.keptImages
        override suspend fun openTerminal(paneId: String, cols: Int, rows: Int, takeover: Boolean,
                                          readOnly: Boolean, scope: CoroutineScope) =
            connection.openTerminal(paneId, cols, rows, takeover, readOnly, scope)
        override suspend fun readHistory(paneId: String, cols: Int, rows: Int, images: KittySnapshot?) =
            connection.readHistory(paneId, cols, rows, images)
    }, paneId)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val model = TerminalModel()
    val modifiers = ModifierState()

    var state by mutableStateOf<PaneState>(PaneState.WaitingForLayout)
        private set

    // When this stream started, then drew its first frame, in [System.nanoTime].
    @Volatile private var liveAt = 0L

    /**
     * Live for long enough that its first paint is in: a program's switch to the alternate screen can come in a later
     * frame of it than the first. Before then, what the pane shows isn't known.
     */
    val painted: Boolean get() = state == PaneState.Live && System.nanoTime() - liveAt >= PAINTED_MS * 1_000_000
    var readOnly by mutableStateOf(false)
        private set
    /** Watching because another client took control of the pane (not by the user's choice). */
    var controlMoved by mutableStateOf(false)
        private set

    /** The remote screen is wider or taller than this view (a watched pane keeps its controller's size). */
    var oversizeFrame by mutableStateOf(false)
        private set

    /** The active prompt's numbered options, read from every frame (the screen decides when to show them). */
    var promptOptions by mutableStateOf(PromptOptions())
        private set

    /** Reading what scrolled off the screen, for a drag that asked for it. */
    var historyLoading by mutableStateOf(false)
        private set
    /** Gets the history read, on the main thread. */
    var onHistory: ((TerminalEmulator) -> Unit)? = null
    var onHistoryFailed: (() -> Unit)? = null
    private var historyJob: Job? = null
    /** After a read that brought nothing, a drag's many scrolls don't ask again before this, in [System.nanoTime]. */
    private var historyQuietUntil: Long? = null

    /** Used holding the [model]'s lock. */
    private val appearance = PromptAppearance()

    /** Where the last frame has a folded list of options. Used holding the [model]'s lock. */
    private var foldedOptions: IntRange? = null

    private var recovering = false
    private var retries = 0
    private var stableJob: Job? = null
    private var hostWait: Job? = null
    private var stream: TerminalStream? = null
    private var streamJob: Job? = null
    @Volatile private var generation = 0L
    private var resizeJob: Job? = null
    private var cols = 0
    private var rows = 0
    private var cellW = 0
    private var cellH = 0
    /** The pane's real size from the session layout, when known; watchers open at it. */
    private var paneSize: Pair<Int, Int>? = null
    private var openedSize: Pair<Int, Int>? = null
    /** [paneSize] when the current stream opened: a view that shrinks alone needs no reopen. */
    private var openedPane: Pair<Int, Int>? = null
    private var observeResizeJob: Job? = null

    init {
        connection.keptImages?.take(paneId)?.let { model.emulator.graphics.restore(it) }
        scope.launch {
            connection.status.collect { status ->
                when (status) {
                    // A conflated Reconnecting→Connected may never be observed as Reconnecting,
                    // leaving an interrupted stream behind: reopen that too.
                    ConnectionStatus.Connected -> if (state == PaneState.Offline ||
                        (state as? PaneState.Closed)?.interrupted == true) open(recovery = true)
                    // Whatever the pane showed, it waits for the host now; reopening on Connected
                    // re-detects a pane in use (without taking it over) or one that is gone.
                    is ConnectionStatus.Reconnecting, is ConnectionStatus.Failed -> {
                        if (state != PaneState.WaitingForLayout && state != PaneState.Offline) {
                            closeStream()
                            state = PaneState.Offline
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    fun onGridSize(cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) {
        val first = this.cols == 0
        this.cols = cols
        this.rows = rows
        cellW = cellWidthPx
        cellH = cellHeightPx
        if (first || state == PaneState.WaitingForLayout) {
            // A pane switch storm creates and disposes controllers quickly: don't open a
            // channel for a pane that is gone again within the debounce.
            start(takeover = false, observeOnly = readOnly, recovery = false, delayMs = OPEN_DEBOUNCE_MS)
            return
        }
        refreshWideFrame()
        if (readOnly) return reopenIfObserveSizeChanged()
        // Debounce: pinch-zoom and keyboard animations produce bursts of sizes.
        resizeJob?.cancel()
        resizeJob = scope.launch {
            delay(120)
            stream?.resize(this@TerminalController.cols, this@TerminalController.rows, cellW, cellH)
        }
    }

    /**
     * The pane's size in cells from the session layout (null when unknown). Watchers render at it,
     * so a pane wider than this view arrives whole instead of cropped by herdr.
     */
    fun setPaneSize(cols: Int?, rows: Int?) {
        val size = if (cols != null && rows != null && cols > 0 && rows > 0) cols to rows else null
        if (size == paneSize) return
        paneSize = size
        if (readOnly) reopenIfObserveSizeChanged()
    }

    /** A watcher can't resize its stream: reopen it at the new size once the sizes settle. */
    private fun reopenIfObserveSizeChanged() {
        observeResizeJob?.cancel()
        if (state != PaneState.Live || !observeReopenNeeded()) return
        observeResizeJob = scope.launch {
            delay(OPEN_DEBOUNCE_MS)
            if (readOnly && state == PaneState.Live && observeReopenNeeded()) {
                start(takeover = false, observeOnly = true, recovery = false, delayMs = 0, quiet = true)
            }
        }
    }

    private fun observeReopenNeeded(): Boolean {
        val opened = openedSize ?: return false
        return needsObserveReopen(opened, observeSize(cols, rows, paneSize), paneChanged = paneSize != openedPane)
    }

    fun open(takeover: Boolean = false, observeOnly: Boolean = readOnly, recovery: Boolean = false) {
        retries = 0
        start(takeover, observeOnly, recovery, delayMs = 0)
    }

    /** [quiet] keeps showing the live pane while a watcher reopens at a new size. */
    private fun start(takeover: Boolean, observeOnly: Boolean, recovery: Boolean, delayMs: Long, quiet: Boolean = false) {
        readOnly = observeOnly
        // The keys that would release a modifier are disabled while watching, and it must not
        // reach the first key typed after taking control again.
        if (observeOnly) releaseModifiers() else controlMoved = false
        if (cols == 0) return
        closeStream()
        observeResizeJob?.cancel()
        hostWait?.cancel()
        recovering = recovery
        if (!connection.isLive) {
            waitForHost()
            return
        }
        // A new stream, its first paint to come: also for a watcher's quiet reopen, which stays Live meanwhile.
        liveAt = System.nanoTime()
        if (!quiet) state = PaneState.Opening
        val openingGeneration = generation
        streamJob = scope.launch {
            if (delayMs > 0) delay(delayMs)
            // Sized after the debounce, so a pane size that arrived meanwhile is used.
            val (openCols, openRows) = if (observeOnly) observeSize(cols, rows, paneSize) else cols to rows
            openedSize = openCols to openRows
            openedPane = paneSize
            val opened = runCatching {
                connection.openTerminal(paneId, openCols, openRows, takeover, observeOnly, scope)
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                if (generation != openingGeneration) return@launch
                retryOrClose(error.message)
                return@launch
            }
            if (generation != openingGeneration) {
                opened.close()
                return@launch
            }
            stream = opened
            launch(Dispatchers.Default) {
                var rendered = false
                opened.events.collect { event ->
                    when (event) {
                        is TerminalEvent.Frame -> {
                            if (!applyFrame(openingGeneration, event)) return@collect
                            // Queries the server forwarded to this viewer (kitty graphics support).
                            for (reply in synchronized(model.lock) { model.emulator.takeReplies() }) opened.reply(reply)
                            // Every stream's first frame, including a watcher's quiet reopen.
                            if (!rendered) {
                                rendered = true
                                scope.launch { if (generation == openingGeneration) onLive() }
                            }
                        }
                        is TerminalEvent.Closed -> scope.launch {
                            if (generation == openingGeneration) onClosed(event)
                        }
                    }
                }
            }
        }
    }

    private fun onLive() {
        recovering = false
        liveAt = System.nanoTime()
        state = PaneState.Live
        // A stream that renders a frame and dies must still run out of retries: only a pane that
        // stays live earns them back. A quiet reopen counts as a new stream here too.
        stableJob?.cancel()
        stableJob = scope.launch { delay(STABLE_LIVE_MS); retries = 0 }
        // A pane size that changed while this stream was opening applies now.
        if (readOnly) reopenIfObserveSizeChanged()
    }

    private fun onClosed(event: TerminalEvent.Closed) {
        stream = null
        stableJob?.cancel()
        state = when {
            event.needsTakeover -> PaneState.Busy(event.reason.orEmpty(), afterReconnect = recovering)
            event.wasTakenOver -> {
                // Keep showing the pane: watch it while the other client has control.
                controlMoved = true
                retries = 0
                return start(takeover = false, observeOnly = true, recovery = false, delayMs = 0)
            }
            event.interrupted -> return retryOrClose(event.reason)
            else -> PaneState.Closed(event.reason, interrupted = event.interrupted)
        }
    }

    /**
     * A pane stream that failed to open or ended without herdr closing it is a pane problem
     * while the host is connected: retry it briefly before offering Reconnect. Retries never
     * take over another client's control.
     */
    private fun retryOrClose(reason: String?) {
        when {
            !connection.isLive -> waitForHost()
            retries < RETRY_DELAYS_MS.size ->
                start(takeover = false, observeOnly = readOnly, recovery = true, delayMs = RETRY_DELAYS_MS[retries++])
            else -> state = PaneState.Closed(reason, interrupted = true)
        }
    }

    /** The status collector can miss a conflated Reconnecting→Connected, so wait for it here too. */
    private fun waitForHost() {
        state = PaneState.Offline
        hostWait?.cancel()
        hostWait = scope.launch {
            connection.status.first { it == ConnectionStatus.Connected }
            if (state == PaneState.Offline) open(recovery = true)
        }
    }

    /** Set while [asAnswer] runs: what comes to [input] then answers a question. */
    private var answering = false

    fun input(data: String) {
        dropHistory()
        if (answering) stream?.tryAnswer(data) else stream?.input(data)
    }

    fun tryInput(data: String): Boolean {
        dropHistory()
        return stream?.tryInput(data) ?: false
    }

    /** [data] that answers a question on screen; see [TerminalStream.tryAnswer]. */
    fun tryAnswer(data: String): Boolean = stream?.tryAnswer(data) ?: false

    /**
     * Runs [block], on the main thread, with what it hands to [input] going as an answer: the quick answers reach
     * the pane through the terminal view, which also starts the keyboard's text over.
     */
    fun <T> asAnswer(block: () -> T): T {
        val outer = answering
        answering = true
        try {
            return block()
        } finally {
            answering = outer
        }
    }

    fun scroll(up: Boolean, lines: Int, column: Int, row: Int) {
        val active = stream ?: return
        // A drag is for reading: on the options of a list it would pick another one.
        if (synchronized(model.lock) { foldedOptions?.contains(row) } == true) return
        if (active.supportsServerScroll) {
            active.scroll(up, lines, column, row)
        } else {
            // herdr-core: only what the app asked for, never keys it didn't (see ScrollInput).
            val watching = readOnly || active.readOnly
            val (bytes, primary) = synchronized(model.lock) {
                ScrollInput.encode(model.emulator, up, lines, column, row, watching) to !model.emulator.alternateScreen
            }
            // On the primary screen what scrolled off is the terminal's to show, as Antigravity's chat and shells expect.
            if (bytes != null) active.inputBytes(bytes) else if (up && primary) loadHistory()
        }
    }

    private fun loadHistory() {
        if (state != PaneState.Live || historyJob?.isActive == true) return
        if (historyQuietUntil?.let { System.nanoTime() - it < 0 } == true) return
        historyJob = scope.launch {
            historyLoading = true
            try {
                val (width, height, images) = synchronized(model.lock) {
                    Triple(model.emulator.cols, model.emulator.rows, model.emulator.graphics.snapshot())
                }
                val history = connection.readHistory(paneId, width, height, images)
                // A full-screen program may have come up meanwhile.
                val primary = synchronized(model.lock) { !model.emulator.alternateScreen }
                if (history != null && primary) onHistory?.invoke(history) else quietHistory()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                quietHistory()
                onHistoryFailed?.invoke()
            } finally {
                historyLoading = false
            }
        }
    }

    private fun quietHistory() { historyQuietUntil = System.nanoTime() + HISTORY_QUIET_MS * 1_000_000 }

    /** What was typed is for the live screen: a history still on its way must not cover it. */
    private fun dropHistory() { historyJob?.cancel() }

    fun tap(column: Int, row: Int) {
        stream?.click(column, row)
    }

    private fun releaseModifiers() {
        with(modifiers) {
            ctrl = false; alt = false; shift = false
            ctrlLocked = false; altLocked = false; shiftLocked = false
            onChange?.invoke()
        }
    }

    fun setObserveOnly(observe: Boolean) {
        controlMoved = false
        if (observe != readOnly) open(takeover = false, observeOnly = observe)
    }

    /** Control the pane even if another client has it; the pane is resized to this view. */
    fun takeControl() = open(takeover = true, observeOnly = false)

    /** The pane menu's Watch only / Take control. */
    fun toggleWatching() = if (readOnly) takeControl() else setObserveOnly(true)

    private fun closeStream() {
        dropHistory()
        synchronized(model.lock) {
            generation++
            promptOptions = PromptOptions()
            model.prompt = null
            foldedOptions = null
            appearance.lost()
        }
        stableJob?.cancel()
        streamJob?.cancel()
        stream?.close()
        stream = null
    }

    fun dispose() {
        closeStream()
        connection.keptImages?.keep(paneId, synchronized(model.lock) { model.emulator.graphics.snapshot() })
        scope.cancel()
    }

    private fun refreshWideFrame() {
        val wide = synchronized(model.lock) { model.emulator.let { isOversizeFrame(it.cols, it.rows, cols, rows) } }
        if (wide != oversizeFrame) oversizeFrame = wide
    }

    private fun refreshPromptOptions() {
        val grid = model.emulator
        // Parsed on every frame, so the screen can show them as soon as it wants them.
        val rows = (0 until grid.rows).map(grid::rowText)
        val read = readPrompt(rows, grid.cols) { row, column ->
            val x = column.coerceIn(0, grid.cols - 1)
            grid.fgAt(x, row) to (grid.attrsAt(x, row) and Attr.DIM)
        }
        val (options, place) = appearance.read(read.first, read.second, rows)
        model.prompt = place
        model.promptRead = options.takeIf { it.options.isNotEmpty() || it.asks != null }
        foldedOptions = foldedOptions(rows)
        // Only publish a change, so Compose doesn't recompose on every frame.
        if (options != promptOptions) promptOptions = options
    }

    /** The agent's status in the last snapshot, with its sequence number: a new one can mean a new prompt. */
    fun agentStatus(status: AgentStatus?, seq: Long?) = synchronized(model.lock) {
        if (appearance.status(status?.let { it to seq })) {
            promptOptions = appearance.renumber(promptOptions)
            model.promptRead = promptOptions.takeIf { it.options.isNotEmpty() || it.asks != null }
        }
    }

    private companion object {
        const val OPEN_DEBOUNCE_MS = 150L
        const val STABLE_LIVE_MS = 5_000L
        const val PAINTED_MS = 1_000L
        const val HISTORY_QUIET_MS = 2_000L
        val RETRY_DELAYS_MS = longArrayOf(250, 1_000, 3_000)
    }

    /** Validate ownership at the same moment the frame mutates the model. */
    internal fun applyFrame(expectedGeneration: Long, frame: TerminalEvent.Frame): Boolean = synchronized(model.lock) {
        if (generation != expectedGeneration) return@synchronized false
        model.applyFrame(frame.width, frame.height, frame.full, frame.bytes)
        refreshPromptOptions()
        refreshWideFrame()
        true
    }
}

/** herdr's frame limits: up to 512 columns or rows and 65,536 cells. */
private const val MAX_FRAME_SIDE = 512
private const val MAX_FRAME_CELLS = 65_536

/**
 * The size a watcher opens at: herdr crops an observer's frames to the size it asks for, so ask
 * for the pane's real [pane] size (never smaller than this view's grid), within herdr's limits.
 * Without a known pane size the view's grid is used, as before.
 */
internal fun observeSize(viewCols: Int, viewRows: Int, pane: Pair<Int, Int>?): Pair<Int, Int> {
    val cols = max(viewCols, pane?.first ?: 0).coerceIn(1, MAX_FRAME_SIDE)
    val rows = max(viewRows, pane?.second ?: 0).coerceIn(1, minOf(MAX_FRAME_SIDE, MAX_FRAME_CELLS / cols))
    return cols to rows
}

/** Whether a [frameCols]x[frameRows] screen overflows a [viewCols]x[viewRows] view (so it pans, or can fit). */
internal fun isOversizeFrame(frameCols: Int, frameRows: Int, viewCols: Int, viewRows: Int): Boolean =
    viewCols in 1 until frameCols || viewRows in 1 until frameRows

/**
 * Whether a watcher opened at [opened] must reopen to show [next]. Not when only this view lost
 * rows (the keyboard, the watching bar) with the pane unchanged: the taller frame is shown with a
 * vertical offset instead, and reopening would flash the pane for nothing.
 */
internal fun needsObserveReopen(opened: Pair<Int, Int>, next: Pair<Int, Int>, paneChanged: Boolean): Boolean = when {
    next == opened -> false
    !paneChanged && next.first == opened.first && next.second < opened.second -> false
    else -> true
}
