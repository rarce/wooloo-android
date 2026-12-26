package dev.herdroid.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.herdroid.HostLinkRequest
import dev.herdroid.OpenRequest
import dev.herdroid.data.HostLink
import dev.herdroid.app
import dev.herdroid.ui.hosts.HostEditScreen
import dev.herdroid.ui.hosts.HostsScreen
import dev.herdroid.ui.hosts.KeysScreen
import dev.herdroid.ui.hosts.ScanQrScreen
import dev.herdroid.ui.session.SessionScreen
import dev.herdroid.ui.session.SpaceScreen
import dev.herdroid.ui.terminal.TerminalScreen
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Base64

internal object Routes {
    const val HOSTS = "hosts"
    const val EDIT = "edit?hostId={hostId}&link={link}"
    const val KEYS = "keys?import={import}"
    const val SETTINGS = "settings"
    const val HELP = "help"
    const val TERMINAL_KEYS = "terminal-keys"
    const val SCAN = "scan"
    const val SESSION = "session/{hostId}"
    const val SPACE = "space/{hostId}/{workspaceId}"
    const val TERMINAL = "terminal/{hostId}/{paneId}"

    fun encodeArg(value: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))

    fun decodeArg(encoded: String?): String =
        if (encoded.isNullOrEmpty()) ""
        else runCatching {
            String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8)
        }.getOrDefault("")

    fun edit(hostId: String?) = if (hostId == null) "edit" else "edit?hostId=$hostId"
    // Base64url so the link's own escaping survives navigation's query decoding untouched.
    fun edit(hostId: String?, link: String): String {
        val encoded = encodeArg(link)
        return if (hostId == null) "edit?link=$encoded" else "edit?hostId=$hostId&link=$encoded"
    }
    fun keys(import: Boolean = false) = "keys?import=$import"
    fun session(hostId: String) = "session/$hostId"
    fun space(hostId: String, workspaceId: String) = "space/$hostId/${encodeArg(workspaceId)}"
    fun terminal(hostId: String, paneId: String) = "terminal/$hostId/${encodeArg(paneId)}"
}

@Composable
fun WoolooMobileRoot(openRequests: MutableStateFlow<OpenRequest?>, hostLinks: MutableStateFlow<HostLinkRequest?>) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val currentEntry by nav.currentBackStackEntryAsState()

    // Selection screens must not inherit the terminal's or an editor's input focus/IME.
    // Run only on navigation so dialogs and data fields can still request the keyboard.
    LaunchedEffect(currentEntry) {
        when (currentEntry?.destination?.route) {
            Routes.HOSTS, Routes.SESSION, Routes.SPACE -> {
                focusManager.clearFocus(force = true)
                keyboard?.hide()
            }
        }
    }

    val request by openRequests.collectAsState()
    val hostLink by hostLinks.collectAsState()

    fun openHostLink(raw: String) {
        val link = HostLink.parse(raw)
        if (link == null) {
            scope.launch { snackbar.showSnackbar("That machine link isn't valid") }
            return
        }
        val existing = link.findExisting(context.app.hosts.hosts.value)
        nav.navigate(Routes.edit(existing?.id, raw)) { popUpTo(Routes.HOSTS) }
    }

    // Notification tap: jump straight to the agent's pane.
    LaunchedEffect(request) {
        val r = request ?: return@LaunchedEffect
        openRequests.value = null
        if (context.app.hosts.get(r.hostId) == null) return@LaunchedEffect
        // Host › space › agent, so back walks up the same hierarchy.
        nav.navigate(Routes.session(r.hostId)) { popUpTo(Routes.HOSTS) }
        r.workspaceId?.let { nav.navigate(Routes.space(r.hostId, it)) }
        r.paneId?.let { nav.navigate(Routes.terminal(r.hostId, it)) }
    }

    // herdroid://add-host link: open the editor prefilled, refreshing the matching machine if there is one.
    LaunchedEffect(hostLink) {
        val r = hostLink ?: return@LaunchedEffect
        hostLinks.value = null
        openHostLink(r.link)
    }

    UpdatePrompt(context.app.updater)

    Box(Modifier.fillMaxSize()) {
        NavHost(
            navController = nav,
            startDestination = Routes.HOSTS,
            enterTransition = { slideInHorizontally { it / 4 } + fadeIn() },
            exitTransition = { fadeOut() },
            popEnterTransition = { fadeIn() },
            popExitTransition = { slideOutHorizontally { it / 4 } + fadeOut() },
        ) {
            composable(Routes.HOSTS) {
                HostsScreen(
                    onOpenAgent = { hostId, paneId ->
                        nav.navigate(Routes.session(hostId)) { popUpTo(Routes.HOSTS) }
                        nav.navigate(Routes.terminal(hostId, paneId))
                    },
                    onOpenHost = { nav.navigate(Routes.session(it)) },
                    onAddHost = { nav.navigate(Routes.edit(null)) },
                    onScanQr = { nav.navigate(Routes.SCAN) },
                    onEditHost = { nav.navigate(Routes.edit(it)) },
                    onKeys = { nav.navigate(Routes.keys()) },
                    onSettings = { nav.navigate(Routes.SETTINGS) },
                )
            }
            composable(Routes.SCAN) {
                ScanQrScreen(onBack = { nav.popBackStack() }, onScanned = ::openHostLink)
            }
            composable(
                Routes.EDIT,
                arguments = listOf(
                    navArgument("hostId") { type = NavType.StringType; nullable = true },
                    navArgument("link") { type = NavType.StringType; nullable = true },
                ),
            ) { entry ->
                HostEditScreen(
                    hostId = entry.arguments?.getString("hostId"),
                    link = entry.arguments?.getString("link")?.let { String(Base64.getUrlDecoder().decode(it)) },
                    onDone = { savedId, connect ->
                        if (connect && savedId != null) {
                            context.app.connections.get(savedId)?.retryNow()
                            nav.navigate(Routes.session(savedId)) {
                                popUpTo(Routes.HOSTS) { inclusive = false }
                                launchSingleTop = true
                            }
                        } else {
                            nav.popBackStack()
                        }
                    },
                    onImportKey = { nav.navigate(Routes.keys(import = true)) },
                    // Scanning replaces this editor: a scanned link opens its own, prefilled.
                    onScanQr = { nav.navigate(Routes.SCAN) { popUpTo(Routes.HOSTS) } },
                )
            }
            composable(
                Routes.KEYS,
                arguments = listOf(navArgument("import") { type = NavType.BoolType; defaultValue = false }),
            ) { entry ->
                KeysScreen(onBack = { nav.popBackStack() }, startWithImport = entry.arguments?.getBoolean("import") == true)
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(onBack = { nav.popBackStack() }, onOpenDemo = { hostId ->
                    nav.popBackStack()
                    nav.navigate(Routes.session(hostId)) { launchSingleTop = true }
                }, onOpenHelp = { nav.navigate(Routes.HELP) { launchSingleTop = true } },
                    onOpenKeys = { nav.navigate(Routes.TERMINAL_KEYS) { launchSingleTop = true } })
            }
            composable(Routes.TERMINAL_KEYS) { TerminalKeysScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.HELP) { HelpScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.SESSION) { entry ->
                val hostId = entry.arguments?.getString("hostId").orEmpty()
                SessionScreen(
                    hostId = hostId,
                    onBack = { nav.popBackStack() },
                    onOpenSpace = { nav.navigate(Routes.space(hostId, it)) },
                    onEditHost = { nav.navigate(Routes.edit(hostId)) },
                )
            }
            composable(Routes.SPACE) { entry ->
                val hostId = entry.arguments?.getString("hostId").orEmpty()
                val workspaceId = Routes.decodeArg(entry.arguments?.getString("workspaceId"))
                SpaceScreen(
                    hostId = hostId,
                    workspaceId = workspaceId,
                    onBack = { nav.popBackStack() },
                    onOpenPane = { nav.navigate(Routes.terminal(hostId, it)) },
                    onEditHost = { nav.navigate(Routes.edit(hostId)) },
                )
            }
            composable(Routes.TERMINAL) { entry ->
                val hostId = entry.arguments?.getString("hostId").orEmpty()
                val paneId = Routes.decodeArg(entry.arguments?.getString("paneId"))
                TerminalScreen(
                    hostId = hostId,
                    initialPaneId = paneId,
                    onBack = { if (nav.currentBackStackEntry == entry) nav.popBackStack() },
                    onEditKeys = { nav.navigate(Routes.TERMINAL_KEYS) { launchSingleTop = true } },
                    onPaneClosed = {
                        if (nav.currentBackStackEntry == entry) {
                            nav.popBackStack()
                            scope.launch { snackbar.showSnackbar("That pane was closed") }
                        }
                    },
                    // An agent in another space: re-enter through that space so back stays honest.
                    onOpenInSpace = { workspaceId, otherPane ->
                        val popTarget = if (runCatching { nav.getBackStackEntry(Routes.SESSION) }.isSuccess) {
                            Routes.SESSION
                        } else {
                            Routes.HOSTS
                        }
                        nav.navigate(Routes.space(hostId, workspaceId)) { popUpTo(popTarget) }
                        nav.navigate(Routes.terminal(hostId, otherPane))
                    },
                    onEditHost = { nav.navigate(Routes.edit(hostId)) },
                )
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding())
    }
}
