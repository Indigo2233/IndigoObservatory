package com.indigo.mobileobservatory.ui.components

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ObservatoryImageZoomMathTest {
    private fun assertClose(expected: Float, actual: Float, label: String) {
        assertTrue(abs(expected - actual) < 0.0001f, "$label: expected $expected, actual $actual")
    }

    @Test
    fun fitScaleUsesRotatedImageBounds() {
        assertClose(0.25f, ObservatoryImageZoomMath.fitScale(1000f, 800f, 4000f, 3000f), "landscape")
        assertClose(0.2f, ObservatoryImageZoomMath.fitScale(1000f, 800f, 4000f, 3000f, 90), "rotated")
        assertClose(0.2f, ObservatoryImageZoomMath.fitScale(1000f, 800f, 3000f, 4000f), "portrait")
        assertEquals(0f, ObservatoryImageZoomMath.fitScale(0f, 800f, 4000f, 3000f))
    }

    @Test
    fun panClampsToDisplayedImageBounds() {
        val fit = ObservatoryImageZoomMath.fitScale(1000f, 800f, 4000f, 3000f)
        assertEquals(Offset.Zero, ObservatoryImageZoomMath.maxPan(1000f, 800f, 4000f, 3000f, fit, 1f))

        val zoomedLimit = ObservatoryImageZoomMath.maxPan(1000f, 800f, 4000f, 3000f, fit, 2f)
        assertClose(0.5f, zoomedLimit.x, "max pan x")
        assertClose(0.4375f, zoomedLimit.y, "max pan y")
        val clamped = ObservatoryImageZoomMath.clamp(
            ObservatoryImageZoomTransform(zoom = 2f, panX = 1.2f, panY = -0.9f),
            1000f,
            800f,
            4000f,
            3000f
        )
        assertClose(0.5f, clamped.panX, "clamped pan x")
        assertClose(-0.4375f, clamped.panY, "clamped pan y")

        val rotatedLimit = ObservatoryImageZoomMath.maxPan(1000f, 800f, 4000f, 3000f, 0.2f, 2f, 90)
        assertClose(0.1f, rotatedLimit.x, "rotated max pan x")
        assertClose(0.5f, rotatedLimit.y, "rotated max pan y")
    }

    @Test
    fun pinchKeepsCentroidAnchoredAndHonorsZoomRange() {
        val result = ObservatoryImageZoomMath.applyGesture(
            current = ObservatoryImageZoomTransform(),
            centroid = Offset(750f, 200f),
            pan = Offset.Zero,
            zoomChange = 2f,
            viewportWidth = 1000f,
            viewportHeight = 800f,
            imageWidth = 4000f,
            imageHeight = 3000f
        )
        assertClose(2f, result.zoom, "zoom")
        assertClose(-0.25f, result.panX, "anchored pan x")
        assertClose(0.25f, result.panY, "anchored pan y")

        val dragged = ObservatoryImageZoomMath.applyGesture(
            current = result,
            centroid = Offset(500f, 400f),
            pan = Offset(900f, -900f),
            zoomChange = 1f,
            viewportWidth = 1000f,
            viewportHeight = 800f,
            imageWidth = 4000f,
            imageHeight = 3000f
        )
        assertClose(0.5f, dragged.panX, "bounded drag x")
        assertClose(-0.4375f, dragged.panY, "bounded drag y")

        val zoomedOut = ObservatoryImageZoomMath.applyGesture(
            current = result,
            centroid = Offset(500f, 400f),
            pan = Offset.Zero,
            zoomChange = 0.01f,
            viewportWidth = 1000f,
            viewportHeight = 800f,
            imageWidth = 4000f,
            imageHeight = 3000f
        )
        assertClose(ObservatoryImageZoomMath.MIN_ZOOM, zoomedOut.zoom, "min zoom")
        assertEquals(ObservatoryImageZoomTransform(zoom = 0.5f), zoomedOut)

        val maxZoom = ObservatoryImageZoomMath.applyGesture(
            current = result,
            centroid = Offset(500f, 400f),
            pan = Offset.Zero,
            zoomChange = 100f,
            viewportWidth = 1000f,
            viewportHeight = 800f,
            imageWidth = 4000f,
            imageHeight = 3000f
        )
        assertClose(16f, maxZoom.zoom, "max zoom allows 4x source pixels")
    }

    @Test
    fun doubleTapTogglesFitAndOneToOneLikeNativeInspection() {
        val state = ObservatoryImageZoomState()
        val fit = 0.25f
        state.toggleDoubleTap(fit)
        assertClose(4f, state.zoom, "one-to-one zoom")
        assertEquals(0f, state.panX)
        assertEquals(0f, state.panY)
        assertEquals(100, ObservatoryImageZoomMath.pixelPercent(fit, state.zoom))
        assertTrue(state.isTransformed)

        val panned = ObservatoryImageZoomMath.applyGesture(
            current = state.transform,
            centroid = Offset(500f, 400f),
            pan = Offset(120f, 0f),
            zoomChange = 1f,
            viewportWidth = 1000f,
            viewportHeight = 800f,
            imageWidth = 4000f,
            imageHeight = 3000f
        )
        state.applyGesture(
            centroid = Offset(500f, 400f),
            pan = Offset(120f, 0f),
            zoomChange = 1f,
            rotationChange = 0f,
            viewportWidth = 1000f,
            viewportHeight = 800f,
            imageWidth = 4000f,
            imageHeight = 3000f
        )
        assertTrue(state.isTransformed)
        assertTrue(panned.panX > 0f)

        state.toggleDoubleTap(fit)
        assertClose(1f, state.zoom, "fit zoom")
        assertEquals(0f, state.panX)
        assertEquals(0f, state.panY)
        assertFalse(state.isTransformed)

        val tiny = ObservatoryImageZoomState()
        tiny.toggleDoubleTap(4f)
        assertClose(0.25f, tiny.zoom, "small image one-to-one")
        assertEquals(100, ObservatoryImageZoomMath.pixelPercent(4f, tiny.zoom))
    }

    @Test
    fun smallImageOneToOneAllowsGesturesWithoutJumpingToHalfFit() {
        val fit = 4f
        val oneToOne = ObservatoryImageZoomMath.oneToOne(fit)
        assertClose(0.25f, oneToOne.zoom, "small image one-to-one")
        assertClose(0.25f, ObservatoryImageZoomMath.minZoom(fit), "small image minimum zoom")

        val dragged = ObservatoryImageZoomMath.applyGesture(
            current = oneToOne,
            centroid = Offset(100f, 100f),
            pan = Offset(8f, 0f),
            zoomChange = 1f,
            viewportWidth = 400f,
            viewportHeight = 400f,
            imageWidth = 100f,
            imageHeight = 100f
        )
        assertClose(0.25f, dragged.zoom, "drag keeps one-to-one scale")

        val zoomedOut = ObservatoryImageZoomMath.applyGesture(
            current = oneToOne,
            centroid = Offset(200f, 200f),
            pan = Offset.Zero,
            zoomChange = 0.5f,
            viewportWidth = 400f,
            viewportHeight = 400f,
            imageWidth = 100f,
            imageHeight = 100f
        )
        assertClose(0.25f, zoomedOut.zoom, "one-to-one is the small image lower bound")

        val zoomedIn = ObservatoryImageZoomMath.applyGesture(
            current = oneToOne,
            centroid = Offset(200f, 200f),
            pan = Offset.Zero,
            zoomChange = 2f,
            viewportWidth = 400f,
            viewportHeight = 400f,
            imageWidth = 100f,
            imageHeight = 100f
        )
        assertClose(0.5f, zoomedIn.zoom, "pinch in from one-to-one")
    }

    @Test
    fun fullscreenDoubleTapAlsoRestoresRotation() {
        val state = ObservatoryImageZoomState(initialRotationDeg = 90)
        state.rotateClockwise(1000f, 800f, 4000f, 3000f)
        assertEquals(180, state.rotation)
        state.rotateClockwise(1000f, 800f, 4000f, 3000f)
        assertEquals(270, state.rotation)
        state.rotateClockwise(1000f, 800f, 4000f, 3000f)
        assertEquals(0, state.rotation)
        state.rotateClockwise(1000f, 800f, 4000f, 3000f)
        assertEquals(90, state.rotation)
        state.toggleDoubleTap(
            fit = ObservatoryImageZoomMath.fitScale(1000f, 800f, 4000f, 3000f, state.rotation),
            resetRotationOnReset = true
        )
        assertEquals(90, state.initialRotationDeg)
        assertTrue(state.zoom > 1f)
        state.toggleDoubleTap(
            fit = ObservatoryImageZoomMath.fitScale(1000f, 800f, 4000f, 3000f, state.rotation),
            resetRotationOnReset = true
        )
        assertClose(1f, state.zoom, "reset zoom")
        assertEquals(90, state.rotation)
    }
}
