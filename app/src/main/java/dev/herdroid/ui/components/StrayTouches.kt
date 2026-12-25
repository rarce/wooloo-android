package dev.herdroid.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import androidx.compose.ui.window.DialogWindowProvider
import dev.herdroid.ui.terminal.UncoveredAnswers
import kotlin.math.abs

/** Quick taps slip by one or two touch slops: from here on, a press that doesn't count is a drag. */
internal const val STRAY_DRAG_SLOPS = 3

/**
 * Keeps the presses that don't count, as [answers] tells, from everything in a window: what an answer uncovered can be
 * anything, also Material's area outside the sheet, or the screen under a sheet that closed. Only touches: not keys,
 * Back, the keyboard or accessibility actions. A vertical drag goes on as soon as it can't be a tap that slipped,
 * unless it began where it [can't drag][canDrag] anything: Material takes it for a tap there, outside a sheet.
 */
internal class StrayTouches private constructor(private val window: Window, private val callback: Window.Callback, val answers: UncoveredAnswers) :
    Window.Callback by callback {
    /** By how far down the screen it began. */
    var canDrag: (y: Float) -> Boolean = { true }

    private var ignoring = false
    /** How an ignored touch began, while it can still turn out to be a drag. */
    private var began: MotionEvent? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                forget()
                ignoring = !counts(event)
                if (ignoring && canDrag(event.rawY)) began = MotionEvent.obtain(event)
            }
            // Compose takes each finger's tap by itself.
            MotionEvent.ACTION_POINTER_DOWN -> {
                forget()
                if (!counts(event) && !ignoring) {
                    ignoring = true
                    val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                    callback.dispatchTouchEvent(cancel)
                    cancel.recycle()
                }
            }
            MotionEvent.ACTION_MOVE -> began?.let {
                if (abs(event.rawY - it.rawY) >= STRAY_DRAG_SLOPS * ViewConfiguration.get(window.context).scaledTouchSlop) {
                    ignoring = false
                    callback.dispatchTouchEvent(it)
                    forget()
                }
            }
        }
        val ignored = ignoring
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            forget()
            ignoring = false
        }
        return ignored || callback.dispatchTouchEvent(event)
    }

    private fun forget() {
        began?.recycle()
        began = null
    }

    private fun counts(event: MotionEvent): Boolean {
        val y = event.rawY - event.y + event.getY(event.actionIndex)
        return answers.press(y.toInt(), millisSinceInput(event.eventTime))
    }

    // Not delegated: the interface has a body for them.
    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>?, menu: Menu?, deviceId: Int) =
        callback.onProvideKeyboardShortcuts(data, menu, deviceId)

    override fun onPointerCaptureChanged(hasCapture: Boolean) = callback.onPointerCaptureChanged(hasCapture)

    companion object {
        /** The one of [window], from now on; a new one follows [answers]. */
        fun of(window: Window, answers: UncoveredAnswers = UncoveredAnswers()): StrayTouches =
            window.callback as? StrayTouches ?: StrayTouches(window, window.callback, answers).also { window.callback = it }
    }
}

/** The window of the dialog or sheet that this view is in. */
internal fun View.dialogWindow(): Window? =
    generateSequence(parent) { it.parent }.filterIsInstance<DialogWindowProvider>().firstOrNull()?.window

internal tailrec fun Context.activity(): Activity? = this as? Activity ?: (this as? ContextWrapper)?.baseContext?.activity()
