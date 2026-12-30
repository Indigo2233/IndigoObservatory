package com.indigo.mobileobservatory.ui.model

/** A Host-reported blocker for this action, independent of manual push-to and plain GOTO. */
enum class CenteringIssue {
    MOUNT, SITE, OPTICS, DATABASE, EXPOSURE, RAW, PREVIEW, CALIBRATION, GUIDING, BUSY, SAME_CAMERA,
    MOUNT_DISCONNECTED, MOUNT_READ_ONLY;

    // Older hosts use MOUNT for missing coordinates or an unspecified mount blocker.
    val isMountIssue: Boolean
        get() = this == MOUNT || this == MOUNT_DISCONNECTED || this == MOUNT_READ_ONLY
}
