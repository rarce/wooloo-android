package dev.herdroid.ui.session

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.herdroid.herdr.CoreAttachment
import dev.herdroid.herdr.CoreSession
import dev.herdroid.terminal.*
import kotlinx.coroutines.CancellationException

/**
 * The sizes of a live Core terminal. The local screen follows what the server is told, right before each size is
 * written, and what the server reports: never a size it doesn't get. While the writer is busy only the latest size is
 * kept, so the keyboard opening and closing then sends nothing, and a screen shrunk and grown back meanwhile would have
 * lost the rows it dropped, with nothing to redraw them.
 */
internal class CoreLiveSizes(
    private val model: TerminalModel,
    private val observe: Boolean,
    private val unsupported: (String) -> Unit,
) {
    @Volatile var attachment: CoreAttachment? = null
        private set

    /** Applies a size to the local screen, from the server or for it. */
    fun apply(cols: Int, rows: Int) {
        if (cols !in 1..2048 || rows !in 1..2048 || cols.toLong() * rows > 262144) {
            unsupported("Unsupported terminal size ($cols × $rows)")
            return
        }
        model.applyFrame(cols, rows, false, byteArrayOf())
    }

    /** The view's grid is now [cols] × [rows]: asks the server for it, when this viewer controls the terminal. */
    fun gridChanged(cols: Int, rows: Int) {
        if (!observe) attachment?.resize(cols, rows)
    }

    /** Attaches at [cols] × [rows]; [grid] is the view's grid by the time the server is ready. */
    suspend fun attach(
        session: CoreSession, terminal: String, cols: Int, rows: Int, grid: () -> Pair<Int, Int>,
        onReady: (CoreAttachment) -> Unit,
    ) {
        model.applyFrame(cols, rows, true, byteArrayOf())
        try {
            session.attach(terminal, cols, rows, observe, ::apply, { bytes -> model.applyFrame(0, 0, false, bytes) }, { ready ->
                attachment = ready
                onReady(ready)
                val (c, r) = grid()
                if (c != cols || r != rows) gridChanged(c, r)
            }, onResize = ::apply)
        } finally {
            attachment = null
        }
    }
}

@Composable
internal fun CoreLiveTerminal(session: CoreSession, terminal: String, observe: Boolean, remoteSize: CoreSession.Terminal?, modifier: Modifier) {
    val model = remember(session, terminal, observe) { TerminalModel() }
    val owner = LocalLifecycleOwner.current
    var grid by remember { mutableStateOf(0 to 0) }
    var active by remember(model) { mutableStateOf<CoreAttachment?>(null) }
    var message by remember(model) { mutableStateOf<String?>(null) }
    var inputError by remember(model) { mutableStateOf<String?>(null) }
    val sizes = remember(model) { CoreLiveSizes(model, observe) { message = it } }
    fun send(data: String) {
        val attachment = active ?: return
        inputError = if (attachment.type(data)) null else "Input was not sent. Try again with a smaller amount."
    }
    var retry by remember { mutableIntStateOf(0) }
    val measured = grid.first > 0 && grid.second > 0

    LaunchedEffect(active, remoteSize) {
        if (observe && active?.reportsResize == false && remoteSize?.cols != null && remoteSize.rows != null) {
            sizes.apply(remoteSize.cols, remoteSize.rows)
        }
    }
    LaunchedEffect(model, measured, retry, owner) {
        if (!measured) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            message = null
            try {
                val initial = grid
                sizes.attach(session, terminal, initial.first, initial.second, { grid }) { active = it }
                message = "Terminal stream closed"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "Could not attach to terminal"
            } finally {
                active = null
            }
        }
    }

    Column(modifier) {
        key(model) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { context ->
                    TerminalView(context, model, ModifierState()).apply {
                        model.listener = { postInvalidateOnAnimation() }
                        inputEnabled = false
                        panWide = observe
                        fitScreen = observe
                        listener = object : TerminalViewListener {
                            override fun onInput(data: String) { send(data) }
                            override fun onGridSizeChanged(cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) {
                                grid = cols to rows
                                sizes.gridChanged(cols, rows)
                            }
                            override fun onScroll(up: Boolean, lines: Int, column: Int, row: Int) {
                                synchronized(model.lock) { ScrollInput.encode(model.emulator, up, lines, column, row, watching = observe) }
                                    ?.let { active?.writeBytes(it) }
                            }
                            override fun onTap(column: Int, row: Int) = Unit
                            override fun onLongPress(column: Int, row: Int) = Unit
                            override fun onFontSizeChanged(sp: Float) = Unit
                        }
                    }
                },
                update = { it.inputEnabled = active != null && !observe },
                onRelease = { model.listener = null; it.listener = null },
            )
        }
        if (!observe) Row {
            for ((name, input) in listOf("Esc" to "\u001b", "Tab" to "\t", "Ctrl-C" to "\u0003", "Enter" to "\r")) {
                TextButton(enabled = active != null, onClick = { send(input) }) { Text(name) }
            }
        }
        inputError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        message?.let { Text(it); TextButton(onClick = { retry++ }) { Text("Reattach") } }
    }
}
