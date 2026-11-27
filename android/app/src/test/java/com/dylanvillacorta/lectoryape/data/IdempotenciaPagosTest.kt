package com.dylanvillacorta.lectoryape.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IdempotenciaPagosTest {

    @Test
    fun calculaSha256HexMinusculasConVectoresConocidos() {
        // Vector 1 calculado de forma independiente sobre "550e8400-e29b-41d4-a716-446655440000|0|com.bcp.innovacxion.yapeapp|1|null|1700000000000|1700000000000"
        val clave1 = IdempotenciaPagos.calcularClave(
            deviceId = "550e8400-e29b-41d4-a716-446655440000",
            notifKey = "0|com.bcp.innovacxion.yapeapp|1|null|1700000000000",
            postTime = 1700000000000L
        )
        assertEquals(
            "d74c5dc576ff7b51215aac43b1bda10cacbf44ebcc6138baecc5193942084c75",
            clave1
        )

        // Vector 2 calculado de forma independiente sobre "dev-1|key-1|123456789"
        val clave2 = IdempotenciaPagos.calcularClave(
            deviceId = "dev-1",
            notifKey = "key-1",
            postTime = 123456789L
        )
        assertEquals(
            "dbbc5bb5bed063b79ffd98b9daa2e3241bda3ef19d4d7134bc4161c0040a3d8c",
            clave2
        )
        assertEquals(64, clave2.length)
        assertTrue(clave2.all { it in '0'..'9' || it in 'a'..'f' })

        // Vector 3 con caracteres no ASCII para verificar codificacion UTF-8 explicita sobre "dev-ñ|key-á|123"
        val claveUtf8 = IdempotenciaPagos.calcularClave(
            deviceId = "dev-ñ",
            notifKey = "key-á",
            postTime = 123L
        )
        assertEquals(
            "0357dde95be694ac4b2b0abb18771ae3996d8d907b6eb8c5e4190a1a0c62bf59",
            claveUtf8
        )
    }

    @Test
    fun claveCambiaSiCambiaCualquierComponente() {
        val base = IdempotenciaPagos.calcularClave("dev-a", "key-1", 1000L)
        assertNotEquals(base, IdempotenciaPagos.calcularClave("dev-b", "key-1", 1000L))
        assertNotEquals(base, IdempotenciaPagos.calcularClave("dev-a", "key-2", 1000L))
        assertNotEquals(base, IdempotenciaPagos.calcularClave("dev-a", "key-1", 1001L))
        assertEquals(base, IdempotenciaPagos.calcularClave("dev-a", "key-1", 1000L))
    }
}
