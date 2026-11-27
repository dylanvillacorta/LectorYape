package com.dylanvillacorta.lectoryape.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PagoDaoTest {

    private lateinit var db: LectorYapeDatabase
    private lateinit var dao: PagoDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LectorYapeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.pagoDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun insertarYConfirmarIgnoraDuplicadoSinSobrescribir() = runTest {
        val original = PagoEntity(
            clave = "clave-1",
            notifKey = "0|yape|1|null|1000",
            postTime = 1000L,
            remitente = "María Núñez",
            monto = "25.00",
            textoCrudo = "María Núñez te envió S/ 25.00",
            estado = EstadoPago.PENDIENTE,
            guardadoEn = 1001L
        )
        val duplicado = original.copy(
            remitente = "Otro Nombre",
            monto = "99.00",
            guardadoEn = 2000L
        )

        assertEquals(ResultadoGuardado.INSERTADO, dao.guardarYConfirmar(original))
        assertEquals(ResultadoGuardado.YA_EXISTIA, dao.guardarYConfirmar(duplicado))
        assertTrue(dao.existePorClave("clave-1"))

        val guardado = dao.obtenerPorClave("clave-1")
        assertNotNull(guardado)
        assertEquals("María Núñez", guardado!!.remitente)
        assertEquals("25.00", guardado.monto)
        assertEquals(1001L, guardado.guardadoEn)
        assertEquals(1, dao.contarPorEstado(EstadoPago.PENDIENTE))
    }

    @Test
    fun consultaPendientesEnOrdenDePostTimeYMarcaPublicado() = runTest {
        val p3 = PagoEntity(
            clave = "clave-3",
            notifKey = "k3",
            postTime = 3000L,
            remitente = "Tercero",
            monto = "30.00",
            textoCrudo = "t3",
            estado = EstadoPago.PENDIENTE,
            guardadoEn = 3001L
        )
        val p1 = PagoEntity(
            clave = "clave-1",
            notifKey = "k1",
            postTime = 1000L,
            remitente = "Primero",
            monto = "10.00",
            textoCrudo = "t1",
            estado = EstadoPago.PENDIENTE,
            guardadoEn = 1001L
        )
        val p2 = PagoEntity(
            clave = "clave-2",
            notifKey = "k2",
            postTime = 2000L,
            remitente = null,
            monto = null,
            textoCrudo = "t2",
            estado = EstadoPago.PENDIENTE,
            guardadoEn = 2001L
        )

        dao.guardarYConfirmar(p3)
        dao.guardarYConfirmar(p1)
        dao.guardarYConfirmar(p2)

        val pendientes = dao.obtenerPorEstadoOrdenado()
        assertEquals(listOf("clave-1", "clave-2", "clave-3"), pendientes.map { it.clave })

        val actualizadas = dao.marcarPublicado(
            clave = "clave-2",
            seqServidor = 42L,
            publicadoEn = 5000L
        )
        assertEquals(1, actualizadas)

        val pendientesRestantes = dao.obtenerPorEstadoOrdenado()
        assertEquals(listOf("clave-1", "clave-3"), pendientesRestantes.map { it.clave })

        val publicado = dao.obtenerPorClave("clave-2")
        assertNotNull(publicado)
        assertEquals(EstadoPago.PUBLICADO, publicado!!.estado)
        assertEquals(42L, publicado.seqServidor)
        assertEquals(5000L, publicado.publicadoEn)

        // Un pago ya publicado no debe actualizarse ni volver a pendiente.
        val reintentoUpdate = dao.marcarPublicado(
            clave = "clave-2",
            seqServidor = 99L,
            publicadoEn = 8000L
        )
        assertEquals(0, reintentoUpdate)
        val publicadoSinCambios = dao.obtenerPorClave("clave-2")!!
        assertEquals(EstadoPago.PUBLICADO, publicadoSinCambios.estado)
        assertEquals(42L, publicadoSinCambios.seqServidor)
        assertEquals(5000L, publicadoSinCambios.publicadoEn)

        val reingreso = dao.guardarYConfirmar(p2.copy(estado = EstadoPago.PENDIENTE, guardadoEn = 9000L))
        assertEquals(ResultadoGuardado.YA_EXISTIA, reingreso)
        assertEquals(EstadoPago.PUBLICADO, dao.obtenerPorClave("clave-2")!!.estado)

        assertEquals(0, dao.marcarPublicado("clave-inexistente", 1L, 1000L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun estadoPagoRechazaValoresFueraDePendienteOPublicado() {
        EstadoPago.desdeValor("invalido")
    }
}
