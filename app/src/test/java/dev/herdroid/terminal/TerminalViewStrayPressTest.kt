package dev.herdroid.terminal

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** What a press that doesn't count ([TerminalViewListener.pressCounts]) does on the terminal. */
@RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalViewStrayPressTest {
    private val activityController = Robolectric.buildActivity(Activity::class.java)
    private lateinit var view: TerminalView
    private val done = mutableListOf<String>()
    private val asked = mutableListOf<Pair<Int, Long>>()
    private var counts = false
    private var scrolled = 0
    private val slop get() = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
    private val imm get() = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    @Before fun setUp() {
        val activity = activityController.setup().get()
        view = TerminalView(activity, TerminalModel(), ModifierState())
        view.listener = object : TerminalViewListener {
            override fun onInput(data: String) { done += "input" }
            override fun onGridSizeChanged(cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) {}
            override fun onScroll(up: Boolean, lines: Int, column: Int, row: Int) { scrolled += lines; if (done.lastOrNull() != "scroll") done += "scroll" }
            override fun tapOpensOwn(column: Int, row: Int): Boolean { done += "link?"; return false }
            override fun onTap(column: Int, row: Int) { done += "tap" }
            override fun onLongPress(column: Int, row: Int) { done += "long press" }
            override fun onFontSizeChanged(sp: Float) { done += "zoom" }
            override fun pressCounts(yInWindow: Int, ago: Long): Boolean { asked += yInWindow to ago; return counts }
        }
        view.model.applyFrame(20, 10, true, "text".toByteArray())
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

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private var began = 0L
    private fun touch(action: Int, vararg at: Pair<Float, Float>, ago: Long = 0) {
        val now = SystemClock.uptimeMillis() - ago
        if (action == MotionEvent.ACTION_DOWN) began = now
        val fingers = Array(at.size) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(at.size) { MotionEvent.PointerCoords().apply { x = at[it].first; y = at[it].second; pressure = 1f; size = 1f } }
        val event = MotionEvent.obtain(began, now, action, at.size, fingers, coords, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    /** How many lines it scrolled once the finger was up. */
    private fun drag(distance: Float): Int {
        touch(MotionEvent.ACTION_DOWN, 200f to 300f)
        for (i in 1..10) { idle(8); touch(MotionEvent.ACTION_MOVE, 200f to 300f - distance * i / 10) }
        idle(8)
        val dragged = scrolled
        touch(MotionEvent.ACTION_UP, 200f to 300f - distance)
        idle(1_000)
        return scrolled - dragged
    }

    private fun tap() { touch(MotionEvent.ACTION_DOWN, 200f to 300f); idle(40); touch(MotionEvent.ACTION_UP, 200f to 300f); idle(100) }

    @Test fun aTapDoesNothing() {
        tap()
        assertEquals(emptyList<String>(), done)
        assertEquals("the focus", false, view.isFocused)
        assertEquals("the keyboard", false, shadowOf(imm).isSoftInputVisible)
        counts = true
        tap()
        assertEquals("one that counts", listOf("link?", "tap"), done)
        assertTrue(view.isFocused && shadowOf(imm).isSoftInputVisible)
    }

    @Test fun norDoesALongPress() {
        for (count in listOf(false, true)) {
            counts = count
            touch(MotionEvent.ACTION_DOWN, 200f to 300f)
            // Asked once, as it comes down.
            counts = !count
            idle(2_000)
            touch(MotionEvent.ACTION_UP, 200f to 300f)
            // One that counts selects, which reaches nothing either.
            assertEquals(count, view.selecting)
            assertEquals(emptyList<String>(), done)
            view.clearSelection()
        }
    }

    @Test fun itIsAskedWhereAndWhenTheFingerCameDown() {
        val top = IntArray(2).also { view.getLocationInWindow(it) }[1]
        assertTrue("under the other view", top >= 100)
        touch(MotionEvent.ACTION_DOWN, 200f to 300f, ago = 120)
        touch(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 200f to 300f, 100f to 40f)
        assertEquals(listOf(top + 300 to 120L, top + 40 to 0L), asked)
    }

    @Test fun aRealDragStillScrolls() {
        val flung = drag(8 * slop)
        assertEquals(listOf("scroll"), done)
        assertTrue("and goes on by itself", flung > 0)
    }

    @Test fun aTapThatSlipsDoesNot() {
        // Room for a line in it, and fast enough for a fling.
        view.setFontSize(TerminalView.MIN_FONT_SP, notify = false)
        drag(2.5f * slop)
        assertEquals(emptyList<String>(), done)
        counts = true
        drag(2.5f * slop)
        assertEquals("one that counts", listOf("scroll"), done)
    }

    @Test fun quickTapsThatSlipDoNotZoom() {
        for (count in listOf(false, true)) {
            counts = count
            tap()
            done.clear()
            drag(12 * slop)
            assertEquals(if (count) "zoom" else "scroll", done.last())
        }
    }

    @Test fun aPinchStillZooms() {
        fun fingers(apart: Float) = arrayOf(200f to 300f - apart, 200f to 300f + apart)
        touch(MotionEvent.ACTION_DOWN, 200f to 280f)
        touch(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), *fingers(100f))
        for (i in 1..10) { idle(16); touch(MotionEvent.ACTION_MOVE, *fingers(100f + 10 * i)) }
        touch(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), *fingers(200f))
        touch(MotionEvent.ACTION_UP, 200f to 100f)
        assertEquals(listOf("zoom"), done)
    }
}
