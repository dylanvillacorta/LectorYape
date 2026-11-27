package com.dylanvillacorta.lectoryape.sync

import androidx.work.ListenableWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LimpiezaPagosWorkerTest {

    @Test
    fun ejecutarLimpiezaDevuelveSuccessCuandoNoHayErrores() = runTest {
        var mensajeLog: String? = null

        val resultado = LimpiezaPagosWorker.ejecutarLimpieza(
            logInfo = { mensajeLog = it },
            logError = { _, _ -> }
        ) {
            4
        }

        assertEquals(ListenableWorker.Result.success(), resultado)
        assertTrue(mensajeLog?.contains("4") == true)
    }

    @Test
    fun ejecutarLimpiezaDevuelveRetrySinCrashAnteFalloDeRoom() = runTest {
        var errorRegistrado: Throwable? = null

        val resultado = LimpiezaPagosWorker.ejecutarLimpieza(
            logInfo = {},
            logError = { _, ex -> errorRegistrado = ex }
        ) {
            throw IllegalStateException("Fallo simulado de Room")
        }

        assertEquals(ListenableWorker.Result.retry(), resultado)
        assertTrue(errorRegistrado is IllegalStateException)
    }

    @Test(expected = CancellationException::class)
    fun ejecutarLimpiezaPropagaCancellationException() = runTest {
        LimpiezaPagosWorker.ejecutarLimpieza(
            logInfo = {},
            logError = { _, _ -> }
        ) {
            throw CancellationException("Trabajo cancelado")
        }
    }
}
