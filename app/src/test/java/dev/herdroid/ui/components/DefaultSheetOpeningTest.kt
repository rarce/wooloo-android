package dev.herdroid.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A sheet with Material's default state, which may stop half open, whose content changes height while it opens:
 * it ends where it would have had it opened with that height, half open included.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h640dp", application = android.app.Application::class)
class DefaultSheetOpeningTest {
    @get:Rule val compose = createComposeRule()
    private var open by mutableStateOf(false)
    private var height by mutableStateOf(0)
    private var state: SheetState? = null

    private fun setContent() = compose.setContent {
        WoolooMobileTheme {
            if (open) {
                val sheetState = rememberModalBottomSheetState().also { state = it }
                val opening = rememberFinishOpening(sheetState) { open = false }
                ModalBottomSheet(onDismissRequest = opening.close, sheetState = sheetState) {
                    opening.Marker()
                    Column(Modifier.padding(bottom = 24.dp)) {
                        Text("content", Modifier.fillMaxWidth().height(height.dp))
                        Text("end", Modifier.testTag("end").height(1.dp))
                    }
                }
            }
        }
    }

    private fun set(change: () -> Unit) { compose.runOnUiThread(change); compose.waitForIdle() }
    private fun frames(count: Int) = repeat(count) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
    private fun end() = compose.onNodeWithTag("end", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y to state!!.currentValue

    /** Where it ends when its height changes from [from] to [to] at each frame of its opening, against opening at [to]. */
    private fun ends(from: Int, to: Int): Pair<Pair<Float, SheetValue>, Map<Int, Pair<Float, SheetValue>>> {
        setContent()
        compose.mainClock.autoAdvance = false
        set { height = to; open = true }
        frames(120)
        val expected = end()
        set { open = false }
        frames(60)
        val wrong = (0..45).associateWith { frame ->
            set { height = from; open = true }
            frames(frame)
            set { height = to }
            frames(120)
            end().also { set { open = false }; frames(60) }
        }.filterValues { it != expected }
        return expected to wrong
    }

    @Test fun itOpensAllTheWayWhenItGrowsWithinHalfTheScreen() {
        val (expected, wrong) = ends(100, 160)
        assertEquals(SheetValue.Expanded, expected.second)
        assertEquals(emptyMap<Int, Any>(), wrong)
    }

    @Test fun itStopsHalfOpenAsDesignedWhenItGrowsPastHalfTheScreen() {
        val (expected, wrong) = ends(150, 380)
        assertEquals(SheetValue.PartiallyExpanded, expected.second)
        assertEquals(emptyMap<Int, Any>(), wrong)
    }

    @Test fun aSheetThatOpensHalfWayStaysHalfOpen() {
        val (expected, wrong) = ends(330, 440)
        assertEquals(SheetValue.PartiallyExpanded, expected.second)
        assertEquals(emptyMap<Int, Any>(), wrong)
    }
}
