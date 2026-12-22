package dev.herdroid.ui.terminal

import dev.herdroid.connection.AgentQuotaMonitor
import dev.herdroid.herdr.AgentProvider
import dev.herdroid.herdr.HostStats
import kotlin.math.roundToInt

internal fun paneProvider(agent: String?): AgentProvider? = when (agent?.trim()?.lowercase()) {
    "claude", "claude-code", "claude_code" -> AgentProvider.CLAUDE
    "codex" -> AgentProvider.CODEX
    else -> null
}

internal fun metricPercent(value: Double?): String =
    value?.takeIf { it.isFinite() }?.let { "${(it.coerceIn(0.0, 1.0) * 100).roundToInt()}%" } ?: "–"

/** "CPU 12% · RAM 40%", with only the readings there are so far; null before any. */
internal fun hostMetricText(stats: HostStats?): String? =
    listOfNotNull(
        stats?.cpuUsage?.takeIf { it.isFinite() }?.let { "CPU ${metricPercent(it)}" },
        stats?.memoryFraction?.takeIf { it.isFinite() }?.let { "RAM ${metricPercent(it)}" },
    ).joinToString(" · ").ifEmpty { null }

/** "GPU 37%", or the mean with a count ("GPU 50% ×2"); null when the host reports no GPU. */
internal fun gpuMetricText(stats: HostStats?): String? {
    val gpus = stats?.sample?.gpus.orEmpty()
    if (gpus.isEmpty()) return null
    return "GPU ${metricPercent(stats?.gpuUsage)}" + if (gpus.size > 1) " ×${gpus.size}" else ""
}

/** Never substitutes another provider's quota, or presents missing/stale data as available capacity. */
internal fun paneQuotaText(
    provider: AgentProvider?,
    state: AgentQuotaMonitor.State?,
    enabled: Boolean,
    active: Boolean,
    now: Long,
): String? {
    provider ?: return null
    if (!enabled) return "${provider.title} quota off"
    val windows = if (active && state?.failure == null) state?.quota?.windows.orEmpty() else emptyList()
    if (windows.isEmpty()) return "${provider.title} quota –"
    return provider.title + " " + windows.joinToString(" · ", postfix = " left") {
        "${it.label} ${metricPercent(1.0 - it.usedFraction(now))}"
    }
}

/** One reading of the header's metrics line; a lower [priority] stays longer when space runs out. */
internal data class MetricSegment(val text: String, val priority: Int)

/**
 * The header's readings in their order: CPU, RAM, GPU, then this agent's quota. When space runs out
 * the remaining quota stays longest (it is about the agent in this pane), then CPU, RAM and GPU; a
 * quota that is only "off" or "–" goes first.
 */
internal fun metricSegments(stats: HostStats?, quotaText: String?): List<MetricSegment> = listOfNotNull(
    stats?.cpuUsage?.takeIf { it.isFinite() }?.let { MetricSegment("CPU ${metricPercent(it)}", 1) },
    stats?.memoryFraction?.takeIf { it.isFinite() }?.let { MetricSegment("RAM ${metricPercent(it)}", 2) },
    gpuMetricText(stats)?.let { MetricSegment(it, 3) },
    quotaText?.let { MetricSegment(it, if (it.endsWith(" left")) 0 else 4) },
)

/**
 * The most readings that [fits] on one line, taken by priority and joined in their order with " · ";
 * null when not even the first fits.
 */
internal fun fitMetrics(segments: List<MetricSegment>, fits: (String) -> Boolean): String? {
    val kept = HashSet<MetricSegment>()
    for (segment in segments.sortedBy { it.priority }) {
        if (fits(segments.filter { it in kept || it === segment }.joinToString(" · ") { it.text })) kept += segment
    }
    return segments.filter { it in kept }.joinToString(" · ") { it.text }.ifEmpty { null }
}
