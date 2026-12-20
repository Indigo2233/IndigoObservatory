package com.indigo.mobileobservatory.ui.screens

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePostStackScreenTest {
    @Test
    fun onlySerAndPserRecordingsAreAdmitted() {
        assertTrue(isPostStackRecording("moon.ser"))
        assertTrue(isPostStackRecording("moon.PSER", "PSER"))
        assertTrue(isPostStackRecording("recording", "SER"))
        assertFalse(isPostStackRecording("moon.fits", "FITS"))
        assertFalse(isPostStackRecording("moon.jpg", "JPG"))
        assertFalse(isPostStackRecording("moon.mp4", "MP4"))
        assertFalse(isPostStackRecording("recording", null))
    }

    @Test
    fun cachedFileWithinMatchesOnlyTheTaskDirectory() {
        val directory = File("cache/post-stack-1")
        assertTrue(cachedFileWithin(directory, directory))
        assertTrue(cachedFileWithin(directory, File(directory, "remote.ser")))
        assertFalse(cachedFileWithin(directory, File("cache/post-stack-10/remote.ser")))
        assertFalse(cachedFileWithin(directory, File("cache/other/remote.ser")))
    }
}
