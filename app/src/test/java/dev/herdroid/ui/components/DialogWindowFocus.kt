package dev.herdroid.ui.components

import android.app.Dialog
import android.os.Looper
import org.robolectric.Shadows.shadowOf

/**
 * Gives or takes a dialog's window focus as Android does, through its root. Robolectric never focuses a dialog's window
 * by itself, where a device does as soon as it is shown.
 */
internal fun Dialog.windowFocus(focused: Boolean) {
    val root = window!!.decorView.parent
    root.javaClass.getMethod("windowFocusChanged", Boolean::class.javaPrimitiveType).invoke(root, focused)
    shadowOf(Looper.getMainLooper()).idle()
}
