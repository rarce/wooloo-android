package dev.herdroid.ui.hosts

import dev.herdroid.ui.components.RecoverLostKeyboard
import dev.herdroid.ui.components.alertsBlockedColor
import dev.herdroid.ui.components.openNotificationSettings
import dev.herdroid.ui.components.rememberAlertsAllowed
import android.os.Build
import androidx.compose.material3.SnackbarHostState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.herdroid.app
import dev.herdroid.data.AuthMethod
import dev.herdroid.data.HostLink
import dev.herdroid.data.HostProfile
import dev.herdroid.data.SecretStore
import dev.herdroid.data.SessionMode
import dev.herdroid.data.SshKeyInfo
import dev.herdroid.data.Transport
import dev.herdroid.ui.theme.Mono
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HostEditScreen(
    hostId: String?,
    onDone: (savedId: String?, connect: Boolean) -> Unit,
    onImportKey: () -> Unit,
    link: String? = null,
    onScanQr: (() -> Unit)? = null,
) = RecoverLostKeyboard { HostEditForm(hostId, onDone, onImportKey, link, onScanQr) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HostEditForm(
    hostId: String?,
    onDone: (savedId: String?, connect: Boolean) -> Unit,
    onImportKey: () -> Unit,
    link: String?,
    onScanQr: (() -> Unit)?,
) {
    val context = LocalContext.current
    val app = context.app
    val existing = remember(hostId) { hostId?.let { app.hosts.get(it) } }
    val keys by app.keys.keys.collectAsState()
    // A herdroid://add-host link prefills the machine; the user still chooses how to sign in.
    val imported = remember(link) { link?.let(HostLink::parse) }
    val initial = remember(hostId, link) {
        val base = existing ?: HostProfile()
        imported?.applyTo(base) ?: base
    }

    val savedId = rememberSaveable(hostId, link) { initial.id }
    val edits = remember(hostId, link) { BackgroundEdit() }
    BusyBackHandler(edits)

    var label by rememberSaveable { mutableStateOf(initial.label) }
    var transport by rememberSaveable { mutableStateOf(initial.transport) }
    var hostname by rememberSaveable { mutableStateOf(initial.hostname) }
    var port by rememberSaveable { mutableStateOf(initial.port.toString()) }
    var username by rememberSaveable { mutableStateOf(initial.username) }
    var accessClientId by rememberSaveable { mutableStateOf(initial.accessClientId.orEmpty()) }
    // Credential drafts stay in memory; recreation must never serialize them into saved state.
    var accessSecret by remember(hostId, link) { mutableStateOf("") }
    // Joined with newlines: a plain String is always saveable.
    var pinnedKeys by rememberSaveable { mutableStateOf(initial.hostKeyFingerprints.joinToString("\n")) }
    var auth by rememberSaveable { mutableStateOf(initial.auth) }
    val initialKeyId by rememberSaveable(hostId, link) { mutableStateOf(existing?.keyId ?: keys.lastOrNull()?.id) }
    var keyId by rememberSaveable { mutableStateOf(initialKeyId) }
    var password by remember(hostId, link) { mutableStateOf("") }
    var session by rememberSaveable { mutableStateOf(initial.session) }
    var sessionModeName by rememberSaveable { mutableStateOf(initial.sessionMode?.name.orEmpty()) }
    var herdrPath by rememberSaveable { mutableStateOf(initial.herdrPath.orEmpty()) }
    var notifyBlocked by rememberSaveable { mutableStateOf(initial.notifyWhenBlocked) }
    var notifyDone by rememberSaveable { mutableStateOf(initial.notifyWhenDone) }
    // A link that sets the herdr executable shows it up front: it runs on every connection. So does a
    // mode other than Auto, whether saved or imported, which now lives under Advanced.
    var advanced by rememberSaveable {
        mutableStateOf((imported?.herdrPath != null && imported.herdrPath != existing?.herdrPath) || initial.sessionMode != null)
    }
    var showErrors by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val hostFocus = remember { FocusRequester() }
    val userFocus = remember { FocusRequester() }
    val portFocus = remember { FocusRequester() }
    val keyFocus = remember { FocusRequester() }
    val hostIntoView = remember { BringIntoViewRequester() }
    val userIntoView = remember { BringIntoViewRequester() }
    val portIntoView = remember { BringIntoViewRequester() }
    val keyIntoView = remember { BringIntoViewRequester() }

    var hasSavedPassword by remember(hostId) { mutableStateOf(false) }
    var hasSavedAccessSecret by remember(hostId) { mutableStateOf(false) }
    var secretReadError by remember(hostId) { mutableStateOf(false) }
    // On the main thread, not the effect scope's dispatcher: unconfined under Compose UI tests, it would
    // return from IO on the worker and write this state there (see BackgroundEdit.submit).
    LaunchedEffect(hostId) {
        if (hostId != null) withContext(Dispatchers.Main.immediate) {
            try {
                val presence = withContext(Dispatchers.IO) {
                    app.secrets.contains(SecretStore.passwordKey(hostId)) to
                        app.secrets.contains(SecretStore.accessSecretKey(hostId))
                }
                hasSavedPassword = presence.first
                hasSavedAccessSecret = presence.second
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                secretReadError = true
            }
        }
    }
    val tunnel = transport == Transport.CLOUDFLARE

    // Accept "user@host:port" pasted into the host field, or a tunnel's https:// URL.
    fun splitTarget() {
        if (tunnel) {
            hostname = HostLink.normalizeHostname(hostname)
            return
        }
        var h = hostname.trim().removePrefix("ssh://")
        if ('@' in h) {
            if (username.isBlank()) username = h.substringBefore('@')
            h = h.substringAfter('@')
        }
        if (h.count { it == ':' } == 1) {
            h.substringAfter(':').toIntOrNull()?.let { port = it.toString() }
            h = h.substringBefore(':')
        }
        hostname = h
    }

    val portValue = port.toIntOrNull()
    val hostError = hostname.isBlank()
    val userError = username.isBlank()
    val portError = !tunnel && (portValue == null || portValue !in 1..65535)
    val keyError = auth == AuthMethod.KEY && keys.none { it.id == keyId }

    var pendingTrust by remember(hostId, link) { mutableStateOf<HostSaveReview?>(null) }

    // Anything that saving would keep, credential drafts included (they still never enter saved state).
    val dirty = label != initial.label || transport != initial.transport || hostname != initial.hostname ||
        port != initial.port.toString() || username != initial.username ||
        accessClientId != initial.accessClientId.orEmpty() ||
        pinnedKeys != initial.hostKeyFingerprints.joinToString("\n") || auth != initial.auth ||
        keyId != initialKeyId || session != initial.session ||
        sessionModeName != initial.sessionMode?.name.orEmpty() || herdrPath != initial.herdrPath.orEmpty() ||
        notifyBlocked != initial.notifyWhenBlocked || notifyDone != initial.notifyWhenDone ||
        password.isNotEmpty() || accessSecret.isNotEmpty()
    // Where to go once the user agrees to drop their changes; null while no discard is pending.
    var pendingLeave by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun leave(action: () -> Unit) {
        if (edits.busy) return
        if (dirty) pendingLeave = action else action()
    }
    BackHandler(enabled = dirty && !edits.busy) { leave { onDone(null, false) } }

    fun save(connect: Boolean, approved: HostSaveReview? = null) {
        if (edits.busy) return
        splitTarget()
        // Validate the normalized values now, rather than values from the previous composition.
        val normalizedPort = port.toIntOrNull()
        val invalid = when {
            hostname.isBlank() -> hostFocus to hostIntoView
            username.isBlank() -> userFocus to userIntoView
            !tunnel && (normalizedPort == null || normalizedPort !in 1..65535) -> portFocus to portIntoView
            keyError -> keyFocus to keyIntoView
            else -> null
        }
        if (invalid != null) {
            showErrors = true
            scope.launch {
                withFrameNanos { }
                invalid.first.requestFocus()
                invalid.second.bringIntoView()
            }
            return
        }
        val profile = initial.copy(
            id = savedId,
            label = label.trim(),
            hostname = hostname.trim(),
            port = if (tunnel) initial.port else normalizedPort ?: 22,
            username = username.trim(),
            transport = transport,
            accessClientId = accessClientId.trim().takeIf { tunnel && it.isNotEmpty() },
            hostKeyFingerprints = pinnedKeys.lines().filter { it.isNotBlank() },
            auth = auth,
            keyId = keyId,
            session = session.trim().ifEmpty { "default" },
            herdrPath = herdrPath.trim().ifEmpty { null },
            sessionMode = SessionMode.entries.firstOrNull { it.name == sessionModeName },
            notifyWhenBlocked = notifyBlocked,
            notifyWhenDone = notifyDone,
        )
        val savedPassword = password
        val savedAccessSecret = accessSecret
        val review = HostSaveReview(profile, savedPassword, savedAccessSecret, connect)
        if (review.requiresConfirmation(existing) && review != approved) {
            pendingTrust = review
            return
        }
        pendingTrust = null
        val replacements = buildMap {
            if (profile.auth == AuthMethod.PASSWORD && savedPassword.isNotEmpty()) {
                put(SecretStore.passwordKey(profile.id), savedPassword)
            }
            if (profile.accessClientId != null && savedAccessSecret.isNotEmpty()) {
                put(SecretStore.accessSecretKey(profile.id), savedAccessSecret)
            }
        }
        val removals = buildSet {
            if (profile.auth == AuthMethod.KEY) add(SecretStore.passwordKey(profile.id))
            if (profile.accessClientId == null) add(SecretStore.accessSecretKey(profile.id))
        }
        edits.submit(scope, "Could not save this machine. Your changes are still here.", work = {
            app.secrets.transaction(replacements, removals) { app.hosts.upsert(profile) }
        }, success = {
            app.connections.profileChanged(profile.id)
            onDone(profile.id, connect)
        })
    }

    pendingTrust?.let { review ->
        AlertDialog(
            onDismissRequest = { pendingTrust = null },
            title = { Text("Trust changed connection?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Saving changes where this machine sends credentials, which SSH keys it trusts and which program it runs. Only continue if you trust these details.")
                    Text("Previous: ${existing?.transport} ${existing?.target}")
                    Text("New: ${review.profile.transport} ${review.profile.target}")
                    Text("Previous trusted SSH keys:\n${existing?.hostKeyFingerprints?.joinToString("\n").orEmpty().ifEmpty { "No keys pinned by this profile; normal host verification applies" }}")
                    Text("New trusted SSH keys:\n${review.profile.hostKeyFingerprints.joinToString("\n").ifEmpty { "No keys pinned by this profile; normal host verification applies" }}")
                    if (review.herdrPathChanged(existing)) {
                        Text("Previous herdr executable: ${existing?.herdrPath ?: "found automatically"}")
                        Text("New herdr executable: ${review.profile.herdrPath ?: "found automatically"}\nIt runs on the machine with your account every time you connect.")
                    }
                    Text(review.credentialsDescription(keys.firstOrNull { it.id == review.profile.keyId }?.let { "${it.name} (${it.fingerprint})" }))
                    if (review.profile.accessClientId != null) {
                        Text("Cloudflare Access client ID: ${review.profile.accessClientId}\nThe Access secret is sent to this hostname before SSH host verification.")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { save(review.connect, approved = review) }) {
                    Text(if (review.connect) "Trust & connect" else "Trust & save")
                }
            },
            dismissButton = { TextButton(onClick = { pendingTrust = null }) { Text("Cancel") } },
        )
    }

    pendingLeave?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingLeave = null },
            title = { Text("Discard changes?") },
            text = { Text(if (existing == null) "This machine hasn't been saved yet." else "Your changes to this machine haven't been saved.") },
            confirmButton = { TextButton(onClick = { pendingLeave = null; action() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { pendingLeave = null }) { Text("Keep editing") } },
        )
    }

    val snackbar = remember { SnackbarHostState() }
    // At large text a wrapped segment label leaves its check mark stranded: the fill shows the choice.
    val largeText = LocalDensity.current.fontScale >= 1.3f
    Scaffold(
        snackbarHost = { EditSnackbarHost(edits, snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(if (existing == null) "Add machine" else "Edit machine") },
                navigationIcon = {
                    IconButton(enabled = !edits.busy, onClick = { leave { onDone(null, false) } }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back")
                    }
                },
                actions = {
                    // A new machine has one primary action at the bottom; its "Save without connecting"
                    // sits right under it rather than competing up here.
                    if (existing != null) {
                        TextButton(enabled = !edits.busy, onClick = { save(connect = imported != null) }) {
                            Text(if (imported != null) "Connect" else "Save")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (secretReadError) Text("Saved credentials could not be read. Enter them again to replace them.",
                color = MaterialTheme.colorScheme.error)
            imported?.let { ImportNotice(updating = existing?.displayName) }
            if (existing == null && imported == null && onScanQr != null) {
                FilledTonalButton(
                    enabled = !edits.busy,
                    onClick = { leave(onScanQr) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Outlined.QrCodeScanner, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Scan wooloo QR")
                }
            }

            SectionTitle("Machine")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Transport.entries.forEachIndexed { index, option ->
                    SegmentedButton(
                        enabled = !edits.busy,
                        selected = transport == option,
                        onClick = {
                            // The other transport's fields start clean: no errors for fields it doesn't have.
                            if (transport != option) showErrors = false
                            transport = option
                        },
                        shape = SegmentedButtonDefaults.itemShape(index, Transport.entries.size),
                        modifier = Modifier.fillMaxHeight(),
                        icon = { if (!largeText) SegmentedButtonDefaults.Icon(transport == option) },
                    ) { Text(if (option == Transport.SSH) "SSH" else "Cloudflare Tunnel", textAlign = TextAlign.Center) }
                }
            }
            OutlinedTextField(
                enabled = !edits.busy,
                value = hostname,
                onValueChange = { hostname = it },
                label = { Text(if (tunnel) "Tunnel hostname" else "Host") },
                placeholder = { Text(if (tunnel) "name.trycloudflare.com" else "devbox.local or user@203.0.113.7") },
                singleLine = true,
                isError = showErrors && hostError,
                supportingText = {
                    Text(
                        if (showErrors && hostError) {
                            if (tunnel) "Enter the tunnel's hostname." else "Enter the machine's hostname or IP."
                        } else if (tunnel) "The tunnel's public hostname; a pasted https:// URL is fine"
                        else "Tip: paste user@host:port and it's split for you"
                    )
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().focusRequester(hostFocus).bringIntoViewRequester(hostIntoView)
                    .onFocusChanged { if (!it.isFocused) splitTarget() },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    enabled = !edits.busy,
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("User") },
                    singleLine = true,
                    isError = showErrors && userError,
                    supportingText = if (showErrors && userError) ({ Text("Enter the SSH user.") }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                    modifier = Modifier.weight(1f).focusRequester(userFocus).bringIntoViewRequester(userIntoView),
                )
                if (!tunnel) {
                    OutlinedTextField(
                        enabled = !edits.busy,
                        value = port,
                        onValueChange = { port = it.filter(Char::isDigit).take(5) },
                        label = { Text("Port") },
                        singleLine = true,
                        isError = showErrors && portError,
                        supportingText = if (showErrors && portError) ({ Text("Use 1–65535.") }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.width(100.dp * LocalDensity.current.fontScale.coerceAtMost(1.6f))
                            .focusRequester(portFocus).bringIntoViewRequester(portIntoView),
                    )
                }
            }
            OutlinedTextField(
                enabled = !edits.busy,
                value = label,
                onValueChange = { label = it },
                label = { Text("Name (optional)") },
                placeholder = { Text(hostname.ifBlank { "Build box" }) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (tunnel) {
                SectionTitle("Cloudflare Access (optional)")
                OutlinedTextField(
                    enabled = !edits.busy,
                    value = accessClientId,
                    onValueChange = { accessClientId = it.trim() },
                    label = { Text("Service token client ID") },
                    singleLine = true,
                    supportingText = { Text("Only if the hostname is protected by Cloudflare Access.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (accessClientId.isNotBlank()) {
                    OutlinedTextField(
                        enabled = !edits.busy,
                        value = accessSecret,
                        onValueChange = { accessSecret = it.trim() },
                        label = {
                            Text(if (hasSavedAccessSecret) "Client secret (saved — leave empty to keep)" else "Client secret")
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        supportingText = { Text("Stored encrypted with the Android Keystore.") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            SectionTitle("Sign in with")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                AuthMethod.entries.forEachIndexed { index, method ->
                    SegmentedButton(
                        enabled = !edits.busy,
                        selected = auth == method,
                        onClick = { auth = method },
                        shape = SegmentedButtonDefaults.itemShape(index, AuthMethod.entries.size),
                        modifier = Modifier.fillMaxHeight(),
                        icon = { if (!largeText) SegmentedButtonDefaults.Icon(auth == method) },
                    ) { Text(if (method == AuthMethod.KEY) "SSH key" else "Password", textAlign = TextAlign.Center) }
                }
            }

            if (auth == AuthMethod.KEY) {
                KeyPicker(
                    enabled = !edits.busy,
                    keys = keys,
                    selectedId = keyId,
                    isError = showErrors && keyError,
                    onSelect = { if (!edits.busy) keyId = it },
                    onGenerate = {
                        edits.submit(scope, "Could not generate a key. Try again.", work = {
                            app.keys.generateEd25519("wooloo-mobile@${android.os.Build.MODEL.replace(' ', '-')}")
                        }, success = { keyId = it.id })
                    },
                    onImport = { if (!edits.busy) onImportKey() },
                    focus = keyFocus,
                    intoView = keyIntoView,
                )
                keys.firstOrNull { it.id == keyId }?.let { PublicKeyCard(it) { scope.launch { snackbar.showSnackbar("Public key copied") } } }
            } else {
                OutlinedTextField(
                    enabled = !edits.busy,
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(if (hasSavedPassword) "Password (saved — leave empty to keep)" else "Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    supportingText = { Text("Stored encrypted with the Android Keystore. Leave empty to be asked each time.") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            SectionTitle("herdr")
            OutlinedTextField(
                enabled = !edits.busy,
                value = session,
                onValueChange = { session = it.trim() },
                label = { Text("Session") },
                singleLine = true,
                supportingText = { Text("The session name herdr was started with (--session). Leave \"default\" if you never set one.") },
                modifier = Modifier.fillMaxWidth(),
            )

            SectionTitle("Notifications")
            ToggleRow("Notify when an agent needs you", notifyBlocked, enabled = !edits.busy) { notifyBlocked = it }
            ToggleRow("Notify when an agent finishes", notifyDone, enabled = !edits.busy) { notifyDone = it }
            if (!rememberAlertsAllowed() && (notifyBlocked || notifyDone)) {
                Text("Android is blocking notifications for wooloo mobile, so these alerts won't show.",
                    style = MaterialTheme.typography.bodySmall, color = alertsBlockedColor(context.app.preferences))
                TextButton(
                    enabled = !edits.busy,
                    onClick = { context.openNotificationSettings() },
                    contentPadding = PaddingValues(start = 0.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                ) { Text("Open Android settings") }
            }

            TextButton(
                enabled = !edits.busy,
                onClick = { advanced = !advanced },
                // Flush with the section titles above.
                contentPadding = PaddingValues(start = 0.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                modifier = Modifier.semantics { stateDescription = if (advanced) "Expanded" else "Collapsed" },
            ) {
                Icon(if (advanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                Spacer(Modifier.width(8.dp))
                Text("Advanced")
            }
            AnimatedVisibility(advanced) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("herdr mode", style = MaterialTheme.typography.bodyMedium)
                    val modeChoices = listOf(
                        "" to "Auto",
                        SessionMode.TUI.name to "TUI",
                        SessionMode.CORE.name to "Core",
                    )
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        modeChoices.forEachIndexed { index, (value, title) ->
                            SegmentedButton(
                                enabled = !edits.busy,
                                selected = sessionModeName == value,
                                onClick = { sessionModeName = value },
                                shape = SegmentedButtonDefaults.itemShape(index, modeChoices.size),
                                modifier = Modifier.fillMaxHeight(),
                            ) { Text(title, textAlign = TextAlign.Center) }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        listOf(
                            "Auto: uses whichever the machine runs, and asks if it runs both.",
                            "TUI: connects to the herdr app on the machine.",
                            "Core: connects to herdr-core (hc) on the machine.",
                        ).forEach {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    OutlinedTextField(
                        enabled = !edits.busy,
                        value = herdrPath,
                        onValueChange = { herdrPath = it },
                        label = { Text("herdr executable") },
                        placeholder = { Text("~/.local/bin/herdr") },
                        supportingText = { Text("Only for herdr TUI. Leave empty to search the usual install locations.") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                    if (pinnedKeys.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Trusted host keys", style = MaterialTheme.typography.bodyMedium)
                                pinnedKeys.lines().forEach {
                                    Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            TextButton(enabled = !edits.busy, onClick = { pinnedKeys = "" }) { Text("Forget") }
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Button(
                enabled = !edits.busy,
                onClick = { save(connect = true) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                shape = RoundedCornerShape(16.dp),
            ) { Text(if (imported != null) "Connect" else "Save & connect") }
            if (existing == null) {
                TextButton(
                    enabled = !edits.busy,
                    onClick = { save(connect = false) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Save without connecting") }
            }
            Spacer(Modifier.navigationBarsPadding().height(24.dp))
        }
    }
}

/** Shown when the editor was opened from a herdroid://add-host link. */
@Composable
private fun ImportNotice(updating: String?) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.padding(top = 8.dp),
    ) {
        Text(
            if (updating != null) {
                "Updating $updating from wooloo: new address and host keys. Check them, then connect."
            } else {
                "Connection details from wooloo. Use a key authorized on this machine or its SSH password, then connect."
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(14.dp),
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun ToggleRow(text: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(enabled = enabled, checked = checked, onCheckedChange = null)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeyPicker(
    enabled: Boolean,
    keys: List<SshKeyInfo>,
    selectedId: String?,
    isError: Boolean,
    onSelect: (String) -> Unit,
    onGenerate: () -> Unit,
    onImport: () -> Unit,
    focus: FocusRequester,
    intoView: BringIntoViewRequester,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = keys.firstOrNull { it.id == selectedId }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(intoView), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (keys.isNotEmpty()) {
            ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { if (enabled) expanded = it }) {
                OutlinedTextField(
                    value = selected?.let { "${it.name} · ${it.type}" } ?: "Choose a key",
                    onValueChange = {},
                    readOnly = true,
                    enabled = enabled,
                    isError = isError,
                    label = { Text("Key") },
                    supportingText = if (isError) ({ Text("Choose an SSH key.") }) else null,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus)
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable),
                )
                ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
                    keys.forEach { key ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(key.name)
                                    Text(key.fingerprint, fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
                                }
                            },
                            onClick = { onSelect(key.id); expanded = false },
                        )
                    }
                }
            }
        }
        // Short single-line labels: at large font sizes "Generate new" wrapped inside half the width.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = enabled, onClick = onGenerate, modifier = Modifier.weight(1f).then(
                if (keys.isEmpty()) Modifier.focusRequester(focus) else Modifier
            )) {
                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("New key", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(enabled = enabled, onClick = onImport, modifier = Modifier.weight(1f)) {
                Icon(Icons.Outlined.FileDownload, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Import", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // Said before any submit, so nobody fills the form only to learn a key is needed; a failed
        // submit turns the same words into the error.
        if (keys.isEmpty()) {
            Text(
                NO_KEY_HELP,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

internal const val NO_KEY_HELP = "This machine must accept a key from this phone. Tap New key, then add its public key " +
    "in wooloo Remote Access or to ~/.ssh/authorized_keys on the machine. Or import a key it already accepts."

/** Shares only the public key so wooloo can authorize it on the reviewed SSH destination. */
@Composable
fun PublicKeyCard(key: SshKeyInfo, onCopied: () -> Unit = {}) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Authorize this key on the machine", style = MaterialTheme.typography.titleSmall)
            Text(
                "Copy this public key into wooloo Remote Access, or add it to ~/.ssh/authorized_keys on the machine. In wooloo, review the destination account, public key fingerprint and authorized_keys path before authorizing it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Keep the whole public key selectable and reviewable before copying or sharing.
            SelectionContainer {
                Text(key.publicKey, fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(key.publicKey))
                    if (Build.VERSION.SDK_INT < 33) onCopied()
                }) {
                    Icon(Icons.Outlined.ContentCopy, null)
                    Text(" Copy public key")
                }
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, key.publicKey)
                    }
                    context.startActivity(Intent.createChooser(send, "Share public key"))
                }) {
                    Icon(Icons.Outlined.Share, null)
                    Text(" Share key")
                }
            }
        }
    }
}
