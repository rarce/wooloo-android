package dev.herdroid.connection

/**
 * The end of a pane's output. With it, if the server tells: [seq], how often its status had changed, as
 * `AgentInfo.stateChangeSeq`, and whether its agent says that it waits on a question ([blocked]) or
 * is busy ([working]).
 */
class PaneLook(val text: String, val seq: Long? = null, val blocked: Boolean = false, val working: Boolean = false)

/**
 * A pane that keys can be pressed in. [look] reads it, if it can be read the same way that the keys go. What it
 * presses `answers` a prompt that is known to be up, or can end in an input line.
 */
class PaneKeys(
    val look: (suspend (lines: Int) -> Result<PaneLook>)? = null,
    val press: suspend (input: String, answers: Boolean) -> Result<Unit>,
)
