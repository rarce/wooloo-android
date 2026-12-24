package dev.herdroid.ui.components

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Opens [state]'s sheet the rest of the way if it stopped short. Material (1.3.2) loses a new height that comes in the
 * frame in which its opening animation ends: too late for the animation, too early to move the sheet without it. The
 * sheet then stayed as low as its content had grown, with its end off the screen. It never counts as open then, which
 * tells it from one that is being dragged.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FinishOpening(state: SheetState) {
    LaunchedEffect(state) {
        snapshotFlow {
            if (state.currentValue == SheetValue.Hidden && state.targetValue == SheetValue.Expanded) state.requireOffset() else null
        }.collectLatest { offset ->
            if (offset == null) return@collectLatest
            // While it moves, this starts over: not what then moves it.
            delay(STOPPED_MS)
            this@LaunchedEffect.launch { state.expand() }
        }
    }
}

private const val STOPPED_MS = 100L
