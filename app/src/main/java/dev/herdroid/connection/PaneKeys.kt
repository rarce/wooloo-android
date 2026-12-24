package dev.herdroid.connection

/**
 * A pane that keys can be pressed in. [read] is the end of its output, if it can be read the same way that the keys
 * go; [seq] is then how often its status had changed, as `AgentInfo.stateChangeSeq`. What it presses `answers` a
 * prompt that is known to be up, or can end in an input line.
 */
class PaneKeys(
    val read: (suspend (lines: Int) -> Result<String>)? = null,
    val seq: Long? = null,
    val press: suspend (input: String, answers: Boolean) -> Result<Unit>,
)
