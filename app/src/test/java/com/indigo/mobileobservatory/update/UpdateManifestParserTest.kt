package com.indigo.mobileobservatory.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManifestParserTest {
    private val sha256 = "a".repeat(64)

    private fun manifestJson(
        versionCode: Int = 43,
        versionName: String = "1.0.7",
        apkUrl: String = "https://example.com/app.apk",
        sha256: String = this.sha256,
        mandatory: Boolean = false,
        minSupportedVersionCode: Int = 0
    ): String = """
        {
          "versionCode": $versionCode,
          "versionName": "$versionName",
          "apkUrl": "$apkUrl",
          "sha256": "$sha256",
          "notes": "Fixes for the mount reconnect path.",
          "mandatory": $mandatory,
          "minSupportedVersionCode": $minSupportedVersionCode
        }
    """.trimIndent()

    @Test
    fun `parses a complete manifest`() {
        val manifest = UpdateManifestParser.parse(manifestJson())

        assertEquals(43, manifest.versionCode)
        assertEquals("1.0.7", manifest.versionName)
        assertEquals("https://example.com/app.apk", manifest.apkUrl)
        assertEquals(sha256, manifest.sha256)
        assertEquals("Fixes for the mount reconnect path.", manifest.notes)
        assertFalse(manifest.mandatory)
    }

    @Test
    fun `rejects a manifest without a checksum`() {
        assertThrows(UpdateManifestFormatException::class.java) {
            UpdateManifestParser.parse(manifestJson(sha256 = ""))
        }
    }

    @Test
    fun `rejects a non-https download url`() {
        assertThrows(UpdateManifestFormatException::class.java) {
            UpdateManifestParser.parse(manifestJson(apkUrl = "http://example.com/app.apk"))
        }
    }

    @Test
    fun `rejects a manifest without a version code`() {
        assertThrows(UpdateManifestFormatException::class.java) {
            UpdateManifestParser.parse(manifestJson(versionCode = 0))
        }
    }

    @Test
    fun `compares version codes against the running build`() {
        val manifest = UpdateManifestParser.parse(manifestJson(versionCode = 43))

        assertTrue(manifest.isNewerThan(42))
        assertFalse(manifest.isNewerThan(43))
        assertFalse(manifest.isNewerThan(44))
    }

    @Test
    fun `treats an outdated minimum version as required`() {
        val manifest = UpdateManifestParser.parse(
            manifestJson(versionCode = 50, minSupportedVersionCode = 45)
        )

        assertTrue(manifest.isRequiredFor(44))
        assertFalse(manifest.isRequiredFor(45))
    }

    @Test
    fun `treats an explicitly mandatory release as required`() {
        val manifest = UpdateManifestParser.parse(manifestJson(mandatory = true))

        assertTrue(manifest.isRequiredFor(42))
    }

    @Test
    fun `feed falls back to the mirror when the release asset fails`() {
        val requested = mutableListOf<String>()
        val feed = UpdateFeed { url ->
            requested += url
            if (url.contains("releases")) null else manifestJson()
        }

        val manifest = feed.latest(listOf("https://github.com/releases/update.json", "https://mirror/update.json"))

        assertEquals(43, manifest?.versionCode)
        assertEquals(2, requested.size)
    }

    @Test
    fun `feed skips a malformed source and keeps looking`() {
        val feed = UpdateFeed { url ->
            if (url.contains("releases")) "{ not json" else manifestJson()
        }

        val manifest = feed.latest(listOf("https://github.com/releases/update.json", "https://mirror/update.json"))

        assertEquals("1.0.7", manifest?.versionName)
    }

    @Test
    fun `feed returns null when every source is unavailable`() {
        val feed = UpdateFeed { null }

        assertNull(feed.latest(listOf("https://github.com/releases/update.json", "https://mirror/update.json")))
    }

    @Test
    fun `parses optional apkSize and ioai-v1 deltaIndex`() {
        val indexSha = "b".repeat(64)
        val raw = """
            {
              "versionCode": 85,
              "versionName": "1.2.1",
              "apkUrl": "https://example.com/app.apk",
              "sha256": "$sha256",
              "apkSize": 48123456,
              "deltaIndex": {
                "format": "ioai-v1",
                "encoding": "deflate-base64",
                "sha256": "$indexSha",
                "data": "eJzLSM3JyQcAAfAA7w=="
              }
            }
        """.trimIndent()

        val manifest = UpdateManifestParser.parse(raw)

        assertEquals(48123456L, manifest.apkSize)
        assertEquals("ioai-v1", manifest.deltaIndex?.format)
        assertEquals("deflate-base64", manifest.deltaIndex?.encoding)
        assertEquals(indexSha, manifest.deltaIndex?.sha256)
        assertEquals("eJzLSM3JyQcAAfAA7w==", manifest.deltaIndex?.data)
    }

    @Test
    fun `ignores unknown deltaIndex format without rejecting manifest`() {
        val raw = """
            {
              "versionCode": 85,
              "versionName": "1.2.1",
              "apkUrl": "https://example.com/app.apk",
              "sha256": "$sha256",
              "deltaIndex": {
                "format": "ioai-v99",
                "encoding": "deflate-base64",
                "sha256": "${"c".repeat(64)}",
                "data": "AAAA"
              }
            }
        """.trimIndent()

        val manifest = UpdateManifestParser.parse(raw)

        assertEquals(85, manifest.versionCode)
        assertNull(manifest.deltaIndex)
    }
}
