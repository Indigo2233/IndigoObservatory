package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.camera.CameraScienceLayouts
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.remote.shared.panelJson
import com.indigo.mobileobservatory.remote.shared.planJson
import com.indigo.mobileobservatory.stacking.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteLiveStackProtocolTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun rangePreviewIsInvalidatedByCameraSwapOrNewLayout() {
        val planner = RemoteStackRoi()
        val camera = Any()
        val initial = planner.revision(camera, "sensor")
        assertEquals(initial, planner.revision(camera, "sensor"))
        val changed = planner.revision(camera, "cropped")
        assertEquals(initial + 1, changed)
        assertEquals(changed + 1, planner.revision(Any(), "cropped"))
        assertEquals(changed + 2, planner.revision(null, null))
        assertEquals(changed + 3, planner.revision(camera, "sensor"))
    }

    @Test fun remotePreviewReportsTheNativeMaximumWithoutTheCameraIdentity() {
        val format = PixelFormat.MONO8
        val key = StackSessionKey("private-camera", 3856, 2180, format, Roi(0, 0, 3856, 2180), 1, 1,
            10_000.0, 0f, "none", "raw", pixelTraits = requireNotNull(CameraScienceLayouts.fullContainer(format)))
        val context = StackRoiContext(key, 3856, 2180, 128L shl 20,
            minWidth = 16, minHeight = 16, widthStep = 4, heightStep = 2)
        val panel = context.panel(7, StackRoiApplyState()).panelJson()
        check(!panel.toString().contains("private-camera"))
        for (aspect in StackRoiAspect.entries) {
            val expected = requireNotNull(StackRoiPlanner.maximum(context, aspect, 420.0, 180.0))
            val preview = context.plan(StackRoiChoice(aspect, 420.0, 180.0))
            assertEquals(expected, preview.maximum)
            assertEquals(context.estimatedBytes(expected), preview.maximumWorkingBytes)
            check(!preview.planJson().toString().contains("private-camera"))
        }
    }

    @Test fun onlyInactiveRawRecordingsCanBuildAMaster() {
        val captures = folder.newFolder("captures")
        val recordings = folder.newFolder("recordings")
        val selected = listOf("bias.ser", "dark.PSER", "preview.mp4").map {
            recordings.resolve(it).apply { createNewFile() }
        }
        captures.resolve("unrelated.ser").createNewFile()
        var active = false
        val files = RemoteFileRepository(captures, recordings) { if (active) selected.take(1) else emptyList() }
        val ids = files.list("all", 0, 20, "").files.associate { it.name to it.id }
        for (file in selected.take(2)) {
            assertEquals(file.canonicalFile, files.calibrationRecording(ids.getValue(file.name)))
        }
        active = true
        for (name in listOf("bias.ser", "preview.mp4", "unrelated.ser")) {
            assertThrows(IllegalStateException::class.java) { files.calibrationRecording(ids.getValue(name)) }
        }
    }

    @Test fun nativeMetadataAndRemoteCommandUseTheSameProcessingSchema() {
        val parameters = StackProcessingParameters(
            background = BackgroundParameters(targetMasks = listOf(TargetMask(.2, .3, .5, .8))),
            autoWhiteBalance = true, blueBalance = 1.25, stretchEnabled = false
        )
        val command = RemoteCommand.EditLiveStack(
            LiveStackEdit(StackOperation.RECIPE, 23, StackTarget.DEEP_SKY, recipe = parameters)
        )
        val encoded = RemoteCommandCodec.encode(command)
        assertEquals(parameters, StackResultMetadata.parseParameters(encoded.getJSONObject("recipe")))
        encoded.put("recipe", StackResultMetadata.parameters(parameters))
        assertEquals(command, RemoteCommandCodec.parse(encoded.toString()))
    }

    @Test fun rejectsUnconfirmedDeletionAndUnknownTarget() {
        val command = RemoteCommand.EditLiveStack(
            LiveStackEdit(StackOperation.CALIBRATION_DELETE, 23, StackTarget.PLANETARY, id = "dark-1", confirmed = true)
        )
        val json = RemoteCommandCodec.encode(command)
        assertEquals(command, RemoteCommandCodec.parse(json.toString()))
        assertThrows(RemoteCommandException::class.java) {
            RemoteCommandCodec.parse(json.put("confirmed", false).toString())
        }
        assertThrows(RemoteCommandException::class.java) {
            RemoteCommandCodec.parse(json.put("confirmed", true).put("target", "UNKNOWN").toString())
        }
    }
}
