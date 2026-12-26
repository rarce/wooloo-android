package dev.herdroid.ui.terminal

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.herdroid.terminal.TerminalModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Explicit snapshots keep screen readers stable while the live terminal continues to repaint. */
@Composable
internal fun TerminalTextDialog(
    model: TerminalModel,
    loadHistory: suspend () -> Result<String>,
    onDismiss: () -> Unit,
) {
    var text by remember(model) { mutableStateOf(model.screenText().trimEnd()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.9f).padding(16.dp),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("Terminal text", style = MaterialTheme.typography.titleLarge)
                Text("Snapshot; refresh when you want to read new output.", style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = !loading, onClick = {
                    text = model.screenText().trimEnd()
                    error = null
                }) { Text("Refresh screen") }
                TextButton(enabled = !loading, onClick = {
                    loading = true
                    error = null
                    scope.launch {
                        try {
                            loadHistory().getOrThrow().let { text = it }
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: "Could not read recent output" }
                        finally { loading = false }
                    }
                }) { Text(if (loading) "Loading…" else "Read recent output (400 lines)") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                SelectionContainer(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Text(text.ifBlank { "No terminal text yet." })
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    }
}

/** How many lines of history the history view asks for. */
internal const val HistoryLines = 2_000

/** What the pane's history read tells, to say so: what it has, and what it is missing. */
internal fun historyNote(text: String, screenRows: Int, fullScreen: Boolean): String {
    val lines = text.lines().size
    val kept = when {
        lines <= screenRows -> "Nothing is kept above this screen."
        lines < HistoryLines -> "All the pane keeps: older lines aren't kept."
        else -> "The last $HistoryLines lines."
    }
    // The read is the terminal's text, which a full-screen program (an editor, a pager) draws over.
    return if (fullScreen) "A full-screen program is up: this is the text before it, not the program's. $kept" else kept
}

/**
 * The pane's history, up to [HistoryLines] lines, to select from with Android's own selection and Copy. It opens at
 * the bottom, where the screen is, and tells what is missing: nothing above the screen, a full-screen program's own
 * text, older lines, or the read itself, to try again.
 */
@Composable
internal fun TerminalHistoryDialog(
    screenRows: Int,
    fullScreen: Boolean,
    load: suspend () -> Result<String>,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val scroll = rememberScrollState()
    LaunchedEffect(attempt) {
        error = null
        try {
            // Without the empty rows of a screen that isn't full yet (classic reads them too).
            text = load().getOrThrow().trimEnd().lines().dropWhile { it.isBlank() }.takeLast(HistoryLines).joinToString("\n")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = "Couldn't read the history: ${e.message ?: "no answer"}" }
    }
    LaunchedEffect(text) {
        if (text == null) return@LaunchedEffect
        // At the bottom, once it is laid out.
        snapshotFlow { scroll.maxValue }.first { it > 0 && it != Int.MAX_VALUE }
        scroll.scrollTo(scroll.maxValue)
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.9f).padding(16.dp),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("Select from history", style = MaterialTheme.typography.titleLarge)
                val shown = text
                when {
                    error != null -> {
                        Text(error!!, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { attempt++ }) { Text("Retry") }
                    }
                    shown == null -> Text("Reading the history…", style = MaterialTheme.typography.bodySmall)
                    else -> Text(historyNote(shown, screenRows, fullScreen), style = MaterialTheme.typography.bodySmall)
                }
                SelectionContainer(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
                    Text(shown.orEmpty(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    }
}
