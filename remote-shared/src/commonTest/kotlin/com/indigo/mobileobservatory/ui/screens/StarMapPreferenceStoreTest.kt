package com.indigo.mobileobservatory.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StarMapPreferenceStoreTest {
    private class FakeStorage(
        var payload: String? = null,
        var failRead: Boolean = false,
        var failWrite: Boolean = false
    ) : StarMapPreferenceStorage {
        var writes = 0
        override fun read(): String? {
            if (failRead) error("storage read unavailable")
            return payload
        }

        override fun write(value: String?) {
            writes++
            if (failWrite) error("storage quota exceeded")
            payload = value
        }
    }

    @Test
    fun persistsAllowedPreferencesAndReloadsThem() {
        val storage = FakeStorage()
        val first = StarMapPreferenceStore(storage)
        first.put("star_map_follow_phone", "true")
        first.put("star_map_client_site_latitude", "32.0603")
        first.put("star_map_user_telescopes", """[{"name":"C8","focal":2032}]""")
        first.put("plate_focal_length_mm", "525.0")

        val encoded = checkNotNull(storage.payload)
        assertTrue(encoded.startsWith("{") && encoded.endsWith("}"))
        assertFalse(encoded.contains("token", ignoreCase = true))

        val second = StarMapPreferenceStore(storage)
        assertEquals("true", second.get("star_map_follow_phone"))
        assertEquals("32.0603", second.get("star_map_client_site_latitude"))
        assertEquals("525.0", second.get("plate_focal_length_mm"))
        assertEquals("""[{"name":"C8","focal":2032}]""", second.get("star_map_user_telescopes"))
    }

    @Test
    fun removesEntriesAndCleansEmptyStorage() {
        val storage = FakeStorage()
        val store = StarMapPreferenceStore(storage)
        store.put("star_map_follow_phone", "true")
        assertTrue(storage.payload?.contains("star_map_follow_phone") == true)
        store.put("star_map_follow_phone", null)
        assertNull(storage.payload)
        assertNull(StarMapPreferenceStore(storage).get("star_map_follow_phone"))
    }

    @Test
    fun rejectsSensitiveOrUnexpectedKeys() {
        val storage = FakeStorage()
        val store = StarMapPreferenceStore(storage)
        listOf(
            "auth_token",
            "star_map_control_credential",
            "star_map_session_cookie",
            "star_map_upload_ticket",
            "other_preference",
            "star_map/unsafe"
        ).forEach { key ->
            store.put(key, "secret-value")
            assertNull(store.get(key))
        }
        assertEquals(0, storage.writes)
        assertNull(storage.payload)
    }

    @Test
    fun ignoresMalformedOrUntrustedStoredJson() {
        val storage = FakeStorage(
            payload = """
                {
                  "star_map_follow_phone": "true",
                  "star_map_follow_mount": false,
                  "star_map_nested": {"value":"bad"},
                  "star_map_number": 42,
                  "auth_token": "not-a-preference",
                  "star_map_oversized": "${"x".repeat(StarMapPreferenceStore.MAX_VALUE_CHARS + 1)}"
                }
            """.trimIndent()
        )
        val store = StarMapPreferenceStore(storage)
        assertEquals("true", store.get("star_map_follow_phone"))
        assertNull(store.get("star_map_follow_mount"))
        assertNull(store.get("star_map_nested"))
        assertNull(store.get("star_map_number"))
        assertNull(store.get("auth_token"))
        assertNull(store.get("star_map_oversized"))

        val corrupt = StarMapPreferenceStore(FakeStorage(payload = "{not-json"))
        assertNull(corrupt.get("star_map_follow_phone"))

        val oversized = StarMapPreferenceStore(
            FakeStorage(payload = "x".repeat(StarMapPreferenceStore.MAX_PAYLOAD_CHARS + 1))
        )
        assertNull(oversized.get("star_map_follow_phone"))
    }

    @Test
    fun fallsBackToMemoryWhenStorageThrows() {
        val readFailure = FakeStorage(failRead = true, failWrite = true)
        val store = StarMapPreferenceStore(readFailure)
        assertNull(store.get("star_map_follow_phone"))
        store.put("star_map_follow_phone", "true")
        assertEquals("true", store.get("star_map_follow_phone"))
        assertNull(StarMapPreferenceStore(readFailure).get("star_map_follow_phone"))
    }

    @Test
    fun capsPersistedEntryCountAndValueLength() {
        val storage = FakeStorage()
        val store = StarMapPreferenceStore(storage)
        repeat(StarMapPreferenceStore.MAX_ENTRIES + 20) { index ->
            store.put("star_map_pref_$index", "value-$index")
        }
        assertTrue(storage.payload != null)
        val decoded = StarMapPreferenceStore.decode(storage.payload)
        assertEquals(StarMapPreferenceStore.MAX_ENTRIES, decoded.size)
        assertNull(store.get("star_map_pref_${StarMapPreferenceStore.MAX_ENTRIES + 19}"))

        store.put("star_map_oversized", "x".repeat(StarMapPreferenceStore.MAX_VALUE_CHARS + 1))
        assertNull(store.get("star_map_oversized"))

        val payloadLimited = FakeStorage()
        val limitedStore = StarMapPreferenceStore(payloadLimited)
        repeat(20) { index ->
            limitedStore.put("star_map_large_$index", "x".repeat(StarMapPreferenceStore.MAX_VALUE_CHARS))
        }
        val limitedPayload = checkNotNull(payloadLimited.payload)
        assertTrue(limitedPayload.length <= StarMapPreferenceStore.MAX_PAYLOAD_CHARS)
        assertTrue(StarMapPreferenceStore.decode(limitedPayload).isNotEmpty())
        assertNull(limitedStore.get("star_map_large_19"))
    }
}
