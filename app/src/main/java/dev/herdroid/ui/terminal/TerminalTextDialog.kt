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
import dev.herdroid.connection.PaneText
import dev.herdroid.terminal.TerminalModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Explicit snapshots keep screen readers stable while the live terminal continues to repaint. */
@Composable
internal fun TerminalTextDialog(
    model: TerminalModel,
    loadHistory: suspend () -> Result<PaneText>,
    onDismiss: () -> Unit,
) {
    var text by remember(model) { mutableStateOf(model.screenText().trimEnd()) }
    var screenOnly by remember { mutableStateOf<String?>(null) }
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
                    screenOnly = null
                    error = null
                }) { Text("Refresh screen") }
                TextButton(enabled = !loading, onClick = {
                    loading = true
                    error = null
                    scope.launch {
                        try {
                            loadHistory().getOrThrow().let { text = it.text; screenOnly = screenOnlyNote(it) }
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: "Could not read recent output" }
                        finally { loading = false }
                    }
                }) { Text(if (loading) "Loading…" else "Read recent output (400 lines)") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                screenOnly?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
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

/** At most this many characters are shown: a few megabytes take seconds to lay out. */
internal const val HistoryChars = 200_000

/** What a read that asked for history but got the screen alone says about it; null if it got what it asked for. */
internal fun screenOnlyNote(read: PaneText, fullScreen: Boolean = true): String? = when {
    // The app asked Core for the screen alone, so as not to scroll a program to read it.
    read.core && read.asked == 0 ->
        if (fullScreen) "A full-screen program is up: only its screen is read, so as not to scroll it."
        else "Only the screen: what the pane shows wasn't known yet."
    // Core's reasons not to scroll a full-screen program for its history.
    read.how == "screen" && read.why != null -> when (read.why) {
        "working" -> "Only the screen: a full-screen program isn't read further while it works."
        "blocked" -> "Only the screen: a full-screen program isn't read further while it asks something."
        "error" -> "Only the screen: the program couldn't be read whole just now."
        else -> "Only the screen."
    }
    else -> null
}

/** The history view's text and what it says of it. */
internal data class HistoryView(val text: String, val note: String)

/**
 * [read] for the history view: without blank lines at either end, within [HistoryLines] and [HistoryChars] from the
 * end. The note says only what is known: Core says whether anything asked for may be missing; classic herdr only that
 * it gave as many lines as were asked for, so there may be more.
 */
internal fun historyView(read: PaneText, fullScreen: Boolean): HistoryView {
    val lines = read.text.trimEnd().lines().dropWhile { it.isBlank() }
    var chars = 0
    var kept = 0
    for (line in lines.asReversed()) {
        if (kept == HistoryLines || chars + line.length + 1 > HistoryChars) break
        chars += line.length + 1
        kept++
    }
    val notes = mutableListOf<String>()
    val screenOnly = screenOnlyNote(read, fullScreen)
    when {
        screenOnly != null -> notes += screenOnly
        read.how == "stitched" -> notes += "Read by scrolling the program."
        read.complete == true -> notes += "All the pane keeps, up to ${read.asked} lines above its screen."
        read.complete == false -> notes += "Part of it may be missing."
        !read.core && read.text.lines().size >= read.asked -> notes += "The last ${read.asked} lines."
    }
    if (!read.core && fullScreen) notes.add(0, "A full-screen program is up: this may not be what it shows.")
    // The last line alone is over the limit: its end.
    if (kept == 0 && lines.isNotEmpty()) {
        notes += "Showing the end of its last line, ${lines.last().length} characters long, to keep this view quick."
        return HistoryView(lines.last().takeLast(HistoryChars), notes.joinToString(" "))
    }
    val left = lines.size - kept
    if (left > 0) notes += "Showing the last $kept of the ${lines.size} lines read, to keep this view quick."
    return HistoryView(lines.takeLast(kept).joinToString("\n"), notes.joinToString(" "))
}

/**
 * The pane's history, up to [HistoryLines] lines, to select from with Android's own selection and Copy. It opens at
 * the bottom, where the screen is, and tells what is known to be missing, or that the read failed, to try again.
 * [fullScreen] says, when the read is back, whether a full-screen program is up.
 */
@Composable
internal fun TerminalHistoryDialog(
    fullScreen: () -> Boolean,
    load: suspend () -> Result<PaneText>,
    onDismiss: () -> Unit,
) {
    var view by remember { mutableStateOf<HistoryView?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val scroll = rememberScrollState()
    LaunchedEffect(attempt) {
        error = null
        try {
            val read = load().getOrThrow()
            view = historyView(read, fullScreen())
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = "Couldn't read the history: ${e.message ?: "no answer"}" }
    }
    LaunchedEffect(view) {
        if (view == null) return@LaunchedEffect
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
                val shown = view
                when {
                    error != null -> {
                        Text(error!!, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { attempt++ }) { Text("Retry") }
                    }
                    shown == null -> Text("Reading the history…", style = MaterialTheme.typography.bodySmall)
                    shown.note.isNotEmpty() -> Text(shown.note, style = MaterialTheme.typography.bodySmall)
                }
                SelectionContainer(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
                    Text(shown?.text.orEmpty(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    }
}
