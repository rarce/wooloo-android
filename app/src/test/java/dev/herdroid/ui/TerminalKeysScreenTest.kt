package dev.herdroid.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.herdroid.data.*
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = android.app.Application::class)
class TerminalKeysScreenTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private var keys by mutableStateOf(TerminalKeys())
    private var changes = 0

    private fun show() = compose.setContent { WoolooMobileTheme(darkTheme = false) { TerminalKeysEditor(keys, { keys = it; changes++ }, onBack = {}) } }

    private fun line(name: String) = compose.onNode(hasText(name) and hasStateDescription())
    private fun hasStateDescription() = SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)
    private fun place(name: String) = line(name).fetchSemanticsNode().config[SemanticsProperties.StateDescription]
    private fun actions(name: String) = line(name).fetchSemanticsNode().config.getOrElse(SemanticsActions.CustomActions) { emptyList() }
    private fun act(name: String, action: String) { compose.runOnUiThread { actions(name).single { it.label == action }.action() }; compose.waitForIdle() }
    private fun ids() = keys.shown.map { it.id }

    /** Drags a line by its handle, [lines] of 56 dp down, at a frame for each step, and holds it for [hold] frames. */
    private fun drag(id: String, lines: Float, steps: Int = 20, hold: Int = 3) {
        val by = with(compose.density) { 56.dp.toPx() } * lines
        compose.mainClock.autoAdvance = false
        val root = compose.onRoot()
        val at = compose.onNodeWithTag("handle $id").fetchSemanticsNode().boundsInRoot.center
        fun frame() { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
        root.performTouchInput { down(at); moveBy(Offset(0f, if (by > 0) viewConfiguration.touchSlop else -viewConfiguration.touchSlop)) }
        repeat(steps) { frame(); root.performTouchInput { moveBy(Offset(0f, by / steps)) } }
        repeat(hold) { frame() }
        root.performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test fun aKeyIsDraggedByItsHandle() {
        show()
        drag("esc", 1.7f)
        assertEquals(listOf("tab", "left", "esc", "down"), ids().take(4))
        assertEquals("Place 3 of 23", place("Escape"))
        drag("esc", -1.7f)
        assertEquals("back at the top, though it was the first line in view", TerminalKeys(), keys)
        drag("esc", 0.3f)
        assertEquals("not far enough", TerminalKeys(), keys)
        assertEquals("one change for each drag", 2, changes)
    }

    /** A list follows its first line in view, which here is the one that moves. */
    @Test fun theListStaysAsItsFirstLineIsDragged() {
        show()
        compose.onNodeWithTag("terminal keys").performScrollToIndex(1)
        compose.waitForIdle()
        fun top(name: String) = line(name).fetchSemanticsNode().positionInRoot.y
        val third = top("Down arrow")
        drag("esc", 1.2f)
        assertEquals(listOf("tab", "esc", "left", "down"), ids().take(4))
        assertEquals("Down arrow stays where it was", third, top("Down arrow"), 1f)
    }

    @Test fun aDragElsewhereScrollsTheList() {
        show()
        line("Up arrow").performTouchInput { swipe(center, center - Offset(0f, 300.dp.toPx())) }
        compose.waitForIdle()
        assertEquals(0, changes)
        line("Escape").assertDoesNotExist()
    }

    @Test fun aDragToTheEdgeGoesOnThroughTheList() {
        show()
        drag("tab", 12.5f, hold = 200)
        assertEquals("${ids()}", "tab", ids().last())
        drag("tab", -13f, hold = 200)
        assertEquals("${ids()}", "tab", ids().first())
    }

    @Test fun aQuickDragLandsWhereItIsDropped() {
        show()
        drag("esc", 5f, steps = 2, hold = 0)
        assertEquals("${ids()}", 5, ids().indexOf("esc"))
        drag("esc", -3f, steps = 1, hold = 0)
        assertEquals("${ids()}", 2, ids().indexOf("esc"))
    }

    @Test fun aSecondFingerDoesNotTakeTheDragOver() {
        show()
        val line = with(compose.density) { 56.dp.toPx() }
        fun centre(id: String) = compose.onNodeWithTag("handle $id").fetchSemanticsNode().boundsInRoot.center
        val esc = centre("esc")
        val right = centre("right")
        compose.mainClock.autoAdvance = false
        val root = compose.onRoot()
        fun step(events: MultiModalInjectionScope.() -> Unit) { root.performMultiModalInput(events); compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
        fun drag(finger: Int, by: Float) = step { touch { moveBy(finger, Offset(0f, by)) } }
        step { touch { down(0, esc); moveBy(0, Offset(0f, viewConfiguration.touchSlop)) } }
        repeat(4) { drag(0, line / 4) }
        step { touch { down(1, right); moveBy(1, Offset(0f, viewConfiguration.touchSlop)) } }
        repeat(6) { drag(1, line / 2) }
        repeat(4) { drag(0, line / 4) }
        step { touch { up(1) } }
        assertEquals("the second one moves nothing", TerminalKeys(), keys)
        step { touch { up(0) } }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(listOf("tab", "left", "esc", "down", "up", "right"), ids().take(6))
        assertEquals(1, changes)
        drag("right", 1f)
        assertEquals("and then it can", "right", ids()[6])
    }

    /** Drags Esc one line down, does [change] with the finger still there, and lets go. */
    private fun duringADrag(row: TerminalKeys, change: () -> Unit) {
        keys = row
        show()
        val at = compose.onNodeWithTag("handle esc").fetchSemanticsNode().boundsInRoot.center
        val line = with(compose.density) { 56.dp.toPx() }
        val root = compose.onRoot()
        fun frames(count: Int = 3) = repeat(count) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
        compose.mainClock.autoAdvance = false
        root.performTouchInput { down(0, at); moveBy(0, Offset(0f, viewConfiguration.touchSlop)) }
        repeat(4) { root.performTouchInput { moveBy(0, Offset(0f, line / 4)) }; frames(1) }
        frames(30)
        change()
        frames(30)
        // Every key once, wherever it is by now.
        val lines = compose.onAllNodes(SemanticsMatcher("a handle") { it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("handle ") }).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
        assertEquals(lines.toSet().size, lines.size)
        root.performTouchInput { up(0) }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals("none lost, none twice", BuiltInKey.entries.toSet(), (keys.shown + keys.hidden).filterIsInstance<BuiltInKey>().toSet())
        assertEquals(BuiltInKey.entries.size + keys.own.size, keys.shown.size + keys.hidden.size)
    }

    private fun only(count: Int) = BuiltInKey.entries.drop(count).fold(TerminalKeys()) { row, key -> row.hide(key.id) }

    /** With a second finger, on a switch. */
    private fun switch(name: String) {
        val at = compose.onNodeWithContentDescription("Show $name").fetchSemanticsNode().boundsInRoot.center
        compose.onRoot().performTouchInput { down(1, at) }
        compose.mainClock.advanceTimeByFrame()
        compose.onRoot().performTouchInput { up(1) }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun dragAgain() {
        val before = ids()
        drag(before[0], 1f)
        assertEquals("the next drag works", listOf(before[1], before[0]), ids().take(2))
    }

    @Test fun anotherKeyIsHiddenDuringADrag() {
        duringADrag(only(3)) { switch("Left arrow"); assertEquals(listOf("esc", "tab"), ids()) }
        assertEquals(listOf("tab", "esc"), ids())
        dragAgain()
    }

    @Test fun orOneOfSeven() {
        duringADrag(only(7)) { switch("Left arrow") }
        assertEquals(listOf("tab", "esc", "down", "up", "right", "enter"), ids())
    }

    @Test fun orTheOneAboveIt() {
        duringADrag(only(7)) { switch("Tab") }
        assertEquals("it stays under the finger", listOf("left", "esc", "down", "up", "right", "enter"), ids())
        dragAgain()
    }

    @Test fun orTheDraggedOne() {
        duringADrag(only(7)) { switch("Escape") }
        assertEquals(listOf("tab", "left", "down", "up", "right", "enter"), ids())
        dragAgain()
    }

    @Test fun aKeyIsShownDuringADrag() {
        duringADrag(only(3)) { switch("Down arrow") }
        assertEquals(listOf("tab", "esc", "left", "down"), ids())
    }

    private val withOwn = only(3).add(KeyPress(PressedKey.F5), "go").move("own-1", 1)

    @Test fun theOriginalRowIsRestoredDuringADrag() {
        duringADrag(withOwn) { compose.runOnUiThread { keys = keys.original() } }
        assertEquals(listOf("go"), keys.hidden.map { it.label })
        assertEquals(BuiltInKey.entries.map { it.id } - "esc", ids() - "esc")
        // The notes on what was hidden go, and the lines move up under the finger.
        assertTrue("${ids()}", ids().indexOf("esc") in 1..3)
    }

    @Test fun anOwnKeyIsDeletedDuringADrag() {
        duringADrag(withOwn) { compose.runOnUiThread { keys = keys.delete(keys.own.single()) } }
        assertEquals(setOf("esc", "tab", "left"), ids().toSet())
        assertTrue(keys.own.isEmpty())
        dragAgain()
    }

    @Test fun orEdited() {
        duringADrag(withOwn) { compose.runOnUiThread { keys = keys.edit(keys.own.single(), KeyPress(PressedKey.F6), "new") } }
        assertEquals(listOf("new", "Esc"), keys.shown.take(2).map { if (it is OwnKey) it.name else "Esc" })
        assertEquals("F6", keys.own.single().press.title)
        dragAgain()
    }

    /** Its screen takes the place of the list, and the drag with it. */
    @Test fun orOpened() {
        duringADrag(withOwn) {
            line("go").performSemanticsAction(SemanticsActions.OnClick)
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText("Edit key").assertExists()
        }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        dragAgain()
    }

    @Test fun theListIsWhereItWasAfterEditingAKey() {
        keys = TerminalKeys().add(KeyPress(PressedKey.F5), "go")
        show()
        compose.onNodeWithTag("terminal keys").performScrollToNode(hasText("go"))
        val place = line("go").fetchSemanticsNode().positionInRoot
        line("go").performClick()
        compose.onNodeWithText("Edit key").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        assertEquals(place, line("go").fetchSemanticsNode().positionInRoot)
    }

    @Test fun aScreenReaderMovesKeysWithActions() {
        show()
        assertEquals("Place 1 of 23", place("Escape"))
        assertEquals(listOf("Move down", "Move to end"), actions("Escape").map { it.label })
        act("Escape", "Move down")
        assertEquals("Place 2 of 23", place("Escape"))
        assertEquals(listOf("Move up", "Move down", "Move to start", "Move to end"), actions("Escape").map { it.label })
        act("Escape", "Move up")
        act("Tab", "Move to end")
        assertEquals("tab", ids().last())
        compose.onNodeWithTag("terminal keys").performScrollToNode(hasText("Tab"))
        assertEquals(listOf("Move up", "Move to start"), actions("Tab").map { it.label })
        act("Tab", "Move to start")
        assertEquals("tab", ids().first())
        // The row on top would only say everything twice.
        compose.onAllNodesWithContentDescription("Enter").assertCountEquals(0)
    }

    @Test fun hidingEnterOrEscSaysWhatItMeans() {
        show()
        val enter = "Enter is hidden. The phone keyboard's Enter still works."
        val esc = "Esc is hidden, so this row can't cancel an agent's question."
        compose.onNodeWithText(enter).assertDoesNotExist()
        compose.onNodeWithContentDescription("Show Enter").assertIsOn().performClick()
        compose.onNodeWithText(enter).assertExists()
        compose.onNodeWithContentDescription("Show Escape").performClick()
        compose.onNodeWithText(esc).assertExists()
        compose.onNodeWithTag("terminal keys").performScrollToNode(hasContentDescription("Show Enter"))
        assertEquals("Hidden", place("Enter"))
        compose.onNodeWithContentDescription("Show Enter").assertIsOff().performClick()
        assertEquals("enter", ids().last())
        assertEquals(listOf("esc"), keys.hidden.map { it.id })
    }

    @Test fun everyKeyCanBeHidden() {
        keys = BuiltInKey.entries.fold(TerminalKeys()) { row, key -> row.hide(key.id) }
        show()
        compose.onNodeWithText("Hidden").assertExists()
        compose.onNodeWithContentDescription("Show Escape").performClick()
        assertEquals(listOf("esc"), ids())
        compose.onNodeWithText("Keys above this line show without scrolling.").assertDoesNotExist()
    }

    @Test fun aKeyIsAddedEditedAndDeleted() {
        show()
        compose.onNodeWithText("Add key").performClick()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithContentDescription("R").performClick()
        compose.onNodeWithText("Letters, digits and Space need Ctrl or Alt.").assertExists()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("Ctrl").performClick()
        compose.onNodeWithText("^R").assertExists()
        compose.onNodeWithText("^R").performTextReplacement("history")
        compose.onNodeWithText("^R").performTextReplacement("find")
        compose.onNodeWithText("Save").assertIsEnabled().performClick()
        assertEquals(OwnKey("own-1", "find", KeyPress(PressedKey.R, ctrl = true)), keys.shown.last())
        compose.onNodeWithTag("terminal keys").performScrollToNode(hasText("find"))
        compose.onNodeWithText("Ctrl-R").performClick()
        compose.onNodeWithText("Edit key").assertExists()
        val cancels = "If an agent is asking something, this can cancel the question."
        compose.onNodeWithText(cancels).assertDoesNotExist()
        compose.onNodeWithText("Alt").performClick()
        compose.onNodeWithText(cancels).assertExists()
        compose.onNodeWithText("Save").performClick()
        assertEquals("Ctrl-Alt-R", keys.own.single().press.title)
        compose.onNodeWithTag("terminal keys").performScrollToNode(hasText("find"))
        compose.onNodeWithText("Ctrl-Alt-R").performClick()
        compose.onNodeWithContentDescription("Delete key").performClick()
        assertEquals(TerminalKeys(), keys)
    }

    @Test fun backFromAKeyChangesNothing() {
        show()
        compose.onNodeWithText("Add key").performClick()
        compose.onNodeWithText("F5").performScrollTo().performClick()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Terminal keys").assertExists()
        assertEquals(0, changes)
    }

    @Test fun theOriginalRowComesBackAndCanBeUndone() {
        val own = TerminalKeys().add(KeyPress(PressedKey.F5), "F5").move("own-1", 0).hide("tab")
        keys = own
        show()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Restore original keys").performClick()
        assertEquals(BuiltInKey.entries, keys.shown)
        assertEquals("F5", keys.hidden.single().label)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Original keys restored").assertExists()
        compose.onNodeWithText("Undo").performClick()
        compose.waitForIdle()
        assertEquals(own, keys)
    }

    @Test fun theOfferToUndoEndsWithTheNextChange() {
        keys = TerminalKeys().hide("tab")
        show()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Restore original keys").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Show Escape").performClick()
        compose.waitUntil(2_000) { compose.onAllNodesWithText("Undo").fetchSemanticsNodes().isEmpty() }
        assertEquals(TerminalKeys().hide("esc"), keys)
    }

    @Test fun twelveOwnKeysAreEnough() {
        keys = PressedKey.entries.filter { it.group == PressedKey.Group.FUNCTION }.fold(TerminalKeys()) { row, key -> row.add(KeyPress(key), key.title) }
        show()
        compose.onNodeWithText("Up to 12 own keys.").assertExists()
        compose.onNodeWithText("Add key").assertDoesNotExist()
    }

    /** Nothing cut or out of reach. */
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun itFitsWithLargeText() {
        RuntimeEnvironment.setFontScale(2f)
        keys = TerminalKeys().add(KeyPress(PressedKey.R, ctrl = true), "WWWWWW").move("own-1", 0)
        show()
        val width = compose.onRoot().fetchSemanticsNode().size.width
        for (node in compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()) {
            assertTrue("${node.config}", node.boundsInRoot.right <= width && node.boundsInRoot.left >= 0)
            assertTrue("${node.config} is ${node.size}", node.touchBoundsInRoot.let { minOf(it.width, it.height) } >= with(compose.density) { 47.dp.toPx() } ||
                node.touchBoundsInRoot.bottom >= compose.onRoot().fetchSemanticsNode().size.height)
        }
    }
}
