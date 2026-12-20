package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem

/**
 * Platform-backed media-library operations that are not part of the remote
 * protocol. Remote clients leave these defaults disabled.
 */
data class ObservatoryMediaLibraryExtras(
    val canSelectMultiple: Boolean = false,
    val canBatchShare: Boolean = false,
    val canBatchExport: Boolean = false,
    val canBatchTrash: Boolean = false,
    val canRestoreAllTrash: Boolean = false,
    val canEmptyTrash: Boolean = false,
    val canReviewFramesFor: (ObservatoryMediaItem) -> Boolean = { false },
    val canSolarReconstruct: Boolean = false,
    val canOpenTrash: Boolean = true,
    val canOpenStack: Boolean = false,
    val canOpenPlateSolve: Boolean = false,
    val canOpenCamera: Boolean = false,
    val busy: Boolean = false,
    val batchBusy: Boolean = false,
    val batchCompleted: Int = 0,
    val batchTotal: Int = 0,
    val batchFailed: Boolean = false,
    val batchFailedCount: Int? = null,
    val batchSaved: Boolean = false
)

interface ObservatoryMediaLibraryActions {
    fun shareMany(items: List<ObservatoryMediaItem>) {}
    fun exportMany(items: List<ObservatoryMediaItem>) {}
    fun moveManyToTrash(items: List<ObservatoryMediaItem>) {}
    fun restoreManyFromTrash(items: List<ObservatoryMediaItem>) {}
    fun deleteManyFromTrash(items: List<ObservatoryMediaItem>) {}
    fun reviewFrames(item: ObservatoryMediaItem) {}
    fun openPostStack() {}
    fun openPlateSolve() {}
    fun cancelBatch() {}
}

object NoopObservatoryMediaLibraryActions : ObservatoryMediaLibraryActions
