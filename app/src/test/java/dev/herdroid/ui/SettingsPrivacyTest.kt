package dev.herdroid.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.robolectric.RuntimeEnvironment
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureRoboImage
import dev.herdroid.WoolooMobileApp
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = WoolooMobileApp::class)
class SettingsPrivacyTest {
    @get:Rule val compose = createComposeRule()

    @Test fun legalDocumentsCanBeReadAndDismissedOffline() {
        compose.setContent { WoolooMobileTheme { SettingsScreen(onBack = {}, onOpenDemo = {}, onOpenHelp = {}) } }
        compose.onNodeWithText("Privacy").performScrollTo()
        if (System.getProperty("herdroid.screenshots") == "true") {
            compose.onRoot().captureRoboImage("build/screenshots/settings-privacy.png")
        }
        compose.onNodeWithText("Privacy").performClick()
        compose.onNodeWithText("Optional agent quotas (experimental)", substring = true).assertExists()
        if (System.getProperty("herdroid.screenshots") == "true") {
            compose.onAllNodes(isRoot()).onLast().captureRoboImage("build/screenshots/privacy-dialog.png")
        }
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Licenses").performScrollTo().performClick()
        mapOf(
            "App license (MIT)" to "Permission is hereby granted",
            "Atkinson font license" to "SIL OPEN FONT LICENSE",
            "Third-party inventory" to inventory(),
            "Bouncy Castle license" to "The Legion of the Bouncy Castle",
        ).forEach { (title, content) ->
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(title))
            compose.onNodeWithText(title).performClick()
            compose.onNodeWithText(content, substring = true).assertExists()
            // Back to the list, where the next one is.
            compose.onNodeWithText("Close").performClick()
        }
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Bouncy Castle license").assertDoesNotExist()
    }

    private fun inventory() = RuntimeEnvironment.getApplication().assets.open("legal/dependencies.txt")
        .bufferedReader().use { reader -> reader.readLines().first { it.isNotBlank() } }

    private fun isHeading(text: String) = hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    @Test fun settingsAreGroupedUnderHeadings() {
        compose.setContent { WoolooMobileTheme { SettingsScreen(onBack = {}, onOpenDemo = {}, onOpenHelp = {}) } }
        listOf("Terminal", "Agent status", "Help", "About").forEach { compose.onNode(isHeading(it)).performScrollTo().assertIsDisplayed() }
        // This build doesn't update itself.
        compose.onNode(isHeading("Updates")).assertDoesNotExist()
        compose.onNodeWithText("Demo machine").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Agent quotas").assertDoesNotExist()
    }

    @Test fun rowsKeepAReadableWidthOnWideScreens() {
        compose.setContent {
            Box(Modifier.requiredWidth(1000.dp)) {
                WoolooMobileTheme { SettingsScreen(onBack = {}, onOpenDemo = {}, onOpenHelp = {}) }
            }
        }
        val row = compose.onNodeWithText("Key haptics").getUnclippedBoundsInRoot()
        // The 640 dp readable column, less the group's 16 dp inset on each side.
        assertEquals(608f, (row.right - row.left).value, 1f)
    }

    @Test fun largeTextKeepsEveryRowReachableAndTheModesWhole() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                WoolooMobileTheme { SettingsScreen(onBack = {}, onOpenDemo = {}, onOpenHelp = {}) }
            }
        }
        InputSettingLabels.map { it.second }.forEach { mode ->
            compose.onNodeWithText(mode, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(mode, useUnmergedTree = true).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            assertEquals(mode, 1, layouts.single().lineCount)
        }
        listOf("Notifications", "How it works", "Demo machine", "Privacy", "Licenses").forEach {
            compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
    }
}
