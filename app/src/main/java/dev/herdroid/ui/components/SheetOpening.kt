package dev.herdroid.ui.components

import android.os.Build
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps [state]'s sheet open while it opens. Give the sheet [SheetOpening.close] as its `onDismissRequest`, close it
 * through that too, and put [SheetOpening.Marker] first in its content. Material (1.3.2) can lose an opening two ways:
 * - A new height that comes in the frame in which its opening animation ends: too late for the animation, too early to
 *   move the sheet without it. The sheet then stayed as low as its content had grown, with its end off the screen. It
 *   never counts as open then, which tells it from one that is being dragged. It is shown as Material would have: half
 *   open when its state allows that and it is taller than half the screen, all the way otherwise.
 * - A keyboard closing while it opens: the sheet slid off the screen and stayed there, its window taking every touch.
 *   Only its closes tell that apart, so a sheet that rests hidden for [slidOffMs] without having been closed is shown
 *   again, once, and closed if it slides off again. Material's Back hides the sheet before it says so, which takes its
 *   300 ms animation, a third of that time, even where the sheet doesn't move; and before the sheet comes back, a hide
 *   that moves nothing takes over any such Back, which then says so at once. A Back held on its way (predictive back,
 *   Android 14 on) narrows the sheet: the time starts again then, as it does when the sheet moves or changes state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberFinishOpening(state: SheetState, onDismiss: () -> Unit): SheetOpening {
    val dismissing by rememberUpdatedState(onDismiss)
    val opening = remember(state) { SheetOpening { dismissing() } }
    LaunchedEffect(opening) {
        snapshotFlow {
            if (state.currentValue == SheetValue.Hidden && state.targetValue != SheetValue.Hidden) state.requireOffset() else null
        }.collectLatest { offset ->
            if (offset == null) return@collectLatest
            // While it moves, this starts over: not what then moves it.
            delay(STOPPED_MS)
            this@LaunchedEffect.launch { state.show() }
        }
    }
    LaunchedEffect(opening) {
        snapshotFlow {
            // In whole pixels: a hide that moves nothing can still leave a trace of a pixel.
            if (state.currentValue == SheetValue.Hidden && state.targetValue == SheetValue.Hidden) state.offsetOrNull()?.roundToInt() else null
        }.collectLatest { offset ->
            if (offset == null) return@collectLatest
            while (!opening.closed) {
                opening.awaitRest(slidOffMs(coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f))
                if (opening.closed) return@collectLatest
                if (opening.repaired) {
                    opening.close()
                    return@collectLatest
                }
                // Hidden already, it doesn't move: a Back on its way (its own hide) ends now, and says it closed.
                val tookOver = try { state.hide(); true } catch (e: CancellationException) { coroutineContext.ensureActive(); false }
                if (opening.closed) return@collectLatest
                if (tookOver && !opening.backHeld()) {
                    opening.repaired = true
                    // Not cancelled by the change it makes.
                    this@LaunchedEffect.launch { state.show() }
                    return@collectLatest
                }
            }
        }
    }
    return opening
}

/** One opening of a sheet: whether it was closed, whether it was shown again, and how wide it is on the screen. */
@Stable
internal class SheetOpening(private val dismiss: () -> Unit) {
    var closed = false
        private set
    internal var repaired = false
    private var coordinates: LayoutCoordinates? = null

    /** Closes the sheet once, for good: nothing brings it back afterwards. */
    val close: () -> Unit = {
        if (!closed) {
            closed = true
            dismiss()
        }
    }

    /** Placed first in the sheet, the width of which it measures on the screen. */
    @Composable
    fun Marker() = Spacer(Modifier.fillMaxWidth().onPlaced { coordinates = it })

    /** How wide the sheet is on the screen against its width: under 1 while a Back gesture is held on it. */
    private fun scale(): Float? = coordinates?.takeIf { it.isAttached && it.size.width > 0 }?.let {
        val width = it.size.width.toFloat()
        (it.localToWindow(Offset(width, 0f)).x - it.localToWindow(Offset.Zero).x) / width
    }

    fun backHeld() = scale()?.let { it < HELD_SCALE } == true

    /** Until the sheet has been still, and not narrowed by a Back held on it, for [ms] of frames. */
    suspend fun awaitRest(ms: Long) {
        var since = -1L
        var scale: Float? = null
        while (true) {
            val now = withFrameMillis { it }
            val current = scale()
            if (since < 0 || current != scale || backHeld()) {
                since = now
                scale = current
            } else if (now - since >= ms) return
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private fun SheetState.offsetOrNull() = runCatching { requireOffset() }.getOrNull()

private const val STOPPED_MS = 100L
private const val HELD_SCALE = 0.999f

/**
 * How long a sheet hidden without having been closed waits before it comes back: three times what Material's Back can
 * take before it says it closed, at the animations' [scale] (none: Back says so at once, but not less than half a second).
 */
internal fun slidOffMs(scale: Float) = maxOf(SLID_OFF_MIN_MS, (SLID_OFF_MS * scale).toLong())

internal const val SLID_OFF_MS = 1000L
internal const val SLID_OFF_MIN_MS = 500L

/**
 * An action that runs [open] once the keyboard is down, closing it first ([closeKeyboard]) if it is up. A sheet whose
 * opening meets the keyboard closing could be left off the screen with its window still in the way (Material 1.3.2), or
 * sized for a keyboard that had gone. Without a keyboard on the screen it opens at once; if the keyboard is still there
 * after [KEYBOARD_GONE_MS], it opens anyway. Calls during the wait open it once, and leaving the composition opens
 * nothing.
 */
@Composable
internal fun rememberOpenWithoutKeyboard(open: () -> Unit): () -> Unit {
    val keyboardDown by rememberUpdatedState(WindowInsets.ime.getBottom(LocalDensity.current) == 0)
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val opening by rememberUpdatedState(open)
    var waiting by remember { mutableStateOf(false) }
    if (waiting) {
        LaunchedEffect(Unit) {
            withTimeoutOrNull(KEYBOARD_GONE_MS) { snapshotFlow { keyboardDown }.first { it } }
            waiting = false
            opening()
        }
    }
    return {
        when {
            waiting -> Unit
            keyboardDown -> opening()
            else -> {
                closeKeyboard(focus, keyboard)
                waiting = true
            }
        }
    }
}

/**
 * Closes the keyboard, and takes the focus from its field so that the field doesn't raise it again. Not before Android
 * 9: a cleared focus goes back to the first field there, which raises the keyboard again.
 */
internal fun closeKeyboard(focus: FocusManager, keyboard: SoftwareKeyboardController?, sdk: Int = Build.VERSION.SDK_INT) {
    if (sdk >= Build.VERSION_CODES.P) focus.clearFocus()
    keyboard?.hide()
}

internal const val KEYBOARD_GONE_MS = 600L
