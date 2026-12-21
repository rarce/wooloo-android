package dev.herdroid.ui.hosts

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owned by one screen/dialog. [submit] runs the work on IO; the state changes and callbacks run on the
 * main thread, cancelled with the owner's scope.
 */
internal class BackgroundEdit {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Counts back presses refused while [busy], so each one can be answered. */
    var heldBacks by mutableIntStateOf(0)
        private set

    /** Back was pressed mid-save: leaving would drop the result, so stay and say why. */
    fun holdBack() {
        if (busy) heldBacks++
    }

    fun <T> submit(scope: CoroutineScope, failure: String, work: () -> T, success: (T) -> Unit = {}) {
        // Set before launch: two taps in the same frame cannot enqueue two mutations.
        if (busy) return
        busy = true
        error = null
        // A back press held during the last operation says nothing about this one.
        heldBacks = 0
        // Pinned to the main thread rather than inheriting the scope's dispatcher: a composition's scope is
        // unconfined under Compose UI tests, so the code after withContext(IO) would continue on the IO
        // worker, write this state there and recompose off the main thread, which corrupts the slot table.
        scope.launch(Dispatchers.Main.immediate) {
            try {
                val result = withContext(Dispatchers.IO) { work() }
                success(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Never display private-key parser payloads or vault exceptions in the UI.
                error = failure
            } finally {
                busy = false
            }
        }
    }
}

internal const val HELD_BACK_MESSAGE = "Still working. You can go back when it finishes."

/** Back stays on the screen while [edits] runs, and each refused press is answered. */
@Composable
internal fun BusyBackHandler(edits: BackgroundEdit) {
    BackHandler(enabled = edits.busy) { edits.holdBack() }
}

/** In a dialog: what is running, and why back or Cancel waits for it. */
@Composable
internal fun BusyStatus(edits: BackgroundEdit, working: String) {
    if (!edits.busy) return
    Text(
        if (edits.heldBacks > 0) HELD_BACK_MESSAGE else working,
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
internal fun EditSnackbarHost(edits: BackgroundEdit, snackbar: SnackbarHostState) {
    LaunchedEffect(edits.error) {
        edits.error?.let { snackbar.showSnackbar(it) }
    }
    LaunchedEffect(edits.heldBacks) {
        if (edits.heldBacks > 0 && edits.busy) snackbar.showSnackbar(HELD_BACK_MESSAGE)
    }
    Column {
        if (edits.busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = "Working…" })
        }
        SnackbarHost(snackbar)
    }
}
