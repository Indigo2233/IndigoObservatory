package com.indigo.mobileobservatory.ui.screens

import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.media.MediaImageEditSettings
import com.indigo.mobileobservatory.media.MediaImageExportFormat
import com.indigo.mobileobservatory.quality.InspectionSource
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaTransferUi

enum class ObservatoryMediaEditNotice {
    SAVED,
    RECIPE_SAVED,
    RECIPE_RESTORED,
    RECIPE_MISSING_SOURCE,
    RECIPE_SAVE_FAILED
}

data class ObservatoryMediaFitsHeaderUi(
    val instrument: String = "",
    val exposure: String = "",
    val isoSpeed: String = "",
    val geometry: String = "",
    val pixels: String = "",
    val headerFile: String = "",
    val rawFile: String = "",
    val headerText: String = "",
    val canShare: Boolean = true
)

data class ObservatoryMediaMetadataUi(
    val summary: String = "",
    val details: String = "",
    val fitsHeader: ObservatoryMediaFitsHeaderUi? = null
)

data class ObservatoryMediaEditUi(
    val inlineCapable: Boolean = false,
    val inlineAvailable: Boolean = false,
    val active: Boolean = false,
    val settings: MediaImageEditSettings = MediaImageEditSettings(),
    val colorSource: Boolean = true,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val dirty: Boolean = false,
    val preparing: Boolean = false,
    val exporting: Boolean = false,
    val savingRecipe: Boolean = false,
    val savedOutputName: String? = null,
    val showLinearSource: Boolean = false,
    val notice: ObservatoryMediaEditNotice? = null,
    val recipeWarning: Boolean = false,
    val error: String? = null,
    val canRetryPrepare: Boolean = false
)

data class ObservatoryMediaDetailUi(
    val item: ObservatoryMediaItem,
    val readAllowed: Boolean = true,
    val canControl: Boolean = true,
    val readOnlyReason: String? = null,
    val externalUp: Boolean = false,
    val transfer: ObservatoryMediaTransferUi? = null,
    val availability: MediaPreviewAvailability = MediaPreviewAvailability.READY,
    val image: ImageBitmap? = null,
    val imageDescription: String? = null,
    val frameIndex: Int = 0,
    val frameCount: Int = 1,
    val playing: Boolean = false,
    val canPlay: Boolean = false,
    val loading: Boolean = false,
    val previewError: String? = null,
    val previewProblem: MediaProblem = MediaProblem.NONE,
    val playbackProblem: MediaProblem = MediaProblem.NONE,
    val canRetryPreview: Boolean = false,
    val externalPlayback: Boolean = false,
    val metadata: ObservatoryMediaMetadataUi = ObservatoryMediaMetadataUi(),
    val edit: ObservatoryMediaEditUi = ObservatoryMediaEditUi(),
    val canDownload: Boolean = false,
    val canShare: Boolean = false,
    val canEnterEdit: Boolean = false,
    val canPostStack: Boolean = false,
    val canSolarScan: Boolean = false,
    val canPlateSolve: Boolean = false,
    val canRename: Boolean = false,
    val canDelete: Boolean = false,
    val canOpenFullscreen: Boolean = false,
    val waitingForMediaLease: Boolean = false,
    val deleting: Boolean = false,
    val inspectionOriginal: InspectionSource.Saved? = null,
    val detachedEditor: Boolean = false
)

interface ObservatoryMediaDetailActions {
    fun onBack()
    fun interceptBack(): Boolean = false
    fun onTogglePlay() {}
    fun onSeek(index: Int) {}
    fun onStep(delta: Int) {}
    fun onRetryPreview() {}
    fun onOpenFullscreen() {}
    fun onExternalPlay() {}
    fun onDownload() {}
    fun onShare() {}
    fun onPlateSolve() {}
    fun onPostStack() {}
    fun onSolarScan() {}
    fun onEnterEdit() {}
    fun onEditActiveChange(active: Boolean) {}
    fun onUpdateSettings(settings: MediaImageEditSettings) {}
    fun onChangeSettings(settings: MediaImageEditSettings) {}
    fun onCommitGesture() {}
    fun onUndo() {}
    fun onRedo() {}
    fun onAutoWhiteBalance() {}
    fun onExport(format: MediaImageExportFormat) {}
    fun onCancelExport() {}
    fun onViewSaved() {}
    fun onViewLinearSource() {}
    fun onRetryPrepare() {}
    fun onSaveRecipe() {}
    fun onShareFitsHeader() {}
    fun onCopyText(text: String) {}
    fun onDelete() {}
    suspend fun rename(stem: String): String? = null
    suspend fun saveRecipeAndLeave(): Boolean = false
    suspend fun discardEdits() {}
}
