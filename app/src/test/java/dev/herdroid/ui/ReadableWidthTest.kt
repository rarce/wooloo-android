package dev.herdroid.ui

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.herdr.WorkspaceInfo
import dev.herdroid.ui.components.ReadableMaxWidth
import dev.herdroid.ui.components.readableGutter
import dev.herdroid.ui.session.SpacesContent
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class ReadableWidthTest {
    @get:Rule val compose = createComposeRule()

    @Test fun gutterKeepsPhonesAtTheMinimumAndCentersWideWindows() {
        assertEquals(16.dp, readableGutter(393.dp))
        assertEquals(16.dp, readableGutter(672.dp))
        assertEquals(192.dp, readableGutter(1024.dp))
        assertEquals(8.dp, readableGutter(300.dp, minimum = 8.dp))
    }

    @Config(qualifiers = "w1024dp-h768dp")
    @Test fun spacesListIsCenteredAndCappedOnATablet() = assertRowCenteredAndCapped(1024)

    @Config(qualifiers = "w851dp-h393dp-land")
    @Test fun spacesListIsCenteredAndCappedInPhoneLandscape() = assertRowCenteredAndCapped(851)

    @Config(qualifiers = "w393dp-h851dp")
    @Test fun spacesListKeepsPhoneMarginsInPortrait() {
        setSpaces()
        val row = compose.onNode(hasClickAction() and hasText("api")).fetchSemanticsNode().boundsInRoot
        with(compose.density) {
            assertEquals(16.dp.toPx(), row.left, 1f)
            assertEquals((393 - 16).dp.toPx(), row.right, 1f)
        }
    }

    private fun setSpaces() {
        val snapshot = SessionSnapshot(workspaces = listOf(WorkspaceInfo("w1", label = "api", tabCount = 1, paneCount = 1)))
        compose.setContent { WoolooMobileTheme { SpacesContent(snapshot, onOpenSpace = {}) } }
    }

    private fun assertRowCenteredAndCapped(windowDp: Int) {
        setSpaces()
        val row = compose.onNode(hasClickAction() and hasText("api")).fetchSemanticsNode().boundsInRoot
        with(compose.density) {
            assertTrue("row is ${row.width.toDp()} wide", row.width <= ReadableMaxWidth.toPx() + 1f)
            assertEquals("row is off center", windowDp.dp.toPx() / 2, row.center.x, 1f)
        }
    }
}
