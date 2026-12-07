package com.dylanvillacorta.lectoryape

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VersionCodeTest {

    @Test
    fun calculaVersionCodeCorrectamente() {
        assertEquals(100, VersionParser.parseVersionCode("0.1.0"))
        assertEquals(10203, VersionParser.parseVersionCode("1.2.3"))
        assertEquals(21005, VersionParser.parseVersionCode("2.10.5\n"))
        assertEquals(100, VersionParser.parseVersionCode("  0.1.0 \r\n"))
        assertEquals("0.1.0", VersionParser.parseVersionName("  0.1.0 \r\n"))
    }

    @Test
    fun rechazaFormatoInvalido() {
        assertThrows(IllegalArgumentException::class.java) {
            VersionParser.parseVersionCode("0.1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            VersionParser.parseVersionCode("v0.1.0")
        }
        assertThrows(IllegalArgumentException::class.java) {
            VersionParser.parseVersionCode("")
        }
        assertThrows(IllegalArgumentException::class.java) {
            VersionParser.parseVersionCode("   \n")
        }
        assertThrows(IllegalArgumentException::class.java) {
            VersionParser.parseVersionCode("0.100.0")
        }
        assertThrows(IllegalArgumentException::class.java) {
            VersionParser.parseVersionCode("0.1.100")
        }
        assertThrows(IllegalArgumentException::class.java) {
            VersionParser.parseVersionCode("9999999999.0.0")
        }
    }
}
