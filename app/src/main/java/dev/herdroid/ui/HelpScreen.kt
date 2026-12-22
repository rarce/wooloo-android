package dev.herdroid.ui

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.ui.components.ReadableWidth
import dev.herdroid.ui.components.StatusDot

/** What the app's words mean and how to get started. Plain text in the app, so it needs no network. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                expandedHeight = maxOf(64.dp, 48.dp * LocalDensity.current.fontScale),
                title = { Text("How it works") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        ReadableWidth(Modifier.padding(padding).fillMaxSize()) { gutter ->
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = gutter).padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Heading("Machines, spaces and panes")
                Body("A machine is a computer you connect to over SSH, where herdr is running. herdr keeps your terminals open there, " +
                    "so your agents keep working when this phone disconnects.")
                Body("A space groups the work on one thing, often one project. Each space has one or more tabs, and each tab one or " +
                    "more panes. A pane is a terminal.")
                Body("An agent is a coding assistant, such as Claude Code or Codex, running in a pane. A pane without one is an " +
                    "ordinary shell.")

                Heading("Agent states")
                State(AgentStatus.BLOCKED, "blocked", "It needs you: it asked something or wants permission, and waits for your answer.")
                State(AgentStatus.WORKING, "working", "It is busy with what you asked.")
                State(AgentStatus.DONE, "done", "It finished, and its result hasn't been looked at yet.")
                State(AgentStatus.IDLE, "idle", "It has nothing to do and is ready for a message.")
                State(AgentStatus.UNKNOWN, "unknown", "herdr can't tell what it is doing.")
                Body("The app can alert you when an agent needs you or finishes. Choose which in each machine's settings.")

                Heading("Answering an agent")
                Body("In a space, tap the message button next to an agent to write to it. If it is blocked and the app can read its " +
                    "whole question, the question and its answers appear there. " +
                    "Today that works for Claude Code; answer other agents in the terminal.")
                Body("When the app can't be sure it shows all of the question, for example because part of a long command is hidden, it " +
                    "offers no answers. Tap \"Open terminal to answer\" and answer in the terminal, where you see what the agent shows.")

                Heading("Watch only and Take control")
                Body("Opening a terminal controls its pane, which is resized to fit this phone. If another screen already controls it, " +
                    "you choose between Take control and Watch only.")
                Body("Watch only shows the pane live without resizing it, and your keys don't reach it. You can still send a message to an " +
                    "agent. Take control replaces the other screen. Both are also in the terminal's menu.")

                Heading("herdr TUI, herdr-core and Auto")
                Body("herdr can run on a machine in two ways: the herdr app, called herdr TUI, or herdr-core. Auto uses whichever is " +
                    "running and asks you if both are. To always use one, edit the machine and choose it under Advanced, herdr mode.")

                Heading("Adding a machine")
                Body("If you use wooloo on the computer, open Remote Access there and scan its QR code from the Machines screen. " +
                    "Otherwise tap Add machine and enter its address and SSH user.")
                Body("The machine must accept a key from this phone, or you can use the SSH password. In SSH keys, generate a key and copy its public " +
                    "key. Then authorize it in wooloo Remote Access, or add it as a line to ~/.ssh/authorized_keys on the machine. The " +
                    "private key stays encrypted on this phone.")
                Body("The first time you connect, the app may ask you to trust the machine. Compare the fingerprint it shows with the machine's own " +
                    "before you accept.")

                Heading("Agent quotas")
                Body("A machine's spaces screen can show how much of your Claude Code and Codex plans you have used. It is off until " +
                    "you turn it on there, separately for each machine and sign-in.")
                Body("To read it, the app reads the agents' sign-ins on that machine and sends their tokens to Anthropic and OpenAI. " +
                    "You can turn it off in the same place.")
            }
        }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, Modifier.padding(top = 16.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun State(status: AgentStatus, name: String, meaning: String) =
    Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusDot(status, description = null)
        Column {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Body(meaning)
        }
    }
