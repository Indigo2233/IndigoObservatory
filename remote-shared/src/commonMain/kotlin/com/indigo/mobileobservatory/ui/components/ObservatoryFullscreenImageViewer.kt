package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Rotate90DegreesCcw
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.media_detail_fit
import com.indigo.mobileobservatory.remote.shared.resources.media_detail_one_to_one
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@Composable
fun ObservatoryFullscreenImageViewer(
    image: ImageBitmap,
    onDismiss: () -> Unit,
    rotateDescription: String,
    closeDescription: String,
    modifier: Modifier = Modifier,
    initialRotationDeg: Int = 0
) {
    val zoomSaver = remember { ObservatoryImageZoomState.saver() }
    val zoomState = rememberSaveable(saver = zoomSaver) {
        ObservatoryImageZoomState(initialRotationDeg)
    }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val imageWidth = image.width.toFloat()
    val imageHeight = image.height.toFloat()
    val fit = ObservatoryImageZoomMath.fitScale(
        viewport.width.toFloat(),
        viewport.height.toFloat(),
        imageWidth,
        imageHeight,
        zoomState.rotation
    )
    val fitDescription = stringResource(Res.string.media_detail_fit)
    val oneToOneDescription = stringResource(Res.string.media_detail_one_to_one)
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(viewport, image, zoomState.rotation) {
        if (viewport != IntSize.Zero) {
            zoomState.clamp(viewport.width.toFloat(), viewport.height.toFloat(), imageWidth, imageHeight)
        }
    }

    Box(
        modifier = modifier
            .background(Color.Black)
            .clipToBounds()
            .testTag("fullscreen-image-viewer")
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { viewport = it }
                .testTag("fullscreen-image-surface")
                .semantics {
                    contentDescription = "fullscreen-image-state"
                    stateDescription = "scale=${(zoomState.zoom * 1000f).roundToInt()} " +
                        "rotation=${zoomState.rotation} " +
                        "offsetX=${(zoomState.panX * viewport.width).roundToInt()} " +
                        "offsetY=${(zoomState.panY * viewport.height).roundToInt()}"
                }
                .pointerInput(image, zoomState) {
                    detectTransformGestures { centroid, pan, zoomChange, rotationChange ->
                        zoomState.applyGesture(
                            centroid = centroid,
                            pan = pan,
                            zoomChange = zoomChange,
                            rotationChange = rotationChange,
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
                            imageHeight,
                            zoomState.rotation
                        )
                        zoomState.toggleDoubleTap(currentFit, resetRotationOnReset = true)
                    })
                }
        ) {
            val drawFit = ObservatoryImageZoomMath.fitScale(
                size.width,
                size.height,
                imageWidth,
                imageHeight,
                zoomState.rotation
            )
            if (drawFit <= 0f) return@Canvas
            val displayScale = drawFit * zoomState.zoom
            val centerX = size.width / 2f + zoomState.panX * size.width
            val centerY = size.height / 2f + zoomState.panY * size.height
            withTransform({
                translate(centerX, centerY)
                rotate(zoomState.rotation.toFloat(), pivot = Offset.Zero)
                scale(displayScale, displayScale, pivot = Offset.Zero)
                translate(-imageWidth / 2f, -imageHeight / 2f)
            }) {
                drawImage(image)
            }
        }
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .background(Color(0x66000000))
                .padding(horizontal = 4.dp),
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
                    modifier = Modifier.testTag("fullscreen-image-fit")
                ) { Text(fitDescription) }
                TextButton(
                    onClick = { zoomState.oneToOne(fit) },
                    enabled = fit > 0f,
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                    modifier = Modifier.testTag("fullscreen-image-one-to-one")
                ) { Text(oneToOneDescription) }
                if (fit > 0f) {
                    Text(
                        text = "${ObservatoryImageZoomMath.pixelPercent(fit, zoomState.zoom)}%",
                        color = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.padding(horizontal = 6.dp).testTag("fullscreen-image-zoom")
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        zoomState.rotateClockwise(
                            viewport.width.toFloat(),
                            viewport.height.toFloat(),
                            imageWidth,
                            imageHeight
                        )
                    },
                    modifier = Modifier.size(48.dp).testTag("fullscreen-image-rotate")
                ) {
                    Icon(
                        Icons.Default.Rotate90DegreesCcw,
                        rotateDescription,
                        tint = Color.White
                    )
                }
                IconButton(
                    onClick = { currentOnDismiss() },
                    modifier = Modifier.size(48.dp).testTag("fullscreen-image-close")
                ) {
                    Icon(Icons.Default.Close, closeDescription, tint = Color.White)
                }
            }
        }
    }
}
