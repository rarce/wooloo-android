package dev.herdroid.ui.terminal

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.herdroid.app
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.data.quotaConsentKey
import dev.herdroid.herdr.AgentProvider
import dev.herdroid.herdr.HostStats
import kotlinx.coroutines.delay

/** Host resources (with GPUs when the host has any) and remaining quota for the provider running in this pane. */
@Composable
internal fun PaneMetrics(connection: HerdrConnection, agent: String?) {
    val approved by LocalContext.current.app.preferences.agentQuotaContexts.collectAsState()
    val status by connection.status.collectAsState()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val contextKey = connection.activeProfile?.let(::quotaConsentKey)
    val active = status == ConnectionStatus.Connected && lifecycle == Lifecycle.State.RESUMED
    // Nothing is signed in on the demo machine.
    val provider = if (connection.profile.demo) null else paneProvider(agent)
    var stats by remember(connection, contextKey) { mutableStateOf<HostStats?>(null) }
    LaunchedEffect(connection, contextKey, active) {
        if (!active) return@LaunchedEffect
        while (true) {
            connection.sampleHost()
                .onSuccess { if (connection.activeProfile?.let(::quotaConsentKey) == contextKey) stats = HostStats.from(it, stats) }
                .onFailure { stats = null }
            delay(5_000)
        }
    }
    val monitor = connection.quotas
    val enabled = contextKey != null && contextKey in approved
    val polling = active && enabled && provider != null
    DisposableEffect(monitor, polling, contextKey) {
        if (polling) monitor.acquire()
        onDispose { if (polling) monitor.release() }
    }
    val states by monitor.states.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000)
        }
    }
    PaneMetricsContent(
        if (active) stats else null,
        paneQuotaText(provider, states[provider], enabled, active, now),
    )
}

/**
 * The metrics on one line, never more, at any font scale: as many as fit in the header's slot (150 dp,
 * less with large text or on a narrow screen), dropped by [metricSegments]' priority and shown in
 * their usual order. None fit: nothing shows, rather than a row of its own pushing the terminal down.
 */
@Composable
internal fun PaneMetricsContent(stats: HostStats?, quotaText: String?) {
    val segments = metricSegments(stats, quotaText)
    if (segments.isEmpty()) return
    val density = LocalDensity.current
    val compact = density.fontScale > 1.3f || LocalConfiguration.current.screenWidthDp < 360
    val style = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.widthIn(max = if (compact) 124.dp else 150.dp).padding(horizontal = 6.dp)) {
        val room = constraints.maxWidth
        val text = fitMetrics(segments) { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width <= room }
        if (text != null) Text(
            text,
            style = style,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
