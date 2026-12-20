package com.indigo.mobileobservatory.ui.screens

/** Source modes defined by the Host Live broadcast contract. */
enum class RemoteLiveBroadcastSourceMode(
    val defaultSource: String,
    val publicSources: List<String>
) {
    MAIN("main", listOf("main")),
    STACK("stack", listOf("stack")),
    COMPARE("main", listOf("main", "stack"))
}

enum class RemoteLiveBroadcastUiStatus {
    STOPPED,
    STARTING,
    LIVE,
    PAUSED,
    STOPPING,
    ROTATING_CODE,
    ERROR
}

const val REMOTE_LIVE_TITLE_MAX = 120
const val REMOTE_LIVE_OBJECT_TYPE_MAX = 60
const val REMOTE_LIVE_DISTANCE_MAX = 60
const val REMOTE_LIVE_DESCRIPTION_MAX = 2000

data class RemoteLiveBroadcastDraft(
    val sourceMode: RemoteLiveBroadcastSourceMode = RemoteLiveBroadcastSourceMode.MAIN,
    val title: String = "",
    val objectType: String = "",
    val distance: String = "",
    val description: String = "",
    val showViewerCount: Boolean = false,
    val showStackStats: Boolean = false,
    val allowSavePreview: Boolean = false
) {
    /** Keeps editable values inside the Host limits without changing valid text. */
    fun bounded(): RemoteLiveBroadcastDraft = copy(
        title = limitSingleLine(title, REMOTE_LIVE_TITLE_MAX),
        objectType = limitSingleLine(objectType, REMOTE_LIVE_OBJECT_TYPE_MAX),
        distance = limitSingleLine(distance, REMOTE_LIVE_DISTANCE_MAX),
        description = limitPlainText(description, REMOTE_LIVE_DESCRIPTION_MAX)
    )

    /** The value submitted for start/update. */
    fun normalized(): RemoteLiveBroadcastDraft {
        val clean = bounded()
        return clean.copy(
            title = clean.title.trim(),
            objectType = clean.objectType.trim(),
            distance = clean.distance.trim(),
            description = clean.description.trim()
        )
    }

    private fun limitSingleLine(value: String, maxChars: Int): String =
        value.asSequence()
            .filterNot { it.isISOControl() || it == '\r' || it == '\n' }
            .take(maxChars)
            .joinToString("")

    private fun limitPlainText(value: String, maxChars: Int): String =
        value.asSequence()
            .filter { it == '\n' || it == '\r' || it == '\t' || !it.isISOControl() }
            .take(maxChars)
            .joinToString("")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
}

data class RemoteLiveBroadcastValidation(
    val titleTooLong: Boolean = false,
    val objectTypeTooLong: Boolean = false,
    val distanceTooLong: Boolean = false,
    val descriptionTooLong: Boolean = false
) {
    val valid: Boolean get() = !titleTooLong && !objectTypeTooLong && !distanceTooLong && !descriptionTooLong
}

fun RemoteLiveBroadcastDraft.validation(): RemoteLiveBroadcastValidation =
    RemoteLiveBroadcastValidation(
        titleTooLong = title.length > REMOTE_LIVE_TITLE_MAX,
        objectTypeTooLong = objectType.length > REMOTE_LIVE_OBJECT_TYPE_MAX,
        distanceTooLong = distance.length > REMOTE_LIVE_DISTANCE_MAX,
        descriptionTooLong = description.length > REMOTE_LIVE_DESCRIPTION_MAX
    )

data class RemoteLiveBroadcastUiState(
    val status: RemoteLiveBroadcastUiStatus = RemoteLiveBroadcastUiStatus.STOPPED,
    val draft: RemoteLiveBroadcastDraft = RemoteLiveBroadcastDraft(),
    val appliedDraft: RemoteLiveBroadcastDraft? = null,
    val watchUrl: String? = null,
    val generation: Long? = null,
    val viewerCount: Int? = null,
    val stackCount: Int? = null,
    val totalExposureSeconds: Double? = null,
    val errorMessage: String? = null,
    val permissionDenied: Boolean = false
) {
    val busy: Boolean
        get() = status == RemoteLiveBroadcastUiStatus.STARTING ||
            status == RemoteLiveBroadcastUiStatus.STOPPING ||
            status == RemoteLiveBroadcastUiStatus.ROTATING_CODE
    val active: Boolean
        get() = status == RemoteLiveBroadcastUiStatus.LIVE || status == RemoteLiveBroadcastUiStatus.PAUSED
    val configEditable: Boolean
        get() = !permissionDenied && !busy &&
            (status == RemoteLiveBroadcastUiStatus.STOPPED || status == RemoteLiveBroadcastUiStatus.ERROR)
    val canStart: Boolean
        get() = !permissionDenied && !busy &&
            (status == RemoteLiveBroadcastUiStatus.STOPPED || status == RemoteLiveBroadcastUiStatus.ERROR) &&
            draft.validation().valid
    val canPause: Boolean
        get() = !permissionDenied && !busy && status == RemoteLiveBroadcastUiStatus.LIVE
    val canResume: Boolean
        get() = !permissionDenied && !busy && status == RemoteLiveBroadcastUiStatus.PAUSED
    val canStop: Boolean
        get() = !permissionDenied && !busy && active
    val canRotateCode: Boolean
        get() = !permissionDenied && !busy && active
    /** Watch links from an ended, rotating or failed generation must not be shown. */
    val visibleWatchUrl: String?
        get() = watchUrl?.takeIf { active && !permissionDenied && it.isNotBlank() }
    val hasWatchLink: Boolean
        get() = visibleWatchUrl != null
    val showsViewerCount: Boolean
        get() = active && !permissionDenied && draft.showViewerCount
    val showsStackStats: Boolean
        get() = active && !permissionDenied && draft.showStackStats
    val startsWithEditedDraft: Boolean
        get() = appliedDraft == null || draft.normalized() != appliedDraft.normalized()
}

fun RemoteLiveBroadcastUiState.withDraft(
    transform: (RemoteLiveBroadcastDraft) -> RemoteLiveBroadcastDraft
): RemoteLiveBroadcastUiState =
    if (!configEditable) this
    else copy(draft = transform(draft).bounded(), errorMessage = null)

data class RemoteLiveBroadcastCallbacks(
    val onDraftChange: (RemoteLiveBroadcastDraft) -> Unit = {},
    val onStart: (RemoteLiveBroadcastDraft) -> Unit = {},
    val onPause: () -> Unit = {},
    val onResume: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onRotateWatchCode: () -> Unit = {},
    val onDismissError: () -> Unit = {},
    val onOpenPermissionSettings: (() -> Unit)? = null,
    val onWatchLinkCopied: (String) -> Unit = {}
)
