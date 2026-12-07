package com.dylanvillacorta.lectoryape.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidadorUrlConfigTest {

    @Test
    fun aceptaHttpsEnReleaseYDebug() {
        val release = ValidadorUrlConfig.validar("  https://pagos.ejemplo.com/  ", permitirHttpDebug = false)
        val debug = ValidadorUrlConfig.validar("https://pagos.ejemplo.com", permitirHttpDebug = true)

        assertEquals(ResultadoValidacionUrl.Valida("https://pagos.ejemplo.com"), release)
        assertEquals(ResultadoValidacionUrl.Valida("https://pagos.ejemplo.com"), debug)
    }

    @Test
    fun rechazaHttpEnReleaseConErrorClaro() {
        val res = ValidadorUrlConfig.validar("http://10.0.2.2:30620", permitirHttpDebug = false)
        assertTrue(res is ResultadoValidacionUrl.Invalida)
        assertTrue((res as ResultadoValidacionUrl.Invalida).mensajeError.contains("https://"))
    }

    @Test
    fun aceptaHttpSoloParaEmuladorOLocalhostEnDebug() {
        val emulador = ValidadorUrlConfig.validar("http://10.0.2.2:30620/", permitirHttpDebug = true)
        val local = ValidadorUrlConfig.validar("http://localhost:30620", permitirHttpDebug = true)
        val externo = ValidadorUrlConfig.validar("http://pagos.ejemplo.com", permitirHttpDebug = true)

        assertEquals(ResultadoValidacionUrl.Valida("http://10.0.2.2:30620"), emulador)
        assertEquals(ResultadoValidacionUrl.Valida("http://localhost:30620"), local)
        assertTrue(externo is ResultadoValidacionUrl.Invalida)
    }

    @Test
    fun rechazaUrlVaciaOConQueryOFragmento() {
        assertTrue(ValidadorUrlConfig.validar("   ", permitirHttpDebug = true) is ResultadoValidacionUrl.Invalida)
        assertTrue(ValidadorUrlConfig.validar("https://pagos.ejemplo.com?a=1", permitirHttpDebug = true) is ResultadoValidacionUrl.Invalida)
        assertTrue(ValidadorUrlConfig.validar("https://pagos.ejemplo.com#sec", permitirHttpDebug = true) is ResultadoValidacionUrl.Invalida)
        assertTrue(ValidadorUrlConfig.validar("https://user@pagos.ejemplo.com", permitirHttpDebug = true) is ResultadoValidacionUrl.Invalida)
        assertTrue(ValidadorUrlConfig.validar("ftp://pagos.ejemplo.com", permitirHttpDebug = true) is ResultadoValidacionUrl.Invalida)
        assertTrue(ValidadorUrlConfig.validar("https://pagos.ejemplo.com:70000", permitirHttpDebug = true) is ResultadoValidacionUrl.Invalida)
        assertTrue(ValidadorUrlConfig.validar("http://127.0.0.1:30620", permitirHttpDebug = true) is ResultadoValidacionUrl.Invalida)
    }
}
