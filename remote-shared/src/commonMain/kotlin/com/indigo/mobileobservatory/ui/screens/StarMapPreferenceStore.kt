package com.indigo.mobileobservatory.ui.screens

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Persistence boundary for non-sensitive star-map preferences.
 * Browser storage implementations may throw at any time; the store then keeps
 * working in memory for the current session.
 */
internal interface StarMapPreferenceStorage {
    fun read(): String?
    fun write(value: String?)
}

internal class StarMapPreferenceStore(
    private val storage: StarMapPreferenceStorage
) {
    private val values = LinkedHashMap<String, String>()
    private var loaded = false

    fun get(key: String): String? {
        if (!isAllowedKey(key)) return null
        ensureLoaded()
        return values[key]
    }

    fun put(key: String, value: String?) {
        if (!isAllowedKey(key)) return
        if (value != null && !isAllowedValue(value)) return
        ensureLoaded()
        if (value == null) {
            if (values.remove(key) == null) return
        } else {
            val hadKey = key in values
            val previous = values[key]
            if (hadKey && previous == value) return
            if (!hadKey && values.size >= MAX_ENTRIES) return
            values[key] = value
            if (encode(values).length > MAX_PAYLOAD_CHARS) {
                if (hadKey) values[key] = previous ?: value else values.remove(key)
                return
            }
        }
        persist()
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val raw = try {
            storage.read()
        } catch (_: Throwable) {
            null
        }
        values.putAll(decode(raw))
    }

    private fun persist() {
        val payload = if (values.isEmpty()) null else encode(values)
        try {
            storage.write(payload)
        } catch (_: Throwable) {
            // The in-memory map remains authoritative for this page session.
        }
    }

    internal companion object {
        const val MAX_PAYLOAD_CHARS = 256 * 1024
        const val MAX_KEY_CHARS = 96
        const val MAX_VALUE_CHARS = 16 * 1024
        const val MAX_ENTRIES = 256

        private val KEY_PATTERN = Regex("""^[a-z][a-z0-9_]*$""")
        private val SENSITIVE_KEY_PARTS = listOf(
            "token",
            "secret",
            "credential",
            "password",
            "cookie",
            "auth",
            "session",
            "ticket",
            "instance",
            "control"
        )

        fun isAllowedKey(key: String): Boolean {
            if (key.length !in 1..MAX_KEY_CHARS || !KEY_PATTERN.matches(key)) return false
            if (key != "plate_focal_length_mm" && !key.startsWith("star_map_")) return false
            return SENSITIVE_KEY_PARTS.none { it in key }
        }

        fun isAllowedValue(value: String): Boolean =
            value.length <= MAX_VALUE_CHARS && '\u0000' !in value

        fun encode(values: Map<String, String>): String {
            val safe = LinkedHashMap<String, JsonElement>()
            for ((key, value) in values) {
                if (safe.size >= MAX_ENTRIES) break
                if (isAllowedKey(key) && isAllowedValue(value)) safe[key] = JsonPrimitive(value)
            }
            return JsonObject(safe).toString()
        }

        fun decode(raw: String?): Map<String, String> {
            if (raw.isNullOrBlank() || raw.length > MAX_PAYLOAD_CHARS) return emptyMap()
            val root = try {
                Json.parseToJsonElement(raw) as? JsonObject
            } catch (_: Throwable) {
                null
            } ?: return emptyMap()
            if (root.size > MAX_ENTRIES) return emptyMap()
            val result = LinkedHashMap<String, String>()
            for ((key, element) in root) {
                if (!isAllowedKey(key)) continue
                val primitive = element as? JsonPrimitive ?: continue
                if (!primitive.isString) continue
                val value = primitive.content
                if (isAllowedValue(value)) result[key] = value
            }
            return result
        }
    }
}
