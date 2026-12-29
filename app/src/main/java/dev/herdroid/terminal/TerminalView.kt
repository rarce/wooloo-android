package dev.herdroid.terminal

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.graphics.withTranslation
import dev.herdroid.R
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.Selection
import android.graphics.Rect
import android.util.TypedValue
import android.view.GestureDetector
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.TextAttribute
import android.widget.OverScroller
import androidx.annotation.RequiresApi
import dev.herdroid.data.TerminalInputMode
import dev.herdroid.ui.components.CancelInputs
import dev.herdroid.ui.components.STRAY_DRAG_SLOPS
import dev.herdroid.ui.components.millisSinceInput
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/** Sticky modifier state shared with the extra-keys bar. */
class ModifierState {
    var ctrl = false
    var alt = false
    var shift = false
    var ctrlLocked = false
    var shiftLocked = false
    var altLocked = false
    var onChange: (() -> Unit)? = null

    /** Returns the active modifiers and releases one-shot ones. */
    fun consume(): Triple<Boolean, Boolean, Boolean> {
        val result = Triple(ctrl, alt, shift)
        var changed = false
        if (ctrl && !ctrlLocked) { ctrl = false; changed = true }
        if (alt && !altLocked) { alt = false; changed = true }
        if (shift && !shiftLocked) { shift = false; changed = true }
        if (changed) onChange?.invoke()
        return result
    }
}

interface TerminalViewListener {
    /** Bytes for the PTY, already encoded. */
    fun onInput(data: String)
    fun onGridSizeChanged(cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int)
    fun onScroll(up: Boolean, lines: Int, column: Int, row: Int)
    fun onTap(column: Int, row: Int)

    /**
     * A tap at a cell, before [onTap]: true when it opens something of its own (a link's sheet), which then decides
     * about the keyboard; otherwise the tap raises the terminal's keyboard.
     */
    fun tapOpensOwn(column: Int, row: Int): Boolean = false
    /** No longer sent: a long press selects text instead (see [onSelection]). */
    fun onLongPress(column: Int, row: Int) {}

    /** The selection began, moved or changed: where it is now. Null once it ended. */
    fun onSelection(place: SelectionPlace?) {}

    /**
     * Input given while a selection held the screen, which ended it, and wasn't sent: the prompt on the screen
     * changed underneath, so it was meant for one that is gone.
     */
    fun onInputDropped() {}

    /** More input dropped after [onInputDropped], before [TerminalView.DROP_QUIET_MS] without any. */
    fun onInputStillDropped() {}

    /** The view shows the pane's history ([TerminalView.showHistory]), or the live screen again. */
    fun onHistory(shown: Boolean) {}

    /** Whether a history read asked for by an earlier drag is still in flight. */
    fun isHistoryLoading(): Boolean = false

    /** A drag that would have scrolled the pane, which it doesn't while a selection holds the screen. */
    fun onScrollHeld() {}

    /**
     * Asked as a finger comes down, [yInWindow] pixels down the window and [ago] milliseconds ago. If not, it was
     * meant for something that was there: it is no tap and no long press, only a drag or a pinch.
     */
    fun pressCounts(yInWindow: Int, ago: Long): Boolean = true
    fun onReadScreen() {}
    fun onFontSizeChanged(sp: Float)
}

/**
 * Renders a [TerminalModel] grid and turns touch + IME input into terminal input.
 *
 * Design notes for phones:
 * - Soft keyboards are driven through a custom [InputConnection] that diffs composing text,
 *   so Gboard/SwiftKey word composition becomes correct keystrokes and backspaces.
 * - Vertical drags scroll herdr's scrollback (with fling), pinch changes font size,
 *   taps become mouse clicks for TUIs that enable mouse reporting.
 * - If the remote screen is wider than the view it is scaled to fit, except while watching
 *   ([panWide]: the pane keeps its controller's size), where it pans sideways with a one-finger drag
 *   locked to the horizontal axis, with a position bar and a fade on the hidden edge, and a screen
 *   taller than the view keeps the cursor row (or, with the cursor hidden, the bottom) in view,
 *   unless [fitScreen] asks to scale it all into the view.
 * - A bar drawn over the bottom of the view ([coveredBottom], the quick answers) leaves the grid as
 *   it is. A screen that doesn't fit above the bar shows the start of the prompt being answered (what
 *   it asks; the bar repeats its options), or its last rows when that start isn't known. A vertical
 *   drag moves it over the rest; only one that can't move it further scrolls as usual.
 */
@SuppressLint("ViewConstructor")
class TerminalView(
    context: Context,
    val model: TerminalModel,
    val modifiers: ModifierState,
) : View(context) {

    var listener: TerminalViewListener? = null
    var theme: TerminalTheme = TerminalTheme.Default
        set(value) { field = value; invalidate() }

    /** Pan a remote screen wider than the view instead of scaling it (set while watching). */
    var panWide = false
        set(value) { if (field != value) { field = value; invalidate() } }

    /** While [panWide], scale a larger screen down to fit both ways instead of panning it. */
    var fitScreen = false
        set(value) { if (field != value) { field = value; invalidate() } }

    /** How far a wide screen is panned to the left, in (scaled) pixels. */
    private var panX = 0f

    /** How far the screen is moved up, in (scaled) pixels: see [updatePanY]. */
    private var panY = 0f

    /**
     * Pixels at the bottom of the view under something drawn over it. They still count for the grid:
     * what covers them comes and goes with what the pane shows, so resizing the pane for it would
     * change what it shows, and so on forever.
     */
    var coveredBottom = 0
        set(value) {
            if (field == value) return
            field = value
            if (value == 0 && held == null) drag.clear()
            invalidate()
        }

    /** Whether [TerminalModel.prompt] is the one being answered: not while the pane shows its history. */
    var promptOnScreen = true
        set(value) { if (field != value) { field = value; invalidate() } }

    /** How far up the user dragged the screen over [coveredBottom] from where its prompt puts it. */
    private var dragged: Float
        get() = drag.value[0]
        set(value) { drag.value[0] = value }
    /** [dragged], of each prompt: another one starts at its own place. */
    private val drag = PerPrompt { FloatArray(1) }

    // ---- Selection ----------------------------------------------------------------------

    /**
     * The screen as it was when the selection began, drawn and read instead of the live one until it ends: what
     * is highlighted is what is copied, whatever frames come meanwhile. Null when nothing is selected.
     */
    private var held: TerminalEmulator? = null
    /** [TerminalModel.prompt], [promptOnScreen] and [coveredBottom] of the [held] screen. */
    private var heldPrompt: PromptPlace? = null
    /** [TerminalModel.promptChanges] when the screen was held. */
    private var heldPromptChanges = 0L
    private var heldPromptOnScreen = true
    private var heldCovered = 0

    /** What is selected on the [held] screen. */
    var selection: TerminalSelection? = null
        private set
    /** The cell that was long-pressed, on the [held] screen. */
    private var pressedCell: Cell? = null
    /** The word the long press took, while its finger is still down and drags the selection's other end. */
    private var pressedWord: TerminalSelection? = null
    /** The handle being dragged, [START_HANDLE] or [END_HANDLE], or 0; and how far above the finger it points. */
    private var draggedHandle = 0
    private var handleGrab = 0f
    private var reportedPlace: SelectionPlace? = null
    /**
     * Input after some that was dropped, until [DROP_QUIET_MS] without any: the rest of the same edit, an Enter
     * typed right after, a key's repeats. Esc and Ctrl-C still go.
     */
    private var dropping = false
    private val stopDropping = Runnable { dropping = false; resetInputContext(force = true) }
    /**
     * The row a held screen taller than the view keeps in sight: the selection's end when it was made or the
     * view last changed size. Not each handle move, or the screen would slide under the finger dragging it.
     */
    private var heldInSight = 0

    /**
     * When the last selection ended, or a press after it didn't count: presses don't, until [DROP_QUIET_MS] go by
     * without any. By [SystemClock.uptimeMillis].
     */
    private var selectionQuietSince = Long.MIN_VALUE / 2

    /** A key whose press was dropped, so are its repeats until it is let go. */
    private var droppedKey = 0

    /** This gesture already told that it couldn't scroll ([TerminalViewListener.onScrollHeld]). */
    private var toldHeld = false

    private val handleRadius = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 11f, resources.displayMetrics)
    private val handleTouch = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 48f, resources.displayMetrics)
    private val selectionPaint = Paint()
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Whether a selection holds the screen. */
    val selecting: Boolean get() = held != null

    // ---- History ------------------------------------------------------------------------

    /**
     * What scrolled off the pane's screen, with the screen as it was under it, drawn instead of the live one until the
     * user is back at its end or types. Null on the live screen. A selection made on it is on a [held] copy of it.
     */
    private var history: TerminalEmulator? = null
    /** How far up from its end the [history] is, in rows. */
    private var historyBack = 0f
    /** How far up drags went on the live screen, in rows: where a history that they asked for opens. */
    private var historyWanted = 0f

    val showingHistory: Boolean get() = history != null

    /** Shows [emulator], the pane's history, as far up as the drags that asked for it went. */
    fun showHistory(emulator: TerminalEmulator) {
        if (held != null || history != null || historyWanted <= 0f) return
        history = emulator
        historyBack = historyWanted
        historyWanted = 0f
        synchronized(model.lock) { heldPromptChanges = model.promptChanges }
        invalidate()
        listener?.onHistory(true)
    }

    /** Back to the live screen. */
    fun endHistory() {
        if (history == null) return
        clearSelection()
        history = null
        historyWanted = 0f
        // It would go on over the live screen.
        removeCallbacks(flingRunnable)
        scroller.forceFinished(true)
        invalidate()
        listener?.onHistory(false)
    }

    /** The rows of [emu] in view. */
    private fun rowsInView(emu: TerminalEmulator, scale: Float): IntRange {
        val rowH = cellHeight * scale
        if (rowH <= 0f) return IntRange.EMPTY
        val first = ((panY - paddingTop) / rowH).toInt().coerceAtLeast(0)
        return first..minOf(emu.rows - 1, ((panY + height) / rowH).toInt())
    }

    private fun textInView(emu: TerminalEmulator): String = synchronized(model.lock) {
        val scale = contentScale(emu)
        updatePanY(emu, scale)
        rowsInView(emu, scale).joinToString("\n") { emu.rowText(it) }.trimEnd()
    }

    /** The row and the link at a cell of what is shown, from the same frame. */
    fun pressedAt(column: Int, row: Int): Pair<String, String?> = synchronized(model.lock) {
        screen.let { (if (row in 0 until it.rows) it.rowText(row) else "") to it.linkAt(column, row) }
    }

    /** The image at a cell of what is shown, or null. */
    fun imageAt(column: Int, row: Int): KittyImage? = synchronized(model.lock) {
        screen.imageAt(column, row)
    }

    private val screen: TerminalEmulator get() = held ?: history ?: model.emulator
    private val shownPrompt: PromptPlace? get() = if (held != null) heldPrompt else model.prompt
    private val shownPromptOnScreen: Boolean get() = if (held != null) heldPromptOnScreen else promptOnScreen
    private val covered: Int get() = if (history != null) 0 else if (held != null) heldCovered else coveredBottom

    /** The text selected, exactly as highlighted, or null. */
    fun selectedText(): String? = selectionCopy()?.text()

    /** The selection with the screen it is on, to be copied once this ends, or null. */
    fun selectionCopy(): SelectionCopy? {
        val emu = held ?: return null
        return selection?.let { SelectionCopy(emu, it) }
    }

    /** The row and link that were long-pressed, from the [held] screen, or null. */
    fun pressedText(): PressedSelection? {
        val emu = held ?: return null
        val cell = pressedCell ?: return null
        return PressedSelection(emu.rowText(cell.row), emu.linkAt(cell.col, cell.row),
            if (history != null) textInView(emu) else emu.screenText(),
            selection?.takeIf { it.start.row != it.end.row }?.let { SelectionCopy(emu, it) })
    }

    /** Selects the word at [col], [row] of the screen as it is now, which it then holds. */
    fun selectWordAt(col: Int, row: Int) {
        if (held == null) {
            synchronized(model.lock) {
                held = (history ?: model.emulator).copy()
                heldPrompt = model.prompt
                // On the history, the prompt is still the one it was opened with.
                if (history == null) heldPromptChanges = model.promptChanges
            }
            heldPromptOnScreen = promptOnScreen
            heldCovered = coveredBottom
        }
        val emu = held ?: return
        val word = TerminalSelection.wordAt(emu, Cell(row, col))
        heldInSight = word.end.row
        pressedCell = Cell(row.coerceIn(0, emu.rows - 1), col.coerceIn(0, emu.cols - 1))
        pressedWord = word
        selection = word
        reportedPlace = null
        selectionChanged()
    }

    /** Ends the selection, if any, and shows the live screen again. */
    fun clearSelection() {
        if (held == null) return
        held = null
        heldPrompt = null
        selection = null
        pressedCell = null
        pressedWord = null
        draggedHandle = 0
        reportedPlace = null
        if (coveredBottom == 0) drag.clear()
        excludeBackGesture(emptyList())
        selectionQuietSince = SystemClock.uptimeMillis()
        // A fling started on the held screen ends with it: it would scroll the live one.
        removeCallbacks(flingRunnable)
        scroller.forceFinished(true)
        invalidate()
        listener?.onSelection(null)
    }

    /**
     * Whether the prompt on the live screen is the one on the [held] one, or neither has one: nothing of it read
     * differently since, its options, focus, ticks, appearance or turn. One that changed and came back changed.
     */
    private fun heldPromptStands(): Boolean = synchronized(model.lock) { model.promptChanges == heldPromptChanges }

    /**
     * Hands [data] on to the pane. Typed while a selection held the screen, it was meant for that screen: the
     * selection ends, and unless that screen's prompt is still the one on the pane, it isn't sent, nor the rest
     * of the same edit. Only the keys that cancel always go. Whether it was handed on.
     */
    private fun deliver(data: String): Boolean {
        val listener = listener ?: return false
        val cancels = data in CancelInputs
        if (held != null || history != null) {
            val stands = heldPromptStands()
            clearSelection()
            endHistory()
            if (!stands && !cancels) {
                listener.onInputDropped()
                dropping = true
                // Not from inside the keyboard's call: closing its connection there loses the rest of the batch.
                post { resetInputContext(force = true) }
                keepDropping()
                return false
            }
        }
        if (dropping && !cancels) {
            listener.onInputStillDropped()
            keepDropping()
            return false
        }
        listener.onInput(data)
        return true
    }

    /** Whatever comes next was typed on too: dropped until [DROP_QUIET_MS] go by without any. */
    private fun keepDropping() {
        removeCallbacks(stopDropping)
        postDelayed(stopDropping, DROP_QUIET_MS)
    }

    var inputEnabled = true
        set(value) {
            if (field == value) return
            field = value
            if (!value) { hardwareModifiers = 0; resetInputContext(force = true) }
            // The IME is still bound to the null connection of the disabled pane: rebind it,
            // or the keyboard (and its dictation key) stays inert until focus moves.
            else if (hasFocus()) restartInput()
            restoreInputFocus()
        }

    /**
     * The keyboard mode wanted; [editorMode] is the mode the keyboard was given. Changing it means a new
     * keyboard session, and whatever the keyboard sends to the old one is dropped: the rest of a batch,
     * a word still being composed, or calls already on their way. So the change waits until no batch is
     * open, nothing is being composed and the keyboard has been quiet for [MODE_QUIET_MS].
     */
    var inputMode = TerminalInputMode.PROSE
        set(value) {
            if (field == value) return
            field = value
            scheduleInputMode(0)
        }
    internal var editorMode = TerminalInputMode.PROSE
        private set

    /** When the keyboard last called the input connection, by [SystemClock.uptimeMillis]. */
    private var lastImeCall = 0L
    private val applyInputMode = Runnable { applyInputMode() }

    private fun scheduleInputMode(delayMs: Long) {
        removeCallbacks(applyInputMode)
        if (editorMode != inputMode) postDelayed(applyInputMode, delayMs)
    }

    private fun applyInputMode() {
        // A detached or disabled view gets the mode with its next keyboard session.
        if (editorMode == inputMode || !isAttachedToWindow || !inputEnabled) return
        val connection = inputConnection
        if (connection != null && !connection.isClosed) {
            // A batch or a composition ends with a keyboard call, which schedules this again.
            if (connection.inBatch || BaseInputConnection.getComposingSpanStart(imeText) >= 0) return
            val quietFor = SystemClock.uptimeMillis() - lastImeCall
            if (quietFor < MODE_QUIET_MS) {
                scheduleInputMode(MODE_QUIET_MS - quietFor)
                return
            }
        }
        editorMode = inputMode
        connection?.closeConnection()
        inputConnection = null
        if (hasFocus()) restartInput()
    }

    // Enabled only by the resumed, live pane, with no dialog or composer open.
    var retainInputFocus = false
        set(value) { field = value; restoreInputFocus() }
    private val restoreFocus = Runnable {
        if (retainInputFocus && inputEnabled && isAttachedToWindow && hasWindowFocus() && !hasFocus()) {
            requestFocus()
        }
    }

    fun restoreInputFocus() {
        removeCallbacks(restoreFocus)
        if (retainInputFocus && inputEnabled) post(restoreFocus)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (!gainFocus) { hardwareModifiers = 0; restoreInputFocus() }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) restoreInputFocus() else hardwareModifiers = 0
    }

    private var hardwareModifiers = 0
    private var inputConnection: TerminalInputConnection? = null

    // The IME's view of the current line since the last reset, and what the remote already got.
    // It outlives a connection the framework recreates, so the IME keeps the word it is editing.
    private val imeText: Editable = Editable.Factory.getInstance().newEditable("")
    private var sentText = ""
    private var sentCursor = 0

    @androidx.annotation.VisibleForTesting
    internal var inputRestarts = 0
        private set

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.MONOSPACE
    }
    private val bgPaint = Paint()
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint().apply { strokeWidth = 2f }
    private val edgePaint = Paint()
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val imageSrc = Rect()
    private val imageDst = RectF()
    private val bitmaps = KittyBitmaps { postInvalidateOnAnimation() }
    private var bitmapsGeneration = -1L
    private val edgeWidth = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 20f, resources.displayMetrics)
    private val thumbHeight = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 3f, resources.displayMetrics)
    private var edgeShaderColor = 0
    private var leftEdge: LinearGradient? = null
    private var rightEdge: LinearGradient? = null
    private var edgeShaderColorV = 0
    private var topEdge: LinearGradient? = null
    private var bottomEdge: LinearGradient? = null

    private var fontSizeSp = 13f
    private var cellWidth = 0f
    private var cellHeight = 0f
    private var baseline = 0f
    private var gridCols = 0
    private var gridRows = 0

    private val charBuffer = CharArray(512)
    private val tmpRect = RectF()

    private var cursorBlinkOn = true
    private val blinkRunnable = object : Runnable {
        override fun run() {
            cursorBlinkOn = !cursorBlinkOn
            invalidate()
            postDelayed(this, 530)
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        isFocusable = true
        isFocusableInTouchMode = true
        setFontSize(fontSizeSp, notify = false)
        model.listener = { postInvalidateOnAnimation() }
    }

    fun setFontSize(sp: Float, notify: Boolean = true) {
        fontSizeSp = sp.coerceIn(MIN_FONT_SP, MAX_FONT_SP)
        textPaint.textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, fontSizeSp, resources.displayMetrics
        )
        val fm = textPaint.fontMetrics
        cellWidth = textPaint.measureText("M")
        cellHeight = (fm.descent - fm.ascent + fm.leading).let { kotlin.math.ceil(it) }
        baseline = -fm.ascent
        recomputeGrid()
        invalidate()
        if (notify) listener?.onFontSizeChanged(fontSizeSp)
    }

    val fontSize: Float get() = fontSizeSp

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        selection?.let { heldInSight = it.end.row }
        recomputeGrid()
        restoreInputFocus()
    }

    private fun recomputeGrid() {
        if (width == 0 || height == 0 || cellWidth == 0f) return
        val cols = max(MIN_COLS, floor((width - paddingLeft - paddingRight) / cellWidth).toInt())
        val rows = max(MIN_ROWS, floor((height - paddingTop - paddingBottom) / cellHeight).toInt())
        if (cols != gridCols || rows != gridRows) {
            gridCols = cols
            gridRows = rows
            listener?.onGridSizeChanged(cols, rows, cellWidth.roundToInt(), cellHeight.roundToInt())
        }
    }

    fun currentGrid(): Pair<Int, Int> = gridCols to gridRows

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postDelayed(blinkRunnable, 530)
        restoreInputFocus()
    }

    override fun onDetachedFromWindow() {
        clearSelection()
        endHistory()
        removeCallbacks(stopDropping)
        dropping = false
        droppedKey = 0
        removeCallbacks(blinkRunnable)
        removeCallbacks(restoreFocus)
        removeCallbacks(flingRunnable)
        scroller.forceFinished(true)
        inputConnection?.closeConnection()
        // After closing: closing finishes the composition, which schedules the mode check again.
        removeCallbacks(applyInputMode)
        hardwareModifiers = 0
        bitmaps.release()
        bitmapsGeneration = -1L
        super.onDetachedFromWindow()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.TextView"
        // No per-frame announcements: services read the current screen when they query/focus it.
        // A held screen is the one shown, and selected on.
        val shown = if (history != null) textInView(screen) else held?.screenText() ?: model.screenText()
        info.text = shown.trimEnd().take(16_384).ifBlank { context.getString(R.string.terminal_empty) }
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(
            R.id.read_terminal_text, context.getString(R.string.read_terminal_text),
        ))
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (action == R.id.read_terminal_text && listener != null) {
            listener?.onReadScreen()
            return true
        }
        return super.performAccessibilityAction(action, arguments)
    }

    // ---- Rendering --------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        bgPaint.color = theme.background
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        synchronized(model.lock) {
            val emu = screen
            val available = availableWidth()
            val scale = contentScale(emu)
            val shown = emu.cols * cellWidth * scale
            panX = WideContent.clamp(panX, shown, available)
            updatePanY(emu, scale)
            canvas.save()
            // A held screen can be taller than the view (rotated, or the keyboard opened): nothing past its edges.
            canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
            if (panX > 0f || shown > available) {
                canvas.clipRect(paddingLeft.toFloat(), 0f, paddingLeft + available, height.toFloat())
            }
            if (panY > 0f) canvas.clipRect(0f, paddingTop.toFloat(), width.toFloat(), paddingTop + availableHeight())
            canvas.translate(paddingLeft - panX, paddingTop - panY)
            if (scale != 1f) canvas.scale(scale, scale)
            if (history == null && emu.graphics.generation != bitmapsGeneration) {
                bitmapsGeneration = emu.graphics.generation
                bitmaps.retainOnly { emu.graphics.image(it.id) === it }
            }
            for (y in rowsInView(emu, scale)) drawRow(canvas, emu, y)
            drawCursor(canvas, emu)
            drawSelection(canvas, emu)
            canvas.restore()
            drawWideIndicators(canvas, shown, available)
            drawTallIndicators(canvas, maxPanY(emu, scale), uncoveredHeight())
            drawHandles(canvas, emu, scale)
        }
    }

    /** The selected cells, tinted with the theme's selection colour, over the text. */
    private fun drawSelection(canvas: Canvas, emu: TerminalEmulator) {
        val selection = selection ?: return
        selectionPaint.color = theme.selection
        for (row in selection.start.row..selection.end.row) {
            val columns = selection.columns(row, emu.cols) ?: continue
            val top = row * cellHeight
            canvas.drawRect(columns.first * cellWidth, top, (columns.last + 1) * cellWidth, top + cellHeight, selectionPaint)
        }
    }

    /** Where, in the view, the corner of [cell]'s row bottom a handle hangs from: its left edge, or its right with [right]. */
    private fun handlePoint(emu: TerminalEmulator, scale: Float, cell: Cell, right: Boolean): Pair<Float, Float> {
        val x = paddingLeft - panX + (cell.col + if (right) 1 else 0).coerceAtMost(emu.cols) * cellWidth * scale
        val y = paddingTop - panY + (cell.row + 1) * cellHeight * scale
        return x to y
    }

    /** Whether a handle hanging from [y] can be seen and touched: its corner is on the uncovered part of the view. */
    private fun handleShown(x: Float, y: Float): Boolean =
        x >= paddingLeft - 0.5f && x <= paddingLeft + availableWidth() + 0.5f &&
            y >= paddingTop + 0.5f && y <= paddingTop + uncoveredHeight() + 0.5f

    /**
     * The two handles, a disc hanging under each end with a corner at it, the same size whatever the zoom. Then
     * where the selection is goes to the listener, when it moved.
     */
    private fun drawHandles(canvas: Canvas, emu: TerminalEmulator, scale: Float) {
        val selection = selection ?: return
        handlePaint.color = theme.selection or 0xFF000000.toInt()
        val (sx, sy) = handlePoint(emu, scale, selection.start, right = false)
        val (ex, ey) = handlePoint(emu, scale, selection.end, right = true)
        val r = handleRadius
        val shown = ArrayList<Rect>(2)
        if (handleShown(sx, sy)) {
            drawHandle(canvas, sx, sy, handleDiscX(sx, start = true))
            touchArea(handleDiscX(sx, start = true), sy + r, startArea)
            shown += startArea
        }
        if (handleShown(ex, ey)) {
            drawHandle(canvas, ex, ey, handleDiscX(ex, start = false))
            touchArea(handleDiscX(ex, start = false), ey + r, endArea)
            shown += endArea
        }
        excludeBackGesture(shown)
        report(placeOf(emu, scale, selection))
    }

    /** A disc hanging under the corner at [x], [y], centred at [discX], with the corner pointing at the text. */
    private fun drawHandle(canvas: Canvas, x: Float, y: Float, discX: Float) {
        val r = handleRadius
        canvas.drawCircle(discX, y + r, r, handlePaint)
        canvas.drawRect(minOf(x, discX), y, maxOf(x, discX), y + r, handlePaint)
    }

    /**
     * Where the disc of a handle at [x] goes: left of it for the start, right for the end, as text fields do, even
     * when that is partly past the view's edge: turned inward, it would cover the text next to it. [touchArea] keeps
     * it reachable there.
     */
    private fun handleDiscX(x: Float, start: Boolean): Float = if (start) x - handleRadius else x + handleRadius

    /**
     * Where a touch takes the handle whose disc is at [cx], [cy]: [handleTouch] square around it, moved inside the
     * view where the disc is partly out of it, so all of that square can be touched.
     */
    private fun touchArea(cx: Float, cy: Float, out: Rect) {
        val half = handleTouch / 2
        var left = cx - half
        var right = cx + half
        var top = cy - half
        var bottom = cy + half
        if (left < 0f) { right -= left; left = 0f }
        if (right > width) { left -= right - width; right = width.toFloat() }
        if (bottom > height) { top -= bottom - height; bottom = height.toFloat() }
        out.set(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())
    }

    private val startArea = Rect()
    private val endArea = Rect()
    private var excluded: List<Rect> = emptyList()

    /**
     * Keeps the system's back gesture off the handles' [touchArea]s near the view's edges, where it would take the
     * drag, or off nothing once the selection ended.
     */
    private fun excludeBackGesture(rects: List<Rect>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || rects == excluded) return
        excluded = rects.map { Rect(it) }
        systemGestureExclusionRects = excluded
    }

    /** Where [selection] is in the view: see [SelectionPlace]. */
    private fun placeOf(emu: TerminalEmulator, scale: Float, selection: TerminalSelection): SelectionPlace {
        val (_, sy) = handlePoint(emu, scale, selection.start, right = false)
        val (ex, ey) = handlePoint(emu, scale, selection.end, right = true)
        return SelectionPlace(
            top = sy - cellHeight * scale, bottom = ey + 2 * handleRadius, endX = ex,
            visibleTop = paddingTop.toFloat(), visibleBottom = paddingTop + uncoveredHeight(),
        )
    }

    /** Tells the listener where the selection is now, if it moved: after this draw, when the bar can follow. */
    private fun report(place: SelectionPlace) {
        if (place == reportedPlace) return
        reportedPlace = place
        post { if (reportedPlace == place && held != null) listener?.onSelection(place) }
    }

    /** [report]s the selection without waiting for a draw. */
    private fun selectionChanged() {
        val selection = selection ?: return
        synchronized(model.lock) {
            val emu = screen
            val scale = contentScale(emu)
            updatePanY(emu, scale)
            report(placeOf(emu, scale, selection))
        }
        invalidate()
    }

    /** The handle at [x], [y] of the view, if one is shown there: [START_HANDLE], [END_HANDLE] or 0. */
    private fun handleAt(x: Float, y: Float): Int = synchronized(model.lock) {
        val selection = selection ?: return 0
        val emu = screen
        val scale = contentScale(emu)
        updatePanY(emu, scale)
        val r = handleRadius
        val (sx, sy) = handlePoint(emu, scale, selection.start, right = false)
        val (ex, ey) = handlePoint(emu, scale, selection.end, right = true)
        val area = Rect()
        fun near(cx: Float, cy: Float): Boolean {
            touchArea(cx, cy, area)
            return x >= area.left && x <= area.right && y >= area.top && y <= area.bottom
        }
        val sd = handleDiscX(sx, start = true)
        val ed = handleDiscX(ex, start = false)
        val start = handleShown(sx, sy) && near(sd, sy + r)
        val end = handleShown(ex, ey) && near(ed, ey + r)
        when {
            start && end -> if (hypot(x - sd, y - (sy + r)) <= hypot(x - ed, y - (ey + r))) START_HANDLE else END_HANDLE
            start -> START_HANDLE
            end -> END_HANDLE
            else -> 0
        }
    }

    private fun availableWidth() = (width - paddingLeft - paddingRight).toFloat()
    private fun availableHeight() = (height - paddingTop - paddingBottom).toFloat()

    /** The height not under [coveredBottom], which only applies in control (a watched pane has no such bar). */
    private fun uncoveredHeight() = if (panWide) availableHeight() else (availableHeight() - covered).coerceAtLeast(0f)

    /**
     * A screen wider than the view shrinks to fit its width, unless it is being panned. Fitting a
     * panned (watched) screen fits its height too, so nothing is left to pan.
     */
    private fun contentScale(emu: TerminalEmulator): Float {
        val contentWidth = emu.cols * cellWidth
        val available = availableWidth()
        if (!panWide) return (if (contentWidth > available && contentWidth > 0) available / contentWidth else 1f).takeIf { it > 0f } ?: 1f
        if (!fitScreen) return 1f
        val heightRows = if (history != null) model.emulator.rows else emu.rows
        val contentHeight = heightRows * cellHeight
        val byWidth = if (contentWidth > 0) available / contentWidth else 1f
        val byHeight = if (contentHeight > 0) availableHeight() / contentHeight else 1f
        return minOf(1f, byWidth, byHeight).takeIf { it > 0f } ?: 1f
    }

    /**
     * How far the screen can move up. In control only [coveredBottom] moves it, as far as its last
     * used row needs: blank rows below that may stay under the bar, or a short prompt at the top of
     * the screen would be pushed out to show them. And a held screen taller than the view, which no
     * longer resizes with it.
     */
    private fun maxPanY(emu: TerminalEmulator, scale: Float): Float {
        // At its end the screen is where the live one is, from its top.
        if (history != null) return maxOf((emu.rows - model.emulator.rows) * cellHeight * scale,
            WideContent.maxOffset(emu.rows * cellHeight * scale, uncoveredHeight()))
        val rows = when {
            panWide -> emu.rows
            covered > 0 -> emu.usedRows()
            // A held screen keeps its size when the view shrinks (the keyboard opens): it moves over the rest.
            held != null -> maxOf(emu.usedRows(), (selection?.end?.row ?: 0) + 1)
            else -> return 0f
        }
        return WideContent.maxOffset(rows * cellHeight * scale, uncoveredHeight())
    }

    /**
     * While watching, a screen taller than the view follows the cursor, or shows its bottom. In
     * control, one partly under [coveredBottom] starts at its prompt, or shows its last rows when that
     * start isn't known, plus what the user [dragged].
     */
    private fun updatePanY(emu: TerminalEmulator, scale: Float) {
        if (history != null) {
            val max = maxPanY(emu, scale)
            val rowH = cellHeight * scale
            if (rowH > 0f) historyBack = historyBack.coerceIn(0f, max / rowH)
            panY = max - historyBack * rowH
            return
        }
        if (!panWide) {
            val max = maxPanY(emu, scale)
            drag.at(shownPrompt?.asks)
            panY = (promptTop(max, scale) + dragged).coerceIn(0f, max)
            return
        }
        val rowH = cellHeight * scale
        val cursorTop = if (emu.cursorVisible) emu.cursorY * rowH else null
        panY = WideContent.follow(panY, emu.rows * rowH, availableHeight(), cursorTop, rowH, margin = edgeWidth)
    }

    /**
     * Where the screen goes over [coveredBottom] by itself, at most [max]. A held one taller than the
     * view: its top, or as far as the selection's end and its handle need to be in view.
     */
    private fun promptTop(max: Float, scale: Float): Float {
        if (held != null && covered == 0) {
            val handle = handleRadius + handleTouch / 2
            return ((heldInSight + 1) * cellHeight * scale + handle - uncoveredHeight()).coerceIn(0f, max)
        }
        return shownPrompt?.start?.takeIf { shownPromptOnScreen }?.let { minOf(it * cellHeight * scale, max) } ?: max
    }

    /** Fades over the top or bottom edge of the [availableH] pixels in view while rows are hidden there. */
    private fun drawTallIndicators(canvas: Canvas, max: Float, availableH: Float) {
        // Without an offset (in control, a briefly taller frame while the keyboard opens) there are none.
        if (max == 0f) return
        if (edgeShaderColorV != theme.background || topEdge == null) {
            edgeShaderColorV = theme.background
            val clear = theme.background and 0x00FFFFFF
            topEdge = LinearGradient(0f, 0f, 0f, edgeWidth, theme.background, clear, Shader.TileMode.CLAMP)
            bottomEdge = LinearGradient(0f, 0f, 0f, edgeWidth, clear, theme.background, Shader.TileMode.CLAMP)
        }
        val top = paddingTop.toFloat()
        if (panY > 0.5f) canvas.withTranslation(0f, top) {
            edgePaint.shader = topEdge
            drawRect(0f, 0f, width.toFloat(), edgeWidth, edgePaint)
        }
        if (panY < max - 0.5f) canvas.withTranslation(0f, top + availableH - edgeWidth) {
            edgePaint.shader = bottomEdge
            drawRect(0f, 0f, width.toFloat(), edgeWidth, edgePaint)
        }
    }

    /** Fades over the edges with hidden content and a thin bar showing the visible part. */
    private fun drawWideIndicators(canvas: Canvas, shown: Float, available: Float) {
        val (start, length) = WideContent.thumb(panX, shown, available) ?: return
        if (edgeShaderColor != theme.background || leftEdge == null) {
            edgeShaderColor = theme.background
            val clear = theme.background and 0x00FFFFFF
            leftEdge = LinearGradient(0f, 0f, edgeWidth, 0f, theme.background, clear, Shader.TileMode.CLAMP)
            rightEdge = LinearGradient(0f, 0f, edgeWidth, 0f, clear, theme.background, Shader.TileMode.CLAMP)
        }
        val left = paddingLeft.toFloat()
        val right = left + available
        if (panX > 0.5f) canvas.withTranslation(left, 0f) {
            edgePaint.shader = leftEdge
            drawRect(0f, 0f, edgeWidth, height.toFloat(), edgePaint)
        }
        if (panX < WideContent.maxOffset(shown, available) - 0.5f) canvas.withTranslation(right - edgeWidth, 0f) {
            edgePaint.shader = rightEdge
            drawRect(0f, 0f, edgeWidth, height.toFloat(), edgePaint)
        }
        thumbPaint.color = (theme.foreground and 0x00FFFFFF) or 0x80000000.toInt()
        val bottom = height - thumbHeight
        tmpRect.set(left + start * available, bottom, left + (start + length) * available, height.toFloat())
        canvas.drawRoundRect(tmpRect, thumbHeight / 2, thumbHeight / 2, thumbPaint)
    }

    private fun drawRow(canvas: Canvas, emu: TerminalEmulator, y: Int) {
        val top = y * cellHeight
        // Backgrounds, merged into runs.
        var x = 0
        while (x < emu.cols) {
            val attrs = emu.attrsAt(x, y)
            val bg = cellBackground(emu, x, y, attrs)
            var end = x + 1
            while (end < emu.cols && cellBackground(emu, end, y, emu.attrsAt(end, y)) == bg) end++
            if (bg != theme.background) {
                bgPaint.color = bg
                canvas.drawRect(x * cellWidth, top, end * cellWidth, top + cellHeight, bgPaint)
            }
            x = end
        }
        drawImages(canvas, emu, y, top)
        // Glyphs: batch ASCII runs with identical style, draw everything else per cell.
        x = 0
        while (x < emu.cols) {
            val cell = emu.textAt(x, y)
            // A kitty image placeholder only marks where its image goes: like Ghostty, draw no glyph.
            if (cell.isEmpty() || cell == " " || KittyGraphics.isPlaceholder(cell)) { x++; continue }
            val attrs = emu.attrsAt(x, y)
            val fg = cellForeground(emu, x, y, attrs)
            applyStyle(attrs, fg)
            if (cell.length == 1 && cell[0].code < 0x80) {
                var len = 0
                var end = x
                while (end < emu.cols && len < charBuffer.size) {
                    val t = emu.textAt(end, y)
                    if (t.length != 1 || t[0].code >= 0x80 || emu.attrsAt(end, y) != attrs ||
                        cellForeground(emu, end, y, emu.attrsAt(end, y)) != fg
                    ) break
                    charBuffer[len++] = t[0]
                    end++
                }
                if (attrs and Attr.HIDDEN == 0) {
                    canvas.drawText(charBuffer, 0, len, x * cellWidth, top + baseline, textPaint)
                }
                drawDecorations(canvas, attrs, x, end, top, fg)
                x = end
            } else {
                val wide = x + 1 < emu.cols && emu.textAt(x + 1, y).isEmpty()
                val span = if (wide) 2 else 1
                if (attrs and Attr.HIDDEN == 0) {
                    val glyphWidth = textPaint.measureText(cell)
                    val target = cellWidth * span
                    if (glyphWidth > target * 1.05f && !isBoxDrawing(cell)) {
                        // Squeeze oversized fallback glyphs into their cells.
                        canvas.save()
                        canvas.scale(target / glyphWidth, 1f, x * cellWidth, 0f)
                        canvas.drawText(cell, x * cellWidth, top + baseline, textPaint)
                        canvas.restore()
                    } else {
                        canvas.drawText(cell, x * cellWidth, top + baseline, textPaint)
                    }
                }
                drawDecorations(canvas, attrs, x, x + span, top, fg)
                x += span
            }
        }
    }

    /** kitty images placed with Unicode placeholders on row [y], above the backgrounds and below the text. */
    private fun drawImages(canvas: Canvas, emu: TerminalEmulator, y: Int, top: Float) {
        for (run in emu.imageRuns(y)) {
            val bitmap = bitmaps.get(run.image) ?: continue
            val slice = KittyGraphics.slice(run, cellWidth, cellHeight) ?: continue
            val sx = bitmap.width.toFloat() / run.image.width
            val sy = bitmap.height.toFloat() / run.image.height
            imageSrc.set(
                floor(slice.srcLeft * sx).toInt(), floor(slice.srcTop * sy).toInt(),
                kotlin.math.ceil(slice.srcRight * sx).toInt().coerceAtMost(bitmap.width),
                kotlin.math.ceil(slice.srcBottom * sy).toInt().coerceAtMost(bitmap.height),
            )
            if (imageSrc.isEmpty) continue
            val left = run.x * cellWidth
            imageDst.set(left + slice.dstLeft, top + slice.dstTop, left + slice.dstRight, top + slice.dstBottom)
            canvas.drawBitmap(bitmap, imageSrc, imageDst, imagePaint)
        }
    }

    private fun isBoxDrawing(cell: String) = cell[0].code in 0x2500..0x259F

    private fun drawDecorations(canvas: Canvas, attrs: Int, from: Int, to: Int, top: Float, fg: Int) {
        if (attrs and (Attr.UNDERLINE or Attr.STRIKE) == 0) return
        linePaint.color = fg
        if (attrs and Attr.UNDERLINE != 0) {
            val uy = top + cellHeight - 2f
            canvas.drawLine(from * cellWidth, uy, to * cellWidth, uy, linePaint)
        }
        if (attrs and Attr.STRIKE != 0) {
            val sy = top + cellHeight / 2f
            canvas.drawLine(from * cellWidth, sy, to * cellWidth, sy, linePaint)
        }
    }

    private fun applyStyle(attrs: Int, fg: Int) {
        textPaint.color = fg
        textPaint.isFakeBoldText = attrs and Attr.BOLD != 0
        textPaint.textSkewX = if (attrs and Attr.ITALIC != 0) -0.2f else 0f
        textPaint.alpha = if (attrs and Attr.DIM != 0) 0x99 else 0xFF
    }

    private fun cellForeground(emu: TerminalEmulator, x: Int, y: Int, attrs: Int): Int {
        val bold = attrs and Attr.BOLD != 0
        return if (attrs and Attr.INVERSE != 0) {
            theme.resolve(emu.bgAt(x, y), isForeground = false, bold = false)
        } else {
            theme.resolve(emu.fgAt(x, y), isForeground = true, bold = bold)
        }
    }

    private fun cellBackground(emu: TerminalEmulator, x: Int, y: Int, attrs: Int): Int =
        if (attrs and Attr.INVERSE != 0) {
            theme.resolve(emu.fgAt(x, y), isForeground = true, bold = false)
        } else {
            theme.resolve(emu.bgAt(x, y), isForeground = false, bold = false)
        }

    private fun drawCursor(canvas: Canvas, emu: TerminalEmulator) {
        if (!emu.cursorVisible) return
        val cx = emu.cursorX * cellWidth
        val cy = emu.cursorY * cellHeight
        cursorPaint.color = theme.cursor
        val focused = hasFocus()
        when (emu.cursorShape) {
            CursorShape.BAR -> if (cursorBlinkOn || !focused) {
                canvas.drawRect(cx, cy, cx + max(2f, cellWidth / 7f), cy + cellHeight, cursorPaint)
            }
            CursorShape.UNDERLINE -> if (cursorBlinkOn || !focused) {
                canvas.drawRect(cx, cy + cellHeight - max(2f, cellHeight / 9f), cx + cellWidth, cy + cellHeight, cursorPaint)
            }
            CursorShape.BLOCK -> {
                tmpRect.set(cx, cy, cx + cellWidth, cy + cellHeight)
                if (focused) {
                    cursorPaint.style = Paint.Style.FILL
                    cursorPaint.alpha = 0xB0
                    canvas.drawRect(tmpRect, cursorPaint)
                    val glyph = emu.textAt(emu.cursorX, emu.cursorY)
                    if (glyph.isNotBlank() && !KittyGraphics.isPlaceholder(glyph)) {
                        textPaint.color = theme.background
                        textPaint.isFakeBoldText = false
                        textPaint.textSkewX = 0f
                        canvas.drawText(glyph, cx, cy + baseline, textPaint)
                    }
                } else {
                    cursorPaint.style = Paint.Style.STROKE
                    cursorPaint.strokeWidth = 2f
                    canvas.drawRect(tmpRect, cursorPaint)
                    cursorPaint.style = Paint.Style.FILL
                }
                cursorPaint.alpha = 0xFF
            }
        }
    }

    // ---- Touch ------------------------------------------------------------------------

    private var scrollAccumulator = 0f
    private var dragAxis: WideContent.Axis? = null
    /**
     * This gesture moved the screen over [coveredBottom], so the rest of it must not run on into the
     * pane: scrolled, an agent can take the prompt being read, and its answers, off the screen.
     */
    private var dragRevealed = false
    private val scroller = OverScroller(context)
    private var lastFlingY = 0
    private var scaling = false

    /** This gesture's press didn't count ([TerminalViewListener.pressCounts]). */
    private var stray = false
    /** A [stray] one went so far that it can't be a tap that slipped. */
    private var strayDrag = false
    private val strayDragDistance = STRAY_DRAG_SLOPS * ViewConfiguration.get(context).scaledTouchSlop
    private val locationInWindow = IntArray(2)

    private val scaleDetector = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                scaling = true
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                setFontSize(fontSizeSp * detector.scaleFactor, notify = false)
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                listener?.onFontSizeChanged(fontSizeSp)
            }
        })

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            scroller.forceFinished(true)
            scrollAccumulator = 0f
            if (listener?.isHistoryLoading() != true) historyWanted = 0f
            dragAxis = null
            dragRevealed = false
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val (col, row) = cellAt(e.x, e.y)
            // With a selection, a tap is the user's to it: none goes to the pane, nor raises the keyboard.
            if (held != null) {
                if (selection?.contains(Cell(row, col)) != true) clearSelection()
                return true
            }
            // The pane doesn't show the history: only a link in it takes a tap.
            if (history != null) {
                if (listener?.tapOpensOwn(col, row) == true) listener?.onTap(col, row)
                return true
            }
            requestFocus()
            if (listener?.tapOpensOwn(col, row) != true) showKeyboard()
            listener?.onTap(col, row)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (scaling || stray) return
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            val (col, row) = cellAt(e.x, e.y)
            selectWordAt(col, row)
            extending = true
            parent?.requestDisallowInterceptTouchEvent(true)
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scaling) return true
            if (stray && !strayDrag) {
                strayDrag = e1 != null && hypot(e2.x - e1.x, e2.y - e1.y) >= strayDragDistance
                if (!strayDrag) return true
            }
            val axis = dragAxis ?: WideContent.axis(
                (e1?.x ?: e2.x) - e2.x, (e1?.y ?: e2.y) - e2.y, slop = 0f, canPan = canPan(),
            ).also { dragAxis = it }
            if (axis == WideContent.Axis.Horizontal) panBy(dx) else if (!revealBy(dy)) scrollBy(dy, e2.x, e2.y)
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (scaling || dragAxis == WideContent.Axis.Horizontal || abs(vy) < abs(vx)) return false
            lastFlingY = 0
            scroller.fling(0, 0, 0, -vy.toInt(), 0, 0, Int.MIN_VALUE, Int.MAX_VALUE)
            postOnAnimation(flingRunnable)
            return true
        }
    })

    private val flingRunnable = object : Runnable {
        override fun run() {
            if (scroller.computeScrollOffset()) {
                val y = scroller.currY
                val dy = (y - lastFlingY).toFloat()
                if (!revealBy(dy)) scrollBy(dy, width / 2f, uncoveredHeight() / 2f)
                lastFlingY = y
                postOnAnimation(this)
            }
        }
    }

    private fun canPan(): Boolean = synchronized(model.lock) {
        val emu = screen
        emu.cols * cellWidth * contentScale(emu) > availableWidth()
    }

    private fun panBy(dx: Float) {
        val shown = synchronized(model.lock) { screen.let { it.cols * cellWidth * contentScale(it) } }
        val next = WideContent.clamp(panX + dx, shown, availableWidth())
        if (next != panX) { panX = next; invalidate() }
    }

    /** Moves the screen over [coveredBottom] by [dy], as far as it goes. Whether this gesture is doing that. */
    private fun revealBy(dy: Float): Boolean = synchronized(model.lock) {
        if (history != null) return false
        val emu = screen
        val scale = contentScale(emu)
        val max = maxPanY(emu, scale)
        if (panWide || max == 0f) return dragRevealed
        updatePanY(emu, scale)
        val next = (panY + dy).coerceIn(0f, max)
        if (next != panY) {
            dragged = next - promptTop(max, scale)
            panY = next
            dragRevealed = true
            invalidate()
        }
        dragRevealed
    }

    private fun scrollBy(dy: Float, x: Float, y: Float) {
        if (cellHeight <= 0f) return
        if (history != null) {
            val (rowH, maxRows) = synchronized(model.lock) {
                val emu = screen
                val scale = contentScale(emu)
                val rh = cellHeight * scale
                rh to (if (rh > 0f) maxPanY(emu, scale) / rh else 0f)
            }
            if (rowH <= 0f) return
            historyBack -= dy / rowH
            // Dragged past its end. Not with a selection, which would go with it.
            if (historyBack <= 0f && held == null) {
                endHistory()
            } else {
                if (historyBack >= maxRows && dy < 0f) {
                    historyBack = maxRows
                    scroller.forceFinished(true)
                }
                invalidate()
            }
            return
        }
        // Scrolled, the pane would show what the held screen doesn't.
        if (held != null) {
            if (!toldHeld) { toldHeld = true; listener?.onScrollHeld() }
            return
        }
        historyWanted = (historyWanted - dy / cellHeight).coerceAtLeast(0f)
        scrollAccumulator += dy
        val lines = (scrollAccumulator / cellHeight).toInt()
        if (lines != 0) {
            scrollAccumulator -= lines * cellHeight
            val (col, row) = cellAt(x, y)
            // Dragging content down (negative dy) reveals older output: scroll up.
            listener?.onScroll(up = lines < 0, lines = abs(lines), column = col, row = row)
        }
    }

    /** The finger that long-pressed is still down: it drags the selection's other end. */
    private var extending = false
    /** From a dragged handle's finger to the middle of the cell its end is on, so the finger doesn't hide it. */
    private var grabX = 0f

    /**
     * Touches that only change the selection: a handle dragged, or the finger that long-pressed moving on. They
     * reach nothing else. Whether [event] was one.
     */
    private fun selectionTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                toldHeld = false
                extending = false
                draggedHandle = 0
                val handle = if (held != null) handleAt(event.x, event.y) else 0
                if (handle == 0) return false
                val center = synchronized(model.lock) {
                    val emu = screen
                    val scale = contentScale(emu)
                    val cell = if (handle == START_HANDLE) selection!!.start else selection!!.end
                    val (x, y) = handlePoint(emu, scale, cell, right = false)
                    (x + cellWidth * scale / 2) to (y - cellHeight * scale / 2)
                }
                draggedHandle = handle
                grabX = event.x - center.first
                handleGrab = event.y - center.second
                scroller.forceFinished(true)
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> when {
                draggedHandle != 0 -> { moveHandle(event.x - grabX, event.y - handleGrab); return true }
                extending -> { extendWord(event.x, event.y); return true }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                extending = false
                if (draggedHandle != 0) { draggedHandle = 0; return true }
            }
        }
        return false
    }

    /** The dragged handle's end goes to the cell at [x], [y]; past the other end, it becomes the other handle. */
    private fun moveHandle(x: Float, y: Float) {
        val emu = held ?: return
        val current = selection ?: return
        val (col, row) = cellAt(x, y)
        val moved = Cell(row, col)
        val other = if (draggedHandle == START_HANDLE) current.end else current.start
        val next = TerminalSelection.of(emu, moved, other)
        draggedHandle = when {
            moved < other -> START_HANDLE
            moved > other -> END_HANDLE
            else -> draggedHandle
        }
        if (next != current) { selection = next; selectionChanged() }
    }

    /** The long-pressed word stays selected; the selection runs from it to the cell at [x], [y]. */
    private fun extendWord(x: Float, y: Float) {
        val emu = held ?: return
        val word = pressedWord ?: return
        val (col, row) = cellAt(x, y)
        val cell = Cell(row, col)
        val next = if (cell < word.start) TerminalSelection.of(emu, cell, word.end)
        else TerminalSelection.of(emu, word.start, maxOf(cell, word.end))
        if (next != selection) { selection = next; selectionChanged() }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (selectionTouch(event)) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { stray = !pressCounts(event); strayDrag = false }
            // Never a tap, but one more of the quick ones.
            MotionEvent.ACTION_POINTER_DOWN -> pressCounts(event)
            // Neither a tap nor the first one of a double tap, which would take the next one that counts. The
            // detectors start over at the next press.
            MotionEvent.ACTION_UP -> if (stray && !strayDrag) return true
        }
        scaleDetector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) scaling = false
        if (!scaleDetector.isInProgress) gestureDetector.onTouchEvent(event)
        return true
    }

    private fun pressCounts(event: MotionEvent): Boolean {
        getLocationInWindow(locationInWindow)
        val y = locationInWindow[1] + event.getY(event.actionIndex).toInt()
        val counts = listener?.pressCounts(y, millisSinceInput(event.eventTime)) ?: true
        // Just after a selection ended, by a tap on its bar or outside it: the second of a quick double tap.
        if (event.eventTime - selectionQuietSince < DROP_QUIET_MS) {
            selectionQuietSince = event.eventTime
            return false
        }
        return counts
    }

    fun cellAt(px: Float, py: Float): Pair<Int, Int> = synchronized(model.lock) {
        val emu = screen
        val scale = contentScale(emu)
        val col = WideContent.column(px - paddingLeft, panX, cellWidth, scale, emu.cols)
        updatePanY(emu, scale)
        val row = ((py - paddingTop + panY) / (cellHeight * scale)).toInt().coerceIn(0, max(0, emu.rows - 1))
        col to row
    }

    // ---- Keyboard ---------------------------------------------------------------------

    fun showKeyboard() {
        if (!inputEnabled) return
        requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onCheckIsTextEditor(): Boolean = inputEnabled

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!inputEnabled) return null
        // A new session starts without a composition, so the mode wanted applies now.
        editorMode = inputMode
        val variation = when (editorMode) {
            // Gboard's URL keyboard favors literal input while keeping the voice key available.
            TerminalInputMode.COMMAND -> InputType.TYPE_TEXT_VARIATION_URI
            TerminalInputMode.PROSE -> InputType.TYPE_TEXT_VARIATION_NORMAL
        }
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or variation or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_ACTION_NONE
        inputConnection?.closeConnection()
        // A new IME session starts without a composition, but with the text it can still edit.
        BaseInputConnection.removeComposingSpans(imeText)
        outAttrs.initialSelStart = Selection.getSelectionStart(imeText).coerceAtLeast(0)
        outAttrs.initialSelEnd = Selection.getSelectionEnd(imeText).coerceAtLeast(0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) outAttrs.setInitialSurroundingText(imeText)
        return TerminalInputConnection().also { inputConnection = it }
    }

    private fun restartInput() {
        inputRestarts++
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).restartInput(this)
    }

    private val controlActive: Boolean
        get() = modifiers.ctrl || modifiers.alt ||
            hardwareModifiers and (KeyEvent.META_CTRL_ON or KeyEvent.META_ALT_ON) != 0

    // Sticky Shift uppercases what reaches the remote (ß becomes SS) but not the IME's text,
    // so input sent with it ends the context like a shortcut does.
    private val breaksContext: Boolean
        get() = controlActive || modifiers.shift

    private fun emitText(text: String) {
        if (!inputEnabled || text.isEmpty()) return
        val (ctrl, alt, shift) = modifiers.consume()
        deliver(KeyEncoder.text(if (shift) text.uppercase() else text,
            ctrl || hardwareModifiers and KeyEvent.META_CTRL_ON != 0,
            alt || hardwareModifiers and KeyEvent.META_ALT_ON != 0))
    }

    /**
     * Bar text joins the IME's context like typed text, so the word being edited survives it.
     * With Ctrl/Alt or a line break it is a command instead, and the context starts over.
     */
    fun sendText(text: String) {
        if (!inputEnabled) return
        val connection = inputConnection
        if (connection != null && !connection.isClosed && !breaksContext && text.none { it == '\n' || it == '\r' }) {
            connection.insertText(text)
        } else {
            resetInputContext()
            emitText(text)
        }
        restoreInputFocus()
    }

    fun prepareModifierInput() {
        resetInputContext()
        restoreInputFocus()
    }

    fun sendPaste(text: String) {
        if (!inputEnabled || text.isEmpty()) return
        // Only a short, plain paste is assumed to land literally: agent TUIs may collapse or
        // transform longer ones, and later backspaces would then edit the wrong text.
        val connection = inputConnection?.takeIf {
            text.length <= ADOPT_PASTE_MAX && text.all { c -> c >= ' ' } && it.canAdopt()
        }
        if (connection == null) resetInputContext()
        if (!deliver("\u001b[200~$text\u001b[201~")) return
        connection?.adopt(text)
        restoreInputFocus()
    }

    fun sendSpecial(key: SpecialKey, shift: Boolean = false): Boolean {
        if (!inputEnabled) return false
        resetInputContext()
        val (ctrl, alt, stickyShift) = modifiers.consume()
        val sent = deliver(KeyEncoder.special(key,
            ctrl || hardwareModifiers and KeyEvent.META_CTRL_ON != 0,
            alt || hardwareModifiers and KeyEvent.META_ALT_ON != 0,
            shift || stickyShift || hardwareModifiers and KeyEvent.META_SHIFT_ON != 0))
        restoreInputFocus()
        return sent
    }

    /**
     * [text] exactly as given, for input that is already the remote's key sequence (the quick
     * answers): sticky and held Ctrl/Alt/Shift neither apply nor get used up, so a modifier armed
     * for the next key stays armed. It is not typed text, so the IME's context starts over. Returns
     * whether it was handed on (input enabled, something to send, a listener).
     */
    fun sendRaw(text: String): Boolean {
        val listener = listener
        if (!inputEnabled || text.isEmpty() || listener == null) return false
        resetInputContext()
        val sent = deliver(text)
        restoreInputFocus()
        return sent
    }

    /** Cursor movement, Enter and shortcuts change the remote line in ways the IME can't follow. */
    private fun resetInputContext(force: Boolean = false) {
        if (!force && imeText.isEmpty()) return
        imeText.clear()
        BaseInputConnection.removeComposingSpans(imeText)
        Selection.setSelection(imeText, 0)
        sentText = ""
        sentCursor = 0
        val connection = inputConnection ?: return
        connection.closeConnection()
        inputConnection = null
        restartInput()
    }

    private fun emitSpecial(key: SpecialKey, count: Int = 1) {
        repeat(count.coerceAtLeast(0)) { deliver(KeyEncoder.special(key)) }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!inputEnabled) return super.onKeyDown(keyCode, event)
        if (keyCode == KeyEvent.KEYCODE_BACK) return super.onKeyDown(keyCode, event)
        if (keyCode == droppedKey && event.repeatCount > 0) return true
        val modifierMask = modifierMask(keyCode)
        if (modifierMask != 0) {
            hardwareModifiers = hardwareModifiers or modifierMask
            return true
        }
        val special = when (keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> SpecialKey.ENTER
            KeyEvent.KEYCODE_DEL -> SpecialKey.BACKSPACE
            KeyEvent.KEYCODE_FORWARD_DEL -> SpecialKey.DELETE
            KeyEvent.KEYCODE_TAB -> SpecialKey.TAB
            KeyEvent.KEYCODE_ESCAPE -> SpecialKey.ESCAPE
            KeyEvent.KEYCODE_DPAD_UP -> SpecialKey.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> SpecialKey.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> SpecialKey.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> SpecialKey.RIGHT
            KeyEvent.KEYCODE_MOVE_HOME -> SpecialKey.HOME
            KeyEvent.KEYCODE_MOVE_END -> SpecialKey.END
            KeyEvent.KEYCODE_PAGE_UP -> SpecialKey.PAGE_UP
            KeyEvent.KEYCODE_PAGE_DOWN -> SpecialKey.PAGE_DOWN
            KeyEvent.KEYCODE_INSERT -> SpecialKey.INSERT
            in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 ->
                SpecialKey.entries[SpecialKey.F1.ordinal + (keyCode - KeyEvent.KEYCODE_F1)]
            else -> null
        }
        val ctrl = event.isCtrlPressed || modifiers.ctrl || hardwareModifiers and KeyEvent.META_CTRL_ON != 0
        val alt = event.isAltPressed || modifiers.alt || hardwareModifiers and KeyEvent.META_ALT_ON != 0
        if (special != null) {
            resetInputContext()
            val (_, _, shift) = modifiers.consume()
            val sent = deliver(KeyEncoder.special(special, ctrl, alt, event.isShiftPressed || shift || hardwareModifiers and KeyEvent.META_SHIFT_ON != 0))
            if (!sent && event.repeatCount == 0) droppedKey = keyCode
            return true
        }
        val unicode = event.getUnicodeChar(event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv())
        if (unicode != 0 && unicode and KeyCharacterMap.COMBINING_ACCENT == 0) {
            resetInputContext()
            val (_, _, shift) = modifiers.consume()
            val text = String(Character.toChars(unicode))
            val sent = deliver(KeyEncoder.text(if (shift) text.uppercase() else text, ctrl, alt))
            if (!sent && event.repeatCount == 0) droppedKey = keyCode
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun modifierMask(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> KeyEvent.META_SHIFT_ON
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> KeyEvent.META_CTRL_ON
        KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> KeyEvent.META_ALT_ON
        else -> 0
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == droppedKey) droppedKey = 0
        val mask = modifierMask(keyCode)
        if (mask == 0) return super.onKeyUp(keyCode, event)
        hardwareModifiers = hardwareModifiers and mask.inv()
        return true
    }

    /** Editable context lets IMEs revise dictation and query the text/cursor coherently. */
    private inner class TerminalInputConnection : BaseInputConnection(this@TerminalView, true) {
        override fun getEditable(): Editable = imeText

        private var closed = false
        val isClosed get() = closed
        private var extractedToken: Int? = null
        private var batchDepth = 0
        val inBatch get() = batchDepth > 0

        override fun closeConnection() {
            closed = true
            batchDepth = 0
            super.closeConnection()
        }

        /** Every call from the keyboard keeps a pending mode change waiting a little longer. */
        private fun called() {
            lastImeCall = SystemClock.uptimeMillis()
            scheduleInputMode(MODE_QUIET_MS)
        }

        override fun beginBatchEdit(): Boolean {
            called()
            if (!closed) batchDepth++
            return super.beginBatchEdit()
        }

        override fun endBatchEdit(): Boolean {
            called()
            batchDepth = max(0, batchDepth - 1)
            return super.endBatchEdit()
        }

        private fun edit(operation: () -> Boolean): Boolean {
            called()
            if (closed || !inputEnabled) return false
            val controlInput = breaksContext
            val result = operation()
            synchronizeText()
            if (controlInput || editable.any { it == '\n' || it == '\r' }) resetInputContext()
            return result
        }

        override fun commitText(text: CharSequence, newCursorPosition: Int) =
            edit { super.commitText(text, newCursorPosition) }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int) =
            edit { super.setComposingText(text, newCursorPosition) }

        @RequiresApi(34)
        override fun replaceText(
            start: Int,
            end: Int,
            text: CharSequence,
            newCursorPosition: Int,
            textAttribute: TextAttribute?,
        ) = edit { super.replaceText(start, end, text, newCursorPosition, textAttribute) }

        override fun finishComposingText(): Boolean {
            called()
            if (closed) return false
            return super.finishComposingText().also { notifySelection() }
        }

        override fun setSelection(start: Int, end: Int) = edit { super.setSelection(start, end) }

        // Re-composing a committed word (backspace into it) must reach the IME's selection state.
        override fun setComposingRegion(start: Int, end: Int): Boolean {
            called()
            if (closed || !inputEnabled) return false
            return super.setComposingRegion(start, end).also { notifySelection() }
        }

        /** Bar text, inserted where the IME's cursor is, as if typed. */
        fun insertText(text: String) {
            if (closed) return
            super.finishComposingText()
            commitText(text, 1)
        }

        /** Whether text the remote already received at its cursor can join this context. */
        fun canAdopt() = !closed && !breaksContext &&
            Selection.getSelectionStart(editable) == sentCursor && Selection.getSelectionEnd(editable) == sentCursor

        fun adopt(text: String) {
            removeComposingSpans(editable)
            editable.insert(sentCursor, text)
            sentText = editable.toString()
            sentCursor += text.length
            Selection.setSelection(editable, sentCursor)
            notifySelection()
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            called()
            if (closed || !inputEnabled || beforeLength < 0 || afterLength < 0) return false
            if (editable.isEmpty()) {
                // An empty local context does not mean the remote prompt is empty.
                emitSpecial(SpecialKey.BACKSPACE, max(1, beforeLength))
                emitSpecial(SpecialKey.DELETE, afterLength)
                return true
            }
            return edit { super.deleteSurroundingText(beforeLength, afterLength) }
        }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
            called()
            if (closed || !inputEnabled || beforeLength < 0 || afterLength < 0) return false
            if (editable.isEmpty()) return deleteSurroundingText(beforeLength, afterLength)
            return edit { super.deleteSurroundingTextInCodePoints(beforeLength, afterLength) }
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            called()
            if (closed || !inputEnabled) return false
            // IMEs send some edits as key events (Gboard: backspace with no known text, digits).
            // Plain ones stay inside the context instead of restarting the IME and losing the word.
            if (event.action == KeyEvent.ACTION_DOWN && !controlActive && !event.isCtrlPressed && !event.isAltPressed) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DEL -> return deleteKey(forward = false)
                    KeyEvent.KEYCODE_FORWARD_DEL -> return deleteKey(forward = true)
                }
                val unicode = event.getUnicodeChar(event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv())
                // A dead key's accent combines with the next key; it is not a character yet.
                if (unicode != 0 && unicode and KeyCharacterMap.COMBINING_ACCENT == 0 &&
                    unicode != '\n'.code && unicode != '\t'.code) {
                    return commitText(String(Character.toChars(unicode)), 1)
                }
            }
            return when (event.action) {
                KeyEvent.ACTION_DOWN -> onKeyDown(event.keyCode, event)
                KeyEvent.ACTION_UP -> onKeyUp(event.keyCode, event)
                else -> false
            }
        }

        override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText {
            if (flags and InputConnection.GET_EXTRACTED_TEXT_MONITOR != 0) extractedToken = request?.token
            return ExtractedText().apply {
                text = editable.toString()
                startOffset = 0
                partialStartOffset = -1
                partialEndOffset = -1
                selectionStart = Selection.getSelectionStart(editable).coerceAtLeast(0)
                selectionEnd = Selection.getSelectionEnd(editable).coerceAtLeast(0)
            }
        }

        private fun deleteKey(forward: Boolean): Boolean {
            val start = Selection.getSelectionStart(editable).coerceAtLeast(0)
            val end = Selection.getSelectionEnd(editable).coerceAtLeast(0)
            return when {
                start != end -> commitText("", 1)
                // The context only begins at the last reset; the remote line goes on beyond it.
                !forward && start == 0 -> { emitSpecial(SpecialKey.BACKSPACE); true }
                forward && end == editable.length -> { emitSpecial(SpecialKey.DELETE); true }
                forward -> deleteSurroundingTextInCodePoints(0, 1)
                else -> deleteSurroundingTextInCodePoints(1, 0)
            }
        }

        private fun moveCursor(target: Int) {
            if (target > sentCursor) emitSpecial(SpecialKey.RIGHT, sentText.codePointCount(sentCursor, target))
            if (target < sentCursor) emitSpecial(SpecialKey.LEFT, sentText.codePointCount(target, sentCursor))
            sentCursor = target
        }

        private fun synchronizeText() {
            val next = editable.toString()
            if (next != sentText) {
                var common = sentText.commonPrefixWith(next).length
                // A UTF-16 prefix can split two different emoji at their shared high surrogate.
                if (common > 0 && common < sentText.length && sentText[common - 1].isHighSurrogate()) common--
                moveCursor(sentText.length)
                emitSpecial(SpecialKey.BACKSPACE, sentText.codePointCount(common, sentText.length))
                emitText(next.substring(common))
                sentText = next
                sentCursor = next.length
            }
            moveCursor(Selection.getSelectionEnd(editable).coerceIn(0, next.length))
            notifySelection()
        }

        private fun notifySelection() {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.updateSelection(this@TerminalView, Selection.getSelectionStart(editable),
                Selection.getSelectionEnd(editable), getComposingSpanStart(editable), getComposingSpanEnd(editable))
            extractedToken?.let { imm.updateExtractedText(this@TerminalView, it, getExtractedText(null, 0)) }
        }

        override fun performEditorAction(actionCode: Int): Boolean {
            called()
            if (closed || !inputEnabled) return false
            sendSpecial(SpecialKey.ENTER)
            return true
        }
    }

    companion object {
        const val MIN_FONT_SP = 6f
        const val MAX_FONT_SP = 28f
        private const val ADOPT_PASTE_MAX = 200
        /**
         * How long the keyboard must have been quiet before a mode change restarts it. A key typed while
         * the keyboard restarts is lost: measured with Gboard on an emulator, a key resumed 700 to 800 ms
         * after the last one was lost in most cases with a 750 ms wait. Typing seldom pauses for 2 s and
         * then goes on within the restart, so that loss is rare; it remains possible.
         */
        internal const val MODE_QUIET_MS = 2_000L
        private const val MIN_COLS = 20
        private const val MIN_ROWS = 6
        /** Input dropped for a held screen whose prompt changed: so is all that follows until this long without any. */
        const val DROP_QUIET_MS = 500L
        private const val START_HANDLE = 1
        private const val END_HANDLE = 2
    }
}
