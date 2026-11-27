package com.dylanvillacorta.lectoryape

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VersionCodeTest {

    private fun parseVersionCode(versionText: String): Int {
        val trimmed = versionText.trim()
        val match = Regex("^(\\d+)\\.(\\d+)\\.(\\d+)$").matchEntire(trimmed)
            ?: throw IllegalArgumentException(
                "Formato de VERSION invalido: '$trimmed'. Se esperaba X.Y.Z."
            )
        val (major, minor, patch) = match.destructured
        return major.toInt() * 10000 + minor.toInt() * 100 + patch.toInt()
    }

    @Test
    fun calculaVersionCodeCorrectamente() {
        assertEquals(100, parseVersionCode("0.1.0"))
        assertEquals(10203, parseVersionCode("1.2.3"))
        assertEquals(21005, parseVersionCode("2.10.5\n"))
    }

    @Test
    fun rechazaFormatoInvalido() {
        assertThrows(IllegalArgumentException::class.java) {
            parseVersionCode("0.1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseVersionCode("v0.1.0")
        }
    }
}
