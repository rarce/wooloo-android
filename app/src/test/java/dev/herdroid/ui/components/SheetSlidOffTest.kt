package dev.herdroid.ui.components

import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/**
 * A sheet that slides off as it opens comes back once, and one that the user closes never does. Robolectric doesn't
 * make a closing keyboard throw the sheet off, so the slide-off is forced: the sheet is hidden without being closed,
 * which is what Material does to it then, and what none of its closes does.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h640dp", application = android.app.Application::class)
class SheetSlidOffTest {
    @get:Rule val compose = createComposeRule()
    private var open by mutableStateOf(false)
    /** Whether a close takes the sheet away; if not, it stays composed and must stay hidden. */
    private var closeRemoves = true
    private var closes = 0
    private var state: SheetState? = null
    private var scope: CoroutineScope? = null
    private var held by mutableStateOf(1f)
    private val offsets = mutableListOf<Float>()

    private fun setContent() = compose.setContent {
        WoolooMobileTheme {
            if (open) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true).also { state = it }
                scope = rememberCoroutineScope()
                val opening = rememberFinishOpening(sheetState) { closes++; if (closeRemoves) open = false }
                ModalBottomSheet(onDismissRequest = opening.close, sheetState = sheetState) {
                    // What a Back gesture held on the sheet does to it (Material scales it), which Robolectric can't hold.
                    Column(Modifier.graphicsLayer { scaleX = held }) {
                        opening.Marker()
                        Column(Modifier.padding(bottom = 24.dp)) {
                            Text("content", Modifier.fillMaxWidth().height(200.dp).testTag("content"))
                            TextButton(onClick = opening.close) { Text("Done") }
                        }
                    }
                }
                LaunchedEffect(sheetState) { while (true) { withFrameMillis { }; offsets += sheetState.requireOffset() } }
            }
        }
    }

    private fun set(change: () -> Unit) { compose.runOnUiThread(change); compose.waitForIdle() }
    private fun frames(count: Int) = repeat(count) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
    private fun value() = state?.currentValue to state?.targetValue
    private val slidOffFrames = (slidOffMs(1f) / 16).toInt()
    /** Material's hide, which takes over nothing visible: about 300 ms. */
    private val hideFrames = 20

    /** What Material does to a sheet that a closing keyboard throws off: hides it, without asking to close it. */
    private fun slideOff() = set { scope!!.launch { state!!.hide() } }

    private fun openWhole() {
        set { open = true }
        frames(60)
        assertEquals(SheetValue.Expanded to SheetValue.Expanded, value())
    }

    /** Closes the sheet [how], if that can be done now: false if not (no dimmed area to tap while it is hidden). */
    private fun close(how: String): Boolean {
        when (how) {
            "back" -> {
                val dialog = ShadowDialog.getLatestDialog() as ComponentDialog? ?: return false
                if (!dialog.isShowing) return false
                compose.runOnUiThread { dialog.onBackPressedDispatcher.onBackPressed() }
            }
            "scrim" -> {
                val scrim = compose.onAllNodesWithContentDescription("Close sheet")
                if (scrim.fetchSemanticsNodes().isEmpty()) return false
                scrim[0].performSemanticsAction(SemanticsActions.OnClick)
            }
            "drag" -> {
                if (compose.onAllNodesWithTag("content").fetchSemanticsNodes().isEmpty()) return false
                compose.onNodeWithTag("content").performTouchInput { swipeDown(durationMillis = 100) }
            }
            else -> {
                if (compose.onAllNodesWithText("Done").fetchSemanticsNodes().isEmpty()) return false
                compose.onNodeWithText("Done").performClick()
            }
        }
        compose.waitForIdle()
        return true
    }

    @Test fun aSheetThatSlidOffComesBackOnceAndWhole() {
        setContent()
        compose.mainClock.autoAdvance = false
        openWhole()
        slideOff()
        frames(30)
        assertEquals(SheetValue.Hidden to SheetValue.Hidden, value())
        frames(slidOffFrames - 5)
        assertEquals("not before its time", SheetValue.Hidden to SheetValue.Hidden, value())
        frames(hideFrames + 60)
        assertEquals(SheetValue.Expanded to SheetValue.Expanded, value())
        assertEquals(0, closes)
        frames(120)
        assertEquals("and it stays", SheetValue.Expanded to SheetValue.Expanded, value())
    }

    @Test fun aSheetThatSlidesOffAgainIsClosed() {
        setContent()
        compose.mainClock.autoAdvance = false
        openWhole()
        slideOff()
        frames(30 + slidOffFrames + hideFrames + 60)
        assertEquals(SheetValue.Expanded to SheetValue.Expanded, value())
        slideOff()
        frames(30 + slidOffFrames + hideFrames + 60)
        assertEquals(1, closes)
        assertEquals(false, open)
    }

    @Test fun backWhileItIsOffClosesItForGood() {
        closeRemoves = false
        setContent()
        compose.mainClock.autoAdvance = false
        openWhole()
        slideOff()
        frames(30)
        close("back")
        frames((slidOffFrames + hideFrames) * 4)
        assertEquals(1, closes)
        assertEquals(SheetValue.Hidden to SheetValue.Hidden, value())
    }

    /** A Back pressed while it is off, up to the moment it would come back: closed for good, and it never moved. */
    @Test fun aBackJustBeforeItComesBackClosesItWithoutAFlash() {
        closeRemoves = false
        setContent()
        compose.mainClock.autoAdvance = false
        val wrong = mutableListOf<String>()
        for (late in listOf(25, 15, 8, 3, 1, 0)) {
            closes = 0
            set { open = true }
            frames(60)
            slideOff()
            frames(30)
            val off = state!!.requireOffset()
            offsets.clear()
            frames(slidOffFrames - late)
            close("back")
            frames((slidOffFrames + hideFrames) * 3)
            if (closes != 1 || offsets.any { it < off } || value() != (SheetValue.Hidden to SheetValue.Hidden))
                wrong += "back ${late} frames early: closes=$closes highest=${offsets.minOrNull()} hidden at $off ${value()}"
            set { open = false }
            frames(5)
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** A Back gesture held on it, however long, keeps it where it is; let go, it comes back, and taken, it closes. */
    @Test fun aBackGestureHeldOnItIsNeitherRestNorClose() {
        setContent()
        compose.mainClock.autoAdvance = false
        openWhole()
        slideOff()
        frames(30)
        set { held = 0.9f }
        frames((slidOffFrames + hideFrames) * 3)
        assertEquals("held: not back", SheetValue.Hidden to SheetValue.Hidden, value())
        assertEquals(0, closes)
        set { held = 1f }
        frames(slidOffFrames - 5)
        assertEquals("the time starts again when let go", SheetValue.Hidden to SheetValue.Hidden, value())
        frames(hideFrames + 60)
        assertEquals(SheetValue.Expanded to SheetValue.Expanded, value())
        assertEquals(0, closes)
        // Taken: it closes.
        set { held = 0.9f }
        close("back")
        frames(60)
        assertEquals(1, closes)
        assertEquals(false, open)
    }

    /**
     * At every frame of its opening and of its return, by each way to close it: each closed once, and none brought back
     * afterwards, kept on the screen by a parent that doesn't take it away and then thrown off.
     */
    @Test fun aClosedSheetNeverComesBack() {
        setContent()
        compose.mainClock.autoAdvance = false
        val wrong = mutableListOf<String>()
        for (how in listOf("back", "scrim", "drag", "ours")) for (repair in listOf(false, true)) for (frame in 0..24) {
            closeRemoves = false
            closes = 0
            state = null
            set { open = true }
            if (repair) {
                frames(60)
                slideOff()
                frames(30 + slidOffFrames + hideFrames)
            }
            frames(frame)
            val before = value()
            if (!close(how)) { set { open = false }; frames(5); continue }
            frames((slidOffFrames + hideFrames) * 3)
            // Whatever the close left on the screen, it slides off now: closed, nothing brings it back.
            slideOff()
            frames(30 + (slidOffFrames + hideFrames) * 3)
            val after = value()
            // A sheet still on its way in when a drag starts may not be under the finger yet: then nothing closed it.
            if (closes == 0 && how == "drag" && after.first != SheetValue.Hidden) { set { open = false }; frames(5); continue }
            if (closes != 1 || after != (SheetValue.Hidden to SheetValue.Hidden))
                wrong += "$how repair=$repair frame=$frame before=$before after=$after closes=$closes"
            set { open = false }
            frames(5)
        }
        assertEquals(emptyList<String>(), wrong)
    }
}
