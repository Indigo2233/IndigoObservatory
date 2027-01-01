package com.indigo.mobileobservatory.ui.viewmodel

/** Sample the controller, never a delayed combine payload. AF and sequence acquire
 * their own frames and restore preview. A manual FITS save only borrows a frame:
 * it must see the settled revision without consuming the preview restart. */
internal class FilterWheelRevision(private val read: () -> Triple<Boolean, Int, Boolean>) {
    private var sampled: Triple<Boolean, Int, Boolean>? = null
    private var revision = 0L
    private var previewChange = false

    @Synchronized fun commandIssued() {
        // Includes a fast switch out and back between two controller samples.
        revision++
    }

    @Synchronized fun current(): Long {
        val state = read()
        if (sampled != state) {
            sampled = state
            revision++
            previewChange = true
        }
        return revision
    }

    @Synchronized fun forExclusiveCapture(): Long {
        val value = current()
        previewChange = false
        return value
    }

    @Synchronized fun consumePreviewChange(): Boolean {
        current()
        return previewChange.also { previewChange = false }
    }
}
