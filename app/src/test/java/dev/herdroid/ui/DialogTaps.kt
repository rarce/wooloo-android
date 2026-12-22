package dev.herdroid.ui

import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentDialog
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import org.robolectric.shadows.ShadowDialog

/** A tap beside the open dialog, which its own window receives. */
internal fun ComposeContentTestRule.tapOutsideDialog() = runOnIdle {
    val now = SystemClock.uptimeMillis()
    listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
        val event = MotionEvent.obtain(now, now, action, -100f, -100f, 0)
        ShadowDialog.getLatestDialog().onTouchEvent(event)
        event.recycle()
    }
}

internal fun ComposeContentTestRule.backInDialog() = runOnIdle {
    (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
}
