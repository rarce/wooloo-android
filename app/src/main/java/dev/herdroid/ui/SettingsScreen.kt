package dev.herdroid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.herdroid.BuildConfig
import dev.herdroid.R
import dev.herdroid.app
import dev.herdroid.data.TerminalInputSetting
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.terminal.TerminalView
import dev.herdroid.ui.components.ReadableWidth
import dev.herdroid.ui.components.StatusDot
import dev.herdroid.ui.components.alertsBlockedColor
import dev.herdroid.ui.components.openNotificationSettings
import dev.herdroid.ui.components.rememberAlertsAllowed
import dev.herdroid.ui.theme.LocalStatusIndicators
import dev.herdroid.ui.theme.StatusIndicators
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenDemo: (hostId: String) -> Unit, onOpenHelp: () -> Unit, onOpenKeys: () -> Unit = {}) {
    val context = LocalContext.current
    var document by remember { mutableStateOf<Pair<String, String>?>(null) }
    val scope = rememberCoroutineScope()
    var licenses by remember { mutableStateOf(false) }
    val licensesList = rememberLazyListState()
    if (licenses && document == null) {
        LicensesDialog(
            onOpen = { title, path -> document = title to path },
            onDismiss = { licenses = false },
            list = licensesList,
        )
    }
    document?.let { (title, path) ->
        val text = remember(path) { context.assets.open(path).bufferedReader().use { it.readText() } }
        AlertDialog(
            onDismissRequest = { document = null },
            title = { Text(title) },
            text = { SelectionContainer { Text(text, Modifier.verticalScroll(rememberScrollState())) } },
            confirmButton = { TextButton(onClick = { document = null }) { Text("Close") } },
        )
    }
    val prefs = context.app.preferences
    val fontSize by prefs.fontSize.collectAsState()
    val keepScreenOn by prefs.keepScreenOn.collectAsState()
    val haptics by prefs.haptics.collectAsState()
    val statusSymbols by prefs.statusSymbols.collectAsState()
    val inputSetting by prefs.terminalInputSetting.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                expandedHeight = maxOf(64.dp, 48.dp * LocalDensity.current.fontScale),
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        // The rows have their own side padding.
        ReadableWidth(Modifier.padding(padding).fillMaxSize(), minimum = 0.dp) { gutter -> Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = gutter).padding(bottom = 24.dp),
        ) {
            SettingsGroup("Terminal") {
                ListItem(
                    colors = settingsItemColors(),
                    headlineContent = { Text("Terminal text size") },
                    supportingContent = {
                        Column {
                            val sizeLabel = "${"%.1f".format(fontSize)} sp"
                            Text("$sizeLabel — pinch the terminal to adjust too")
                            Slider(
                                modifier = Modifier.semantics {
                                    contentDescription = "Terminal text size"
                                    stateDescription = sizeLabel
                                },
                                value = fontSize,
                                onValueChange = { prefs.setFontSize(it) },
                                valueRange = TerminalView.MIN_FONT_SP..TerminalView.MAX_FONT_SP,
                            )
                            Text(
                                "┌─ wooloo ─┐ agents: 3 ✓",
                                // The terminal canvas draws in the system mono, so the preview does too.
                                fontFamily = FontFamily.Monospace,
                                fontSize = MaterialTheme.typography.bodySmall.fontSize * (fontSize / 12f),
                            )
                        }
                    },
                )
                SettingsDivider()
                ListItem(
                    colors = settingsItemColors(),
                    headlineContent = { Text("Terminal input mode") },
                    supportingContent = {
                        Column {
                            // One choice per row: three segments don't fit at large text on a phone.
                            Column(Modifier.selectableGroup()) {
                                InputSettingLabels.forEach { (setting, label) ->
                                    Row(
                                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                            selected = inputSetting == setting,
                                            role = Role.RadioButton,
                                            onClick = { prefs.setTerminalInputSetting(setting) },
                                        ),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        RadioButton(selected = inputSetting == setting, onClick = null)
                                        Text(label, color = MaterialTheme.colorScheme.onSurface,
                                            style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                            Text("Automatic uses Command in shells and other programs, and Prose with agents. " +
                                "The Cmd/Prose key changes one pane until the app restarts.")
                        }
                    },
                )
                SettingsDivider()
                ListItem(
                    colors = settingsItemColors(),
                    modifier = Modifier.clickable(onClick = onOpenKeys),
                    headlineContent = { Text("Terminal keys") },
                    supportingContent = { Text("Reorder, hide or add keys under the terminal") },
                )
                SettingsDivider()
                ListItem(
                    colors = settingsItemColors(),
                    modifier = Modifier.toggleable(keepScreenOn, role = Role.Switch, onValueChange = prefs::setKeepScreenOn),
                    headlineContent = { Text("Keep screen on in terminal") },
                    supportingContent = { Text("Handy while watching an agent work") },
                    trailingContent = { Switch(keepScreenOn, onCheckedChange = null) },
                )
                SettingsDivider()
                ListItem(
                    colors = settingsItemColors(),
                    modifier = Modifier.toggleable(haptics, role = Role.Switch, onValueChange = prefs::setHaptics),
                    headlineContent = { Text("Key haptics") },
                    trailingContent = { Switch(haptics, onCheckedChange = null) },
                )
            }
            SettingsGroup("Agent status") {
                ListItem(
                    colors = settingsItemColors(),
                    modifier = Modifier.toggleable(statusSymbols, role = Role.Switch, onValueChange = prefs::setStatusSymbols),
                    headlineContent = { Text("Distinct status symbols") },
                    supportingContent = {
                        Column {
                            Text("Use a different shape for each state, alongside its color")
                            CompositionLocalProvider(
                                LocalStatusIndicators provides if (statusSymbols) StatusIndicators.SYMBOLS else StatusIndicators.DOTS
                            ) {
                                // Wraps rather than scrolls, so every state stays in sight at any width and text size.
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    AgentStatus.entries.forEach { status ->
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            StatusDot(status, size = 9.dp)
                                            Text(status.name.lowercase(), style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    },
                    trailingContent = { Switch(statusSymbols, onCheckedChange = null) },
                )
                SettingsDivider()
                ListItem(
                    colors = settingsItemColors(),
                    modifier = Modifier.clickable { context.openNotificationSettings() },
                    headlineContent = { Text("Notifications") },
                    supportingContent = {
                        if (rememberAlertsAllowed()) Text("Enable or disable agent alerts in Android settings")
                        else Text("Off: Android is blocking agent alerts. Tap to open Android settings.", color = alertsBlockedColor(prefs))
                    },
                )
            }
            SettingsGroup("Help") {
                ListItem(
                    colors = settingsItemColors(),
                    modifier = Modifier.clickable(onClick = onOpenHelp),
                    headlineContent = { Text("How it works") },
                    supportingContent = { Text("Machines, spaces, agent states, keys and quotas. Available offline.") },
                )
                SettingsDivider()
                ListItem(
                    colors = settingsItemColors(),
                    modifier = Modifier.clickable {
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { context.app.hosts.demo() } }.onSuccess { onOpenDemo(it.id) }
                        }
                    },
                    headlineContent = { Text("Demo machine") },
                    supportingContent = { Text("Try the app with a simulated herdr session that runs on this phone") },
                )
            }
            if (context.app.updater.enabled) {
                SettingsGroup("Updates") { UpdateSettings(context.app.updater, settingsItemColors()) { SettingsDivider() } }
            }
            SettingsGroup("About") {
                ListItem(
                    colors = settingsItemColors(),
                    headlineContent = { Text("${context.getString(R.string.app_name)} ${BuildConfig.VERSION_NAME}") },
                    supportingContent = { Text("Watch your agents, reply to them and open their terminals over SSH.") },
                )
                SettingsDivider()
                ListItem(
                    colors = settingsItemColors(),
                    modifier = Modifier.clickable { document = "Privacy" to "legal/privacy.txt" },
                    headlineContent = { Text("Privacy") },
                    supportingContent = { Text("Read offline") },
                )
                SettingsDivider()
                ListItem(
                    colors = settingsItemColors(),
                    modifier = Modifier.clickable { licenses = true },
                    headlineContent = { Text("Licenses") },
                    supportingContent = { Text("The app's license and third-party notices. Read offline.") },
                )
            }
        } }
    }
}

@Composable
private fun SettingsHeading(text: String, inset: Dp) = Text(
    text,
    Modifier.padding(start = inset, end = inset, top = 20.dp, bottom = 8.dp).semantics { heading() },
    color = MaterialTheme.colorScheme.primary,
    style = MaterialTheme.typography.titleSmall,
)

/** A heading over its rows, which share one rounded surface as the app's other grouped lists do. */
@Composable
private fun SettingsGroup(title: String, rows: @Composable ColumnScope.() -> Unit) {
    // With large text the rows need the room: "Command" broke onto two lines at 200% on a 360 dp phone.
    val inset = if (LocalDensity.current.fontScale > 1.3f) 8.dp else 16.dp
    SettingsHeading(title, inset + 4.dp)
    Column(
        Modifier.padding(horizontal = inset).fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer),
        content = rows,
    )
}

@Composable
private fun SettingsDivider() =
    HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

/** Rows lie on their group's surface. */
/** The terminal input mode's choices, in the order Settings lists them. */
internal val InputSettingLabels = listOf(
    TerminalInputSetting.AUTOMATIC to "Automatic",
    TerminalInputSetting.COMMAND to "Always Command",
    TerminalInputSetting.PROSE to "Always Prose",
)

/** Rows lie on their group's surface. */
@Composable
internal fun settingsItemColors() = ListItemDefaults.colors(containerColor = Color.Transparent)
