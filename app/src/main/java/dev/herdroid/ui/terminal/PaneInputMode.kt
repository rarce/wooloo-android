package dev.herdroid.ui.terminal

import dev.herdroid.data.TerminalInputMode
import dev.herdroid.data.TerminalInputSetting

/**
 * The keyboard mode for a pane. A mode chosen with the extra keys' key for this pane wins; otherwise
 * Settings decides, and Automatic gives an agent Prose and anything else, a shell or vim alike, Command.
 * [agent] is null while the pane's kind isn't known: the last known kind holds then, so the mode
 * doesn't flip on the way, and a pane never known yet starts in Command.
 */
internal fun paneInputMode(
    setting: TerminalInputSetting,
    chosen: TerminalInputMode?,
    agent: Boolean?,
): TerminalInputMode = chosen ?: when (setting) {
    TerminalInputSetting.COMMAND -> TerminalInputMode.COMMAND
    TerminalInputSetting.PROSE -> TerminalInputMode.PROSE
    TerminalInputSetting.AUTOMATIC -> if (agent == true) TerminalInputMode.PROSE else TerminalInputMode.COMMAND
}
