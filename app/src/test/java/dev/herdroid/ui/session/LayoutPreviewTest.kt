package dev.herdroid.ui.session

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dev.herdroid.screenshots.SampleData
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp", application = android.app.Application::class)
class LayoutPreviewTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aPhoneWideMapIsCappedAndScaledNotStretched() {
        val opened = mutableListOf<String>()
        compose.setContent {
            WoolooMobileTheme {
                LayoutPreview(SampleData.snapshot, "w1:t1", { opened += it }, Modifier.testTag("map"))
            }
        }
        val map = compose.onNodeWithTag("map").fetchSemanticsNode()
        val height = with(compose.density) { map.size.height.toDp() }
        assertTrue("map is $height tall", height <= MaxPreviewHeight + 0.5.dp)
        // Every tile stays inside the map.
        val bottom = map.boundsInRoot.bottom
        compose.onAllNodes(androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes().forEach {
            assertTrue("tile ends at ${it.boundsInRoot.bottom}, map at $bottom", it.boundsInRoot.bottom <= bottom + 1f)
        }
        // Tiles still open their pane.
        compose.onNodeWithContentDescription(", blocked", substring = true).performClick()
        compose.runOnIdle { assertEquals(listOf("w1:p1"), opened) }
    }
}
