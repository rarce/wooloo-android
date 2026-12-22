package dev.herdroid.ui.components

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import dev.herdroid.data.UiPreferences
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.herdroid.connection.Notifier
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.data.SessionMode
import dev.herdroid.connection.PasswordAnswer
import dev.herdroid.connection.UserPrompt
import dev.herdroid.ui.theme.Mono

/** Shows whatever the connection is waiting on the user for (host key, password). */
@Composable
fun ConnectionPrompts(connection: HerdrConnection, prompt: UserPrompt?) {
    // One dialog per prompt. A tap outside asks to dismiss twice, on its way down and up; without the key a prompt
    // that takes this one's place in between would get the second answer, and a password typed for the first.
    key(prompt) {
        when (prompt) {
            is UserPrompt.HostKey -> HostKeyDialog(prompt) { accepted -> connection.answer(prompt, accepted) }
            is UserPrompt.Password -> PasswordDialog(prompt) { answer ->
                connection.answer(prompt, answer != null, answer)
            }
            is UserPrompt.Mode -> AlertDialog(
                onDismissRequest = { prompt.answer.complete(null) },
                title = { Text("Choose a session") },
                text = {
                    Column {
                        SessionMode.entries.forEach { mode ->
                            val available = mode in prompt.available
                            val name = if (mode == SessionMode.CORE) "herdr-core" else "herdr TUI"
                            TextButton(enabled = available, onClick = { prompt.answer.complete(mode) }) {
                                Text(if (available) name else "$name · unavailable")
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { prompt.answer.complete(null) }) { Text("Cancel") } },
            )
            null -> Unit
        }
    }
}

@Composable
internal fun HostKeyDialog(prompt: UserPrompt.HostKey, onResult: (Boolean) -> Unit) {
    val c = prompt.challenge
    val changed = c.previousFingerprint != null
    AlertDialog(
        onDismissRequest = { onResult(false) },
        icon = {
            Icon(
                if (changed) Icons.Outlined.WarningAmber else Icons.Outlined.Key,
                null,
                tint = if (changed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        },
        title = { Text(if (changed) "Host key changed!" else "Trust this machine?") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    if (changed) {
                        "The key for ${c.host} doesn't match the one you trusted before. " +
                            "This can mean the server was reinstalled — or that someone is intercepting the connection."
                    } else {
                        "First connection to ${c.displayTarget}. Compare the fingerprint with " +
                            "ssh-keygen -lf /etc/ssh/ssh_host_*_key.pub on the machine."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(c.keyType, style = MaterialTheme.typography.labelMedium)
                Text(c.fingerprint, fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
                if (changed) {
                    Text("Previously trusted:", style = MaterialTheme.typography.labelMedium)
                    Text(c.previousFingerprint!!, fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        // A changed key may be an attack: refusing it is the prominent answer.
        confirmButton = {
            if (changed) Button(onClick = { onResult(false) }) { Text("Cancel") }
            else Button(onClick = { onResult(true) }) { Text("Trust & connect") }
        },
        dismissButton = {
            if (changed) {
                TextButton(
                    onClick = { onResult(true) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Trust new key") }
            } else {
                TextButton(onClick = { onResult(false) }) { Text("Cancel") }
            }
        },
    )
}

/** Whether Android lets agent alerts show, read again each time the screen resumes (back from Android's settings). */
@Composable
internal fun rememberAlertsAllowed(): Boolean {
    val context = LocalContext.current
    var allowed by remember(context) { mutableStateOf(Notifier.alertsAllowed(context)) }
    LifecycleResumeEffect(context) {
        allowed = Notifier.alertsAllowed(context)
        onPauseOrDispose {}
    }
    return allowed
}

/** Blocked alerts are an error only once the user was asked about them: before, nothing has failed yet. */
@Composable
internal fun alertsBlockedColor(preferences: UiPreferences): Color {
    val answered by preferences.alertsOfferAnswered.collectAsState()
    return if (answered || !Notifier.permissionMissing(LocalContext.current)) MaterialTheme.colorScheme.error
    else MaterialTheme.colorScheme.onSurfaceVariant
}

internal fun Context.openNotificationSettings() = startActivity(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
)

@Composable
private fun PasswordDialog(prompt: UserPrompt.Password, onResult: (PasswordAnswer?) -> Unit) {
    var password by remember { mutableStateOf("") }
    var remember by remember { mutableStateOf(true) }
    var visible by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = { onResult(null) },
        title = { Text("Password for ${prompt.target}") },
        text = {
            Column {
                // In the dialog, which is composed apart from the screen: out there it can run before the field exists.
                LaunchedEffect(Unit) { focus.requestFocus() }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    label = { Text("Password") },
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(
                                if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                if (visible) "Hide password" else "Show password",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(remember, role = Role.Checkbox) { remember = it },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Checkbox(checked = remember, onCheckedChange = null)
                    Text("Remember (encrypted on this device)", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(enabled = password.isNotEmpty(), onClick = { onResult(PasswordAnswer(password, remember)) }) {
                Text("Connect")
            }
        },
        dismissButton = { TextButton(onClick = { onResult(null) }) { Text("Cancel") } },
    )
}
