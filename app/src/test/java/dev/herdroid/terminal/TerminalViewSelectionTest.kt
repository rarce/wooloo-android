package dev.herdroid.terminal

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** Selecting text on the terminal: by touch only, and nothing of it reaches the pane. */
@RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalViewSelectionTest {
    private val activityController = Robolectric.buildActivity(Activity::class.java)
    private lateinit var view: TerminalView
    /** Everything the view handed on, in order: input, taps, scrolls, links asked about. */
    private val done = mutableListOf<String>()
    private val places = mutableListOf<SelectionPlace?>()
    private var dropped = 0
    private var stillDropped = 0
    private var held = 0
    private val imm get() = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    @Before fun setUp() {
        val activity = activityController.setup().get()
        view = TerminalView(activity, TerminalModel(), ModifierState())
        view.listener = object : TerminalViewListener {
            override fun onInput(data: String) { done += "input $data" }
            override fun onGridSizeChanged(cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) {}
            override fun onScroll(up: Boolean, lines: Int, column: Int, row: Int) { if (done.lastOrNull() != "scroll") done += "scroll" }
            override fun tapOpensOwn(column: Int, row: Int): Boolean { done += "link?"; return false }
            override fun onTap(column: Int, row: Int) { done += "tap" }
            override fun onLongPress(column: Int, row: Int) { done += "long press" }
            override fun onFontSizeChanged(sp: Float) {}
            override fun onSelection(place: SelectionPlace?) { places += place }
            override fun onInputDropped() { dropped++ }
            override fun onInputStillDropped() { stillDropped++ }
            override fun onScrollHeld() { held++ }
            override fun onHistory(shown: Boolean) { done += if (shown) "history" else "live" }
        }
        frame("echo hello-world/x ok", "second row here", "", "last")
        activity.setContentView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            // It has the focus first, so that a tap would move it.
            addView(View(activity).apply { isFocusableInTouchMode = true; requestFocus() }, LinearLayout.LayoutParams(400, 100))
            addView(FrameLayout(activity).apply { addView(view, FrameLayout.LayoutParams(400, 600)) })
        })
        activityController.visible()
        idle(0)
    }

    @After fun tearDown() { activityController.pause().stop().destroy(); idle(0) }

    private fun frame(vararg rows: String) = view.model.applyFrame(30, 10, true, rows.joinToString("\r\n").toByteArray())

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private var began = 0L
    private fun touch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) began = now
        val event = MotionEvent.obtain(began, now, action, x, y, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    /** The middle of a cell, in the view. */
    private fun at(col: Int, row: Int): Pair<Float, Float> {
        val x = (0 until view.width).first { view.cellAt(it.toFloat(), 0f).first == col }
        val xEnd = (x until view.width).first { view.cellAt(it.toFloat(), 0f).first != col }
        val y = (0 until view.height).first { view.cellAt(0f, it.toFloat()).second == row }
        val yEnd = (y until view.height).first { view.cellAt(0f, it.toFloat()).second != row }
        return (x + xEnd) / 2f to (y + yEnd) / 2f
    }

    private val cellWidth get() = at(1, 0).first - at(0, 0).first
    private val cellHeight get() = at(0, 1).second - at(0, 0).second

    private fun longPress(col: Int, row: Int, thenTo: Pair<Int, Int>? = null) {
        val (x, y) = at(col, row)
        touch(MotionEvent.ACTION_DOWN, x, y)
        idle(1_000)
        if (thenTo != null) {
            val (tx, ty) = at(thenTo.first, thenTo.second)
            for (i in 1..5) { idle(16); touch(MotionEvent.ACTION_MOVE, x + (tx - x) * i / 5, y + (ty - y) * i / 5) }
        }
        val (ux, uy) = thenTo?.let { at(it.first, it.second) } ?: (x to y)
        touch(MotionEvent.ACTION_UP, ux, uy)
        idle(100)
    }

    private fun tap(col: Int, row: Int) {
        val (x, y) = at(col, row)
        touch(MotionEvent.ACTION_DOWN, x, y); idle(40); touch(MotionEvent.ACTION_UP, x, y); idle(400)
    }

    private fun drag(fromX: Float, fromY: Float, dx: Float, dy: Float) {
        touch(MotionEvent.ACTION_DOWN, fromX, fromY)
        for (i in 1..10) { idle(16); touch(MotionEvent.ACTION_MOVE, fromX + dx * i / 10, fromY + dy * i / 10) }
        idle(300)
        touch(MotionEvent.ACTION_UP, fromX + dx, fromY + dy)
        idle(1_000)
    }

    /** Where the end handle's disc is: under the right edge of the selection's last cell. */
    private fun endHandle(): Pair<Float, Float> {
        val end = view.selection!!.end
        val (x, y) = at(end.col, end.row)
        val r = 11f * view.resources.displayMetrics.density
        return x + cellWidth / 2 + r to y + cellHeight / 2 + r
    }

    private fun startHandle(): Pair<Float, Float> {
        val start = view.selection!!.start
        val (x, y) = at(start.col, start.row)
        val r = 11f * view.resources.displayMetrics.density
        return x - cellWidth / 2 - r to y + cellHeight / 2 + r
    }

    private fun assertNothingReachedThePane() {
        assertEquals(emptyList<String>(), done)
        assertFalse("the focus", view.isFocused)
        assertFalse("the keyboard", shadowOf(imm).isSoftInputVisible)
    }

    @Test fun aLongPressSelectsTheWordAndNothingReachesThePane() {
        longPress(9, 0)
        assertTrue(view.selecting)
        assertEquals("hello-world/x", view.selectedText())
        assertNothingReachedThePane()
        assertNotNull("where it is, for the bar", places.lastOrNull())
    }

    /** [rows] of history above the screen of [setUp], "old 0" the oldest. */
    private fun history(rows: Int) = TerminalEmulator(30, 10, historyLimit = 100).apply {
        feed(List(rows) { "old $it" }.joinToString("") { "$it\r\n" } + "\n".repeat(9))
        feed("\u001b[H\u001b[2Jecho hello-world/x ok\r\nsecond row here\r\n\r\nlast")
    }.withHistory()

    /** The first row in view. */
    private fun topRow() = view.pressedAt(0, view.cellAt(0f, 1f).second).first

    /** A drag of [rows] rows down the view (up, if negative) that ends still, so nothing flings. */
    private fun dragRows(rows: Float) {
        val y = if (rows > 0) 100f else 500f
        touch(MotionEvent.ACTION_DOWN, 100f, y)
        for (i in 1..10) { idle(16); touch(MotionEvent.ACTION_MOVE, 100f, y + rows * ROW * i / 10) }
        repeat(10) { idle(30); touch(MotionEvent.ACTION_MOVE, 100f, y + rows * ROW) }
        touch(MotionEvent.ACTION_UP, 100f, y + rows * ROW)
        idle(1_000)
    }

    private fun scrollBack(rows: Int, history: Int = 40) {
        assertEquals(ROW, cellHeight)
        dragRows(rows + 0.5f)
        assertEquals(listOf("scroll"), done)
        view.showHistory(history(history))
        assertTrue(view.showingHistory)
        done.clear()
    }

    @Test fun aDragUpOpensTheHistoryWhereItWentAndDownReturnsToTheLiveScreen() {
        val live = topRow()
        scrollBack(3)
        assertEquals("old 36", topRow())
        dragRows(5f)
        assertEquals("old 31", topRow())
        dragRows(-5f)
        assertEquals("old 36", topRow())
        assertEquals("nothing reached the pane", emptyList<String>(), done)
        dragRows(-6f)
        assertFalse(view.showingHistory)
        assertEquals("live", done.first())
        assertEquals(live, topRow())
    }

    @Test fun theHistoryStopsAtItsStart() {
        scrollBack(3, history = 12)
        repeat(3) { dragRows(20f) }
        assertEquals("old 0", topRow())
        dragRows(-2f)
        assertEquals("not further than was seen", "old 2", topRow())
    }

    @Test fun aHistoryNobodyWantsAnyMoreIsNotShown() {
        dragRows(-5f)
        view.showHistory(history(40))
        assertFalse(view.showingHistory)
    }

    @Test fun framesUnderTheHistoryDoNotMoveIt() {
        scrollBack(3)
        frame("other", "output")
        assertEquals("old 36", topRow())
        view.endHistory()
        assertEquals("other", topRow())
    }

    @Test fun typingOnTheHistoryGoesToTheLiveScreenUnlessItsPromptChanged() {
        scrollBack(3)
        view.sendText("a")
        assertFalse(view.showingHistory)
        assertEquals(listOf("live", "input a"), done)
        done.clear()
        scrollBack(3)
        synchronized(view.model.lock) { view.model.prompt = PromptPlace(0, PromptAsks("Delete it?")) }
        view.sendText("1")
        assertFalse(view.showingHistory)
        assertEquals(listOf("live"), done)
        assertEquals(1, dropped)
    }

    @Test fun textInTheHistoryIsSelectedAndCanBeScrolled() {
        scrollBack(3)
        longPress(1, view.cellAt(0f, 1f).second + 1)
        assertEquals("old", view.selectedText())
        dragRows(5f)
        assertTrue(view.selecting)
        assertEquals("old 31", topRow())
        assertEquals(0, held)
        view.clearSelection()
        assertTrue("still there", view.showingHistory)
        assertEquals("old 31", topRow())
    }

    @Test fun aTapOnTheHistoryDoesNotReachThePane() {
        scrollBack(3)
        touch(MotionEvent.ACTION_DOWN, 100f, 100f); idle(40); touch(MotionEvent.ACTION_UP, 100f, 100f); idle(400)
        assertEquals("only whether it is a link", listOf("link?"), done)
        assertFalse(shadowOf(imm).isSoftInputVisible)
        assertTrue(view.showingHistory)
    }

    @Test fun watchOnlyFitScreenKeepsReadableScaleInHistory() {
        view.panWide = true
        view.fitScreen = true
        val tall = TerminalEmulator(30, 10, historyLimit = 300).apply {
            feed(List(200) { "old $it" }.joinToString("") { "$it\r\n" } + "\n".repeat(9))
            feed("\u001b[H\u001b[2Jlive bottom")
        }.withHistory()
        TerminalView::class.java.getDeclaredField("historyWanted").apply { isAccessible = true }.setFloat(view, 3f)
        view.showHistory(tall)
        assertTrue(view.showingHistory)
        // With 200+ rows, scaling by history height would make rows sub-pixel and collapse topRow.
        assertEquals("old 197", topRow())
        dragRows(5f)
        assertEquals("old 192", topRow())
    }

    @Test fun aLongPressOnABlankTakesTheNearestWord() {
        longPress(25, 3)
        assertEquals("last", view.selectedText())
    }

    @Test fun theFingerThatLongPressedDragsTheOtherEnd() {
        longPress(9, 0, thenTo = 5 to 1)
        assertEquals("hello-world/x ok\nsecond", view.selectedText())
        // Back before the word: the word stays selected, from where the finger is.
        longPress(9, 0, thenTo = 2 to 0)
        assertEquals("ho hello-world/x", view.selectedText())
        assertNothingReachedThePane()
    }

    @Test fun aHandleDragMovesItsEndAndCrossesTheOther() {
        longPress(9, 0)
        val (x, y) = endHandle()
        drag(x, y, 0f, cellHeight)
        // A row down, under the same column.
        assertEquals(Cell(1, 17), view.selection!!.end)
        assertEquals("hello-world/x ok\nsecond row here", view.selectedText())
        val (sx, sy) = startHandle()
        drag(sx, sy, 2 * cellWidth, 0f)
        assertEquals(Cell(0, 7), view.selection!!.start)
        assertNothingReachedThePane()
    }

    @Test fun aHandleAtTheEdgeIsReachableAndTheBackGestureLeavesIt() {
        frame("x", "second-row-long-word here", "", "last")
        longPress(2, 1)
        assertEquals(Cell(1, 0), view.selection!!.start)
        view.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(400, 600, android.graphics.Bitmap.Config.ARGB_8888)))
        val touch = (48f * view.resources.displayMetrics.density).toInt()
        val areas = view.systemGestureExclusionRects
        assertEquals("both handles' areas", 2, areas.size)
        assertEquals("the start's, moved inside the view", 0 to touch, areas[0].left to areas[0].right)
        // Its disc is partly past the edge; the area inside it still takes the handle.
        val (x, y) = at(0, 1)
        val r = 11f * view.resources.displayMetrics.density
        drag(touch - 4f, y + cellHeight / 2 + r, 2 * cellWidth, 0f)
        assertEquals(Cell(1, 2), view.selection!!.start)
        assertNothingReachedThePane()
        tap(20, 6)
        view.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(400, 600, android.graphics.Bitmap.Config.ARGB_8888)))
        assertEquals("none once it ended", emptyList<android.graphics.Rect>(), view.systemGestureExclusionRects)
        assertEquals(0f, x - x)
    }

    @Test fun aHeldScreenTallerThanTheViewOnceTheKeyboardOpensCanBeMovedOver() {
        view.setFontSize(TerminalView.MAX_FONT_SP, notify = false)
        frame(*Array(10) { "row $it" })
        longPress(2, 0)
        // The keyboard takes the bottom of the window: the view shrinks, the held screen doesn't.
        view.layoutParams = view.layoutParams.apply { height = 200 }
        view.requestLayout()
        idle(100)
        assertEquals(200, view.height)
        // The selection stays in view, at the top.
        assertEquals(0, view.cellAt(10f, 5f).second)
        assertTrue("the last row is out of view", view.cellAt(10f, 190f).second < 9)
        drag(390f, 180f, 0f, -400f)
        assertEquals("dragged up to its last row", 9, view.cellAt(10f, 190f).second)
        drag(390f, 20f, 0f, 400f)
        assertEquals("and back to its top", 0, view.cellAt(10f, 5f).second)
        assertEquals("row", view.selectedText())
        assertNothingReachedThePane()
        assertEquals("nothing to tell: the screen moved", 0, held)
        view.clearSelection()
        idle(100)
        // Selected on the last row, it shows that row, and the handle's touch area stays inside the view.
        view.selectWordAt(0, 9)
        idle(100)
        assertEquals(9, view.cellAt(10f, 190f).second)
        view.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(400, 200, android.graphics.Bitmap.Config.ARGB_8888)))
        assertTrue(view.systemGestureExclusionRects.isNotEmpty())
        assertTrue(view.systemGestureExclusionRects.all { it.top >= 0 && it.bottom <= 200 })
        view.clearSelection()
        idle(100)
        assertEquals("live again, it fits the view", 0, view.cellAt(10f, 5f).second)
    }

    @Test fun aHandleDraggedOnAHeldScreenTallerThanTheViewGoesWhereTheFingerIs() {
        view.setFontSize(TerminalView.MAX_FONT_SP, notify = false)
        frame(*Array(10) { "row $it" })
        val rowH = cellHeight
        val colW = cellWidth
        val r = 11f * view.resources.displayMetrics.density
        // Rows 0 and 1, which the helpers measure by, go out of view: the end handle from the end's own row.
        fun handle(): Pair<Float, Float> {
            val end = view.selection!!.end
            val bottom = (0 until view.height).lastOrNull { view.cellAt(0f, it.toFloat()).second == end.row }?.plus(1) ?: view.height
            // Under the bottom edge, its touch area is still inside the view.
            return (end.col + 1) * colW + r to minOf(bottom + r, view.height - 4f)
        }
        view.layoutParams = view.layoutParams.apply { height = (rowH * 5).toInt() }
        view.requestLayout()
        idle(100)
        view.selectWordAt(0, 5)
        idle(100)
        val (x, y) = handle()
        drag(x, y, 0f, rowH)
        assertEquals("one row down, not run away with the screen", 6, view.selection!!.end.row)
        val (x2, y2) = handle()
        drag(x2, y2, 0f, rowH)
        assertEquals(7, view.selection!!.end.row)
        assertNothingReachedThePane()
    }

    @Test fun aHeldScreenDoesNotMoveToBlankRowsBelowItsText() {
        view.setFontSize(TerminalView.MAX_FONT_SP, notify = false)
        frame("one", "two", "three")
        longPress(0, 2)
        // Room for two rows.
        val h = (cellHeight * 2).toInt()
        view.layoutParams = view.layoutParams.apply { height = h }
        view.requestLayout()
        idle(100)
        assertEquals(h, view.height)
        assertEquals("the selection in view", 2, view.cellAt(10f, h - 2f).second)
        assertEquals(1, view.cellAt(10f, 2f).second)
        drag(390f, h - 5f, 0f, -400f)
        assertEquals("no further than the last row with text", 2, view.cellAt(10f, h - 2f).second)
        drag(390f, 5f, 0f, 400f)
        assertEquals(0, view.cellAt(10f, 2f).second)
    }

    @Test fun aTapOutsideEndsItAndATapInsideKeepsIt() {
        longPress(9, 0)
        tap(10, 0)
        assertTrue("inside", view.selecting)
        tap(3, 3)
        assertFalse(view.selecting)
        assertNull(places.last())
        assertNothingReachedThePane()
        idle(600)
        tap(3, 3)
        assertEquals("the next tap is one", listOf("link?", "tap"), done)
    }

    @Test fun aDragAwayFromTheHandlesScrollsNothingWhileItHolds() {
        longPress(9, 0)
        val (x, y) = at(15, 6)
        drag(x, y, 0f, -8 * cellHeight)
        drag(x, y, 0f, 8 * cellHeight)
        assertEquals(emptyList<String>(), done)
        assertEquals("told once a drag", 2, held)
        assertTrue(view.selecting)
        tap(3, 3)
        drag(x, y, 0f, -8 * cellHeight)
        assertEquals("ended, it scrolls", listOf("scroll"), done)
    }

    @Test fun framesMeanwhileChangeNeitherWhatIsShownNorWhatIsCopied() {
        longPress(9, 0)
        frame("something else entirely", "", "", "")
        assertEquals("hello-world/x", view.selectedText())
        assertEquals("echo hello-world/x ok" to null, view.pressedText()?.let { it.line to it.link })
        tap(3, 3)
        idle(600)
        longPress(2, 0)
        assertEquals("live again", "something", view.selectedText())
    }

    @Test fun moreGetsTheRowAndLinkPressedFromTheHeldScreen() {
        view.model.applyFrame(30, 10, true, "see \u001b]8;;https://a.dev/\u001b\\here\u001b]8;;\u001b\\ now".toByteArray())
        longPress(5, 0)
        frame("gone", "", "", "")
        assertEquals("see here now" to "https://a.dev/", view.pressedText()?.let { it.line to it.link })
    }

    @Test fun aPinchKeepsTheSelection() {
        longPress(9, 0)
        view.setFontSize(20f, notify = false)
        idle(100)
        assertEquals("hello-world/x", view.selectedText())
    }

    @Test fun aStrayLongPressSelectsNothing() {
        view.listener = object : TerminalViewListener by view.listener!! {
            override fun pressCounts(yInWindow: Int, ago: Long) = false
        }
        longPress(9, 0)
        assertFalse(view.selecting)
    }

    // ---- Input while it holds the screen -----------------------------------------------

    private fun prompt(asks: String?) {
        view.model.prompt = asks?.let { PromptPlace(0, PromptAsks(it)) }
    }

    @Test fun inputForTheSamePromptEndsItAndIsSent() {
        prompt("Proceed?")
        val inputs = listOf<Pair<String, () -> Unit>>(
            "\r" to { assertTrue(view.sendSpecial(SpecialKey.ENTER)) },
            "\u0012" to { assertTrue(view.sendRaw("\u0012")) },
            "1" to { view.sendText("1") },
            "a" to { view.onKeyDown(KeyEvent.KEYCODE_A, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A)) },
            "\u001b[200~pasted\u001b[201~" to { view.sendPaste("pasted") },
        )
        for ((sent, give) in inputs) {
            done.clear()
            longPress(9, 0)
            frame("more output", "", "", "")
            give()
            assertFalse(view.selecting)
            assertEquals(listOf("input $sent"), done)
            idle(600)
        }
        assertEquals(0, dropped)
    }

    @Test fun withNoPromptEitherWayItIsSent() {
        longPress(9, 0)
        view.sendText("1")
        assertEquals(listOf("input 1"), done)
    }

    @Test fun inputForAPromptThatChangedEndsItAndIsNotSent() {
        prompt("Proceed?")
        val inputs = listOf<() -> Unit>(
            { assertFalse(view.sendSpecial(SpecialKey.ENTER)) },
            { assertFalse(view.sendRaw("\u0012")) },
            { view.sendText("1") },
            { view.onKeyDown(KeyEvent.KEYCODE_A, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A)) },
            { view.sendPaste("pasted") },
        )
        for ((i, give) in inputs.withIndex()) {
            longPress(9, 0)
            prompt("Delete everything?")
            give()
            assertFalse(view.selecting)
            assertEquals(emptyList<String>(), done)
            assertEquals(i + 1, dropped)
            idle(600)
            prompt("Proceed?")
        }
        // A prompt that appeared, or one that went, is a change too.
        prompt(null)
        longPress(9, 0)
        prompt("New?")
        view.sendText("2")
        assertEquals(emptyList<String>(), done)
        idle(600)
        view.sendText("3")
        assertEquals("after, input goes as before", listOf("input 3"), done)
    }

    @Test fun theRestOfTheSameEditIsNotSentEither() {
        prompt("Proceed?")
        longPress(9, 0)
        prompt("Other?")
        view.sendText("1")
        view.sendSpecial(SpecialKey.ENTER)
        assertEquals(emptyList<String>(), done)
        idle(600)
        view.sendSpecial(SpecialKey.ENTER)
        assertEquals(listOf("input \r"), done)
    }

    @Test fun escAndCtrlCAlwaysGo() {
        prompt("Proceed?")
        longPress(9, 0)
        prompt("Other?")
        view.sendSpecial(SpecialKey.ESCAPE)
        assertEquals(listOf("input \u001b"), done)
        idle(600)
        longPress(9, 0)
        prompt("Third?")
        view.modifiers.ctrl = true
        view.sendText("c")
        assertEquals(listOf("input \u001b", "input \u0003"), done)
        assertEquals(0, dropped)
    }

    @Test fun aQuickAnswerIsInputLikeAnyOther() {
        prompt("Proceed?")
        longPress(9, 0)
        prompt("Other?")
        assertFalse(view.sendRaw("1"))
        assertEquals(emptyList<String>(), done)
    }

    private fun key(code: Int, repeat: Int = 0, down: Boolean = true) {
        val now = SystemClock.uptimeMillis()
        val event = KeyEvent(now, now, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code, repeat)
        if (down) view.onKeyDown(code, event) else view.onKeyUp(code, event)
    }

    @Test fun aPromptReadDifferentlySinceItWasHeldIsAChangeEvenIfItCameBack() {
        prompt("Proceed?")
        view.model.promptRead = "1. Yes (focused) / 2. No"
        longPress(9, 0)
        view.model.promptRead = "1. Yes / 2. No (focused)"
        view.model.promptRead = "1. Yes (focused) / 2. No"
        view.sendSpecial(SpecialKey.ENTER)
        assertEquals(emptyList<String>(), done)
        assertEquals(1, dropped)
        idle(600)
        // Read the same all along: sent.
        longPress(9, 0)
        view.model.promptRead = "1. Yes (focused) / 2. No"
        view.sendSpecial(SpecialKey.ENTER)
        assertEquals(listOf("input \r"), done)
    }

    @Test fun whatIsTypedOnAfterADropIsDroppedUntilItHasBeenQuiet() {
        for (gap in listOf(10L, 50L, 150L, 400L)) {
            done.clear(); dropped = 0; stillDropped = 0
            prompt("Proceed?")
            longPress(9, 0)
            prompt("Delete everything?")
            key(KeyEvent.KEYCODE_1)
            idle(gap)
            key(KeyEvent.KEYCODE_ENTER)
            idle(gap)
            view.sendSpecial(SpecialKey.ENTER)
            assertEquals("$gap ms apart", emptyList<String>(), done)
            assertEquals("one notice", 1, dropped)
            assertEquals("and the rest told, for a notice gone meanwhile", 2, stillDropped)
            idle(600)
            view.sendSpecial(SpecialKey.ENTER)
            assertEquals(listOf("input \r"), done)
            idle(600)
        }
    }

    @Test fun aDroppedKeyHeldDownIsDroppedUntilLetGo() {
        prompt("Proceed?")
        longPress(9, 0)
        prompt("Delete everything?")
        key(KeyEvent.KEYCODE_ENTER)
        idle(700)
        // Its repeats, however slow.
        key(KeyEvent.KEYCODE_ENTER, repeat = 1)
        idle(700)
        key(KeyEvent.KEYCODE_ENTER, repeat = 2)
        assertEquals(emptyList<String>(), done)
        key(KeyEvent.KEYCODE_ENTER, down = false)
        idle(600)
        key(KeyEvent.KEYCODE_ENTER)
        assertEquals(listOf("input \r"), done)
        assertEquals(1, dropped)
        // Let go, it is a key like any other again: held down, it repeats.
        key(KeyEvent.KEYCODE_ENTER, repeat = 1)
        assertEquals(listOf("input \r", "input \r"), done)
    }

    @Test fun theKeyboardsNextCallsAreDroppedTooWhateverItsConnection() {
        prompt("Proceed?")
        longPress(9, 0)
        prompt("Delete everything?")
        val info = android.view.inputmethod.EditorInfo()
        val connection = view.onCreateInputConnection(info)!!
        connection.commitText("1", 1)
        idle(5)
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        idle(150)
        view.onCreateInputConnection(info)!!.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        assertEquals(emptyList<String>(), done)
        assertEquals(1, dropped)
    }

    @Test fun aFlingOnTheHeldScreenStopsWhenItEnds() {
        longPress(9, 0)
        val (x, y) = at(15, 8)
        touch(MotionEvent.ACTION_DOWN, x, y)
        for (i in 1..6) { idle(10); touch(MotionEvent.ACTION_MOVE, x, y - 35f * i) }
        idle(8); touch(MotionEvent.ACTION_UP, x, y - 215f)
        done.clear()
        view.clearSelection()
        repeat(30) { idle(16) }
        assertEquals("the live screen isn't scrolled", emptyList<String>(), done)
    }

    @Test fun aQuickSecondTapAfterTheSelectionEndedIsNoTap() {
        longPress(9, 0)
        tap(5, 3)
        assertFalse(view.selecting)
        // The second of a double tap, or a quick one after Copy.
        val (x, y) = at(5, 3)
        touch(MotionEvent.ACTION_DOWN, x, y); idle(40); touch(MotionEvent.ACTION_UP, x, y); idle(100)
        touch(MotionEvent.ACTION_DOWN, x, y); idle(40); touch(MotionEvent.ACTION_UP, x, y); idle(400)
        assertNothingReachedThePane()
        idle(600)
        tap(5, 3)
        assertEquals(listOf("tap"), done.filter { it == "tap" })
    }

    @Test fun leavingTheWindowEndsIt() {
        longPress(9, 0)
        places.clear()
        (view.parent as android.view.ViewGroup).removeView(view)
        assertFalse(view.selecting)
        assertEquals(listOf<SelectionPlace?>(null), places)
    }

    @Test fun screenReadersReadTheHeldScreen() {
        longPress(9, 0)
        frame("something new", "", "", "")
        val info = view.createAccessibilityNodeInfo()
        assertTrue(info.text.toString().startsWith("echo hello-world/x ok"))
        view.clearSelection()
        assertTrue(view.createAccessibilityNodeInfo().text.toString().startsWith("something new"))
    }

    private companion object {
        /** A row's height in pixels here. */
        const val ROW = 16f
    }
}
