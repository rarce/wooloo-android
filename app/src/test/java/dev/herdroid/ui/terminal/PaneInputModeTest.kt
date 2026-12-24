package dev.herdroid.ui.terminal

import dev.herdroid.data.TerminalInputMode.COMMAND
import dev.herdroid.data.TerminalInputMode.PROSE
import dev.herdroid.data.TerminalInputSetting
import org.junit.Assert.assertEquals
import org.junit.Test

class PaneInputModeTest {
    @Test fun automaticGivesAgentsProseAndEverythingElseCommand() {
        assertEquals(PROSE, paneInputMode(TerminalInputSetting.AUTOMATIC, null, agent = true))
        assertEquals(COMMAND, paneInputMode(TerminalInputSetting.AUTOMATIC, null, agent = false))
        // Not known yet, and never known: Command.
        assertEquals(COMMAND, paneInputMode(TerminalInputSetting.AUTOMATIC, null, agent = null))
    }

    @Test fun alwaysIgnoresWhatRunsInThePane() {
        for (agent in listOf(true, false, null)) {
            assertEquals(COMMAND, paneInputMode(TerminalInputSetting.COMMAND, null, agent))
            assertEquals(PROSE, paneInputMode(TerminalInputSetting.PROSE, null, agent))
        }
    }

    @Test fun aChoiceMadeForThePaneWinsOverAnySetting() {
        for (setting in TerminalInputSetting.entries) for (agent in listOf(true, false, null)) {
            assertEquals(COMMAND, paneInputMode(setting, COMMAND, agent))
            assertEquals(PROSE, paneInputMode(setting, PROSE, agent))
        }
    }
}
