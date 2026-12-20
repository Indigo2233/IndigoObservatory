package com.indigo.mobileobservatory.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraEnvironmentResourceTest {
    @Test
    fun sharedEnvironmentResourcesMatchAndAreReferenced() {
        val root = "../remote-shared/src/commonMain"
        val english = stringsFrom(File("$root/composeResources/values/camera_environment.xml"))
        val chinese = stringsFrom(File("$root/composeResources/values-zh/camera_environment.xml"))
        assertTrue(english.isNotEmpty())
        assertEquals(english.keys, chinese.keys)

        val card = File(
            "$root/kotlin/com/indigo/mobileobservatory/ui/components/CameraEnvironmentCard.kt"
        ).readText()
        english.keys.forEach { key ->
            assertTrue("Missing shared component reference: $key", card.contains("Res.string.$key"))
        }
    }

    private fun stringsFrom(file: File): Map<String, String> {
        assertTrue("Missing resource file: ${file.absolutePath}", file.isFile)
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        return buildMap {
            repeat(nodes.length) { index ->
                val node = nodes.item(index)
                val key = node.attributes.getNamedItem("name").nodeValue
                assertFalse("Duplicate resource key: $key", containsKey(key))
                put(key, node.textContent)
            }
        }
    }
}
