package dev.herdroid.terminal

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import dev.herdroid.data.KeyPress
import dev.herdroid.data.PressedKey
import dev.herdroid.data.TerminalInputMode
import dev.herdroid.data.TerminalKeys
import dev.herdroid.ui.terminal.ExtraKeysBar
import dev.herdroid.ui.terminal.OPENING_LOOK_MS
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a finger on the extra keys sends: taps, drags that scroll the row, holds and watching a pane. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
class ExtraKeysBarGestureTest {
    @get:Rule val compose = createComposeRule()

    private val modifiers = ModifierState()
    /** Everything the bar asked for, in order. */
    private val sent = mutableListOf<String>()
    private var buzzes = 0
    private var inputOn by mutableStateOf(true)
    private lateinit var view: View
    private var opening by mutableStateOf(false)

    private fun show(inputEnabled: Boolean = true, keyboardEnabled: Boolean = true, owner: androidx.lifecycle.LifecycleOwner? = null) {
        inputOn = inputEnabled
        val haptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { buzzes++ }
        }
        compose.setContent {
            view = LocalView.current
            WoolooMobileTheme {
                CompositionLocalProvider(LocalHapticFeedback provides haptics, androidx.lifecycle.compose.LocalLifecycleOwner provides (owner ?: androidx.lifecycle.compose.LocalLifecycleOwner.current)) {
                    ExtraKeysBar(modifiers, haptics = true,
                        onSpecial = { sent += it.name; takes }, onText = { sent += it }, onPaste = { sent += "paste" },
                        onToggleKeyboard = { sent += "keyboard" }, onComposer = { sent += "composer" },
                        composerHighlighted = false,
                        inputMode = TerminalInputMode.PROSE, onInputModeChange = {},
                        modifier = Modifier.testTag("keys"), onModifier = { sent += "modifier" },
                        inputEnabled = inputOn, keyboardEnabled = keyboardEnabled, opening = opening,
                        keys = keys.shown, onOwn = { sent += it; takes })
                }
            }
        }
    }

    private var keys by mutableStateOf(TerminalKeys())
    /** Whether the pane takes what a key sends. */
    private var takes = true

    private fun withOwnKeys() {
        keys = TerminalKeys().add(KeyPress(PressedKey.R, ctrl = true), "find").add(KeyPress(PressedKey.LEFT, alt = true), "word")
            .add(KeyPress(PressedKey.F5), "F5").move("own-1", 0).move("own-2", 1)
    }

    @Test fun anOwnKeySendsItsPressOnceWithTheModifiersThatAreOn() {
        withOwnKeys()
        show()
        key("find, Ctrl-R").performTouchInput { down(center) }
        assertSent()
        key("find, Ctrl-R").performTouchInput { up() }
        assertSent("\u0012")
        compose.runOnIdle { sent.clear(); modifiers.alt = true; modifiers.shift = true; modifiers.shiftLocked = true }
        key("find, Ctrl-R").performTouchInput { click() }
        assertSent("\u001b\u0012")
        compose.runOnIdle { assertFalse("used up", modifiers.alt); assertTrue("locked", modifiers.shift); assertEquals(2, buzzes); sent.clear() }
        key("F5").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertSent("\u001b[15;2~")
    }

    @Test fun aHeldOwnKeyRepeatsOnlyIfItsKeyDoesAndWhileThePaneTakesIt() {
        withOwnKeys()
        show()
        key("find, Ctrl-R").performTouchInput { down(center); advanceEventTime(1_000); up() }
        assertSent("\u0012")
        compose.runOnIdle { sent.clear() }
        key("word, Alt-Left").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        key("word, Alt-Left").performTouchInput { up() }
        compose.runOnIdle { assertTrue("$sent", sent.size > 5 && sent.all { it == "\u001b[1;3D" }); sent.clear(); takes = false }
        key("word, Alt-Left").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(2_000)
        key("word, Alt-Left").performTouchInput { up() }
        assertSent("\u001b[1;3D")
        compose.runOnIdle { takes = true; sent.clear() }
        key("word, Alt-Left").performTouchInput { click() }
        assertSent("\u001b[1;3D")
    }

    @Test fun aHeldArrowStopsOnceThePaneDoesNotTakeIt() {
        show()
        key("Left arrow").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { assertTrue("$sent", sent.size > 5); sent.clear(); takes = false }
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { takes = true }
        compose.mainClock.advanceTimeBy(1_000)
        key("Left arrow").performTouchInput { up() }
        assertSent("LEFT")
    }

    /** Another app or screen comes over the row, and the finger's release never gets to it. */
    @Test fun aHeldKeyStopsWhenTheScreenIsLeft() {
        val owner = object : androidx.lifecycle.LifecycleOwner {
            override val lifecycle = androidx.lifecycle.LifecycleRegistry(this)
        }
        compose.runOnUiThread { owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.RESUMED }
        show(owner = owner)
        key("Left arrow").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { assertTrue("$sent", sent.size > 5); sent.clear(); owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.STARTED }
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.RESUMED }
        compose.mainClock.advanceTimeBy(1_000)
        assertSent()
        key("Left arrow").performTouchInput { up() }
        assertSent()
        key("Left arrow").performTouchInput { click() }
        assertSent("LEFT")
    }

    @Test fun ownKeysAreOffWithTheOthers() {
        withOwnKeys()
        show(inputEnabled = false)
        key("find, Ctrl-R").assertIsNotEnabled().performTouchInput { click() }
        assertSent()
    }

    private fun key(name: String) = compose.onNodeWithContentDescription(name)

    private fun left(name: String) = key(name).fetchSemanticsNode().positionInRoot.x

    /** A quick horizontal drag, over well before a held key would repeat. */
    private fun TouchInjectionScope.drag(dx: Float) {
        down(center)
        repeat(8) { moveBy(Offset(dx / 8, 0f)) }
        up()
    }

    private fun assertSent(vararg expected: String) = compose.runOnIdle { assertEquals(expected.toList(), sent) }

    @Test fun aDragThatStartsOnAKeyScrollsTheRowAndSendsNothing() {
        show()
        listOf("Escape", "Left arrow", "Enter", "Control C", "Paste", "Control", "Shift", "Alt", "Slash").forEach { name ->
            key(name).performScrollTo()
            val before = left(name)
            key(name).performTouchInput { drag(-120.dp.toPx()) }
            compose.waitForIdle()
            assertTrue("The row did not scroll from $name", left(name) < before)
            assertSent()
        }
        compose.runOnIdle {
            assertFalse(modifiers.ctrl || modifiers.shift || modifiers.alt)
            assertFalse(modifiers.ctrlLocked || modifiers.shiftLocked || modifiers.altLocked)
            assertEquals(0, buzzes)
        }
    }

    @Test fun aTapSendsOnceWhenTheFingerLifts() {
        show()
        listOf("Escape" to "ESCAPE", "Left arrow" to "LEFT", "Control C" to "\u0003", "Control" to "modifier")
            .forEach { (name, output) ->
                key(name).performScrollTo().performTouchInput { down(center) }
                assertSent()
                key(name).performTouchInput { up() }
                assertSent(output)
                compose.runOnIdle { sent.clear() }
            }
        compose.runOnIdle { assertTrue(modifiers.ctrl); assertFalse(modifiers.ctrlLocked) }
    }

    @Test fun fastAndOverlappingTapsAreAllSent() {
        show()
        key("Escape").performTouchInput {
            repeat(6) {
                down(center)
                advanceEventTime(20)
                up()
                advanceEventTime(20)
            }
        }
        assertSent(*Array(6) { "ESCAPE" })
        compose.runOnIdle { sent.clear() }
        // Two thumbs: Tab goes down before Escape is released.
        val escape = key("Escape").fetchSemanticsNode().boundsInRoot.center
        val tab = key("Tab").fetchSemanticsNode().boundsInRoot.center
        val bar = compose.onNodeWithTag("keys").fetchSemanticsNode().positionInRoot
        compose.onNodeWithTag("keys").performTouchInput {
            down(1, escape - bar)
            advanceEventTime(30)
            down(2, tab - bar)
            advanceEventTime(30)
            up(1)
            advanceEventTime(30)
            up(2)
        }
        assertSent("ESCAPE", "TAB")
    }

    @Test fun aHeldArrowRepeatsAfterTheDelayAndItsReleaseAddsNothing() {
        show()
        compose.mainClock.autoAdvance = false
        key("Left arrow").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(320)
        assertSent()
        compose.mainClock.advanceTimeBy(96)
        assertSent("LEFT")
        compose.mainClock.advanceTimeBy(320)
        val held = compose.runOnIdle { sent.size }
        assertTrue("Sent $held while held", held in 5..8)
        key("Left arrow").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { assertEquals(held, sent.size) }
    }

    @Test fun aScrollStopsARepeatingKey() {
        show()
        compose.mainClock.autoAdvance = false
        val before = left("Left arrow")
        // From the key's right edge, so the whole drag stays on the key: only the scroll can stop it.
        key("Left arrow").performTouchInput { down(centerRight - Offset(4.dp.toPx(), 0f)) }
        compose.mainClock.advanceTimeBy(600)
        assertTrue(compose.runOnIdle { sent.size } > 1)
        key("Left arrow").performTouchInput { repeat(4) { moveBy(Offset(-10.dp.toPx(), 0f), delayMillis = 0) } }
        compose.mainClock.advanceTimeByFrame()
        assertTrue("The row did not scroll", left("Left arrow") < before)
        val scrolled = compose.runOnIdle { sent.size }
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { assertEquals(scrolled, sent.size) }
        key("Left arrow").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { assertEquals(scrolled, sent.size) }
    }

    @Test fun aTapThatSlipsOverTheKeysEdgeStillSends() {
        show()
        listOf("Escape" to "ESCAPE", "Paste" to "paste", "Control" to "modifier").forEach { (name, output) ->
            key(name).performScrollTo().performTouchInput {
                down(centerRight - Offset(1.dp.toPx(), 0f))
                moveBy(Offset(3.dp.toPx(), 0f))
                up()
            }
            assertSent(output)
            compose.runOnIdle { sent.clear() }
        }
        compose.runOnIdle { assertTrue(modifiers.ctrl) }
    }

    @Config(qualifiers = "w360dp-h780dp")
    @Test fun aSlippedTapOnANarrowKeySendsOnlyThatKey() {
        show()
        val keys = listOf("Escape" to "ESCAPE", "Tab" to "TAB", "Left arrow" to "LEFT", "Down arrow" to "DOWN",
            "Up arrow" to "UP", "Right arrow" to "RIGHT", "Enter" to "ENTER", "Toggle keyboard" to "keyboard", "Compose prompt" to "composer")
        for ((name, output) in keys) for (side in listOf(-1f, 1f)) {
            key(name).performTouchInput {
                // From just inside an edge to 5 dp into the next key.
                down(center + Offset(side * (width / 2f - 1.dp.toPx()), 0f))
                moveBy(Offset(side * 6.dp.toPx(), 0f))
                up()
            }
            assertSent(output)
            compose.runOnIdle { sent.clear() }
        }
    }

    @Test fun aFingerWellOffTheKeySendsNothing() {
        show()
        listOf("Escape", "Left arrow", "Paste", "Control").forEach { name ->
            key(name).performScrollTo().performTouchInput {
                down(center)
                moveBy(Offset(0f, -60.dp.toPx()))
                up()
            }
            assertSent()
        }
    }

    @Test fun losingControlStopsARepeatingKey() {
        show()
        compose.mainClock.autoAdvance = false
        key("Left arrow").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(600)
        assertTrue(compose.runOnIdle { sent.size } > 1)
        compose.runOnIdle { inputOn = false }
        compose.waitForIdle() // tells the recomposer about the change; the clock stays put
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        key("Left arrow").assertIsNotEnabled()
        val held = compose.runOnIdle { sent.size }
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { assertEquals(held, sent.size) }
        key("Left arrow").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { assertEquals(held, sent.size) }
    }

    @Test fun aHeldKeyThatDoesNotRepeatSendsOnceOnRelease() {
        show()
        key("Enter").performScrollTo().performTouchInput { down(center); advanceEventTime(1_000) }
        assertSent()
        key("Enter").performTouchInput { up() }
        assertSent("ENTER")
    }

    @Test fun aDoubleTapLocksAModifierAndSlowTapsOnlyToggleIt() {
        show()
        key("Control").performScrollTo().performTouchInput { doubleClick() }
        compose.runOnIdle { assertTrue(modifiers.ctrl); assertTrue(modifiers.ctrlLocked) }
        key("Control").performTouchInput { advanceEventTime(1_000); click() }
        compose.runOnIdle { assertFalse(modifiers.ctrl); assertFalse(modifiers.ctrlLocked) }
        key("Shift").performScrollTo().performTouchInput { click(); advanceEventTime(1_000) }
        compose.runOnIdle { assertTrue(modifiers.shift); assertFalse(modifiers.shiftLocked) }
        key("Shift").performTouchInput { advanceEventTime(1_000); click() }
        compose.runOnIdle { assertFalse(modifiers.shift); assertFalse(modifiers.shiftLocked) }
    }

    @Test fun whileWatchingInputKeysAreDisabledAndSilentButTheRowScrolls() {
        show(inputEnabled = false, keyboardEnabled = false)
        val before = left("Escape")
        key("Escape").performTouchInput { drag(-120.dp.toPx()) }
        compose.waitForIdle()
        assertTrue("The row did not scroll", left("Escape") < before)
        listOf("Escape", "Tab", "Left arrow", "Down arrow", "Up arrow", "Right arrow", "Enter", "Control C", "Paste",
            "Control", "Shift", "Alt", "Slash", "Pipe", "Hyphen", "Tilde", "Underscore", "Colon",
            "Home", "End", "Page up", "Page down").forEach { name ->
            key(name).performScrollTo().assertIsNotEnabled().assertHasNoClickAction()
                .performTouchInput { click() }
        }
        listOf("Control", "Shift", "Alt").forEach { name ->
            key(name).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CustomActions))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Off"))
        }
        key("Toggle keyboard").assertIsNotEnabled().performTouchInput { click() }
        assertSent()
        compose.runOnIdle { assertEquals(0, buzzes) }
        key("Terminal input mode").performScrollTo().assertIsEnabled()
        key("Compose prompt").assertIsEnabled().performTouchInput { click() }
        assertSent("composer")
    }

    @Test fun whileWatchingAnOpenKeyboardCanStillBeHidden() {
        show(inputEnabled = false, keyboardEnabled = true)
        key("Escape").assertIsNotEnabled()
        key("Toggle keyboard").assertIsEnabled().performTouchInput { click() }
        assertSent("keyboard")
    }

    /** The colors across the Enter key. */
    private fun look(): List<Int> {
        val bounds = key("Enter").fetchSemanticsNode().boundsInRoot
        return compose.runOnUiThread {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            (bounds.left.toInt() until bounds.right.toInt()).map { bitmap.getPixel(it, bounds.center.y.toInt()) }
        }
    }

    private fun becomes(inputEnabled: Boolean, opening: Boolean = false) {
        compose.runOnIdle { inputOn = inputEnabled; this.opening = opening }
        compose.waitForIdle()
    }

    /** Every pane switch opens a pane: only one that takes long may show it. */
    @Test fun whileAPaneOpensTheKeysAreOffAtOnceButLookItOnlyAfterAWhile() {
        show()
        val on = look()
        compose.mainClock.autoAdvance = false
        fun frames(ms: Long) { compose.mainClock.advanceTimeBy(ms); compose.waitForIdle() }
        fun now(inputEnabled: Boolean, opening: Boolean = false) {
            compose.runOnUiThread { inputOn = inputEnabled; this.opening = opening }
            compose.waitForIdle()
            frames(32)
        }
        now(inputEnabled = false, opening = true)
        key("Enter").assertIsNotEnabled().performTouchInput { click() }
        assertEquals(on, look())
        frames(OPENING_LOOK_MS)
        val off = look()
        assertNotEquals(on, off)
        now(inputEnabled = true)
        assertEquals(on, look())
        // Offline shows at once, and stays through the opening after it.
        now(inputEnabled = false)
        assertEquals(off, look())
        now(inputEnabled = false, opening = true)
        assertEquals(off, look())
        now(inputEnabled = true)
        assertEquals(on, look())
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun modifiersAreLetGoWhenThePaneStopsTakingKeys() {
        show()
        key("Control").performScrollTo().performTouchInput { click() }
        key("Alt").performScrollTo().performTouchInput { doubleClick() }
        compose.runOnIdle { assertTrue(modifiers.ctrl && modifiers.altLocked) }
        becomes(inputEnabled = false, opening = true)
        becomes(inputEnabled = true)
        compose.runOnIdle { assertFalse(modifiers.ctrl || modifiers.alt || modifiers.altLocked) }
        listOf("Control", "Alt").forEach {
            key(it).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Off"))
        }
    }
}
