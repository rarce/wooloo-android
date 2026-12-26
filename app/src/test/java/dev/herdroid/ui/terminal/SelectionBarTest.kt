package dev.herdroid.ui.terminal

import androidx.compose.ui.unit.IntSize
import dev.herdroid.terminal.SelectionPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionBarTest {
    private val bar = IntSize(200, 50)
    private val width = 400f
    private val gap = 8f

    private fun place(top: Float, bottom: Float, endX: Float = 100f) = SelectionPlace(top, bottom, endX, visibleTop = 0f, visibleBottom = 600f)

    private fun spot(place: SelectionPlace) = selectionBarSpot(place, bar, width, gap)

    private fun assertClear(place: SelectionPlace, spot: BarSpot) =
        assertTrue("$spot on $place", spot.y + bar.height <= place.top || spot.y >= place.bottom)

    @Test fun aboveTheSelectionWhenThereIsRoom() {
        val place = place(300f, 340f)
        val spot = spot(place)
        assertEquals(BarSpot(100f, 300f - gap - 50f), spot)
        assertClear(place, spot)
    }

    @Test fun belowItWhenThereIsNoneAbove() {
        val place = place(20f, 80f)
        val spot = spot(place)
        assertEquals(BarSpot(100f, 80f + gap), spot)
        assertClear(place, spot)
    }

    @Test fun overASelectionFillingTheViewInTheCornerAwayFromItsEnd() {
        assertEquals(BarSpot(width - 200f - gap, gap), spot(place(10f, 590f, endX = 100f)))
        assertEquals(BarSpot(gap, gap), spot(place(10f, 590f, endX = 350f)))
    }

    @Test fun aSelectionMovedOutOfViewKeepsItInView() {
        assertEquals(BarSpot(100f, 0f), spot(place(-300f, -200f)))
        assertEquals(BarSpot(100f, 550f), spot(place(700f, 800f)))
    }

    @Test fun aViewShorterThanTheBarStillShowsItsTop() {
        val spot = selectionBarSpot(SelectionPlace(10f, 20f, 0f, 0f, 30f), bar, width, gap)
        assertEquals(0f, spot.y)
    }
}
