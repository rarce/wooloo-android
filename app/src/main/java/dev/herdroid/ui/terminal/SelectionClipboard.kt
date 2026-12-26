package dev.herdroid.ui.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import java.util.UUID

/**
 * Copies a selection at once, and lets its line breaks be put right later only while the clipboard still holds that
 * very copy: anything copied meanwhile, here or in another app, stays. Which copy it holds is told by a mark in its
 * description, which can be read without reading the clipboard itself.
 */
internal class SelectionClipboard(private val clipboard: ClipboardManager) {
    /** Puts [text] on the clipboard. What [replace] takes to put another text in its place. */
    fun put(text: String): String {
        val mark = UUID.randomUUID().toString()
        val clip = ClipData.newPlainText(LABEL, text)
        clip.description.extras = PersistableBundle().apply { putString(MARK, mark) }
        clipboard.setPrimaryClip(clip)
        return mark
    }

    /** Puts [text] in place of the copy [mark] stands for, if the clipboard still holds it. Whether it did. */
    fun replace(mark: String, text: String): Boolean {
        // Null when the app can't see it now (not in front): then it doesn't know, so it leaves it.
        val description = runCatching { clipboard.primaryClipDescription }.getOrNull() ?: return false
        if (description.extras?.getString(MARK) != mark) return false
        val clip = ClipData.newPlainText(LABEL, text)
        clip.description.extras = PersistableBundle().apply { putString(MARK, mark) }
        clipboard.setPrimaryClip(clip)
        return true
    }

    private companion object {
        const val LABEL = "Terminal text"
        const val MARK = "dev.herdroid.selection"
    }
}
