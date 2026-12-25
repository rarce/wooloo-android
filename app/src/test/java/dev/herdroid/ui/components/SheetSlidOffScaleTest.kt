package dev.herdroid.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** With animations off, slowed or quickened, a sheet that slid off comes back after its time, and not before. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalTestApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h640dp", application = android.app.Application::class)
class SheetSlidOffScaleTest(private val scale: Float) {
    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "scale {0}")
        fun scales() = listOf(arrayOf<Any>(0f), arrayOf<Any>(0.5f), arrayOf<Any>(1f), arrayOf<Any>(2f))
    }

    @get:Rule val compose = createComposeRule(effectContext = object : MotionDurationScale { override val scaleFactor get() = scale })
    private var open by mutableStateOf(false)
    private var state: SheetState? = null
    private var scope: CoroutineScope? = null

    @Test fun itComesBackAfterItsTime() {
        assertEquals(if (scale <= 0.5f) 500L else (1000 * scale).toLong(), slidOffMs(scale))
        compose.setContent {
            WoolooMobileTheme {
                if (open) {
                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true).also { state = it }
                    scope = rememberCoroutineScope()
                    val opening = rememberFinishOpening(sheetState) { open = false }
                    ModalBottomSheet(onDismissRequest = opening.close, sheetState = sheetState) {
                        opening.Marker()
                        Column { Text("content", Modifier.fillMaxWidth().height(200.dp)) }
                    }
                }
            }
        }
        compose.mainClock.autoAdvance = false
        fun frames(ms: Long) = repeat((ms / 16).toInt()) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
        compose.runOnUiThread { open = true }; compose.waitForIdle()
        val animation = (300 * scale).toLong() + 100
        frames(animation + 200)
        assertEquals(SheetValue.Expanded, state!!.currentValue)
        compose.runOnUiThread { scope!!.launch { state!!.hide() } }; compose.waitForIdle()
        frames(animation)
        assertEquals(SheetValue.Hidden, state!!.currentValue)
        frames(slidOffMs(scale) - 100)
        assertEquals("not before its time", SheetValue.Hidden to SheetValue.Hidden, state!!.currentValue to state!!.targetValue)
        frames(100 + 2 * animation + 200)
        assertEquals(SheetValue.Expanded to SheetValue.Expanded, state!!.currentValue to state!!.targetValue)
        assertEquals(true, open)
    }
}
