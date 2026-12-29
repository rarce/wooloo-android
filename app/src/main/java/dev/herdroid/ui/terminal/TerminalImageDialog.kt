package dev.herdroid.ui.terminal

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.herdroid.terminal.KittyBitmaps
import dev.herdroid.terminal.KittyImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How an image that fits its view is enlarged: [scale] times around the view's centre, then moved by [offset]. */
internal data class ImageZoom(val scale: Float = 1f, val offset: Offset = Offset.Zero) {
    /**
     * After a gesture that zooms [by] around [at] and moves [pan], in a [view] that shows [image]: what is under the
     * fingers stays there, except that the image can't leave the view's edges behind it.
     */
    fun changed(at: Offset, pan: Offset, by: Float, view: Size, image: Size): ImageZoom {
        if (view.minDimension <= 0f || image.minDimension <= 0f) return this
        val next = (scale * by).coerceIn(1f, MAX_SCALE)
        val centre = at - Offset(view.width / 2, view.height / 2)
        val moved = (offset - centre) * (next / scale) + centre + pan
        val fit = minOf(view.width / image.width, view.height / image.height) * next
        val x = ((image.width * fit - view.width) / 2).coerceAtLeast(0f)
        val y = ((image.height * fit - view.height) / 2).coerceAtLeast(0f)
        return ImageZoom(next, Offset(moved.x.coerceIn(-x, x), moved.y.coerceIn(-y, y)))
    }

    /** A double tap: closer around [at], or back to the whole image. */
    fun toggled(at: Offset, view: Size, image: Size): ImageZoom =
        if (scale > 1f) ImageZoom() else changed(at, Offset.Zero, DOUBLE_TAP_SCALE, view, image)

    /** Keeps the current scale's offset within the edges of [view] (for example after rotation). */
    fun clamped(view: Size, image: Size): ImageZoom = changed(Offset.Zero, Offset.Zero, 1f, view, image)

    companion object {
        const val MAX_SCALE = 8f
        const val DOUBLE_TAP_SCALE = 3f
    }
}

/**
 * [image], which a program shows in the terminal over a few cells, as large as the screen. Pinch or double tap to zoom,
 * drag to move. It has the pixels that the program sent, which can be fewer than its file's.
 */
@Composable
internal fun TerminalImageDialog(image: KittyImage, onDismiss: () -> Unit) {
    val decoded by produceState<Result<Bitmap>?>(null, image) {
        value = withContext(Dispatchers.Default) { runCatching { checkNotNull(KittyBitmaps.decode(image)) } }
    }
    var zoom by remember(image) { mutableStateOf(ImageZoom()) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            val result = decoded
            val bitmap = result?.getOrNull()
            when {
                result == null -> CircularProgressIndicator()
                bitmap == null -> Text("Couldn't show this image", color = Color.White)
                else -> {
                    val size = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
                    Image(
                        bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                        contentDescription = "Terminal image, ${image.width} by ${image.height} pixels",
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.High,
                        modifier = Modifier
                            .fillMaxSize()
                            .onSizeChanged { if (zoom.scale > 1f) zoom = zoom.clamped(it.toSize(), size) }
                            .pointerInput(bitmap) {
                                detectTapGestures(onDoubleTap = { zoom = zoom.toggled(it, this.size.toSize(), size) })
                            }
                            .pointerInput(bitmap) {
                                detectTransformGestures { at, pan, by, _ ->
                                    zoom = zoom.changed(at, pan, by, this.size.toSize(), size)
                                }
                            }
                            .graphicsLayer {
                                scaleX = zoom.scale
                                scaleY = zoom.scale
                                translationX = zoom.offset.x
                                translationY = zoom.offset.y
                            },
                    )
                }
            }
            FilledTonalIconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp),
            ) { Icon(Icons.Outlined.Close, "Close image") }
        }
    }
}
