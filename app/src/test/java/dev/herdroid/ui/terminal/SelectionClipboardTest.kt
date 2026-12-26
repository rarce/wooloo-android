package dev.herdroid.ui.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A copy's line breaks put right later never overwrite what was copied since. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SelectionClipboardTest {
    private val clipboard = RuntimeEnvironment.getApplication().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val clips = SelectionClipboard(clipboard)
    private fun text() = clipboard.primaryClip?.getItemAt(0)?.text?.toString()

    @Test fun theRowsGoAtOnceAndTheirBreaksArePutRightAfter() {
        val mark = clips.put("a long line that ran\non")
        assertEquals("a long line that ran\non", text())
        assertTrue(clips.replace(mark, "a long line that ran on"))
        assertEquals("a long line that ran on", text())
    }

    @Test fun somethingCopiedMeanwhileStays() {
        val mark = clips.put("first\nrows")
        clipboard.setPrimaryClip(ClipData.newPlainText("other app", "copied since"))
        assertFalse(clips.replace(mark, "first rows"))
        assertEquals("copied since", text())
    }

    @Test fun aNewerSelectionsCopyStaysToo() {
        val older = clips.put("older\nrows")
        clips.put("newer")
        assertFalse(clips.replace(older, "older rows"))
        assertEquals("newer", text())
    }
}
