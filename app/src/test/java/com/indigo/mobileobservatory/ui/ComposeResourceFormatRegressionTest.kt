package com.indigo.mobileobservatory.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the Compose Multiplatform stringResource paths that display formatted
 * capture, recording and star-map measurements. Numeric formatting stays in
 * Kotlin presentation code before it reaches a %n$s placeholder.
 */
class ComposeResourceFormatRegressionTest {
    private val composeRoot =
        File("../remote-shared/src/commonMain/composeResources")
    private val english = File(composeRoot, "values")
    private val chinese = File(composeRoot, "values-zh")

    private val requiredKeys = setOf(
        "capture_countdown_format",
        "capture_virtual_errors",
        "observatory_record_record_limit_live_summary",
        "fov_mosaic_panel_count",
        "fov_mosaic_overlay_summary",
        "fov_summary_eyepiece",
        "fov_summary_eyepiece_only",
        "fov_summary_sensor",
        "fov_rotator_angle_summary",
        "fov_sensor_angle_error",
        "fov_solved_sensor_angle",
        "mount_site_value",
        "phone_gps_value",
        "precision_goto_error_arcmin",
        "precision_goto_warning"
    )

    private val supportedPlaceholder = Regex("%[1-9][0-9]*\\x24[ds]")
    private val unsupportedPercentFormat =
        Regex("%[-#+0,(<]*(?:[0-9]+\\x24)?[0-9]*(?:\\.[0-9]+)?[A-Za-z%]")
    private val localeSelectedArgumentKeys = setOf("sequence_overview")

    @Test
    fun captureRecordAndStarMapResourcesUseOnlyStringPlaceholders() {
        val enResources = stringResources(english)
        val zhResources = stringResources(chinese)
        for (key in requiredKeys) {
            val enValues = enResources[key]
            val zhValues = zhResources[key]
            val enCount = enValues?.size ?: 0
            val zhCount = zhValues?.size ?: 0
            assertTrue("Missing English resource: $key", enCount > 0)
            assertTrue("Missing Chinese resource: $key", zhCount > 0)
            assertTrue("Duplicate English resource: $key", enCount == 1)
            assertTrue("Duplicate Chinese resource: $key", zhCount == 1)
        }
        for ((key, values) in enResources) {
            if (!isAffectedKey(key)) continue
            values.forEach { value ->
                assertOnlyStringPlaceholders("values/$key", value)
            }
        }
        for ((key, values) in zhResources) {
            if (!isAffectedKey(key)) continue
            values.forEach { value ->
                assertOnlyStringPlaceholders("values-zh/$key", value)
            }
        }
    }

    @Test
    fun affectedComposeCallSitesPassPreformattedStrings() {
        val capture = normalized(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryCapturePage.kt"
        )
        val captureMenu = normalized(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/CaptureVirtualObservationMenu.kt"
        )
        val virtualBar = normalized(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/SharedVirtualObservationBar.kt"
        )
        val recordBar = normalized(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/RecordBar.kt"
        )
        val fovSheet = normalized(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/StarMapFovSheet.kt"
        )
        val starMapPage = normalized(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/StarMapPage.kt"
        )

        assertContains(
            capture,
            "Res.string.capture_countdown_format, " +
                "formatDecimal(camera.exposureCountdown.toDouble(), 1)"
        )
        assertContains(
            captureMenu,
            "Res.string.capture_virtual_errors, " +
                "formatDecimal(virtual.eastDeg * 60.0, 1), " +
                "formatDecimal(virtual.upDeg * 60.0, 1)"
        )
        assertContains(
            virtualBar,
            "Res.string.capture_virtual_errors, " +
                "formatDecimal(eastDeg * 60.0, 1), " +
                "formatDecimal(upDeg * 60.0, 1)"
        )
        assertContains(
            recordBar,
            "Res.string.observatory_record_record_limit_live_summary, " +
                "(liveFrameCount ?: 0).toString(), " +
                "formatRecordDecimal(liveExposureSeconds ?: 0.0)"
        )
        assertContains(
            fovSheet,
            "Res.string.fov_mosaic_panel_count, config.panelCount.toString()"
        )
        assertContains(
            fovSheet,
            "Res.string.fov_summary_eyepiece, " +
                "formatDecimal(fov, 2), formatDecimal(mag, 0)"
        )
        assertContains(
            fovSheet,
            "Res.string.fov_summary_eyepiece_only, formatDecimal(fov, 2)"
        )
        assertContains(
            fovSheet,
            "Res.string.fov_summary_sensor, " +
                "formatDecimal(computation.rectWidthDeg!!, 3), " +
                "formatDecimal(computation.rectHeightDeg!!, 3)"
        )
        assertContains(
            starMapPage,
            "Res.string.fov_sensor_angle_error, formatDecimal(angleError, 1)"
        )
        assertContains(
            starMapPage,
            "Res.string.fov_rotator_angle_summary, " +
                "formatDecimal(state.rotatorMechanicalAngleDeg, 1), " +
                "formatDecimal(targetAngle, 1), " +
                "formatDecimal(state.calibrationOffsetDeg, 1)"
        )
        assertContains(
            starMapPage,
            "Res.string.fov_solved_sensor_angle, solvedAngle"
        )
    }

    @Test
    fun allComposeResourcesUseStrictBilingualPlaceholders() {
        val enResources = allStringResources(english)
        val zhResources = allStringResources(chinese)
        assertEquals(
            "English and Chinese Compose resource keys must match",
            enResources.keys,
            zhResources.keys
        )
        enResources.forEach { (key, values) ->
            assertEquals("Duplicate English resource: $key", 1, values.size)
        }
        zhResources.forEach { (key, values) ->
            assertEquals("Duplicate Chinese resource: $key", 1, values.size)
        }
        for (key in enResources.keys.sorted()) {
            val enValue = enResources.getValue(key).single()
            val zhValue = zhResources.getValue(key).single()
            assertStrictPercentFormat("values/$key", enValue)
            assertStrictPercentFormat("values-zh/$key", zhValue)
            val enPlaceholders = placeholderSignature(enValue)
            val zhPlaceholders = placeholderSignature(zhValue)
            if (key in localeSelectedArgumentKeys) {
                assertEquals(
                    "values/$key selects the English overview argument",
                    setOf("%2\$s"),
                    enPlaceholders
                )
                assertEquals(
                    "values-zh/$key selects the Chinese overview argument",
                    setOf("%1\$s"),
                    zhPlaceholders
                )
            } else {
                assertEquals(
                    "English and Chinese placeholders differ for $key",
                    enPlaceholders,
                    zhPlaceholders
                )
            }
        }
        listOf("mount_site_value", "phone_gps_value").forEach { key ->
            assertEquals(
                "values/$key must use one indexed string placeholder",
                listOf("%1\$s"),
                placeholderTokens(enResources.getValue(key).single())
            )
            assertEquals(
                "values-zh/$key must use one indexed string placeholder",
                listOf("%1\$s"),
                placeholderTokens(zhResources.getValue(key).single())
            )
        }
    }

    @Test
    fun bilingualCopyFixesPreserveDeepSkyActionAndLocalizedTerms() {
        val en = allStringResources(english).mapValues { it.value.single() }
        val zh = allStringResources(chinese).mapValues { it.value.single() }

        assertEquals("Mount site: %1\$s", en.getValue("mount_site_value"))
        assertEquals("赤道仪位置：%1\$s", zh.getValue("mount_site_value"))
        assertEquals("Phone GPS: %1\$s", en.getValue("phone_gps_value"))
        assertEquals("手机 GPS：%1\$s", zh.getValue("phone_gps_value"))

        assertEquals("Main camera", en.getValue("observatory_pointing_host_camera"))
        assertEquals("主相机", zh.getValue("observatory_pointing_host_camera"))
        assertEquals(
            "Configure phone and auxiliary cameras on the Host.",
            en.getValue("observatory_pointing_host_reference")
        )
        assertEquals(
            "手机和辅助相机请在主机上配置。",
            zh.getValue("observatory_pointing_host_reference")
        )

        assertEquals("Copy Header", en.getValue("media_detail_fits_copy"))
        assertEquals("复制头信息", zh.getValue("media_detail_fits_copy"))
        assertEquals("Align and stack deep sky", en.getValue("stack_deep_sky_start"))
        assertEquals("配准并叠加深空", zh.getValue("stack_deep_sky_start"))

        zh.forEach { (key, value) ->
            assertFalse("values-zh/$key still contains Host: $value", value.contains("Host"))
            assertFalse(
                "values-zh/$key still contains 主机主相机: $value",
                value.contains("主机主相机")
            )
            assertFalse(
                "values-zh/$key still contains 复制 Header: $value",
                value.contains("复制 Header")
            )
        }
    }

    private fun stringResources(directory: File): Map<String, List<String>> {
        return stringResources(directory) { isAffectedKey(it) }
    }

    private fun allStringResources(directory: File): Map<String, List<String>> {
        return stringResources(directory) { true }
    }

    private fun stringResources(
        directory: File,
        include: (String) -> Boolean
    ): Map<String, List<String>> {
        val result = linkedMapOf<String, MutableList<String>>()
        directory.listFiles { file -> file.isFile && file.extension == "xml" }
            .orEmpty()
            .forEach { file ->
                val document = DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder()
                    .parse(file)
                val nodes = document.getElementsByTagName("string")
                for (index in 0 until nodes.length) {
                    val element = nodes.item(index) as org.w3c.dom.Element
                    val name = element.getAttribute("name")
                    if (!include(name)) continue
                    result.getOrPut(name) { mutableListOf() }.add(element.textContent)
                }
            }
        return result
    }

    private fun isAffectedKey(name: String): Boolean =
        name in requiredKeys || name.startsWith("fov_") || name.startsWith("precision_goto_")

    private fun assertOnlyStringPlaceholders(location: String, value: String) {
        val positionalString = Regex("%[1-9][0-9]*\\x24s")
        val remainder = value.replace(positionalString, "")
        assertFalse(
            "$location still contains an unsupported Java format or percent literal: $value",
            remainder.contains('%')
        )
    }

    private fun assertStrictPercentFormat(location: String, value: String) {
        val remainder = supportedPlaceholder.replace(value, "")
        val unsupported = unsupportedPercentFormat.find(remainder)
        assertTrue(
            "$location contains an unsupported Java format '${unsupported?.value}' or percent escape: $value",
            unsupported == null
        )
    }

    private fun placeholderTokens(value: String): List<String> =
        supportedPlaceholder.findAll(value).map { it.value }.toList()

    private fun placeholderSignature(value: String): Set<String> =
        placeholderTokens(value).toSet()

    private fun normalized(path: String): String {
        val file = File(path)
        assertTrue("Missing source file: ${file.absolutePath}", file.isFile)
        return file.readText().replace(Regex("\\s+"), " ")
    }

    private fun assertContains(source: String, expected: String) {
        assertTrue("Expected formatted call site: $expected", source.contains(expected))
    }
}
