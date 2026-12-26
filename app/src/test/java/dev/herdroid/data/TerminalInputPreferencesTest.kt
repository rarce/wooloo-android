package dev.herdroid.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class TerminalInputPreferencesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun saved(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    @Test fun aNewInstallationIsAutomaticAndEachChoicePersists() {
        val saved = saved("input-mode-new")
        val preferences = UiPreferences(saved)
        assertEquals(TerminalInputSetting.AUTOMATIC, preferences.terminalInputSetting.value)

        TerminalInputSetting.entries.reversed().forEach { setting ->
            preferences.setTerminalInputSetting(setting)
            assertEquals(setting, preferences.terminalInputSetting.value)
            assertEquals(setting, UiPreferences(saved).terminalInputSetting.value)
        }
    }

    /** Earlier versions wrote `COMMAND` or `PROSE` under this key once the user chose one. */
    @Test fun aModeSavedByAnEarlierVersionStaysAlwaysThatMode() {
        mapOf("COMMAND" to TerminalInputSetting.COMMAND, "PROSE" to TerminalInputSetting.PROSE).forEach { (old, setting) ->
            val saved = saved("input-mode-$old").apply { edit().putString("terminal_input_mode", old).commit() }
            assertEquals(setting, UiPreferences(saved).terminalInputSetting.value)
        }
        val unreadable = saved("input-mode-odd").apply { edit().putString("terminal_input_mode", "LOUD").commit() }
        assertEquals(TerminalInputSetting.AUTOMATIC, UiPreferences(unreadable).terminalInputSetting.value)
    }

    @Test fun aPanesModeIsNeverSavedAndLeavesTheSettingAlone() {
        val saved = saved("input-mode-pane")
        val preferences = UiPreferences(saved)
        preferences.setPaneInputMode("host-a", "w1:p1", TerminalInputMode.PROSE)
        assertEquals(TerminalInputMode.PROSE, preferences.paneInputMode("host-a", "w1:p1"))
        // The same pane id on another machine is another pane.
        assertNull(preferences.paneInputMode("host-b", "w1:p1"))
        assertNull(preferences.paneInputMode("host-a", "w1:p2"))
        assertEquals(TerminalInputSetting.AUTOMATIC, preferences.terminalInputSetting.value)
        assertEquals(setOf<String>(), saved.all.keys)
        // A new process reads the saved preferences afresh: the pane's choice is gone.
        assertNull(UiPreferences(saved).paneInputMode("host-a", "w1:p1"))
    }

    @Test fun theTerminalKeysAreSavedOnceTheyAreNotTheOriginalOnes() {
        val prefs = saved("keys")
        val own = TerminalKeys().add(KeyPress(PressedKey.R, ctrl = true), "find").hide("tab")
        UiPreferences(prefs).setTerminalKeys(own)
        assertEquals(own, UiPreferences(prefs).terminalKeys.value)
        UiPreferences(prefs).setTerminalKeys(TerminalKeys())
        assertEquals("for later versions to change", false, prefs.contains("terminal_keys"))
        prefs.edit().putInt("terminal_keys", 3).commit()
        assertEquals(TerminalKeys(), UiPreferences(prefs).terminalKeys.value)
    }
}
