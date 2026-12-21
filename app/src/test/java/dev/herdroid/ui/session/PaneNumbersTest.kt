package dev.herdroid.ui.session

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.dp
import dev.herdroid.herdr.PaneInfo
import dev.herdroid.herdr.PaneLayoutPane
import dev.herdroid.herdr.PaneLayoutRect
import dev.herdroid.herdr.PaneLayoutSnapshot
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.herdr.TabInfo
import dev.herdroid.herdr.WorkspaceInfo
import dev.herdroid.ui.terminal.PaneSwitcher
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.onNodeWithContentDescription

/**
 * A tab split into six identical shells, as the demo's api/main after five splits: one pane on the
 * left, five stacked on the right. herdr lists them out of visual order on purpose.
 */
internal fun sixShells(): SessionSnapshot {
    val ids = listOf("p1", "p2", "p3", "p4", "p5", "p6")
    val rects = mapOf(
        "p1" to PaneLayoutRect(0, 0, 90, 50),
        "p2" to PaneLayoutRect(90, 0, 90, 10),
        "p3" to PaneLayoutRect(90, 10, 90, 10),
        "p4" to PaneLayoutRect(90, 20, 90, 10),
        "p5" to PaneLayoutRect(90, 30, 90, 10),
        "p6" to PaneLayoutRect(90, 40, 90, 10),
    )
    val panes = ids.reversed().map { PaneInfo(it, workspaceId = "w1", tabId = "t1", label = "api", cwd = "/home/demo/src/api") }
    val layout = PaneLayoutSnapshot("w1", "t1", area = PaneLayoutRect(0, 0, 180, 50), focusedPaneId = "p1",
        panes = ids.map { PaneLayoutPane(it, focused = it == "p1", rect = rects.getValue(it)) })
    return SessionSnapshot(
        workspaces = listOf(WorkspaceInfo("w1", label = "api", tabCount = 2, paneCount = 7)),
        tabs = listOf(TabInfo("t1", "w1", label = "main", paneCount = 6), TabInfo("t2", "w1", label = "logs", paneCount = 1)),
        panes = panes + PaneInfo("q1", workspaceId = "w1", tabId = "t2", label = "log", cwd = "/var/log"),
        layouts = listOf(layout),
    )
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
class PaneNumbersTest {
    @get:Rule val compose = createComposeRule()
    private val snap = sixShells()

    @Test fun numbersFollowTheTabsPaneOrderAndOnlySplitTabsHaveThem() {
        // Layout order (top to bottom, then left to right), not the order herdr happens to list them in.
        assertEquals(mapOf("p1" to 1, "p2" to 2, "p3" to 3, "p4" to 4, "p5" to 5, "p6" to 6), snap.paneNumbers("t1"))
        assertEquals(snap.panesOf("t1").map { it.paneId }, snap.paneNumbers("t1").keys.toList())
        assertEquals(emptyMap<String, Int>(), snap.paneNumbers("t2"))
        assertEquals("6 panes", paneCountLabel(6))
        assertEquals(null, paneCountLabel(1))
    }

    @Test fun rowsCarryTheirNumberForScreenReadersAndTheHeaderCountsPanes() {
        compose.setContent { WoolooMobileTheme { SpaceContent(snap, "w1", false, {}, {}, {}, {}, { _, _ -> }) } }
        compose.onNodeWithText("6 panes").assertIsDisplayed()
        compose.onAllNodesWithText("1 panes").fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        // Rows, in order: each announces "Pane n", then its title and directory.
        val rows = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).fetchSemanticsNodes()
        val announced = rows.map { row ->
            (row.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                row.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString(", ")
        }
        assertEquals((1..6).map { "Pane $it, api, /home/demo/src/api" }, announced.take(6))
        // The logs tab has one pane: no number.
        compose.onNode(hasScrollAction()).performScrollToKey("pane-q1")
        compose.onNodeWithText("log").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pane 7", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(6, compose.onAllNodes(hasContentDescription("Pane ", substring = true), useUnmergedTree = true)
            .fetchSemanticsNodes().count { node -> node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.matches(Regex("Pane \\d")) } })
        // The map stays a single node.
        compose.onNode(hasContentDescription("Layout of main, 6 panes")).assertIsDisplayed()
    }

    @Test fun aManyPaneMapUsesTheWidthAndGivesEveryTileRoomForItsNumber() {
        compose.setContent { WoolooMobileTheme { LayoutPreview(snap, "t1", {}, Modifier.testTag("map")) } }
        val map = compose.onNodeWithTag("map").fetchSemanticsNode()
        val width = with(compose.density) { map.size.width.toDp() }
        val height = with(compose.density) { map.size.height.toDp() }
        assertTrue("map is $width wide", width >= 390.dp)
        assertTrue("map is $height tall", height <= MaxGrownPreviewHeight + 0.5.dp)
        val tiles = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertEquals(6, tiles.size)
        tiles.forEach {
            val tileHeight = with(compose.density) { it.size.height.toDp() }
            assertTrue("tile is $tileHeight tall", tileHeight >= MinTileHeight - 0.5.dp)
            assertTrue("tile ends at ${it.boundsInRoot.bottom}, map at ${map.boundsInRoot.bottom}", it.boundsInRoot.bottom <= map.boundsInRoot.bottom + 1f)
        }
        compose.onNode(hasContentDescription("Pane 4, api, unknown")).assertIsDisplayed()
        // Wide enough: every tile has its name, on one line.
        assertEquals(6, compose.onAllNodesWithText("api", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun aTileTooNarrowForAShortNameShowsItsNumberAlone() {
        compose.setContent { WoolooMobileTheme {
            Box(Modifier.size(64.dp, 120.dp)) {
                TabMiniature(snap, "t1", Modifier.size(64.dp, 120.dp), labels = true, onPaneClick = {})
            }
        } }
        // 30 dp wide tiles hold a number but not "api".
        assertEquals(0, compose.onAllNodesWithText("api", useUnmergedTree = true).fetchSemanticsNodes().size)
        (1..6).forEach { compose.onNode(hasContentDescription("Pane $it, api", substring = true)).assertExists() }
    }

    @Test fun switcherChipsOfASplitTabCarryTheSameNumbers() {
        compose.setContent { WoolooMobileTheme { PaneSwitcher(snap, snap.pane("p1")!!) {} } }
        fun chipLabels() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).fetchSemanticsNodes()
            .map { chip ->
                (chip.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                    chip.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString(" ")
            }
        // Six chips all titled "api", told apart by their number, in the rows' order.
        val first = chipLabels()
        assertTrue("chips: $first", first.size >= 3)
        assertEquals((1..first.size).map { "Pane $it api" }, first)
        // The logs tab's single pane has no number.
        compose.onNode(hasScrollAction()).performScrollToKey("q1")
        assertEquals("log", chipLabels().last())
    }
}
