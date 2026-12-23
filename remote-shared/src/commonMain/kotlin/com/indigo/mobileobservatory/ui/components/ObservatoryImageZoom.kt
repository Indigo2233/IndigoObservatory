package com.indigo.mobileobservatory.ui.components

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** Fit-relative zoom and viewport-normalized pan for one displayed image. */
data class ObservatoryImageZoomTransform(
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f
)

/**
 * Shared image inspection math matching the native media inspection viewer:
 * fit, 1:1, centroid-anchored pinch and bounded pan.
 */
object ObservatoryImageZoomMath {
    const val MIN_ZOOM: Float = 0.5f
    const val DEFAULT_MAX_ZOOM: Float = 12f
    const val ONE_TO_ONE_MIN_MAX_ZOOM: Float = 4f

    fun fitScale(
        viewportWidth: Float,
        viewportHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        rotationDeg: Int = 0
    ): Float {
        if (viewportWidth <= 0f || viewportHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) return 0f
        val swapped = normalizeRotation(rotationDeg) % 180 != 0
        val effectiveWidth = if (swapped) imageHeight else imageWidth
        val effectiveHeight = if (swapped) imageWidth else imageHeight
        return min(viewportWidth / effectiveWidth, viewportHeight / effectiveHeight)
    }

    fun maxZoom(fit: Float): Float =
        if (fit > 0f) maxOf(DEFAULT_MAX_ZOOM, ONE_TO_ONE_MIN_MAX_ZOOM / fit) else DEFAULT_MAX_ZOOM

    /** Small images in large viewports can place 1:1 below the half-fit zoom floor. */
    fun minZoom(fit: Float): Float =
        if (fit > 0f) minOf(MIN_ZOOM, 1f / fit) else MIN_ZOOM

    fun maxPan(
        viewportWidth: Float,
        viewportHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        fit: Float,
        zoom: Float,
        rotationDeg: Int = 0
    ): Offset {
        if (viewportWidth <= 0f || viewportHeight <= 0f || fit <= 0f) return Offset.Zero
        val swapped = normalizeRotation(rotationDeg) % 180 != 0
        val effectiveWidth = if (swapped) imageHeight else imageWidth
        val effectiveHeight = if (swapped) imageWidth else imageHeight
        val scaledWidth = effectiveWidth * fit * zoom
        val scaledHeight = effectiveHeight * fit * zoom
        return Offset(
            ((scaledWidth / viewportWidth - 1f).coerceAtLeast(0f)) / 2f,
            ((scaledHeight / viewportHeight - 1f).coerceAtLeast(0f)) / 2f
        )
    }

    fun clamp(
        transform: ObservatoryImageZoomTransform,
        viewportWidth: Float,
        viewportHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        rotationDeg: Int = 0
    ): ObservatoryImageZoomTransform {
        val fit = fitScale(viewportWidth, viewportHeight, imageWidth, imageHeight, rotationDeg)
        if (fit <= 0f) return transform
        val limit = maxPan(viewportWidth, viewportHeight, imageWidth, imageHeight, fit, transform.zoom, rotationDeg)
        return transform.copy(
            panX = transform.panX.coerceIn(-limit.x, limit.x).normalizedZero(),
            panY = transform.panY.coerceIn(-limit.y, limit.y).normalizedZero()
        )
    }

    fun oneToOne(fit: Float): ObservatoryImageZoomTransform =
        ObservatoryImageZoomTransform(
            zoom = if (fit > 0f) 1f / fit else 1f,
            panX = 0f,
            panY = 0f
        )

    fun applyGesture(
        current: ObservatoryImageZoomTransform,
        centroid: Offset,
        pan: Offset,
        zoomChange: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        rotationDeg: Int = 0
    ): ObservatoryImageZoomTransform {
        val fit = fitScale(viewportWidth, viewportHeight, imageWidth, imageHeight, rotationDeg)
        if (fit <= 0f || !zoomChange.isFinite() || zoomChange <= 0f) return current
        val newZoom = (current.zoom * zoomChange).coerceIn(minZoom(fit), maxZoom(fit))
        val ratio = newZoom / current.zoom
        val center = Offset(viewportWidth / 2f, viewportHeight / 2f)
        val shifted = centroid - center
        val nextPanX = ((current.panX * viewportWidth - shifted.x) * ratio + shifted.x + pan.x) / viewportWidth
        val nextPanY = ((current.panY * viewportHeight - shifted.y) * ratio + shifted.y + pan.y) / viewportHeight
        val limit = maxPan(viewportWidth, viewportHeight, imageWidth, imageHeight, fit, newZoom, rotationDeg)
        return ObservatoryImageZoomTransform(
            zoom = newZoom,
            panX = nextPanX.coerceIn(-limit.x, limit.x).normalizedZero(),
            panY = nextPanY.coerceIn(-limit.y, limit.y).normalizedZero()
        )
    }

    fun pixelPercent(fit: Float, zoom: Float): Int =
        (fit * zoom * 100f).roundToInt()

    fun normalizeRotation(deg: Int): Int = ((deg % 360) + 360) % 360

    private fun Float.normalizedZero(): Float = if (this == 0f) 0f else this
}

@Stable
class ObservatoryImageZoomState(
    val initialRotationDeg: Int = 0,
    zoom: Float = 1f,
    panX: Float = 0f,
    panY: Float = 0f,
    rotationDeg: Int = initialRotationDeg
) {
    var zoom by mutableFloatStateOf(zoom)
        private set
    var panX by mutableFloatStateOf(panX)
        private set
    var panY by mutableFloatStateOf(panY)
        private set
    var rotation by mutableIntStateOf(ObservatoryImageZoomMath.normalizeRotation(rotationDeg))
        private set

    val isTransformed: Boolean
        get() = abs(zoom - 1f) > 0.0001f || abs(panX) > 0.0001f || abs(panY) > 0.0001f

    val isFullyFitted: Boolean
        get() = !isTransformed && rotation == ObservatoryImageZoomMath.normalizeRotation(initialRotationDeg)

    fun resetZoom() {
        zoom = 1f
        panX = 0f
        panY = 0f
    }

    fun resetAll() {
        resetZoom()
        rotation = ObservatoryImageZoomMath.normalizeRotation(initialRotationDeg)
    }

    fun resetZoomIfTransformed(): Boolean {
        if (!isTransformed) return false
        resetZoom()
        return true
    }

    fun oneToOne(fit: Float) {
        setTransform(ObservatoryImageZoomMath.oneToOne(fit))
    }

    fun toggleDoubleTap(fit: Float, resetRotationOnReset: Boolean = false) {
        if (fit <= 0f) return
        val atReference = isTransformed.not() &&
            (!resetRotationOnReset || rotation == ObservatoryImageZoomMath.normalizeRotation(initialRotationDeg))
        if (atReference) {
            oneToOne(fit)
        } else {
            resetZoom()
            if (resetRotationOnReset) rotation = ObservatoryImageZoomMath.normalizeRotation(initialRotationDeg)
        }
    }

    fun applyGesture(
        centroid: Offset,
        pan: Offset,
        zoomChange: Float,
        rotationChange: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        imageWidth: Float,
        imageHeight: Float
    ) {
        val nextRotation = if (abs(rotationChange) > 0.0001f) {
            ObservatoryImageZoomMath.normalizeRotation(rotation + rotationChange.roundToInt())
        } else rotation
        val next = ObservatoryImageZoomMath.applyGesture(
            current = transform,
            centroid = centroid,
            pan = pan,
            zoomChange = zoomChange,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            rotationDeg = nextRotation
        )
        rotation = nextRotation
        setTransform(next)
    }

    fun rotateClockwise(
        viewportWidth: Float,
        viewportHeight: Float,
        imageWidth: Float,
        imageHeight: Float
    ) {
        rotation = ObservatoryImageZoomMath.normalizeRotation(rotation + 90)
        setTransform(
            ObservatoryImageZoomMath.clamp(
                transform,
                viewportWidth,
                viewportHeight,
                imageWidth,
                imageHeight,
                rotation
            )
        )
    }

    fun clamp(viewportWidth: Float, viewportHeight: Float, imageWidth: Float, imageHeight: Float) {
        setTransform(
            ObservatoryImageZoomMath.clamp(
                transform,
                viewportWidth,
                viewportHeight,
                imageWidth,
                imageHeight,
                rotation
            )
        )
    }

    val transform: ObservatoryImageZoomTransform
        get() = ObservatoryImageZoomTransform(zoom, panX, panY)

    private fun setTransform(value: ObservatoryImageZoomTransform) {
        zoom = value.zoom
        panX = value.panX
        panY = value.panY
    }

    companion object {
        fun saver(): Saver<ObservatoryImageZoomState, Any> = listSaver(
            save = { state ->
                listOf(
                    state.zoom,
                    state.panX,
                    state.panY,
                    state.rotation,
                    state.initialRotationDeg
                )
            },
            restore = { values ->
                if (values.size < 5) return@listSaver null
                ObservatoryImageZoomState(
                    initialRotationDeg = values[4] as Int,
                    zoom = values[0] as Float,
                    panX = values[1] as Float,
                    panY = values[2] as Float,
                    rotationDeg = values[3] as Int
                )
            }
        )
    }
}
