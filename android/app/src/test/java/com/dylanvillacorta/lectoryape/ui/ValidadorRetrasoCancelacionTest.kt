package com.dylanvillacorta.lectoryape.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidadorRetrasoCancelacionTest {

    @Test
    fun aceptaCeroYTrescientosYValoresValidos() {
        assertEquals(ResultadoValidacionRetraso.Valido(0), ValidadorRetrasoCancelacion.validar("0"))
        assertEquals(ResultadoValidacionRetraso.Valido(300), ValidadorRetrasoCancelacion.validar("300"))
        assertEquals(ResultadoValidacionRetraso.Valido(15), ValidadorRetrasoCancelacion.validar("  15  "))
    }

    @Test
    fun rechazaCampoVacioONulo() {
        assertTrue(ValidadorRetrasoCancelacion.validar(null) is ResultadoValidacionRetraso.Invalido)
        assertTrue(ValidadorRetrasoCancelacion.validar("") is ResultadoValidacionRetraso.Invalido)
        assertTrue(ValidadorRetrasoCancelacion.validar("   ") is ResultadoValidacionRetraso.Invalido)
    }

    @Test
    fun rechazaNegativosYMayoresQueTrescientos() {
        assertTrue(ValidadorRetrasoCancelacion.validar("-1") is ResultadoValidacionRetraso.Invalido)
        assertTrue(ValidadorRetrasoCancelacion.validar("-100") is ResultadoValidacionRetraso.Invalido)
        assertTrue(ValidadorRetrasoCancelacion.validar("301") is ResultadoValidacionRetraso.Invalido)
        assertTrue(ValidadorRetrasoCancelacion.validar("9999999999999") is ResultadoValidacionRetraso.Invalido)
    }

    @Test
    fun rechazaNoNumericos() {
        assertTrue(ValidadorRetrasoCancelacion.validar("abc") is ResultadoValidacionRetraso.Invalido)
        assertTrue(ValidadorRetrasoCancelacion.validar("10.5") is ResultadoValidacionRetraso.Invalido)
        assertTrue(ValidadorRetrasoCancelacion.validar("10s") is ResultadoValidacionRetraso.Invalido)
    }
}
