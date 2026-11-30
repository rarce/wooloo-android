package dev.herdroid.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class TerminalInputPreferencesTest {
    @Test fun defaultIsProseAndEitherSelectionPersists() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val saved = context.getSharedPreferences("input-mode", Context.MODE_PRIVATE)
        val preferences = UiPreferences(saved)
        assertEquals(TerminalInputMode.PROSE, preferences.terminalInputMode.value)

        listOf(TerminalInputMode.COMMAND, TerminalInputMode.PROSE).forEach { mode ->
            preferences.setTerminalInputMode(mode)
            assertEquals(mode, preferences.terminalInputMode.value)
            assertEquals(mode, UiPreferences(saved).terminalInputMode.value)
        }
    }
}
