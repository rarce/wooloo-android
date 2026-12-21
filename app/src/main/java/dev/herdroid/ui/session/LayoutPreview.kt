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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.ui.theme.LocalStatusColors
import dev.herdroid.ui.theme.Mono

/** One pane's place in a miniature, as fractions of the tab's area. */
private data class Tile(val paneId: String, val x: Float, val y: Float, val w: Float, val h: Float)

/**
 * Each pane's number in its tab: its 1-based place in the tab's pane order, the order the space
 * screen lists them in (herdr's layout, top to bottom then left to right; herdr's own order without a
 * layout). The map, the rows and the terminal's switcher all show it, so a tile, a row and a chip can
 * be matched, and identical shells told apart. A tab with one pane has no numbers.
 */
fun SessionSnapshot.paneNumbers(tabId: String): Map<String, Int> {
    val panes = panesOf(tabId)
    if (panes.size < 2) return emptyMap()
    return panes.mapIndexed { index, pane -> pane.paneId to index + 1 }.toMap()
}

/** How a pane's number is announced, before its name. */
internal fun paneNumberDescription(number: Int) = "Pane $number"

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
    val numbers = if (labels) snapshot.paneNumbers(tabId) else emptyMap()
    val labelStyle = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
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
                val number = numbers[tile.paneId]
                // One line, in a tile at least that tall: top-left with room to spare, else centred.
                val tileHeight = fullHeight * tile.h - gap
                val tileWidth = fullWidth * tile.w - gap
                val line = with(density) { labelStyle.lineHeight.toDp() }
                val roomy = tileHeight >= line + 12.dp
                val padH = if (roomy) 8.dp else 6.dp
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
                                    .semantics {
                                        contentDescription = listOfNotNull(number?.let(::paneNumberDescription), name).joinToString(", ") +
                                            (state?.let { ", ${it.name.lowercase()}" } ?: "")
                                    }
                            } else Modifier
                        )
                        .padding(horizontal = padH, vertical = if (roomy) 6.dp else 0.dp),
                    contentAlignment = if (roomy) Alignment.TopStart else Alignment.CenterStart,
                ) {
                    if (labels) {
                        val color = when {
                            solid -> status.onSolid
                            agent != null -> scheme.onSurface
                            else -> scheme.onSurfaceVariant
                        }
                        val width = tileWidth - padH * 2
                        val numberText = number?.toString()
                        val numberWidth = numberText?.let { with(density) { measurer.measure(it, labelStyle.copy(fontFamily = Mono, fontWeight = FontWeight.Bold)).size.width.toDp() } } ?: 0.dp
                        val spacing = if (numberText != null) 5.dp else 0.dp
                        // A name shows only if a few of its letters fit beside the number; cut in the
                        // middle of a word it would read as another name. Otherwise the number alone.
                        val shortName = if (name.length > 4) name.take(3) + "…" else name
                        val shortWidth = with(density) { measurer.measure(shortName, labelStyle).size.width.toDp() }
                        val showName = tileHeight >= line && width - numberWidth - spacing >= shortWidth
                        Row(horizontalArrangement = Arrangement.spacedBy(spacing), verticalAlignment = Alignment.CenterVertically) {
                            if (numberText != null) {
                                Text(
                                    numberText,
                                    style = labelStyle,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = Mono,
                                    color = color,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.clearAndSetSemantics {},
                                )
                            }
                            if (showName) {
                                Text(
                                    name,
                                    style = labelStyle,
                                    fontWeight = if (solid) FontWeight.Bold else FontWeight.Medium,
                                    fontFamily = if (agent == null) Mono else null,
                                    color = color,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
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
    val tiles = tiles(snapshot, tabId)
    val line = with(LocalDensity.current) { MaterialTheme.typography.labelMedium.lineHeight.toDp() }
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // Sized here, not by aspectRatio: under a height cap with the full width forced, that leaves
        // the tiles laid out for the uncapped height, spilling over what follows.
        val honest = minOf(maxWidth / aspect, MaxPreviewHeight)
        val (width, height) = if (tiles.size <= 3) {
            // Two or three panes: at most [MaxPreviewHeight] tall, scaled down whole, never stretched.
            honest * aspect to honest
        } else {
            // More: the readable width, and tall enough for the thinnest tile to hold its number,
            // up to [MaxGrownPreviewHeight]. Proportions bend, the arrangement stays herdr's.
            val thinnest = tiles.minOf { it.h }.coerceAtLeast(0.01f)
            val minTile = maxOf(MinTileHeight, line + 4.dp)
            maxWidth to ((minTile + 4.dp) / thinnest).coerceIn(honest, MaxGrownPreviewHeight).coerceAtLeast(honest)
        }
        TabMiniature(
            snapshot = snapshot,
            tabId = tabId,
            modifier = Modifier.size(width, height),
            highlightPaneId = snapshot.layout(tabId)?.focusedPaneId,
            gap = 4.dp,
            corner = 10.dp,
            labels = true,
            onPaneClick = onOpenPane,
        )
    }
}

/** The tallest a two- or three-pane tab's layout preview gets: about a sixth of a phone's height. */
internal val MaxPreviewHeight = 150.dp

/** The tallest a preview grows so that a tab with many stacked panes keeps each tile readable. */
internal val MaxGrownPreviewHeight = 220.dp

/** The least height a tile is given room for, at default text size. */
internal val MinTileHeight = 24.dp

/** Small miniatures: a workspace's active tab, or an agent's tab with its pane outlined. */
val MiniatureRow = Modifier.size(56.dp, 36.dp)
