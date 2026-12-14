package com.indigo.mobileobservatory.validation

import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal object RustBaselineComparator {
    fun assertPixelsEqual(expected: ByteArray, actual: ByteArray, label: String) {
        if (!expected.contentEquals(actual)) {
            val firstDifference = expected.indices
                .take(minOf(expected.size, actual.size))
                .firstOrNull { expected[it] != actual[it] }
                ?: minOf(expected.size, actual.size)
            throw AssertionError(
                "$label pixel mismatch at byte $firstDifference, " +
                    "expected=${expected.size} actual=${actual.size}"
            )
        }
    }

    fun assertMetadataEqual(expected: JSONObject, actual: JSONObject, label: String) {
        val expectedCanonical = canonicalJson(expected)
        val actualCanonical = canonicalJson(actual)
        if (expectedCanonical != actualCanonical) {
            throw AssertionError(
                "$label metadata mismatch, expectedSha256=${sha256(expectedCanonical)}, " +
                    "actualSha256=${sha256(actualCanonical)}"
            )
        }
    }

    fun metadataDigest(value: JSONObject): String = sha256(canonicalJson(value))

    fun assertActionsEqual(expected: List<String>, actual: List<String>, label: String) {
        if (expected != actual) {
            val firstDifference = expected.indices.union(actual.indices)
                .sorted()
                .firstOrNull { expected.getOrNull(it) != actual.getOrNull(it) }
            throw AssertionError(
                "$label action order mismatch at index $firstDifference, " +
                    "expected=$expected actual=$actual"
            )
        }
    }

    fun sha256(value: String): String =
        sha256(value.toByteArray(Charsets.UTF_8))

    fun sha256(value: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value)
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun canonicalJson(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> value.keys().asSequence()
            .sorted()
            .joinToString(separator = ",", prefix = "{", postfix = "}") { key ->
                "${JSONObject.quote(key)}:${canonicalJson(value.get(key))}"
            }
        is JSONArray -> (0 until value.length())
            .joinToString(separator = ",", prefix = "[", postfix = "]") {
                canonicalJson(value.get(it))
            }
        is String -> JSONObject.quote(value)
        is Number, is Boolean -> value.toString()
        else -> error("Unsupported metadata value ${value.javaClass.name}")
    }
}
