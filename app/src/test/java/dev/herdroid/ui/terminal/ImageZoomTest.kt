package dev.herdroid.ui.terminal

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class ImageZoomTest {
    private val view = Size(100f, 200f)
    private val image = Size(200f, 100f) // fits as 100x50

    @Test fun whatIsUnderTheFingersStaysThere() {
        val at = Offset(75f, 100f)
        val zoom = ImageZoom().changed(at, Offset.Zero, 2f, view, image)
        assertEquals(2f, zoom.scale)
        // 25 px right of the centre is 50 px right of it at twice the size: moved back by 25.
        assertEquals(Offset(-25f, 0f), zoom.offset)
    }

    @Test fun theImageCannotLeaveItsEdgesBehind() {
        assertEquals(ImageZoom(), ImageZoom().changed(Offset.Zero, Offset(30f, 30f), 1f, view, image))
        val zoom = ImageZoom(2f).changed(Offset(50f, 100f), Offset(500f, 500f), 1f, view, image)
        assertEquals(Offset(50f, 0f), zoom.offset) // 200x100: wider than the view, not taller
        assertEquals(ImageZoom(), zoom.changed(Offset(50f, 100f), Offset.Zero, 0.1f, view, image))
        assertEquals(ImageZoom.MAX_SCALE, zoom.changed(Offset(50f, 100f), Offset.Zero, 100f, view, image).scale)
    }

    @Test fun aDoubleTapZoomsInAndBack() {
        val near = ImageZoom().toggled(Offset(50f, 100f), view, image)
        assertEquals(ImageZoom(ImageZoom.DOUBLE_TAP_SCALE), near)
        assertEquals(ImageZoom(), near.toggled(Offset(0f, 0f), view, image))
    }

    @Test fun resizeClampsZoomOffsetToNewEdges() {
        val zoomed = ImageZoom(2f).changed(Offset(50f, 100f), Offset(50f, 0f), 1f, view, image)
        assertEquals(Offset(50f, 0f), zoomed.offset)
        // Rotated to landscape (200x100): fits exactly, so at 2x max offset is (100, 50)
        // Shrunk/narrower view (50x200): fits as 50x25, at 2x width is 100 -> max offset is (25, 0)
        val clamped = zoomed.clamped(Size(50f, 200f), image)
        assertEquals(2f, clamped.scale)
        assertEquals(Offset(25f, 0f), clamped.offset)
    }
}
