package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.solar.SolarLegUi
import com.indigo.mobileobservatory.solar.SolarProductFileUi
import com.indigo.mobileobservatory.solar.SolarRunUi
import com.indigo.mobileobservatory.solar.SolarScanCoverageReport
import com.indigo.mobileobservatory.solar.SolarScanDirection
import com.indigo.mobileobservatory.solar.SolarSlitMode
import com.indigo.mobileobservatory.solar.SolarSlitModeRecord
import com.indigo.mobileobservatory.solar.SolarSlitReport
import com.indigo.mobileobservatory.solar.SolarSlitStatus
import com.indigo.mobileobservatory.solar.SolarTrialDetails
import com.indigo.mobileobservatory.solar.SolarTrialUi
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

internal fun JsonObject.solarTrialDetails(canSolarSweep: Boolean) = SolarTrialDetails(
    canSolarSweep = canSolarSweep,
    trials = arr("trials").objects().mapNotNull { trial ->
        val direction = MountDirection.entries.firstOrNull { it.name == trial.str("direction") }
            ?: return@mapNotNull null
        SolarTrialUi(
            direction, trial.long("motionMs") ?: 0L, trial.integer("leftMargin") ?: 0,
            trial.integer("rightMargin") ?: 0
        )
    },
    slitTracking = obj("slitTracking")?.let { tracking ->
        val requested = SolarSlitMode.entries.firstOrNull { it.name == tracking.str("requested") }
            ?: return@let null
        SolarSlitModeRecord(
            requested,
            SolarSlitMode.entries.firstOrNull { it.name == tracking.str("effective") },
            tracking.integer("downgradedAtLeg")?.takeIf { it >= 0 },
            SolarSlitStatus.entries.firstOrNull { it.name == tracking.str("downgradeReason") }
        )
    },
    slitHistory = arr("slitHistory").objects().mapNotNull { report ->
        fun series(key: String) = report.arr(key).orEmpty().map {
            (it as? JsonPrimitive)?.doubleOrNull?.takeIf(Double::isFinite)
        }
        SolarSlitReport(
            leg = report.integer("leg") ?: 0,
            direction = SolarScanDirection.entries.firstOrNull { it.name == report.str("direction") }
                ?: return@mapNotNull null,
            status = SolarSlitStatus.entries.firstOrNull { it.name == report.str("status") }
                ?: return@mapNotNull null,
            offsetPx = report.dbl("offsetPx"),
            samples = report.integer("samples") ?: 0,
            northArcsec = report.dbl("northArcsec"),
            referencePx = series("referencePx"),
            measuredPx = series("measuredPx"),
            sourceName = report.nonEmptyString("sourceName")
        )
    },
    paired = bool("paired") == true,
    appTimedSweep = bool("appTimedSweep") == true,
    appTimedRepeat = bool("appTimedRepeat") == true,
    slitModeBlocksRepeat = bool("slitModeBlocksRepeat") == true,
    returnExceedsTime = bool("returnExceedsTime") == true,
    pairOffsetWestArcsec = dbl("pairOffsetWestArcsec"),
    pairOffsetNorthArcsec = dbl("pairOffsetNorthArcsec"),
    hasRequiredDispersion = bool("hasRequiredDispersion") == true
)

internal fun JsonObject.solarProducts() = arr("files").objects().mapNotNull { file ->
    SolarProductFileUi(
        file.nonEmptyString("fileId") ?: return@mapNotNull null,
        file.nonEmptyString("name") ?: return@mapNotNull null,
        file.str("product").orEmpty(),
        file.str("scope") ?: "captures",
        file.str("kind").orEmpty(),
        file.long("size") ?: 0L,
        file.long("modifiedMs") ?: 0L
    )
}

internal fun JsonObject.solarRuns(key: String) = arr(key).objects().mapNotNull { run ->
    SolarRunUi(
        id = run.nonEmptyString("id") ?: return@mapNotNull null,
        batchId = run.nonEmptyString("batchId"),
        title = run.str("title").orEmpty(),
        date = run.str("date").orEmpty(),
        warnings = run.arr("warnings").strings(),
        legs = run.arr("legs").objects().map { leg ->
            val slit = leg.solarTrialDetails(false)
            SolarLegUi(
                leg.integer("number") ?: 0, leg.integer("recordingFrames") ?: 0,
                leg.obj("coverage")?.let {
                    SolarScanCoverageReport(
                        it.dbl("first") ?: return@let null, it.dbl("last") ?: return@let null,
                        it.dbl("start") ?: return@let null, it.dbl("end") ?: return@let null,
                        it.bool("complete") == true, it.bool("acceleration") == true,
                        it.bool("deceleration") == true, it.dbl("stable") ?: return@let null
                    )
                },
                slit.slitTracking ?: SolarSlitModeRecord(),
                slit.slitHistory,
                leg.solarProducts()
            )
        }
    )
}
