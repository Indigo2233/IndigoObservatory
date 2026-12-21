package com.indigo.mobileobservatory.horizon

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class HorizonProfileRepositoryTest {

    private lateinit var tempDir: File
    private var storedActiveId: String? = null
    private var clockMillis: Long = 1_700_000_000_000L

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("horizon_repo_test").toFile()
        storedActiveId = null
        clockMillis = 1_700_000_000_000L
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun newRepo(): HorizonProfileRepository = HorizonProfileRepository(
        directory = tempDir,
        readActiveId = { storedActiveId },
        writeActiveId = { storedActiveId = it },
        clockMillis = { clockMillis }
    )

    @Test
    fun saveActivateRenameUpdateAndDeletePersistAcrossInstances() {
        val repo = newRepo()
        assertTrue(repo.listProfiles().isEmpty())
        assertNull(repo.activeProfile())

        val pointsA = listOf(
            HorizonPoint(0.0, 10.0),
            HorizonPoint(90.0, 35.0),
            HorizonPoint(180.0, 12.0),
            HorizonPoint(270.0, 15.0)
        )
        val savedA = repo.saveProfile(
            HorizonProfile(
                id = "balcony-a",
                name = "East Balcony",
                points = pointsA,
                source = HorizonSource.AR_SCAN,
                latitudeDeg = 32.0,
                longitudeDeg = 118.75,
                northCalibrated = false
            ),
            activate = true
        )
        assertEquals("balcony-a", savedA.id)
        assertEquals(1, repo.profiles.value.size)
        assertEquals(savedA.id, repo.activeProfile.value?.id)
        assertEquals(savedA.id, repo.activeProfileId())

        clockMillis += 60_000L
        val savedB = repo.saveProfile(
            HorizonProfile(
                id = "ridge-b",
                name = "Dark Site",
                points = listOf(HorizonPoint(0.0, 3.0), HorizonPoint(180.0, 4.0)),
                source = HorizonSource.MANUAL
            ),
            activate = false
        )
        assertEquals(2, repo.profiles.value.size)
        assertEquals(savedA.id, repo.activeProfile.value?.id)

        val activatedB = repo.setActiveProfile(savedB.id)
        assertEquals(savedB.id, activatedB?.id)
        assertEquals(savedB.id, repo.activeProfile.value?.id)

        clockMillis += 60_000L
        val renamedB = repo.renameProfile(savedB.id, "Mountain Ridge")
        assertEquals("Mountain Ridge", renamedB?.name)
        assertEquals("Mountain Ridge", repo.activeProfile.value?.name)

        clockMillis += 60_000L
        val updatedPoints = listOf(
            HorizonPoint(0.0, 5.0),
            HorizonPoint(90.0, 12.0),
            HorizonPoint(180.0, 6.0),
            HorizonPoint(270.0, 8.0)
        )
        val updatedB = repo.updatePoints(savedB.id, updatedPoints, northCalibrated = true)
        assertNotNull(updatedB)
        assertTrue(updatedB!!.northCalibrated)
        assertEquals(4, updatedB.points.size)

        // Reload in a fresh repository instance sharing the same disk directory and active-id store.
        val reloaded = newRepo()
        assertEquals(2, reloaded.listProfiles().size)
        assertEquals(savedB.id, reloaded.activeProfile()?.id)
        assertEquals("Mountain Ridge", reloaded.activeProfile()?.name)
        assertTrue(reloaded.activeProfile()?.northCalibrated == true)
        assertEquals(4, reloaded.activeProfile()?.points?.size)

        reloaded.deleteProfile(savedB.id)
        assertEquals(1, reloaded.listProfiles().size)
        assertNull(reloaded.activeProfile())
        assertNull(reloaded.activeProfileId())
    }

    @Test
    fun importAndExportHrzRoundTripThroughRepository() {
        val repo = newRepo()
        val rawHrz = """
            # Name: Courtyard Horizon
            0 15.0
            90 38.0
            180 22.0
            270 11.0
        """.trimIndent()

        val (imported, warnings) = repo.importHrz(
            text = rawHrz,
            fallbackName = "Fallback",
            latitudeDeg = 31.23,
            longitudeDeg = 121.47,
            activate = true
        )
        assertTrue("Unexpected warnings: $warnings", warnings.isEmpty())
        assertEquals("Courtyard Horizon", imported.name)
        assertEquals(HorizonSource.IMPORTED_HRZ, imported.source)
        assertTrue("Legacy HRZ without marker keeps the true-north import default", imported.northCalibrated)
        assertEquals(imported.id, repo.activeProfile()?.id)

        val exported = repo.exportHrz(imported)
        assertTrue(exported.isNotBlank())
        val (reimported, _) = repo.importHrz(exported, fallbackName = "Copy", activate = false)
        for (az in listOf(0.0, 90.0, 180.0, 270.0)) {
            assertEquals(
                HorizonDomainBridge.horizonAltitudeAt(imported.points, az),
                HorizonDomainBridge.horizonAltitudeAt(reimported.points, az),
                0.25
            )
        }
        assertTrue(reimported.northCalibrated)
    }

    @Test
    fun exportHrzPreservesUncalibratedAndCalibratedNorthState() {
        val repo = newRepo()
        val points = listOf(
            HorizonPoint(0.0, 6.0),
            HorizonPoint(90.0, 22.0),
            HorizonPoint(180.0, 9.0),
            HorizonPoint(270.0, 14.0)
        )
        val uncalibrated = repo.saveProfile(
            HorizonProfile(
                id = "uncalibrated",
                name = "Compass relative",
                points = points,
                source = HorizonSource.AR_SCAN,
                northCalibrated = false
            ),
            activate = true
        )
        val uncalibratedText = repo.exportHrz(uncalibrated)
        assertTrue(uncalibratedText.contains("# NorthCalibrated: false"))
        val (uncalibratedCopy, uncalibratedWarnings) = repo.importHrz(
            text = uncalibratedText,
            fallbackName = "Uncalibrated copy",
            activate = false
        )
        assertTrue("Unexpected warnings: $uncalibratedWarnings", uncalibratedWarnings.isEmpty())
        assertFalse(uncalibratedCopy.northCalibrated)

        val calibrated = repo.saveProfile(
            HorizonProfile(
                id = "calibrated",
                name = "True north ridge",
                points = points,
                source = HorizonSource.AR_SCAN,
                northCalibrated = true
            ),
            activate = true
        )
        val calibratedText = repo.exportHrz(calibrated)
        assertTrue(calibratedText.contains("# NorthCalibrated: true"))
        val (calibratedCopy, calibratedWarnings) = repo.importHrz(
            text = calibratedText,
            fallbackName = "Calibrated copy",
            activate = false
        )
        assertTrue("Unexpected warnings: $calibratedWarnings", calibratedWarnings.isEmpty())
        assertTrue(calibratedCopy.northCalibrated)
    }

    @Test
    fun clearAndUnknownActiveProfileIdsBehaveCleanly() {
        val repo = newRepo()
        val saved = repo.saveProfile(
            HorizonProfile(
                id = "site-1",
                name = "Site 1",
                points = listOf(HorizonPoint(0.0, 8.0), HorizonPoint(180.0, 8.0))
            ),
            activate = true
        )
        assertNotNull(repo.activeProfile())

        assertNull(repo.setActiveProfile(null))
        assertNull(repo.activeProfile())
        assertNull(repo.activeProfileId())
        assertEquals(1, repo.listProfiles().size)

        assertNull(repo.setActiveProfile("does-not-exist"))
        assertNull(repo.activeProfile())
        assertNotNull(repo.setActiveProfile(saved.id))
        assertFalse(repo.profiles.value.isEmpty())
    }
}
