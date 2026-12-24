package dev.herdroid.terminal

import android.app.Activity
import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import android.widget.LinearLayout
import dev.herdroid.data.TerminalInputMode.COMMAND
import dev.herdroid.data.TerminalInputMode.PROSE
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.time.Duration

/**
 * A change of keyboard mode restarts the keyboard, and whatever it sends to its old session is lost. So
 * the change waits: whatever the keyboard sends around it reaches the pane exactly as without it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class TerminalViewModeChangeTest {
    private val activityController = Robolectric.buildActivity(Activity::class.java)
    private lateinit var view: TerminalView
    private lateinit var otherEditor: EditText
    private lateinit var layout: LinearLayout
    private val output = mutableListOf<String>()

    @Before fun setUp() {
        val activity = activityController.setup().get()
        view = TerminalView(activity, TerminalModel(), ModifierState())
        view.listener = object : TerminalViewListener {
            override fun onInput(data: String) { output.add(data) }
            override fun onGridSizeChanged(cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) {}
            override fun onScroll(up: Boolean, lines: Int, column: Int, row: Int) {}
            override fun onTap(column: Int, row: Int) {}
            override fun onLongPress(column: Int, row: Int) {}
            override fun onFontSizeChanged(sp: Float) {}
        }
        otherEditor = EditText(activity)
        layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(view, LinearLayout.LayoutParams(400, 400))
            addView(otherEditor)
        }
        activity.setContentView(layout)
        activityController.visible()
        view.requestFocus()
    }

    @After fun tearDown() { activityController.pause().stop().destroy(); shadowOf(Looper.getMainLooper()).idle() }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private var session: InputConnection? = null
    private var sessionRestarts = -1

    /** As the framework does: a restart gives the keyboard a new session, which it uses from its next batch. */
    private fun session(): InputConnection {
        if (session == null || view.inputRestarts != sessionRestarts) {
            session = view.onCreateInputConnection(EditorInfo())
            sessionRestarts = view.inputRestarts
        }
        return session!!
    }

    /** One keyboard batch, then a frame's time for the main thread to run what was posted. */
    private fun batch(vararg calls: (InputConnection) -> Unit) {
        val connection = session()
        connection.beginBatchEdit()
        calls.forEach { it(connection) }
        connection.endBatchEdit()
        pass(16)
    }

    private fun key(code: Int) = { connection: InputConnection ->
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        Unit
    }

    /**
     * What the pane gets for [first] being composed then [after], with or without a change to Command in
     * between, and then a word typed once the keyboard settled: the change must have happened by then.
     */
    private fun typed(change: Boolean, first: String, after: () -> Unit): String {
        view.inputMode = PROSE
        pass(TerminalView.MODE_QUIET_MS * 2)
        output.clear()
        view.sendRaw("|")
        session = null
        batch({ it.setComposingText(first, 1) })
        if (change) view.inputMode = COMMAND
        after()
        // The keyboard ends what it was composing sooner or later; until then the change rightly waits.
        batch({ it.finishComposingText() })
        pass(TerminalView.MODE_QUIET_MS * 2)
        assertEquals(if (change) COMMAND else PROSE, view.editorMode)
        batch({ it.commitText("z", 1) })
        return output.joinToString("").substringAfter("|").map { if (it < ' ' || it.code == 127) "<${it.code}>" else "$it" }.joinToString("")
    }

    private fun cases(): Map<String, Pair<String, () -> Unit>> = linkedMapOf(
        "commit 'git ' in one" to ("git" to { batch({ it.commitText("git ", 1) }) }),
        "commit word, then space" to ("git" to { batch({ it.commitText("git", 1) }, { it.commitText(" ", 1) }) }),
        "finish, then space" to ("git" to { batch({ it.finishComposingText() }, { it.commitText(" ", 1) }) }),
        "finish, then Enter key" to ("ls" to { batch({ it.finishComposingText() }, key(KeyEvent.KEYCODE_ENTER)) }),
        "finish, then editor action" to ("ls" to { batch({ it.finishComposingText() }, { it.performEditorAction(0) }) }),
        "commit, then newline" to ("ls" to { batch({ it.commitText("ls", 1) }, { it.commitText("\n", 1) }) }),
        "finish, delete, correct" to ("teh" to { batch({ it.finishComposingText() }, { it.deleteSurroundingText(3, 0) }, { it.commitText("the ", 1) }) }),
        "finish, recompose" to ("hello" to { batch({ it.finishComposingText() }, { it.setComposingRegion(0, 5) }, { it.setComposingText("help", 1) }) }),
        "finish, backspace key" to ("abc" to { batch({ it.finishComposingText() }, key(KeyEvent.KEYCODE_DEL)) }),
        "dictation next segment" to ("one" to { batch({ it.commitText("one", 1) }, { it.setComposingText(" two", 1) }); batch({ it.commitText(" two", 1) }) }),
        "delete composition, retype" to ("abc" to { batch({ it.setComposingText("", 1) }, { it.commitText("x", 1) }) }),
        "delete composition" to ("abc" to { batch({ it.setComposingText("", 1) }); batch({ it.commitText("x", 1) }) }),
        "separate batches" to ("git" to { batch({ it.finishComposingText() }); batch({ it.commitText(" ", 1) }) }),
        // Outside a batch, as some keyboards send them: in flight while the main thread runs.
        "unbatched finish, then Enter" to ("ls" to {
            // Already on its way to this session when the main thread gets a moment.
            val connection = session()
            connection.finishComposingText(); pass(5); key(KeyEvent.KEYCODE_ENTER)(connection); pass(16)
        }),
        "paste" to ("ab" to { view.sendPaste("xyz"); batch({ it.commitText("q", 1) }) }),
        "long paste" to ("ab" to { view.sendPaste("x\ny"); batch({ it.commitText("q", 1) }) }),
        "bar text" to ("ab" to { view.sendText("/"); batch({ it.commitText("q", 1) }) }),
        "special key" to ("ab" to { view.sendSpecial(SpecialKey.TAB); batch({ it.commitText("q", 1) }) }),
        "focus away and back" to ("ab" to { otherEditor.requestFocus(); view.requestFocus(); session = null; batch({ it.commitText("q", 1) }) }),
        "disabled and back" to ("ab" to { view.inputEnabled = false; view.inputEnabled = true; session = null; batch({ it.commitText("q", 1) }) }),
    )

    @Test fun whatTheKeyboardSendsAroundAModeChangeReachesThePaneAsWithout() {
        val differ = cases().mapNotNull { (name, case) ->
            val plain = typed(false, case.first, case.second)
            val changed = typed(true, case.first, case.second)
            "$name: $plain ≠ $changed".takeIf { plain != changed }
        }
        assertEquals(emptyList<String>(), differ)
    }

    /** The reviewer's cases, spelled out: Enter after the word and a correction both arrive. */
    @Test fun enterAndACorrectionAfterTheWordSurviveTheChange() {
        assertEquals("ls<13>z", typed(true, "ls") { batch({ it.finishComposingText() }, key(KeyEvent.KEYCODE_ENTER)) })
        assertEquals("teh<127><127><127>the z",
            typed(true, "teh") { batch({ it.finishComposingText() }, { it.deleteSurroundingText(3, 0) }, { it.commitText("the ", 1) }) })
    }

    @Test fun theChangeWaitsWhileTheKeyboardKeepsTyping() {
        session().commitText("ok", 1)
        val restarts = view.inputRestarts
        view.inputMode = COMMAND
        // A key every 300 ms, each with nothing composed in between.
        repeat(8) { batch({ it.commitText("a", 1) }); pass(284) }
        assertEquals(restarts, view.inputRestarts)
        assertEquals(PROSE, view.editorMode)
        pass(TerminalView.MODE_QUIET_MS)
        assertEquals(restarts + 1, view.inputRestarts)
        assertEquals(COMMAND, view.editorMode)
    }

    /** Dictation composes a phrase for seconds and pauses between phrases: neither is cut by the change. */
    @Test fun continuousDictationIsNotCutByTheChange() {
        val restarts = view.inputRestarts
        var said = ""
        fun phrase(words: List<String>) {
            words.forEach { word -> said += word; batch({ it.setComposingText(said.substringAfterLast('.'), 1) }); pass(234) }
            batch({ it.commitText(said.substringAfterLast('.'), 1) })
            said += "."
        }
        phrase(listOf("one", " two", " three"))
        view.inputMode = COMMAND
        phrase(listOf("four", " five", " six", " seven"))
        pass(400)
        phrase(listOf("eight", " nine"))
        assertEquals(restarts, view.inputRestarts)
        pass(TerminalView.MODE_QUIET_MS)
        assertEquals(restarts + 1, view.inputRestarts)
        assertEquals("one two threefour five six seveneight nine", output.joinToString(""))
    }

    @Test fun theChangeWaitsForAWordLeftBeingComposed() {
        session().setComposingText("ab", 1)
        val restarts = view.inputRestarts
        view.inputMode = COMMAND
        pass(TerminalView.MODE_QUIET_MS * 4)
        assertEquals(restarts, view.inputRestarts)
        batch({ it.commitText("abc", 1) })
        pass(TerminalView.MODE_QUIET_MS)
        assertEquals(restarts + 1, view.inputRestarts)
        assertEquals(listOf("ab", "c"), output)
    }

    @Test fun theChangeWaitsForTheOutermostBatchToEnd() {
        val connection = session()
        val restarts = view.inputRestarts
        view.inputMode = COMMAND
        connection.beginBatchEdit()
        connection.beginBatchEdit()
        pass(TerminalView.MODE_QUIET_MS * 2)
        connection.endBatchEdit()
        pass(TerminalView.MODE_QUIET_MS * 2)
        assertEquals(restarts, view.inputRestarts)
        connection.endBatchEdit()
        pass(TerminalView.MODE_QUIET_MS + 100)
        assertEquals(restarts + 1, view.inputRestarts)
    }

    /**
     * The framework hands the view a new session as soon as the keyboard restarts, but the keyboard goes on
     * sending to the old one for a moment: those keys still count, once, until it uses the new one.
     */
    @Test fun keysSentToTheOldSessionDuringTheHandOverStillArriveOnce() {
        val old = session()
        old.commitText("fo", 1)
        val restarts = view.inputRestarts
        view.inputMode = COMMAND
        pass(TerminalView.MODE_QUIET_MS + 100)
        assertEquals(restarts + 1, view.inputRestarts)
        val info = EditorInfo()
        val new = requireNotNull(view.onCreateInputConnection(info))
        assertEquals(InputType.TYPE_TEXT_VARIATION_URI, info.inputType and InputType.TYPE_MASK_VARIATION)
        old.commitText("x", 1)
        old.commitText("t", 1)
        assertEquals("foxt", new.getTextBeforeCursor(20, 0).toString())
        new.commitText("rot", 1)
        // The keyboard took up the new session: the old one is done.
        assertEquals(false, old.commitText("late", 1))
        assertEquals("foxtrot", output.joinToString(""))
    }

    @Test fun anUnusedOldSessionEndsAfterTheHandOver() {
        val old = session()
        old.commitText("ok", 1)
        view.inputMode = COMMAND
        pass(TerminalView.MODE_QUIET_MS + 100)
        requireNotNull(view.onCreateInputConnection(EditorInfo()))
        pass(TerminalView.MODE_HANDOVER_MS + 100)
        assertEquals(false, old.commitText("late", 1))
        assertEquals("ok", output.joinToString(""))
    }

    /** Other restarts, such as after Enter, end the old session at once as before. */
    @Test fun otherRestartsEndTheOldSessionAtOnce() {
        val old = session()
        old.commitText("ls\n", 1)
        requireNotNull(view.onCreateInputConnection(EditorInfo()))
        assertEquals(false, old.commitText("late", 1))
    }

    @Test fun aPendingChangeDoesNothingOnADetachedView() {
        session().setComposingText("ab", 1)
        val restarts = view.inputRestarts
        view.inputMode = COMMAND
        layout.removeView(view)
        pass(TerminalView.MODE_QUIET_MS * 2)
        assertEquals(restarts, view.inputRestarts)
        assertEquals(PROSE, view.editorMode)
    }

    @Test fun aPendingChangeDoesNothingOnADisabledView() {
        session().setComposingText("ab", 1)
        view.inputMode = COMMAND
        view.inputEnabled = false
        val restarts = view.inputRestarts
        pass(TerminalView.MODE_QUIET_MS * 2)
        assertEquals(restarts, view.inputRestarts)
        assertEquals(PROSE, view.editorMode)
    }

    @Test fun aChangeUndoneBeforeItAppliesNeverRestartsTheKeyboard() {
        session().setComposingText("hol", 1)
        val restarts = view.inputRestarts
        view.inputMode = COMMAND
        pass(100)
        view.inputMode = PROSE
        batch({ it.commitText("hola", 1) })
        pass(TerminalView.MODE_QUIET_MS * 2)
        assertEquals(restarts, view.inputRestarts)
        assertEquals(listOf("hol", "a"), output)
    }

    /** Focus lost and back while the change waits: the new session starts in the mode wanted, once. */
    @Test fun aSessionOpenedWhileTheChangeWaitsTakesTheNewMode() {
        session().setComposingText("ab", 1)
        view.inputMode = COMMAND
        otherEditor.requestFocus()
        view.requestFocus()
        val info = EditorInfo()
        session = view.onCreateInputConnection(info)
        sessionRestarts = view.inputRestarts
        assertEquals(InputType.TYPE_TEXT_VARIATION_URI, info.inputType and InputType.TYPE_MASK_VARIATION)
        val restarts = view.inputRestarts
        pass(TerminalView.MODE_QUIET_MS * 2)
        assertEquals(restarts, view.inputRestarts)
        assertEquals(COMMAND, view.editorMode)
    }
}
