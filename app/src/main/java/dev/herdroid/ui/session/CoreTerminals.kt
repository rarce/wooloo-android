package dev.herdroid.ui.session

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.herdroid.herdr.CoreSession
import dev.herdroid.herdr.CoreSpace
import dev.herdroid.herdr.CoreStructure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun CoreTerminals(
    session: CoreSession,
    initialSpaceId: String? = null,
    onMutated: () -> Unit = {},
) {
    var spaces by remember { mutableStateOf(emptyList<CoreSpace>()) }
    var sizes by remember { mutableStateOf(emptyMap<String, CoreSession.Terminal>()) }
    var selectedSpaceId by rememberSaveable(initialSpaceId) { mutableStateOf(initialSpaceId) }
    var selected by rememberSaveable(initialSpaceId) { mutableStateOf<String?>(null) }
    var mode by rememberSaveable { mutableStateOf("Commands") }
    var screen by remember(selected) { mutableStateOf("") }
    var input by rememberSaveable(selected) { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var readError by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, session, selected, refresh, mode, initialSpaceId) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                try {
                    suspend fun updateList() {
                        val arrangement = session.arrangement()
                        spaces = arrangement.spaces
                        sizes = arrangement.terminals.associateBy { it.address }
                        loaded = true
                        if (initialSpaceId != null) {
                            selectedSpaceId = initialSpaceId
                            val scoped = spaces.firstOrNull { it.id == initialSpaceId }
                            if (selected !in scoped?.terminals.orEmpty()) {
                                selected = if (mode == "Commands") scoped?.terminals?.firstOrNull() else null
                            }
                        } else {
                            val owningSpace = selected?.let { addr -> spaces.firstOrNull { addr in it.terminals } }
                            if (owningSpace != null) {
                                selectedSpaceId = owningSpace.id
                            } else {
                                val targetSpace = spaces.firstOrNull { it.id == selectedSpaceId } ?: spaces.firstOrNull()
                                selectedSpaceId = targetSpace?.id
                                selected = if (mode == "Commands") targetSpace?.terminals?.firstOrNull() else null
                            }
                        }
                    }
                    if (mode != "Commands") {
                        session.changes().collect { updateList(); readError = null }
                    }
                    updateList()
                    val target = selected
                    if (target != null && mode == "Commands") screen = session.read(target)
                    readError = null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    readError = e.message
                }
                delay(2000)
            }
        }
    }

    fun act(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
                error = null
                refresh++
                onMutated()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message
            } finally {
                busy = false
            }
        }
    }

    val activeSpace = if (initialSpaceId != null) {
        spaces.firstOrNull { it.id == initialSpaceId }
    } else {
        spaces.firstOrNull { it.id == selectedSpaceId } ?: spaces.firstOrNull()
    }
    val visibleTerminals = activeSpace?.terminals.orEmpty()
    val allTerminals = if (initialSpaceId != null) visibleTerminals else spaces.flatMap { it.terminals }
    val showSpaces = initialSpaceId == null && (spaces.size > 1 || (spaces.size == 1 && spaces[0].id != CoreStructure.UNFILED_ID))

    Column(Modifier.fillMaxSize().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("herdr-core", style = MaterialTheme.typography.titleMedium)
            TextButton(enabled = !busy, onClick = { act { selected = session.newTerminal() } }) { Text("New terminal") }
        }
        if (showSpaces) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(spaces, key = { it.id }) { space ->
                FilterChip(
                    enabled = !busy,
                    selected = activeSpace?.id == space.id,
                    onClick = {
                        selectedSpaceId = space.id
                        if (selected !in space.terminals) {
                            selected = if (mode == "Commands") space.terminals.firstOrNull() else null
                        }
                    },
                    label = { Text(space.name) },
                )
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(visibleTerminals, key = { it }) { terminal ->
                val tabName = activeSpace?.tabNameOf(terminal)
                FilterChip(
                    enabled = !busy,
                    selected = selected == terminal,
                    onClick = { selected = terminal },
                    label = {
                        if (tabName != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(tabName)
                                Text(terminal, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else {
                            Text(terminal)
                        }
                    },
                )
            }
        }
        if (selected != null || mode != "Commands") Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (choice in listOf("Commands", "Live terminal", "Watch")) {
                FilterChip(selected = mode == choice, enabled = !busy, onClick = { mode = choice }, label = { Text(choice) })
            }
        }
        (error ?: readError)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val liveTarget = selected
        if (mode != "Commands") {
            if (liveTarget == null) {
                Text(if (!loaded) "Loading terminals…" else if (allTerminals.isEmpty()) "No live terminals" else "Select a terminal")
                return@Column
            }
            CoreLiveTerminal(session, liveTarget, mode == "Watch", sizes[liveTarget], Modifier.fillMaxWidth().weight(1f))
            return@Column
        }
        Text(if (!loaded) "Loading terminals…" else if (allTerminals.isEmpty()) "No live terminals" else screen,
            Modifier.weight(1f).verticalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace)
        val target = selected?.takeIf { it in allTerminals && readError == null }
        OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), enabled = target != null && !busy,
            label = { Text("Command") })
        Button(enabled = target != null && input.isNotBlank() && !busy, onClick = {
            if (target != null) act { session.send(target, input); input = "" }
        }) { Text("Send") }
    }
}
