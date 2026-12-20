package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PushToFormattingTest {
    @Test
    fun pushToResourcesUseOnlyStringArgumentsAfterManualFormatting() {
        val resources = listOf(
            read("../remote-shared/src/commonMain/composeResources/values/pointing_parity.xml"),
            read("../remote-shared/src/commonMain/composeResources/values-zh/pointing_parity.xml")
        )
        for (xml in resources) {
            assertFalse(xml.contains("%%"))
            val placeholder = Regex("""%(?:\d+\${'$'})?[-#+ 0,(]*\d*(?:\.\d+)?[A-Za-z%]""")
            val tokens = placeholder.findAll(xml).map { it.value }.toList()
            assertTrue("position resource must keep placeholders", tokens.isNotEmpty())
            tokens.forEach { token ->
                assertTrue(
                    "unsupported Compose string format: $token",
                    token.length >= 4 && token.startsWith("%") && token.endsWith("\$s") &&
                        token.substring(1, token.length - 2).all(Char::isDigit)
                )
            }
        }
        assertTrue(
            resources[0].contains(
                "name=\"observatory_push_to_position\">Telescope axis · RA %1\$s h · Dec %2\$s° (J2000)"
            )
        )
        assertTrue(
            resources[1].contains(
                "name=\"observatory_push_to_position\">镜筒光轴 · 赤经 %1\$s h · 赤纬 %2\$s°（J2000）"
            )
        )

        val screen = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryPushToScreen.kt"
        )
        assertTrue(screen.contains("observatoryPushToPositionArguments(result.raDeg, result.decDeg)"))
        assertTrue(screen.contains("formatDecimal(raDeg / 15.0, 3)"))
        assertTrue(screen.contains("formatDecimal(decDeg, 2)"))
        assertTrue(screen.contains("Res.string.observatory_push_to_position"))
        assertTrue(screen.contains("raText,"))
        assertTrue(screen.contains("decText"))
    }

    private fun read(relative: String): String {
        val candidates = listOf(File(relative), File("app/$relative"))
        val file = candidates.firstOrNull { it.isFile }
        assertTrue("missing $relative", file != null)
        return file!!.readText()
    }
}
