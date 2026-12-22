package dev.herdroid.ui.hosts

import android.content.ActivityNotFoundException
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.platform.LocalDensity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.herdroid.herdr.readAtMostBytes
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import dev.herdroid.ui.components.ReadableWidth
import kotlinx.coroutines.launch
import androidx.compose.material3.SnackbarHostState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.herdroid.app
import dev.herdroid.data.SshKeyInfo
import dev.herdroid.ui.components.EmptyState
import dev.herdroid.ui.theme.Mono

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeysScreen(onBack: () -> Unit, startWithImport: Boolean = false) {
    val app = LocalContext.current.app
    val keys by app.keys.keys.collectAsState()
    val scope = rememberCoroutineScope()
    val edits = remember { BackgroundEdit() }
    BusyBackHandler(edits)
    var generating by remember { mutableStateOf(false) }
    // Saved, unlike what is typed in it: the file picker can outlive this screen, and its answer needs the dialog.
    var importing by rememberSaveable { mutableStateOf(startWithImport) }
    var deleting by remember { mutableStateOf<SshKeyInfo?>(null) }

    val snackbar = remember { SnackbarHostState() }
    Scaffold(
        snackbarHost = { EditSnackbarHost(edits, snackbar) },
        topBar = {
            TopAppBar(
                expandedHeight = maxOf(64.dp, 48.dp * LocalDensity.current.fontScale),
                title = { Text("SSH keys") },
                navigationIcon = { IconButton(enabled = !edits.busy, onClick = { if (!edits.busy) onBack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                actions = {
                    IconButton(enabled = !edits.busy, onClick = { if (!edits.busy) importing = true }) { Icon(Icons.Outlined.FileDownload, "Import key") }
                },
            )
        },
        floatingActionButton = {
            if (keys.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { if (!edits.busy) generating = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    icon = { Icon(Icons.Outlined.Add, null) },
                    text = { Text("Generate key") },
                )
            }
        },
    ) { padding ->
        if (keys.isEmpty()) {
            EmptyState(
                icon = Icons.Outlined.Key,
                title = "No keys yet",
                body = "Generate an Ed25519 key on this phone, or import an existing private key. " +
                    "Private keys are encrypted with the Android Keystore and never leave the device.",
                modifier = Modifier.padding(padding),
            ) {
                Button(onClick = { generating = true }) { Text("Generate key") }
                OutlinedButton(onClick = { importing = true }) { Text("Import key") }
            }
        } else {
            ReadableWidth { gutter ->
                LazyColumn(
                    contentPadding = PaddingValues(gutter, padding.calculateTopPadding() + 8.dp, gutter, padding.calculateBottomPadding() + 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(keys, key = { it.id }) { key ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(key.name, style = MaterialTheme.typography.titleMedium)
                                        Text(key.fingerprint, fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
                                    }
                                    IconButton(enabled = !edits.busy, onClick = { if (!edits.busy) deleting = key }) { Icon(Icons.Outlined.Delete, "Delete key") }
                                }
                                PublicKeyCard(key) { scope.launch { snackbar.showSnackbar("Public key copied") } }
                            }
                        }
                    }
                }
            }
        }
    }

    if (generating) GenerateKeyForm("wooloo-mobile@${android.os.Build.MODEL.replace(' ', '-')}",
        onDismiss = { generating = false }) { app.keys.generateEd25519(it) }

    if (importing) ImportKeyDialog(onDismiss = { importing = false })

    deleting?.let { key ->
        AlertDialog(
            onDismissRequest = { if (edits.busy) edits.holdBack() else deleting = null },
            title = { Text("Delete ${key.name}?") },
            text = {
                Column {
                    Text("Machines using this key won't be able to connect until you pick another one.")
                    BusyStatus(edits, "Working…")
                    edits.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !edits.busy, onClick = {
                    edits.submit(scope, "Could not delete this key. Try again.", work = { app.keys.delete(key.id) },
                        success = { deleting = null })
                }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(enabled = !edits.busy, onClick = { if (!edits.busy) deleting = null }) { Text("Cancel") } },
        )
    }
}

/** Names a new key before creating it. The name is also the comment at the end of its public key's line. */
@Composable
internal fun GenerateKeyForm(suggestedName: String, onDismiss: () -> Unit, generate: (String) -> Unit) {
    var name by remember { mutableStateOf(suggestedName) }
    val scope = rememberCoroutineScope()
    val edits = remember { BackgroundEdit() }
    BusyBackHandler(edits)
    fun dismiss() { if (edits.busy) edits.holdBack() else onDismiss() }
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text("Generate a key") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Creates an Ed25519 key on this phone. Its name is also added to the public key you give to a machine, " +
                    "so you can tell which phone it belongs to.")
                OutlinedTextField(name, { name = it }, enabled = !edits.busy, label = { Text("Name") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                BusyStatus(edits, "Generating…")
                edits.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank() && !edits.busy, onClick = {
                // One line, as the public key is.
                val keyName = name.trim().replace(Regex("\\s+"), " ")
                edits.submit(scope, "Could not generate a key. Try again.", work = { generate(keyName) }, success = { onDismiss() })
            }) { Text("Generate") }
        },
        dismissButton = { TextButton(enabled = !edits.busy, onClick = ::dismiss) { Text("Cancel") } },
    )
}

/** What a chosen file holds. Not a data class: a private key must not end up in a printed value. */
internal sealed interface KeyFile {
    class PrivateKey(val text: String) : KeyFile
    class Rejected(val reason: String) : KeyFile
}

/** Far more than the largest key needs. */
internal const val MAX_KEY_FILE_BYTES = 64 * 1024

/** The headers of what SshKeyManager.import can load: OpenSSH, PEM and PKCS#8 keys. */
private val privateKeyHeader = Regex("^-----BEGIN (?:(?:OPENSSH|RSA|DSA|EC|ENCRYPTED) )?PRIVATE KEY-----", RegexOption.MULTILINE)
private val publicKeyStart = Regex("^(?:(?:sk-)?(?:ssh|ecdsa)-\\S+ |-----BEGIN (?:RSA )?PUBLIC KEY-----|---- BEGIN SSH2 PUBLIC KEY ----)")

/** Reads a key file in memory only, and no more of it than a key could take. */
internal fun readKeyFile(input: InputStream): KeyFile {
    val bytes = input.readAtMostBytes(MAX_KEY_FILE_BYTES + 1)
    if (bytes.size > MAX_KEY_FILE_BYTES) return KeyFile.Rejected("That file is too large to be a private key.")
    val text = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
    } catch (_: CharacterCodingException) { null } finally { bytes.fill(0) }
    return when {
        text == null || text.any { it.isISOControl() && it !in "\r\n\t" } ->
            KeyFile.Rejected("That file isn't text, so it can't be a private key this app can import.")
        text.isBlank() -> KeyFile.Rejected("That file is empty.")
        privateKeyHeader.containsMatchIn(text) -> KeyFile.PrivateKey(text)
        publicKeyStart.containsMatchIn(text.trimStart()) ->
            KeyFile.Rejected("That's a public key. Choose the private key: usually the file with the same name, without .pub.")
        else -> KeyFile.Rejected("No private key found in that file. The app imports OpenSSH, PEM and PKCS#8 keys.")
    }
}

@Composable
fun ImportKeyDialog(onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    ImportKeyForm(onDismiss) { name, pem, passphrase -> app.keys.import(name, pem, passphrase) }
}

@Composable
internal fun ImportKeyForm(onDismiss: () -> Unit, importKey: (String, String, String?) -> Unit) {
    var name by remember { mutableStateOf("") }
    var pem by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val edits = remember { BackgroundEdit() }
    BusyBackHandler(edits)
    fun dismiss() { if (edits.busy) edits.holdBack() else onDismiss() }
    // Reading a file can be cancelled: closing the dialog drops it.
    val reading = remember { BackgroundEdit() }
    var fileError by remember { mutableStateOf<String?>(null) }
    val resolver = LocalContext.current.contentResolver
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        fileError = null
        val unreadable = "Couldn't read that file. Choose another one or paste the key."
        reading.submit(scope, unreadable, work = {
            // A rejection like the others, so that editing the key clears it too.
            try { checkNotNull(resolver.openInputStream(uri)).use(::readKeyFile) }
            catch (_: Exception) { KeyFile.Rejected(unreadable) }
        }, success = { file ->
            when (file) {
                is KeyFile.PrivateKey -> pem = file.text
                is KeyFile.Rejected -> fileError = file.reason
            }
        })
    }
    val editable = !edits.busy && !reading.busy
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text("Import private key") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(name, { name = it }, enabled = !edits.busy, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                // Any type: key files rarely have one of their own.
                OutlinedButton(enabled = editable, onClick = {
                    try { chooser.launch(arrayOf("*/*")) }
                    catch (_: ActivityNotFoundException) { fileError = "This device has no file picker. You can still paste the key." }
                }) { Text("Choose file") }
                BusyStatus(reading, "Reading the file…")
                fileError?.let {
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(
                    pem, { pem = it; fileError = null },
                    enabled = editable,
                    label = { Text("Private key") },
                    placeholder = { Text("-----BEGIN OPENSSH PRIVATE KEY-----") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono),
                    // A password for the keyboard, so it doesn't learn or correct it. The field still takes several lines.
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password,
                    ),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 220.dp),
                )
                OutlinedTextField(
                    passphrase, { passphrase = it },
                    enabled = !edits.busy,
                    label = { Text("Passphrase (if any)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                BusyStatus(edits, "Importing…")
                edits.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(enabled = pem.isNotBlank() && editable, onClick = {
                val importName = name
                val importPem = pem
                val importPassphrase = passphrase.ifEmpty { null }
                edits.submit(scope, "Could not import that key. Check the key and passphrase, then try again.", work = {
                    importKey(importName, importPem, importPassphrase)
                }, success = { onDismiss() })
            }) { Text("Import") }
        },
        dismissButton = { TextButton(enabled = !edits.busy, onClick = ::dismiss) { Text("Cancel") } },
    )
}
