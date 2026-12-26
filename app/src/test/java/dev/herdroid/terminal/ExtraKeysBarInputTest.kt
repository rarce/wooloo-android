package dev.herdroid.terminal

import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import dev.herdroid.data.BuiltInKey
import dev.herdroid.data.KeyPress
import dev.herdroid.data.OwnKey
import dev.herdroid.data.PressedKey
import dev.herdroid.data.TerminalInputMode
import dev.herdroid.data.TerminalKey
import dev.herdroid.ui.terminal.ExtraKeysBar
import dev.herdroid.ui.terminal.InputModeCopy
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
class ExtraKeysBarInputTest {
    @get:Rule val compose = createComposeRule()

    @Test fun conversationAndInputModeButtonsOpenTheirOwnActions() {
        var conversations = 0
        val inputMode = mutableStateOf(TerminalInputMode.PROSE)
        compose.setContent {
            WoolooMobileTheme {
                ExtraKeysBar(ModifierState(), false,
                    onSpecial = { true }, onText = {}, onPaste = {}, onToggleKeyboard = {},
                    onComposer = { conversations++ }, composerHighlighted = false,
                    inputMode = inputMode.value, onInputModeChange = { inputMode.value = it },
                    modifier = Modifier.testTag("keys"))
            }
        }
        compose.onNodeWithTag("keys").assertHeightIsEqualTo(48.dp)
        compose.onNodeWithContentDescription("Escape").assertHeightIsEqualTo(48.dp)
        // Images attach from the composer: the bar has no key of its own for them.
        compose.onNodeWithContentDescription("Attach images").assertDoesNotExist()
        compose.onNodeWithContentDescription("Compose prompt").assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, conversations) }
        // The input mode key ends the scrolling row.
        val mode = compose.onNodeWithContentDescription("Terminal input mode").performScrollTo()
            .assertHeightIsEqualTo(48.dp).assertIsDisplayed()
        mode.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Prose"))
            .performTouchInput { click() }
        mode.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Command"))
            .performTouchInput { click() }
        mode.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Prose"))
    }

    /** The first seven share the width, whichever they are, and their labels fit. */
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun anyKeyFitsAmongTheOnesInView() {
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        val first = listOf(BuiltInKey.SHIFT, BuiltInKey.INPUT_MODE, BuiltInKey.PASTE, BuiltInKey.PAGE_DOWN, BuiltInKey.CTRL,
            OwnKey("own-1", "WWWWWW", KeyPress(PressedKey.F5)), BuiltInKey.CTRL_C)
        var edits = 0
        compose.setContent {
            WoolooMobileTheme {
                ExtraKeysBar(ModifierState(), false,
                    onSpecial = { true }, onText = {}, onPaste = {}, onToggleKeyboard = {}, onComposer = {},
                    composerHighlighted = false, inputMode = TerminalInputMode.PROSE, onInputModeChange = {},
                    modifier = Modifier.testTag("keys"), keys = first + BuiltInKey.ENTER, onEditKeys = { edits++ })
            }
        }
        first.forEachIndexed { place, key ->
            compose.onNodeWithContentDescription(key.spoken).assertWidthIsEqualTo(40.dp).assertHeightIsEqualTo(48.dp)
                .assertLeftPositionInRootIsEqualTo(40.dp * place)
        }
        compose.onNodeWithTag("keys").assertHeightIsEqualTo(48.dp)
        // Scrolls after all of them.
        compose.onNodeWithContentDescription("Edit keys").performScrollTo().assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, edits) }
    }

    /** The pane has what the row leaves: it would change its size for a name. */
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun noNameMakesTheRowTaller() {
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        val names = listOf("WWWWWW", "\u6f22\u5b57\u6f22\u5b57", "Z\u0351\u0352\u0353\u0354\u0355", "\u0f40\u0fb5\u0f90\u0fb5\u0f91", "\ufdfa\ufdfa")
        var keys by mutableStateOf<List<TerminalKey>>(BuiltInKey.entries)
        compose.setContent {
            WoolooMobileTheme {
                ExtraKeysBar(ModifierState(), false,
                    onSpecial = { true }, onText = {}, onPaste = {}, onToggleKeyboard = {}, onComposer = {},
                    composerHighlighted = false, inputMode = TerminalInputMode.PROSE, onInputModeChange = {},
                    modifier = Modifier.testTag("keys"), keys = keys)
            }
        }
        compose.onNodeWithTag("keys").assertHeightIsEqualTo(48.dp)
        for (name in names) for (before in listOf(0, 7)) {
            keys = BuiltInKey.entries.take(before) + OwnKey("own-1", name, KeyPress(PressedKey.F5))
            compose.waitForIdle()
            compose.onNodeWithTag("keys").assertHeightIsEqualTo(48.dp)
        }
    }

    @Test fun aRowWithoutKeysStillLeadsToThem() {
        compose.setContent {
            WoolooMobileTheme {
                ExtraKeysBar(ModifierState(), false,
                    onSpecial = { true }, onText = {}, onPaste = {}, onToggleKeyboard = {}, onComposer = {},
                    composerHighlighted = false, inputMode = TerminalInputMode.PROSE, onInputModeChange = {},
                    inputEnabled = false, keys = emptyList(), onEditKeys = {})
            }
        }
        listOf("Edit keys", "Toggle keyboard", "Compose prompt").forEach { compose.onNodeWithContentDescription(it).assertIsDisplayed().assertIsEnabled() }
    }

    @Test fun keysComeInTheirTypingOrder() {
        compose.setContent {
            WoolooMobileTheme {
                ExtraKeysBar(ModifierState(), false,
                    onSpecial = { true }, onText = {}, onPaste = {}, onToggleKeyboard = {}, onComposer = {},
                    composerHighlighted = false, inputMode = TerminalInputMode.PROSE, onInputModeChange = {})
            }
        }
        val order = listOf("Escape", "Tab", "Left arrow", "Down arrow", "Up arrow", "Right arrow", "Enter",
            "Control C", "Paste", "Control", "Shift", "Alt", "Slash", "Page down", "Terminal input mode")
        val lefts = order.map { compose.onNodeWithContentDescription(it).fetchSemanticsNode().positionInRoot.x }
        assertEquals(lefts.sorted(), lefts)
        // Only the keyboard and composer keys stay fixed, at the end.
        val tail = listOf("Toggle keyboard", "Compose prompt")
            .map { compose.onNodeWithContentDescription(it).fetchSemanticsNode().positionInRoot.x }
        assertEquals(tail.sorted(), tail)
    }

    @Test fun longPressingTheInputModeKeyExplainsIt() {
        val inputMode = mutableStateOf(TerminalInputMode.PROSE)
        compose.setContent {
            WoolooMobileTheme {
                ExtraKeysBar(ModifierState(), false,
                    onSpecial = { true }, onText = {}, onPaste = {}, onToggleKeyboard = {}, onComposer = {},
                    composerHighlighted = false, inputMode = inputMode.value, onInputModeChange = { inputMode.value = it })
            }
        }
        compose.onNodeWithContentDescription("Terminal input mode").performScrollTo().performTouchInput { longClick() }
        compose.onNodeWithText(InputModeCopy.TOOLTIP).assertExists()
        // The long press only explains: the mode is unchanged.
        compose.runOnIdle { assertEquals(TerminalInputMode.PROSE, inputMode.value) }
    }

    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    @Test fun escTabArrowsAndEnterFitBeforeScrollingAtTerminalScreenshotWidth() {
        val modifiers = ModifierState().apply { ctrl = true }
        compose.setContent {
            WoolooMobileTheme(darkTheme = true) {
                ExtraKeysBar(modifiers, false,
                    onSpecial = { true }, onText = {}, onPaste = {}, onToggleKeyboard = {}, onComposer = {},
                    composerHighlighted = true, inputMode = TerminalInputMode.PROSE, onInputModeChange = {})
            }
        }
        // Narrower than nine 48 dp keys: they share the width (1233 px / 9).
        compose.onNodeWithContentDescription("Tab").assertWidthIsEqualTo(with(compose.density) { 137.toDp() })
        // esc, tab, every arrow and Enter are whole on screen without scrolling.
        listOf("Escape", "Tab", "Left arrow", "Down arrow", "Up arrow", "Right arrow", "Enter").forEach { name ->
            val key = compose.onNodeWithContentDescription(name).fetchSemanticsNode()
            assertEquals("$name is cut", key.size.width.toFloat(), key.boundsInRoot.width, 0f)
        }
        // Control C comes next, scrolled out of view.
        assertEquals(0f, compose.onNodeWithContentDescription("Control C").fetchSemanticsNode().boundsInRoot.width, 0f)
    }

    @Test fun everyKeyIsANamedButtonWithAtLeastA48dpTouchBox() {
        compose.setContent {
            WoolooMobileTheme {
                ExtraKeysBar(ModifierState(), false,
                    onSpecial = { true }, onText = {}, onPaste = {}, onToggleKeyboard = {}, onComposer = {},
                    composerHighlighted = false, inputMode = TerminalInputMode.PROSE, onInputModeChange = {})
            }
        }
        val keys = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .fetchSemanticsNodes(atLeastOneRootRequired = true)
        // esc … page down and input mode, then keyboard and composer.
        assertEquals(25, keys.size)
        val min = with(compose.density) { 48.dp.roundToPx() }
        // The keys always in view share a bar narrower than nine 48 dp keys, down to 40 dp wide.
        val shared = setOf("Escape", "Tab", "Left arrow", "Down arrow", "Up arrow", "Right arrow", "Enter",
            "Toggle keyboard", "Compose prompt")
        val minShared = with(compose.density) { 40.dp.roundToPx() }
        keys.forEach { key ->
            val name = key.config.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull()
            assertFalse("Unnamed key", name.isNullOrBlank())
            assertTrue("$name has no click action", key.config.contains(SemanticsActions.OnClick))
            assertTrue("$name is ${key.size.width}px wide", key.size.width >= if (name in shared) minShared else min)
            assertTrue("$name is ${key.size.height}px tall", key.size.height >= min)
        }
        listOf("Control", "Shift", "Alt").forEach { modifier ->
            compose.onNodeWithContentDescription(modifier)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Off"))
        }
    }

    @Test fun accessibilityActionsArmLockAndReleaseControl() {
        val modifiers = ModifierState()
        val sent = mutableListOf<String>()
        compose.setContent {
            WoolooMobileTheme {
                ExtraKeysBar(modifiers, false,
                    onSpecial = { true }, onText = { sent += it }, onPaste = {}, onToggleKeyboard = {},
                    onComposer = {}, composerHighlighted = false,
                    inputMode = TerminalInputMode.PROSE, onInputModeChange = {})
            }
        }
        // Exercise the accessibility actions themselves. Android's performClick injects a touch tap.
        val control = compose.onNodeWithContentDescription("Control").performScrollTo().assertHeightIsEqualTo(48.dp)
        control.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        control.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Off")).performSemanticsAction(SemanticsActions.OnClick)
        control.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "On for next key"))
        val lock = control.fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Lock modifier" }
        compose.runOnIdle { assertTrue(lock.action()) }
        control.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Locked"))
        compose.runOnIdle {
            assertTrue(modifiers.ctrlLocked)
            assertTrue(modifiers.consume().first)
            assertTrue(modifiers.ctrl)
        }
        control.performSemanticsAction(SemanticsActions.OnClick)
        control.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Off"))
        compose.runOnIdle {
            assertFalse(modifiers.ctrl)
            assertFalse(modifiers.ctrlLocked)
        }
        compose.onNodeWithContentDescription("Control C").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(listOf("\u0003"), sent) }
    }

    @Test fun rapidShiftThenLeftWorksAndPaneSwitchUsesNewModifiers() {
        val first = ModifierState()
        val current = mutableStateOf(first)
        val output = mutableListOf<String>()
        compose.setContent {
            val modifiers = current.value
            WoolooMobileTheme(darkTheme = true) {
                ExtraKeysBar(modifiers, false,
                    onSpecial = { key ->
                        val (ctrl, alt, shift) = modifiers.consume()
                        output.add(KeyEncoder.special(key, ctrl, alt, shift))
                    },
                    onText = {}, onPaste = {}, onToggleKeyboard = {}, onComposer = {},
                    composerHighlighted = false, inputMode = TerminalInputMode.PROSE, onInputModeChange = {})
            }
        }
        // Shift and the arrows sit a scroll apart: arrows first, as typed most.
        compose.onNodeWithContentDescription("Shift").performScrollTo().performTouchInput { click() }
        compose.runOnIdle { assertTrue(first.shift) }
        compose.onNodeWithContentDescription("Left arrow").performScrollTo().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(listOf("\u001b[1;2D"), output)
            assertFalse(first.shift)
        }
        val second = ModifierState()
        compose.runOnIdle { current.value = second }
        compose.onNodeWithContentDescription("Shift").performScrollTo().performTouchInput { click() }
        compose.runOnIdle { assertTrue(second.shift); assertFalse(first.shift) }
        compose.onNodeWithContentDescription("Left arrow").performScrollTo().performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf("\u001b[1;2D", "\u001b[1;2D"), output) }
    }
}
