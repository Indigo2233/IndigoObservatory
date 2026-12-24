package com.indigo.mobileobservatory.sequence

import androidx.compose.ui.graphics.Color
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.catalog.inputCoordinates
import com.indigo.mobileobservatory.ui.screens.sequence.SequenceTreeActions
import com.indigo.mobileobservatory.ui.screens.sequence.sequenceNodeSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SequenceInstructionUiModelTest {
    @Test
    fun everyListedCatalogEntryBelongsToOneEquipmentOrWorkflowCategory() {
        val entries = sequenceCatalog(includeHidden = true)
        assertTrue(entries.isNotEmpty())
        val categories = entries.groupBy(::sequenceInstructionCategory)
        val camera = categories[SequenceInstructionCategory.Camera].orEmpty().map { it.id }.toSet()
        val filter = categories[SequenceInstructionCategory.FilterWheel].orEmpty().map { it.id }.toSet()
        val mount = categories[SequenceInstructionCategory.Mount].orEmpty().map { it.id }.toSet()
        val focuser = categories[SequenceInstructionCategory.Focuser].orEmpty().map { it.id }.toSet()
        val guider = categories[SequenceInstructionCategory.Guider].orEmpty().map { it.id }.toSet()

        assertTrue("SmartExposure" in camera)
        assertTrue("TakeExposure" in camera)
        assertTrue("CoolCamera" in camera)
        assertTrue("SwitchFilter" in filter)
        assertTrue("SlewScopeToRaDec" in mount)
        assertTrue("RunAutofocus" in focuser)
        assertTrue("StartGuiding" in guider)
        assertTrue("WaitForTime" in categories[SequenceInstructionCategory.Workflow].orEmpty().map { it.id })
        assertTrue("LoopCondition" in categories[SequenceInstructionCategory.Workflow].orEmpty().map { it.id })
        assertFalse("SwitchFilter" in camera)
        assertFalse("TakeExposure" in mount)
    }

    @Test
    fun targetCoordinateSummaryShowsInheritedModeInsteadOfRawCoordinateDefaults() {
        val inherited = SequenceCatalog.create("SlewScopeToRaDec")
        inherited.fields["Inherited"] = NinaValue.Bool(true)
        val inheritedSummary = sequenceParamSummary(inherited, true)
        assertEquals("使用目标坐标", inheritedSummary)
        assertFalse(inheritedSummary.contains("·"))
        assertFalse(inheritedSummary.contains("true"))

        val manual = SequenceCatalog.create("SlewScopeToRaDec")
        manual.fields["Inherited"] = NinaValue.Bool(false)
        manual.fields["RAHours"] = NinaValue.Num(0.712, false)
        manual.fields["DecDegrees"] = NinaValue.Num(41.269, false)
        val manualSummary = sequenceParamSummary(manual, true)
        assertTrue(manualSummary.contains("手动坐标"))
        assertTrue(manualSummary.contains("赤经 0.712 h"))
        assertTrue(manualSummary.contains("赤纬 +41.269°"))
        assertFalse(manualSummary.contains("true"))
    }

    @Test
    fun timeSummaryUsesClockFieldsOnlyForSpecifiedTimeAndFormatsEventOffsets() {
        val specified = SequenceCatalog.create("TimeCondition")
        specified.fields["Hours"] = NinaValue.Num(22.0, true)
        specified.fields["Minutes"] = NinaValue.Num(5.0, true)
        specified.fields["Seconds"] = NinaValue.Num(0.0, true)
        specified.fields["MinutesOffset"] = NinaValue.Num(0.0, true)
        assertEquals("指定时刻 22:05:00", sequenceParamSummary(specified, true))

        specified.fields["MinutesOffset"] = NinaValue.Num(10.0, true)
        assertEquals("指定时刻 22:05:00 · 另加 10 分钟", sequenceParamSummary(specified, true))

        specified.fields["MinutesOffset"] = NinaValue.Num(-5.0, true)
        assertEquals("指定时刻 22:05:00 · 另减 5 分钟", sequenceParamSummary(specified, true))

        val sunset = SequenceCatalog.create("WaitForTime")
        sunset.fields["SelectedProvider"] = NinaValue.Obj(
            NinaNode("NINA.Sequencer.Utility.DateTimeProvider.SunsetProvider, NINA.Sequencer", null)
        )
        sunset.fields["MinutesOffset"] = NinaValue.Num(-15.0, true)
        assertEquals("日落前 15 分钟", sequenceParamSummary(sunset, true))
        sunset.fields["MinutesOffset"] = NinaValue.Num(15.0, true)
        assertEquals("日落后 15 分钟", sequenceParamSummary(sunset, true))
        sunset.fields["MinutesOffset"] = NinaValue.Num(0.0, true)
        assertEquals("日落", sequenceParamSummary(sunset, true))
    }

    @Test
    fun coolCameraSummaryIncludesLabelsAndUnits() {
        val root = emptyAdvancedSequence("cool")
        val startId = root.childItems().first().id!!
        assertTrue(addSequenceNode(root, startId, "CoolCamera"))
        val cool = root.childItems().first().childItems().single()
        assertTrue(setSequenceField(root, cool.id!!, "Temperature", "-10"))
        assertTrue(setSequenceField(root, cool.id!!, "Duration", "5"))
        val summary = sequenceParamSummary(cool, true)
        assertTrue(summary.contains("-10 °C"), "summary=$summary")
        assertTrue(summary.contains("5 min"), "summary=$summary")
    }

    @Test
    fun everyCatalogSummaryNeverExposesRawBooleanWords() {
        for (spec in SequenceCatalog.types.filter { it.listed }) {
            val node = SequenceCatalog.create(spec.id)
            val summary = sequenceParamSummary(node, true)
            val parts = summary.split(" · ").filter(String::isNotBlank)
            assertFalse(parts.any { it == "true" || it == "false" }, "${spec.id}: $summary")
        }
    }

    @Test
    fun settingProviderAndOffsetPreservesOtherTimeFields() {
        val root = emptyAdvancedSequence("time")
        val startId = root.childItems().first().id!!
        assertTrue(addSequenceNode(root, startId, "WaitForTime"))
        val node = root.childItems().first().childItems().single()
        node.fields["Hours"] = NinaValue.Num(22.0, true)
        node.fields["Minutes"] = NinaValue.Num(5.0, true)
        node.fields["Seconds"] = NinaValue.Num(0.0, true)
        assertTrue(setSequenceField(root, node.id!!, "SelectedProvider", "SunsetProvider"))
        assertTrue(setSequenceField(root, node.id!!, "MinutesOffset", "-15"))
        assertEquals("SunsetProvider", sequenceFieldText(node, "SelectedProvider"))
        assertEquals("22", sequenceFieldText(node, "Hours"))
        assertEquals("5", sequenceFieldText(node, "Minutes"))
        assertEquals("-15", sequenceFieldText(node, "MinutesOffset"))
        assertEquals("日落前 15 分钟", sequenceParamSummary(node, true))
    }

    @Test
    fun omittedNinaDefaultsAreDisplayedWithoutMutatingJson() {
        val root = emptyAdvancedSequence("sparse")
        val startId = root.childItems().first().id!!
        assertTrue(addSequenceNode(root, startId, "TakeExposure"))
        val exposure = root.childItems().first().childItems().single()
        listOf(
            "Gain", "GainExpression", "GainDefinition",
            "Offset", "OffsetExpression", "OffsetDefinition",
            "ImageType"
        ).forEach { exposure.fields.remove(it) }
        val before = exposure.editorJson()
        val imageType = SequenceCatalog.spec("TakeExposure")!!.fields.first { it.key == "ImageType" }
        assertEquals("LIGHT", sequenceFieldDisplayText(exposure, imageType))
        val summary = sequenceParamSummary(exposure, true)
        assertTrue(summary.contains("增益 相机"), summary)
        assertTrue(summary.contains("偏置 相机"), summary)
        assertTrue(summary.contains("亮场"), summary)
        assertEquals(before, exposure.editorJson())
    }

    @Test
    fun manualRotationSummaryKeepsPositionAngleAndInheritedSummaryNamesTarget() {
        val manual = SequenceCatalog.create("CenterAndRotate")
        manual.fields["Inherited"] = NinaValue.Bool(false)
        putExpression(manual.fields, "PositionAngle", 30.0)
        val manualSummary = sequenceParamSummary(manual, true)
        assertTrue(manualSummary.contains("手动坐标"), manualSummary)
        assertTrue(manualSummary.contains("位置角 30°"), manualSummary)

        val root = emptyAdvancedSequence("summary")
        val startId = root.childItems().first { it.className == "StartAreaContainer" }.id!!
        val targetArea = root.childItems().first { it.className == "TargetAreaContainer" }
        assertTrue(addSequenceNode(root, targetArea.id!!, "DeepSkyObjectContainer"))
        val target = targetArea.childItems().single()
        assertTrue(applyDsoSkyTarget(root, target.id!!, "M31", 0.712, 41.269, 0.0))
        assertTrue(addSequenceNode(root, startId, "CenterAndRotate"))
        val inherited = root.childItems().first { it.id == startId }.childItems().single()
        inherited.fields["Inherited"] = NinaValue.Bool(true)
        val actions = SequenceTreeActions(
            chinese = true,
            enabled = true,
            selectedId = null,
            issues = emptyMap(),
            altitudeCurve = { _, _ -> emptyList() },
            chartColor = Color.Black,
            enclosingTarget = { id -> sequenceEnclosingTarget(root, id) },
            onSelect = {},
            onAdd = { _, _ -> },
            onEdit = {}
        )
        assertEquals("使用目标坐标 · M31", sequenceNodeSummary(inherited, actions))
    }

    @Test
    fun setSequenceFieldWritesTypedBooleansAndRejectsInvalidHiddenInput() {
        val root = emptyAdvancedSequence("typed")
        val startId = root.childItems().first { it.className == "StartAreaContainer" }.id!!
        val cases = listOf(
            "SlewScopeToRaDec" to "Inherited",
            "ToggleLight" to "OnOff",
            "MoveFocuserByTemperature" to "Absolute",
            "StartGuiding" to "ForceCalibration"
        )
        for ((className, field) in cases) {
            assertTrue(addSequenceNode(root, startId, className), className)
            val node = root.childItems().first { it.id == startId }.childItems().last()
            assertTrue(setSequenceField(root, node.id!!, field, "true"), "$className $field")
            assertEquals(NinaValue.Bool(true), node.fields[field], "$className $field")
            assertTrue(setSequenceField(root, node.id!!, field, "false"), "$className $field")
            assertEquals(NinaValue.Bool(false), node.fields[field], "$className $field")
            assertFalse(setSequenceField(root, node.id!!, field, "maybe"), "$className $field")
        }

        assertTrue(addSequenceNode(root, startId, "WaitForTime"))
        val wait = root.childItems().first { it.id == startId }.childItems().last()
        val before = wait.editorJson()
        assertFalse(setSequenceField(root, wait.id!!, "MinutesOffset", ""))
        assertFalse(setSequenceField(root, wait.id!!, "MinutesOffset", "-"))
        assertFalse(setSequenceField(root, wait.id!!, "MinutesOffset", "1.5"))
        assertFalse(setSequenceField(root, wait.id!!, "Hours", "24"))
        assertFalse(setSequenceField(root, wait.id!!, "Attempts", ""))
        assertEquals(before, wait.editorJson())
    }

    @Test
    fun instructionCoordinatesUseRuntimeCoordinateObjects() {
        for (nested in listOf(false, true)) {
            val root = emptyAdvancedSequence("coordinates-$nested")
            val startId = root.childItems().first { it.className == "StartAreaContainer" }.id!!
            assertTrue(addSequenceNode(root, startId, "SlewScopeToRaDec"))
            val node = root.childItems().first { it.id == startId }.childItems().single()
            node.fields.remove("RAHours")
            node.fields.remove("DecDegrees")
            val coordinates = inputCoordinates()
            coordinates.fields["RAHours"] = NinaValue.Num(5.0, true)
            coordinates.fields["RAMinutes"] = NinaValue.Num(30.0, true)
            coordinates.fields["DecDegrees"] = NinaValue.Num(10.0, true)
            coordinates.fields["DecMinutes"] = NinaValue.Num(30.0, true)
            coordinates.fields["NegativeDec"] = NinaValue.Bool(true)
            if (nested) {
                val data = NinaNode(
                    "NINA.Sequencer.Utility.Data, NINA.Sequencer",
                    null,
                    linkedMapOf("Coordinates" to NinaValue.Obj(coordinates))
                )
                node.fields["Data"] = NinaValue.Obj(data)
            } else {
                node.fields["Coordinates"] = NinaValue.Obj(coordinates)
            }
            val coordinateNode = checkNotNull(sequenceInstructionCoordinateNode(node))
            assertEquals("5.5", sequenceFieldText(node, "RAHours"))
            assertEquals("-10.5", sequenceFieldText(node, "DecDegrees"))
            assertTrue(setSequenceField(root, node.id!!, "RAHours", "6.25"))
            assertEquals("6.25", sequenceFieldText(node, "RAHours"))
            assertEquals("-10.5", sequenceFieldText(node, "DecDegrees"))
            assertEquals(-10.5, coordinateDecDegrees(coordinateNode))
            assertFalse(node.fields.containsKey("RAHours"))
            assertFalse(node.fields.containsKey("DecDegrees"))
        }
    }

    @Test
    fun enclosingTargetMirrorsRuntimeContainmentAndSoleEnabledTargetFallback() {
        val root = emptyAdvancedSequence("targets")
        val startId = root.childItems().first { it.className == "StartAreaContainer" }.id!!
        val targetArea = root.childItems().first { it.className == "TargetAreaContainer" }
        assertTrue(addSequenceNode(root, targetArea.id!!, "DeepSkyObjectContainer"))
        val firstTarget = targetArea.childItems().single()
        assertTrue(addSequenceNode(root, startId, "CenterAndRotate"))
        val instruction = root.childItems().first { it.id == startId }.childItems().single()

        assertEquals(firstTarget.id, sequenceEnclosingTarget(root, instruction.id!!)?.id)

        assertTrue(addSequenceNode(root, targetArea.id!!, "DeepSkyObjectContainer"))
        val secondTarget = targetArea.childItems().last()
        assertNull(sequenceEnclosingTarget(root, instruction.id))

        assertTrue(addSequenceNode(root, firstTarget.id!!, "CenterAndRotate"))
        val nested = firstTarget.childItems().last()
        assertEquals(firstTarget.id, sequenceEnclosingTarget(root, nested.id!!)?.id)

        firstTarget.fields["Status"] = NinaValue.Num(SEQUENCE_STATUS_DISABLED.toDouble(), true)
        assertEquals(secondTarget.id, sequenceEnclosingTarget(root, nested.id)?.id)
    }

    @Test
    fun decimalAltitudeOffsetIsEditableAndUpdatesLegacyExpressionMetadata() {
        val altitudeIds = listOf(
            "WaitForAltitude", "WaitUntilAboveHorizon", "WaitForSunAltitude",
            "WaitForMoonAltitude", "AltitudeCondition", "AboveHorizonCondition",
            "SunAltitudeCondition", "MoonAltitudeCondition"
        )
        for (id in altitudeIds) {
            val offset = SequenceCatalog.spec(id)?.fields?.firstOrNull { it.key == "Offset" }
            assertTrue(offset != null && !offset.integral, "$id Offset must accept decimals")
        }

        val root = emptyAdvancedSequence("altitude")
        val targetArea = root.childItems().first { it.className == "TargetAreaContainer" }
        assertTrue(addSequenceNode(root, targetArea.id!!, "DeepSkyObjectContainer"))
        val target = targetArea.childItems().single()
        assertTrue(addSequenceNode(root, target.id!!, "AltitudeCondition"))
        val condition = target.collectionNodes("Conditions").single()
        val data = (condition.fields.getValue("Data") as NinaValue.Obj).node

        assertTrue(setSequenceField(root, condition.id!!, "Data.Offset", "25.5"))
        assertEquals("25.5", sequenceFieldText(condition, "Data.Offset"))
        assertEquals(NinaValue.Num(25.5, false), data.fields["Offset"])
        assertFalse(data.fields.containsKey("OffsetExpression"))
        assertFalse(data.fields.containsKey("OffsetDefinition"))

        data.fields["OffsetExpression"] = NinaValue.Obj(
            NinaNode(
                NINA_EXPRESSION_TYPE,
                "legacy-offset",
                linkedMapOf("Definition" to NinaValue.Text("25.5"))
            )
        )
        data.fields["OffsetDefinition"] = NinaValue.Text("25.5")
        assertTrue(setSequenceField(root, condition.id!!, "Data.Offset", "-7.25"))
        assertEquals("-7.25", sequenceFieldText(condition, "Data.Offset"))
        assertEquals("-7.25", data.textField("OffsetDefinition"))
        val expression = (data.fields["OffsetExpression"] as NinaValue.Obj).node
        assertEquals("legacy-offset", expression.id)
        assertEquals("-7.25", expression.textField("Definition"))
        assertEquals(NinaValue.Num(-7.25, false), data.fields["Offset"])
        assertTrue(sequenceParamSummary(condition, true).contains("高度 -7.25"))
    }
}
