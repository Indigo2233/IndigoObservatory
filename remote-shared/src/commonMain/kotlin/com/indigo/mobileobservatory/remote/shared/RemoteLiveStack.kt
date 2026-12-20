package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.stacking.*
import com.indigo.mobileobservatory.camera.Roi
import kotlinx.serialization.json.*

internal fun StackProcessingParameters.recipeJson(): JsonObject = buildJsonObject {
    put("schema", 1)
    put("preset", preset.name)
    put("blackPoint", blackPoint)
    put("whitePoint", whitePoint)
    put("midtone", midtone)
    put("curve", curve)
    put("brightness", brightness)
    put("localContrast", localContrast)
    put("highlightCompression", highlightCompression)
    put("sharpening", sharpening)
    put("autoWhiteBalance", autoWhiteBalance)
    put("redBalance", redBalance)
    put("blueBalance", blueBalance)
    put("saturation", saturation)
    put("stretchEnabled", stretchEnabled)
    put("whiteBalanceEnabled", whiteBalanceEnabled)
    put("saturationEnabled", saturationEnabled)
    put("displayVersion", displayVersion)
    put("background", buildJsonObject {
        put("enabled", background.enabled)
        put("strength", background.strength)
        put("gridSize", background.gridSize)
        put("mode", background.mode.name)
        put("sampleRadius", background.sampleRadius)
        put("samplePoints", buildJsonArray {
            background.samplePoints.forEach { add(buildJsonArray { add(it.x); add(it.y) }) }
        })
        put("targetMasks", buildJsonArray {
            background.targetMasks.forEach {
                add(buildJsonArray { add(it.left); add(it.top); add(it.right); add(it.bottom) })
            }
        })
    })
}

private fun JsonObject.finite(key: String, min: Double, max: Double): Double =
    requireNotNull(dbl(key)?.takeIf { it in min..max })

private fun JsonObject.requiredFlag(key: String): Boolean = requireNotNull(bool(key))

private fun JsonObject.positions(key: String, size: Int): List<List<Double>> {
    val values = requireNotNull(arr(key))
    require(values.size <= 128)
    return values.map { entry ->
        require(entry is JsonArray && entry.size == size)
        entry.map { point -> point.jsonPrimitive.double.also { require(it in 0.0..1.0) } }
    }
}

/** Strict wire decoder. Reject incomplete updates instead of changing omitted settings. */
internal fun JsonObject.readStackRecipe(): StackProcessingParameters {
    require(integer("schema") == 1)
    val background = requireNotNull(obj("background"))
    val masks = background.positions("targetMasks", 4).map { (x1, y1, x2, y2) ->
        require(x1 < x2 && y1 < y2)
        TargetMask(x1, y1, x2, y2)
    }
    val points = background.positions("samplePoints", 2).map { (x, y) -> BackgroundSamplePoint(x, y) }
    val black = finite("blackPoint", 0.0, 1.0)
    val white = finite("whitePoint", 0.0, 1.0)
    require(black < white)
    return StackProcessingParameters(
        ProcessingPreset.valueOf(requireNotNull(str("preset"))), black, white, finite("midtone", .01, .99),
        finite("curve", 0.0, 200.0), finite("brightness", .05, 8.0), finite("localContrast", 0.0, 1.0),
        finite("highlightCompression", 0.0, 1.0), finite("sharpening", 0.0, 2.0),
        requiredFlag("autoWhiteBalance"), finite("redBalance", .25, 4.0), finite("blueBalance", .25, 4.0),
        finite("saturation", 0.0, 2.0), BackgroundParameters(
            background.requiredFlag("enabled"), background.finite("strength", 0.0, 1.0),
            requireNotNull(background.integer("gridSize")?.takeIf { it in 6..24 }), masks,
            BackgroundMode.valueOf(requireNotNull(background.str("mode"))),
            background.finite("sampleRadius", .005, .1), points
        ),
        requiredFlag("stretchEnabled"), requiredFlag("whiteBalanceEnabled"), requiredFlag("saturationEnabled"),
        requireNotNull(integer("displayVersion")?.takeIf { it in 1..3 })
    )
}

private fun JsonObject.recommendedRoi(): Roi? {
    val roi = obj("recommendedRoi") ?: return null
    return Roi(
        roi.integer("x")?.takeIf { it >= 0 } ?: return null,
        roi.integer("y")?.takeIf { it >= 0 } ?: return null,
        roi.integer("width")?.takeIf { it > 0 } ?: return null,
        roi.integer("height")?.takeIf { it > 0 } ?: return null
    )
}

fun LiveStackEdit.toCommandJson(): JsonObject = buildJsonObject {
    put("type", "stack.edit")
    put("operation", operation.name)
    put("generation", generation)
    put("target", target.name)
    calibration?.let { put("calibration", it.name) }
    id?.let { put("id", it) }
    cfa?.let { put("cfa", it) }
    algorithm?.let { put("algorithm", it.name) }
    preset?.let { put("preset", it.name) }
    recipe?.let { put("recipe", it.recipeJson()) }
    if (confirmed) put("confirmed", true)
    recommendedBin?.let { put("recommendedBin", it) }
    layoutRevision?.let { put("layoutRevision", it) }
    choice?.let {
        put("aspect", it.aspect.name)
        put("centerX", it.centerX)
        put("centerY", it.centerY)
    }
    recommendedRoi?.let {
        put("recommendedRoi", buildJsonObject {
            put("x", it.x)
            put("y", it.y)
            put("width", it.width)
            put("height", it.height)
        })
    }
}

fun parseLiveStackEdit(body: String): LiveStackEdit {
    val json = Json.parseToJsonElement(body).jsonObject
    require(json.str("type") == "stack.edit")
    val operation = StackOperation.valueOf(requireNotNull(json.str("operation")))
    val generation = requireNotNull(json["generation"]?.jsonPrimitive?.longOrNull?.takeIf { it >= 0 })
    val target = StackTarget.valueOf(requireNotNull(json.str("target")))
    val edit = LiveStackEdit(operation, generation, target, confirmed = json.bool("confirmed") == true)
    fun category() = CalibrationType.valueOf(requireNotNull(json.str("calibration")))
    fun id() = requireNotNull(json.str("id")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,128}")) })
    fun layoutRevision() = requireNotNull(json.long("layoutRevision")?.takeIf { it > 0 })
    return when (operation) {
        StackOperation.ROI_BIN -> edit.copy(layoutRevision = layoutRevision(),
            recommendedBin = requireNotNull(json.integer("recommendedBin")?.takeIf {
                it in com.indigo.mobileobservatory.camera.CameraBinningOptions
            }))
        StackOperation.ROI_PLAN, StackOperation.ROI_APPLY -> edit.copy(
            layoutRevision = layoutRevision(),
            choice = StackRoiChoice(
                StackRoiAspect.valueOf(requireNotNull(json.str("aspect"))),
                json.finite("centerX", 0.0, Int.MAX_VALUE.toDouble()),
                json.finite("centerY", 0.0, Int.MAX_VALUE.toDouble())
            ),
            recommendedRoi = if (operation == StackOperation.ROI_APPLY) requireNotNull(json.recommendedRoi()) else null
        )
        StackOperation.USE_BIN -> edit.copy(recommendedBin = requireNotNull(json.integer("recommendedBin")?.takeIf { it > 0 }))
        StackOperation.USE_ROI -> edit.copy(recommendedRoi = requireNotNull(json.recommendedRoi()))
        StackOperation.CALIBRATION_SELECT -> edit.copy(calibration = category(), id = if ("id" in json) id() else null)
        StackOperation.CALIBRATION_DELETE -> edit.copy(id = id()).also { require(it.confirmed) }
        StackOperation.CALIBRATION_CREATE -> edit.copy(calibration = category(), id = id(),
            cfa = requireNotNull(json.str("cfa")?.takeIf { it in listOf("AUTO", "MONO", "RGGB", "BGGR", "GRBG", "GBRG") }))
        StackOperation.CALIBRATION_RECORD -> edit.copy(calibration = category())
        StackOperation.DEMOSAIC -> edit.copy(algorithm = DemosaicAlgorithm.valueOf(requireNotNull(json.str("algorithm"))))
        StackOperation.PRESET -> edit.copy(preset = ProcessingPreset.valueOf(requireNotNull(json.str("preset"))))
        StackOperation.RECIPE -> {
            val recipe = requireNotNull(json.obj("recipe")).readStackRecipe()
            val background = recipe.background
            require(!background.enabled || background.mode != BackgroundMode.MANUAL || background.samplePoints.size >= 12)
            edit.copy(recipe = recipe)
        }
        else -> edit
    }
}

internal fun JsonObject.readStackWorkbench(): LiveStackWorkbench? = runCatching {
    val library = requireNotNull(obj("calibration"))
    val masters = library.arr("masters").orEmpty().map { entry ->
        val item = entry.jsonObject
        MasterUi(requireNotNull(item.str("id")), requireNotNull(item.str("name")),
            CalibrationType.valueOf(requireNotNull(item.str("type"))), requireNotNull(item.integer("width")),
            requireNotNull(item.integer("height")), requireNotNull(item.str("layout")),
            item.getValue("frameCount").jsonPrimitive.long)
    }
    val ids = library.obj("selectedIds").orEmpty().map { (type, id) ->
        CalibrationType.valueOf(type) to id.jsonPrimitive.content
    }.toMap()
    LiveStackWorkbench(
        CalibrationLibraryUi(masters, ids, library.requiredFlag("busy"),
            library["completed"]?.jsonPrimitive?.longOrNull ?: 0, library["total"]?.jsonPrimitive?.longOrNull ?: 0,
            library.str("message").orEmpty(), library.requiredFlag("locked"), library.requiredFlag("initialized")),
        requiredFlag("busy"), requiredFlag("rendering"), requiredFlag("exporting"), requiredFlag("exported"),
        requiredFlag("offlineLocked"), str("taskMessage").orEmpty(), str("backgroundWarning").orEmpty(),
        requiredFlag("isBayer"), DemosaicAlgorithm.valueOf(requireNotNull(str("algorithm"))),
        obj("processing")?.let { runCatching { it.readStackRecipe() }.getOrNull() }, str("readiness"),
        this["processingMs"]?.jsonPrimitive?.longOrNull ?: 0,
        this["javaPeakBytes"]?.jsonPrimitive?.longOrNull ?: 0, this["nativePeakBytes"]?.jsonPrimitive?.longOrNull ?: 0,
        integer("recommendedBin")?.takeIf { it > 0 }, recommendedRoi(),
        obj("planner")?.let { runCatching { it.roiPanel() }.getOrNull() }, bool("supportsPlanner") == true
    )
}.getOrNull()
