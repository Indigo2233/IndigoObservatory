package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.media_detail_fit
import com.indigo.mobileobservatory.remote.shared.resources.media_detail_one_to_one
import com.indigo.mobileobservatory.remote.shared.resources.observatory_media_fullscreen
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * In-page image inspection surface shared by remote and Web media detail.
 * Fit, 1:1, centroid-anchored pinch, bounded pan and double-tap match the
 * native media inspection viewer.
 */
@Composable
fun ObservatoryZoomableImage(
    image: ImageBitmap,
    imageDescription: String,
    zoomState: ObservatoryImageZoomState,
    modifier: Modifier = Modifier,
    onOpenFullscreen: (() -> Unit)? = null
) {
    val imageWidth = image.width.toFloat()
    val imageHeight = image.height.toFloat()
    var viewport by remember(image) { mutableStateOf(IntSize.Zero) }
    val fit = ObservatoryImageZoomMath.fitScale(
        viewport.width.toFloat(),
        viewport.height.toFloat(),
        imageWidth,
        imageHeight
    )
    val fitDescription = stringResource(Res.string.media_detail_fit)
    val oneToOneDescription = stringResource(Res.string.media_detail_one_to_one)
    val fullscreenDescription = stringResource(Res.string.observatory_media_fullscreen)
    var lastImage by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(image) {
        val previous = lastImage
        lastImage = image
        if (previous != null && previous !== image) zoomState.resetZoom()
    }
    LaunchedEffect(viewport, image) {
        if (viewport != IntSize.Zero) {
            zoomState.clamp(viewport.width.toFloat(), viewport.height.toFloat(), imageWidth, imageHeight)
        }
    }

    Column(
        modifier = modifier
            .background(Color.Black)
            .clipToBounds()
            .testTag("media-image-zoom")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { zoomState.resetZoom() },
                    enabled = fit > 0f,
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                    modifier = Modifier.testTag("media-image-fit")
                ) { Text(fitDescription) }
                TextButton(
                    onClick = { zoomState.oneToOne(fit) },
                    enabled = fit > 0f,
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                    modifier = Modifier.testTag("media-image-one-to-one")
                ) { Text(oneToOneDescription) }
                if (onOpenFullscreen != null) {
                    IconButton(
                        onClick = {
                            zoomState.resetZoom()
                            onOpenFullscreen()
                        },
                        modifier = Modifier.size(44.dp).testTag("media-image-fullscreen")
                    ) {
                        Icon(Icons.Default.Fullscreen, fullscreenDescription, tint = Color.White)
                    }
                }
            }
            Text(
                text = if (fit > 0f) "${ObservatoryImageZoomMath.pixelPercent(fit, zoomState.zoom)}%" else "",
                color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.padding(end = 8.dp).testTag("media-image-zoom-level")
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .onSizeChanged { viewport = it }
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .testTag("media-image-zoom-surface")
                    .semantics {
                        contentDescription = imageDescription
                        stateDescription = "zoom=${(zoomState.zoom * 1000f).roundToInt()} " +
                            "pixelScale=${ObservatoryImageZoomMath.pixelPercent(fit, zoomState.zoom)} " +
                            "panX=${(zoomState.panX * 1000f).roundToInt()} " +
                            "panY=${(zoomState.panY * 1000f).roundToInt()}"
                    }
                    .pointerInput(image, zoomState) {
                        detectTransformGestures { centroid, pan, zoomChange, _ ->
                            zoomState.applyGesture(
                                centroid = centroid,
                                pan = pan,
                                zoomChange = zoomChange,
                                rotationChange = 0f,
                                viewportWidth = size.width.toFloat(),
                                viewportHeight = size.height.toFloat(),
                                imageWidth = imageWidth,
                                imageHeight = imageHeight
                            )
                        }
                    }
                    .pointerInput(image, zoomState) {
                        detectTapGestures(onDoubleTap = {
                            val currentFit = ObservatoryImageZoomMath.fitScale(
                                size.width.toFloat(),
                                size.height.toFloat(),
                                imageWidth,
                                imageHeight
                            )
                            zoomState.toggleDoubleTap(currentFit)
                        })
                    }
            ) {
                val drawFit = ObservatoryImageZoomMath.fitScale(
                    size.width,
                    size.height,
                    imageWidth,
                    imageHeight
                )
                if (drawFit <= 0f) return@Canvas
                val drawWidth = (imageWidth * drawFit * zoomState.zoom).roundToInt().coerceAtLeast(1)
                val drawHeight = (imageHeight * drawFit * zoomState.zoom).roundToInt().coerceAtLeast(1)
                val drawOffset = IntOffset(
                    ((size.width - drawWidth) / 2f + zoomState.panX * size.width).roundToInt(),
                    ((size.height - drawHeight) / 2f + zoomState.panY * size.height).roundToInt()
                )
                drawImage(
                    image = image,
                    dstOffset = drawOffset,
                    dstSize = IntSize(drawWidth, drawHeight)
                )
            }
        }
    }
}
