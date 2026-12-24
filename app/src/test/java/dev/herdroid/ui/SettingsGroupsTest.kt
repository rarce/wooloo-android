package dev.herdroid.ui

import android.content.Context
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.herdroid.WoolooMobileApp
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.ui.theme.WoolooMobileTheme
import dev.herdroid.update.AppUpdater
import dev.herdroid.update.UpdateConfig
import kotlin.math.abs
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PRESSED = 0xFFFF00FF.toInt()

/** Settings' sections: grouped rows that stay whole, reachable and working at any text size. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = WoolooMobileApp::class)
class SettingsGroupsTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp

    private fun settings(
        fontScale: Float = 1f,
        onOpenDemo: () -> Unit = {},
        onOpenHelp: () -> Unit = {},
        indication: IndicationNodeFactory? = null,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            WoolooMobileTheme(darkTheme = false) {
                CompositionLocalProvider(LocalIndication provides (indication ?: LocalIndication.current)) {
                    SettingsScreen(onBack = {}, onOpenDemo = { onOpenDemo() }, onOpenHelp = onOpenHelp)
                }
            }
        }
    }

    /**
     * Robolectric draws no ripple, so a pressed row paints a solid [PRESSED] in its place, through the same
     * indication the ripple uses: whatever the row draws while pressed.
     */
    private object PressFill : IndicationNodeFactory {
        override fun create(interactionSource: InteractionSource): DelegatableNode = Node(interactionSource)
        override fun equals(other: Any?) = other === this
        override fun hashCode() = 1

        private class Node(private val source: InteractionSource) : Modifier.Node(), DrawModifierNode {
            private var pressed = false
            override fun onAttach() {
                coroutineScope.launch {
                    source.interactions.collect {
                        when (it) {
                            is PressInteraction.Press -> pressed = true
                            is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
                        }
                        invalidateDraw()
                    }
                }
            }
            override fun ContentDrawScope.draw() {
                drawContent()
                if (pressed) drawRect(Color(PRESSED))
            }
        }
    }

    private fun isHeading(text: String) = hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    /** Each state's mark and word are on screen whole: none cut off at the row's edge. */
    private fun assertLegendWhole() {
        // Only the page scrolls, to the row: a legend that scrolled sideways would hide a state here.
        compose.onNodeWithText("Distinct status symbols").performScrollTo()
        AgentStatus.entries.map { it.name.lowercase() }.forEach { label ->
            val node = compose.onNodeWithText(label, useUnmergedTree = true)
            val shown = node.getBoundsInRoot()
            val whole = node.getUnclippedBoundsInRoot()
            assertTrue("$label has room", whole.right - whole.left > Dp(0f))
            assertEquals("$label shown whole (left)", whole.left.value, shown.left.value, 0.5f)
            assertEquals("$label shown whole (right)", whole.right.value, shown.right.value, 0.5f)
            assertEquals("$label shown whole (bottom)", whole.bottom.value, shown.bottom.value, 0.5f)
        }
    }

    @Config(qualifiers = "w411dp-h891dp")
    @Test fun theStateLegendIsWholeOnAPhone() {
        settings()
        assertLegendWhole()
    }

    @Config(qualifiers = "w360dp-h640dp")
    @Test fun theStateLegendIsWholeAtLargeTextOnASmallPhone() {
        settings(fontScale = 2f)
        assertLegendWhole()
    }

    @Config(qualifiers = "w360dp-h640dp")
    @Test fun everyRowWorksAtLargeTextOnASmallPhone() {
        var help = 0
        var demo = 0
        settings(fontScale = 2f, onOpenDemo = { demo++ }, onOpenHelp = { help++ })
        val prefs = app.preferences

        listOf("Terminal", "Agent status", "Help", "About").forEach { compose.onNode(isHeading(it)).performScrollTo().assertIsDisplayed() }

        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performScrollTo().assertIsDisplayed()
        // From the far end back, so each tap changes the setting.
        InputSettingLabels.reversed().forEach { (setting, label) ->
            compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).performScrollTo().assertIsDisplayed()
                .performClick().assertIsSelected()
            compose.runOnIdle { assertEquals(setting, prefs.terminalInputSetting.value) }
        }

        mapOf(
            "Keep screen on in terminal" to { prefs.keepScreenOn.value },
            "Key haptics" to { prefs.haptics.value },
            "Distinct status symbols" to { prefs.statusSymbols.value },
        ).forEach { (row, value) ->
            val before = value()
            compose.onNodeWithText(row).performScrollTo().assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals(row, !before, value()) }
        }

        compose.onNodeWithText("Notifications").performScrollTo().assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("How it works").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, help) }
        compose.onNodeWithText("Demo machine").performScrollTo().assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { demo == 1 }
        compose.onNodeWithText("Privacy").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Licenses").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Close").assertDoesNotExist()
    }

    /** Each input mode choice reads on one line at 200% on a small phone, none cut or broken. */
    @Config(qualifiers = "w360dp-h640dp")
    @Test fun eachInputModeChoiceStaysOnOneLineAtLargeTextOnASmallPhone() {
        settings(fontScale = 2f)
        InputSettingLabels.forEach { (_, label) ->
            val node = compose.onNodeWithText(label, useUnmergedTree = true).performScrollTo()
            val layouts = mutableListOf<TextLayoutResult>()
            node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
            assertEquals("$label on one line", 1, layouts.single().lineCount)
            val shown = node.getBoundsInRoot()
            val whole = node.getUnclippedBoundsInRoot()
            assertEquals("$label shown whole", whole.right.value, shown.right.value, 0.5f)
        }
    }

    /** A pressed row's ripple is drawn inside its group's rounded corners, never over the ground. */
    @Config(qualifiers = "w411dp-h891dp")
    @Test fun aPressedRowsRippleStaysInsideTheRoundedCorners() {
        settings(indication = PressFill)
        val row = compose.onNodeWithText("How it works").performScrollTo()
        // Held down: the press stays drawn once its ripple has grown.
        row.performTouchInput { down(center) }
        // In a scrolling column a press shows only after a short delay.
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val bounds = row.getUnclippedBoundsInRoot()
        val density = app.resources.displayMetrics.density
        // Roborazzi draws the window the way the screenshot tests do.
        val file = java.io.File.createTempFile("settings-pressed", ".png").apply { deleteOnExit() }
        compose.onRoot().captureRoboImage(file.path)
        val image = android.graphics.BitmapFactory.decodeFile(file.path)
        fun pixel(x: Dp, y: Dp, dx: Int, dy: Int) = image.getPixel((x.value * density).toInt() + dx, (y.value * density).toInt() + dy)
        val ground = pixel(bounds.left, bounds.top, -density.toInt() * 4, 0)
        val corner = pixel(bounds.left, bounds.top, 1, 1)
        // Past the end of the text, halfway down.
        val pressed = pixel(bounds.right, bounds.top, -(24 * density).toInt(), (bounds.bottom - bounds.top).value.times(density).toInt() / 2)
        assertColor("the corner shows the ground", ground, corner)
        assertColor("the row shows it is pressed", PRESSED, pressed)
        row.performTouchInput { up() }
    }

    private fun assertColor(message: String, expected: Int, actual: Int) {
        val close = (0..2).all { shift -> abs((expected shr (shift * 8) and 0xFF) - (actual shr (shift * 8) and 0xFF)) <= 6 }
        assertTrue("$message: expected #%08X, was #%08X".format(expected, actual), close)
    }

    /** A build that updates itself gets an Updates group, whose rows work like the others. */
    @Config(qualifiers = "w360dp-h640dp")
    @Test fun theUpdatesGroupWorksWhenTheBuildUpdatesItself() {
        val updater = AppUpdater(
            app, app.getSharedPreferences("test-updates", Context.MODE_PRIVATE), app.notifier,
            UpdateConfig(enabled = true, feedUrl = "https://updates.invalid/update.json"),
        )
        WoolooMobileApp::class.java.getDeclaredField("updater").apply { isAccessible = true }.set(app, updater)
        settings(fontScale = 2f)
        compose.onNode(isHeading("Updates")).performScrollTo().assertIsDisplayed()
        val auto = updater.autoCheck.value
        compose.onNodeWithText("Check for updates automatically").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(!auto, updater.autoCheck.value) }
        // Not tapped: a check would reach for the network.
        compose.onNodeWithText("Check for updates").performScrollTo().assertIsDisplayed().assertHasClickAction()
        // Between Help and About, as before.
        val updates = compose.onNode(isHeading("Updates")).getUnclippedBoundsInRoot().top
        assertTrue(compose.onNode(isHeading("Help")).getUnclippedBoundsInRoot().top < updates)
        assertTrue(updates < compose.onNode(isHeading("About")).getUnclippedBoundsInRoot().top)
    }
}
