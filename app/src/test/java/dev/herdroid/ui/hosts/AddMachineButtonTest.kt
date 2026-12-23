package dev.herdroid.ui.hosts

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import dev.herdroid.WoolooMobileApp
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Once a machine is saved, Add machine is an extended FAB. Material clears its text's semantics,
 * so without a description on the icon TalkBack found a button with no name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = WoolooMobileApp::class)
class AddMachineButtonTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp

    @Test fun theButtonHasItsNameReadOnce() {
        app.hosts.demo()
        var added = 0
        compose.setContent {
            WoolooMobileTheme { HostsScreen({}, { _, _ -> }, { added++ }, {}, {}, {}, {}) }
        }
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithContentDescription("Add machine").fetchSemanticsNodes().size)
        val button = compose.onNodeWithContentDescription("Add machine").fetchSemanticsNode()
        assertTrue("the named node is the button", hasClickAction().matches(button))
        // What TalkBack reads: the description once, and no text alongside it.
        assertEquals(listOf("Add machine"), button.config[SemanticsProperties.ContentDescription])
        assertNull(button.config.getOrNull(SemanticsProperties.Text))
        compose.onNodeWithContentDescription("Add machine").performClick()
        compose.runOnIdle { assertEquals(1, added) }
    }
}
