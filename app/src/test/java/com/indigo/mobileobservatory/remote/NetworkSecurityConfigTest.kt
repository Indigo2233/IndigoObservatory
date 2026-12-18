package com.indigo.mobileobservatory.remote

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.w3c.dom.Element

class NetworkSecurityConfigTest {
    @Test
    fun everyApiLevelAllowsPrivateLanCleartextAndKeepsJplHttpsOnly() {
        for (path in listOf(
            "src/main/res/xml/observatory_network_security.xml",
            "src/main/res/xml-v35/observatory_network_security.xml"
        )) {
            val file = listOf(File(path), File("app/$path")).firstOrNull { it.isFile }
            assertNotNull("Missing network security config: $path", file)
            val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val root = document.documentElement
            val base = root.childElements("base-config").singleOrNull()
            assertNotNull("$path must define one base-config", base)
            assertEquals(
                "$path must allow private-LAN cleartext HTTP for remote transport",
                "true",
                base?.getAttribute("cleartextTrafficPermitted")
            )
            val jpl = root.childElements("domain-config")
                .singleOrNull { config ->
                    config.childElements("domain").any { it.textContent.trim() == "ssd.jpl.nasa.gov" }
                }
            assertNotNull("$path must keep the JPL Horizons domain config", jpl)
            assertEquals(
                "$path must keep JPL Horizons HTTPS-only",
                "false",
                jpl?.getAttribute("cleartextTrafficPermitted")
            )
        }
    }

    private fun Element.childElements(name: String): List<Element> {
        val nodes = childNodes
        return buildList {
            for (index in 0 until nodes.length) {
                val node = nodes.item(index)
                if (node is Element && node.tagName == name) add(node)
            }
        }
    }
}
