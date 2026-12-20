package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.stacking.*
import kotlinx.serialization.json.*

private fun Roi.json() = buildJsonObject {
    put("x", x)
    put("y", y)
    put("width", width)
    put("height", height)
}

private fun JsonObject.roi() = Roi(
    requireNotNull(integer("x")?.takeIf { it >= 0 }), requireNotNull(integer("y")?.takeIf { it >= 0 }),
    requireNotNull(integer("width")?.takeIf { it > 0 }), requireNotNull(integer("height")?.takeIf { it > 0 })
)

fun StackRoiPanelUi.panelJson(): JsonObject = buildJsonObject {
    put("revision", revision)
    put("sensorWidth", sensorWidth)
    put("sensorHeight", sensorHeight)
    put("current", current.json())
    put("hardwareBin", hardwareBin)
    put("softwareBin", softwareBin)
    put("blockedReason", blockedReason)
    put("phase", application.phase.name)
    put("reason", application.reason)
}

internal fun JsonObject.roiPanel(): StackRoiPanelUi {
    val current = requireNotNull(obj("current")).roi()
    val width = requireNotNull(integer("sensorWidth")?.takeIf { it > 0 })
    val height = requireNotNull(integer("sensorHeight")?.takeIf { it > 0 })
    require(current.x.toLong() + current.width <= width && current.y.toLong() + current.height <= height)
    return StackRoiPanelUi(
        requireNotNull(long("revision")?.takeIf { it > 0 }), width, height, current,
        requireNotNull(integer("hardwareBin")?.takeIf { it > 0 }),
        requireNotNull(integer("softwareBin")?.takeIf { it > 0 }), nonEmptyString("blockedReason"),
        StackRoiApplyState(StackRoiApplyPhase.valueOf(requireNotNull(str("phase"))), str("reason").orEmpty())
    )
}

fun StackRoiPlan.planJson(): JsonObject = buildJsonObject {
    put("issue", issue)
    maximum?.let { put("maximum", it.json()) }
    put("workingBytes", workingBytes)
    put("budgetBytes", budgetBytes)
    put("totalBytes", totalBytes)
    put("systemBudgetBytes", systemBudgetBytes)
    maximumWorkingBytes?.let { put("maximumWorkingBytes", it) }
}

internal fun JsonObject.roiPlan(): StackRoiPlan {
    fun bytes(key: String) = requireNotNull(long(key)?.takeIf { it >= 0 })
    val maximum = obj("maximum")?.roi()
    return StackRoiPlan(nonEmptyString("issue"), maximum, bytes("workingBytes"), bytes("budgetBytes"),
        bytes("totalBytes"), bytes("systemBudgetBytes"), maximum?.let { bytes("maximumWorkingBytes") })
}
