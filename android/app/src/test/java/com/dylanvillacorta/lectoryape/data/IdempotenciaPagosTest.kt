package com.dylanvillacorta.lectoryape.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IdempotenciaPagosTest {

    @Test
    fun calculaSha512HexMinusculasConVectoresConocidos() {
        // Vector 0 (ejemplo de contracts/openapi/openapi.yaml)
        val claveContrato = IdempotenciaPagos.calcularClave(
            deviceId = "550e8400-e29b-41d4-a716-446655440000",
            notifKey = "0|com.bcp.innovacxion.yapeapp|1001|null|10234",
            postTime = 1732633500000L
        )
        assertEquals(
            "eb102de417b82e6857be3878cffbd71fa9cae314f63d0027b498835af9395c6a" +
                "7a6626d0ea7eab65dddf92916684968c17eca74b72c783aef929d2080b5bd145",
            claveContrato
        )
        assertEquals(128, claveContrato.length)

        // Vector 1 calculado de forma independiente sobre "550e8400-e29b-41d4-a716-446655440000|0|com.bcp.innovacxion.yapeapp|1|null|1700000000000|1700000000000"
        val clave1 = IdempotenciaPagos.calcularClave(
            deviceId = "550e8400-e29b-41d4-a716-446655440000",
            notifKey = "0|com.bcp.innovacxion.yapeapp|1|null|1700000000000",
            postTime = 1700000000000L
        )
        assertEquals(
            "04a0f97e76c1c652815fca121f471384916253f9f3c40ecd4c0b1113a481286e" +
                "b049274061e31e6d9fb48ad51be3a2bea31447b5020b8732442ed24baeeb452f",
            clave1
        )

        // Vector 2 calculado de forma independiente sobre "dev-1|key-1|123456789"
        val clave2 = IdempotenciaPagos.calcularClave(
            deviceId = "dev-1",
            notifKey = "key-1",
            postTime = 123456789L
        )
        assertEquals(
            "0c914840d33fcce5b85b190d55c9f64b6974501b787c27fb981834a4d586e7ab" +
                "037cd0ccd38231afb127b9c24fbaeb54d16ed2a364151c2e14097aa34e03e7bd",
            clave2
        )
        assertEquals(128, clave2.length)
        assertTrue(clave2.all { it in '0'..'9' || it in 'a'..'f' })

        // Vector 3 con caracteres no ASCII para verificar codificacion UTF-8 explicita sobre "dev-ñ|key-á|123"
        val claveUtf8 = IdempotenciaPagos.calcularClave(
            deviceId = "dev-ñ",
            notifKey = "key-á",
            postTime = 123L
        )
        assertEquals(
            "6dd459201d5f1adc13507e06b4c549f60442b224a55036aaf7bf48bf01ccc89c" +
                "232b085a403dce0e3efd9f27864a844c5656317883455f91f68908fc6b2d6746",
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
