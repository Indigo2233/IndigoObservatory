package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Keeps target changes out of running sequences, stacks and recording. */
class CaptureTargetChooserLockTest {
    private val page = File(
        "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/" +
            "ObservatoryCapturePage.kt"
    ).readText()

    @Test
    fun targetChooserReusesCaptureSelectionLockForEnabledEntry() {
        assertTrue(page.contains("val selectionEditable = state.canEditCaptureSelection()"))
        assertTrue(page.contains("val targetChooserEnabled = selectionEditable"))
        assertFalse(
            page.contains(
                "val targetChooserEnabled = state.canControl && !recording.active && !recording.finalizing"
            )
        )

        val recordBar = blockAfter(page, "val recordBar:")
        assertTrue(recordBar.contains("selectionEditable = selectionEditable"))
        assertTrue(recordBar.contains("onChooseTarget = chooseTarget"))
        assertEquals(
            1,
            Regex("chooseTargetEnabled\\s*=\\s*targetChooserEnabled").findAll(page).count()
        )
    }

    @Test
    fun targetChooserCallbackAndOpenedPickerCannotSubmitAfterLock() {
        val chooser = blockAfter(page, "val chooseTarget: () -> Unit =")
        val guardedChooser = blockAfter(chooser, "if (targetChooserEnabled)")
        assertTrue(guardedChooser.contains("val onPlatformChooseTarget = platform.onChooseTarget"))
        assertTrue(guardedChooser.contains("if (onPlatformChooseTarget != null) onPlatformChooseTarget()"))
        assertTrue(guardedChooser.contains("else showTargetPicker = true"))

        val lockEffect = blockAfter(page, "LaunchedEffect(targetChooserEnabled)")
        assertTrue(
            normalized(lockEffect).contains(
                "if (!targetChooserEnabled) showTargetPicker = false"
            )
        )

        val picker = blockAfter(page, "if (showTargetPicker && targetChooserEnabled)")
        assertTrue(picker.contains("ObservatoryTargetPickerDialog("))
        val onSelect = blockAfter(picker, "onSelect =")
        assertTrue(normalized(onSelect).contains("showTargetPicker = false"))
        assertTrue(
            normalized(onSelect).contains(
                "if (targetChooserEnabled) actions.capture.setTargetName(target.name)"
            )
        )
        assertEquals(
            1,
            Regex("actions\\.capture\\.setTargetName\\(").findAll(page).count()
        )
    }

    private fun normalized(value: String): String =
        value.replace(Regex("\\s+"), " ").trim()

    private fun blockAfter(source: String, marker: String): String {
        val markerIndex = source.indexOf(marker)
        assertTrue("Missing marker: $marker", markerIndex >= 0)
        val open = source.indexOf('{', markerIndex + marker.length)
        assertTrue("Missing block after: $marker", open >= 0)
        var depth = 0
        for (index in open until source.length) {
            when (source[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(open, index + 1)
                }
            }
        }
        throw AssertionError("Unclosed block after: $marker")
    }
}
