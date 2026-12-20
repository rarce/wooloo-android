package dev.herdroid.ui.session

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.ui.theme.LocalStatusColors
import dev.herdroid.ui.theme.Mono

/** One pane's place in a miniature, as fractions of the tab's area. */
private data class Tile(val paneId: String, val x: Float, val y: Float, val w: Float, val h: Float)

/** Pane geometry from herdr's layout; without one, the tab's panes side by side. */
private fun tiles(snapshot: SessionSnapshot, tabId: String): List<Tile> {
    val layout = snapshot.layout(tabId)
    val area = layout?.area
    if (layout != null && area != null && area.width > 0 && area.height > 0 && layout.panes.isNotEmpty()) {
        return layout.panes.map { pane ->
            Tile(
                pane.paneId,
                (pane.rect.x - area.x).toFloat() / area.width,
                (pane.rect.y - area.y).toFloat() / area.height,
                pane.rect.width.toFloat() / area.width,
                pane.rect.height.toFloat() / area.height,
            )
        }
    }
    val panes = snapshot.panesOf(tabId)
    return panes.mapIndexed { i, pane -> Tile(pane.paneId, i.toFloat() / panes.size, 0f, 1f / panes.size, 1f) }
}

/**
 * A miniature of a tab exactly as herdr lays it out, colored by agent state: the app's signature.
 * Blocked and done panes are solid; working has a yellow tint, idle a green outline. The size
 * comes from [modifier]; [highlightPaneId] gets a strong outline.
 */
@Composable
fun TabMiniature(
    snapshot: SessionSnapshot,
    tabId: String,
    modifier: Modifier = Modifier,
    highlightPaneId: String? = null,
    gap: Dp = 2.dp,
    corner: Dp = 4.dp,
    labels: Boolean = false,
    onPaneClick: ((String) -> Unit)? = null,
) {
    val status = LocalStatusColors.current
    val scheme = MaterialTheme.colorScheme
    val tiles = tiles(snapshot, tabId)
    BoxWithConstraints(modifier) {
        val shape = RoundedCornerShape(corner)
        val fullWidth = maxWidth
        val fullHeight = maxHeight
        if (tiles.isEmpty()) {
            Box(Modifier.size(maxWidth, maxHeight).border(1.dp, scheme.outlineVariant, shape))
        }
        tiles.forEach { tile ->
            androidx.compose.runtime.key(tile.paneId) {
                val pane = snapshot.pane(tile.paneId)
                val agent = snapshot.agentFor(tile.paneId)
                val state = agent?.agentStatus ?: pane?.agentStatus
                val solid = state != null && status.isSolid(state)
                val name = agent?.displayName ?: pane?.displayTitle ?: tile.paneId
                Box(
                    Modifier
                        .offset(maxWidth * tile.x, maxHeight * tile.y)
                        .size(maxWidth * tile.w, maxHeight * tile.h)
                        .padding(gap / 2)
                        .clip(shape)
                        .then(
                            when {
                                solid -> Modifier.background(status.of(state!!))
                                state == AgentStatus.WORKING -> Modifier
                                    .background(status.working.copy(alpha = 0.12f))
                                    // Full strength: a faded stroke falls under 3:1 in light mode.
                                    .border(1.dp, status.working, shape)
                                state == AgentStatus.IDLE -> Modifier.border(1.dp, status.idle, shape)
                                else -> Modifier.border(1.dp, status.unknown, shape)
                            }
                        )
                        .then(
                            if (tile.paneId == highlightPaneId) Modifier.border(2.dp, scheme.onSurface, shape) else Modifier
                        )
                        .then(
                            if (onPaneClick != null) {
                                Modifier
                                    .clickable { onPaneClick(tile.paneId) }
                                    .semantics { contentDescription = name + (state?.let { ", ${it.name.lowercase()}" } ?: "") }
                            } else Modifier
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    // As many whole lines as the tile has room for, at most two; none in a tile too small
                    // to hold one, rather than a label cut through its glyphs.
                    val labelStyle = MaterialTheme.typography.labelMedium
                    val height = fullHeight * tile.h - gap - 12.dp
                    val width = fullWidth * tile.w - gap - 16.dp
                    val roomLines = with(LocalDensity.current) {
                        if (width < labelStyle.fontSize.toDp() * 2) 0
                        else (height / labelStyle.lineHeight.toDp()).toInt().coerceIn(0, 2)
                    }
                    if (labels && roomLines > 0) {
                        Text(
                            name,
                            style = labelStyle,
                            fontWeight = if (solid) FontWeight.Bold else FontWeight.Medium,
                            fontFamily = if (agent == null) Mono else null,
                            color = when {
                                solid -> status.onSolid
                                agent != null -> scheme.onSurface
                                else -> scheme.onSurfaceVariant
                            },
                            maxLines = roomLines,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** The labelled, full-width miniature of a tab. Tap a pane to open it. */
@Composable
fun LayoutPreview(
    snapshot: SessionSnapshot,
    tabId: String,
    onOpenPane: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val area = snapshot.layout(tabId)?.area
    // Terminal cells are ~2x taller than wide; keep the preview's aspect honest but bounded.
    val aspect = area?.takeIf { it.height > 0 }?.let { it.width.toFloat() / (it.height * 2f) }?.coerceIn(1.6f, 3.2f) ?: 2.4f
    // At most [MaxPreviewHeight] tall: a phone-wide map would take a quarter of the screen to repeat
    // the list below. Capped, it is scaled down whole (narrower, centred), never stretched.
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    // Sized here, not by aspectRatio: under a height cap with the full width forced, that leaves
    // the tiles laid out for the uncapped height, spilling over what follows.
    val width = minOf(maxWidth, MaxPreviewHeight * aspect)
    TabMiniature(
        snapshot = snapshot,
        tabId = tabId,
        modifier = Modifier.size(width, width / aspect),
        highlightPaneId = snapshot.layout(tabId)?.focusedPaneId,
        gap = 4.dp,
        corner = 10.dp,
        labels = true,
        onPaneClick = onOpenPane,
    )
    }
}

/** The tallest a tab's layout preview gets: about a sixth of a phone's height. */
internal val MaxPreviewHeight = 150.dp

/** Small miniatures: a workspace's active tab, or an agent's tab with its pane outlined. */
val MiniatureRow = Modifier.size(56.dp, 36.dp)
