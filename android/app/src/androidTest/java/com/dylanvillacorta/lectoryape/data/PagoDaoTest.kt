package com.dylanvillacorta.lectoryape.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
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

    @Test
    fun observarPorRangoFiltraIncluyendoExtremosOrdenaMasRecienteYEmiteCambios() = runTest {
        val pAntes = PagoEntity(
            clave = "clave-antes",
            notifKey = "k0",
            postTime = 999L,
            remitente = "Antes",
            monto = "5.00",
            textoCrudo = "t0",
            estado = EstadoPago.PUBLICADO,
            guardadoEn = 999L
        )
        val pInicio = PagoEntity(
            clave = "clave-inicio",
            notifKey = "k1",
            postTime = 1_000L,
            remitente = "Inicio",
            monto = "10.00",
            textoCrudo = "t1",
            estado = EstadoPago.PUBLICADO,
            guardadoEn = 1_000L
        )
        val pMedio = PagoEntity(
            clave = "clave-medio",
            notifKey = "k2",
            postTime = 1_500L,
            remitente = "Medio",
            monto = "20.00",
            textoCrudo = "t2",
            estado = EstadoPago.PENDIENTE,
            guardadoEn = 1_500L
        )
        val pFin = PagoEntity(
            clave = "clave-fin",
            notifKey = "k3",
            postTime = 2_000L,
            remitente = "Fin",
            monto = "30.00",
            textoCrudo = "t3",
            estado = EstadoPago.PENDIENTE,
            guardadoEn = 2_000L
        )
        val pDespues = PagoEntity(
            clave = "clave-despues",
            notifKey = "k4",
            postTime = 2_001L,
            remitente = "Despues",
            monto = "40.00",
            textoCrudo = "t4",
            estado = EstadoPago.PENDIENTE,
            guardadoEn = 2_001L
        )

        dao.guardarYConfirmar(pAntes)
        dao.guardarYConfirmar(pInicio)
        dao.guardarYConfirmar(pMedio)
        dao.guardarYConfirmar(pFin)
        dao.guardarYConfirmar(pDespues)

        val inicial = dao.observarPorRango(desdeMs = 1_000L, hastaMs = 2_000L).first()
        assertEquals(listOf("clave-fin", "clave-medio", "clave-inicio"), inicial.map { it.clave })

        // Al insertar un nuevo pago dentro del rango, la consulta vuelve a reflejarlo en orden descendente.
        val pNuevo = PagoEntity(
            clave = "clave-nuevo",
            notifKey = "k5",
            postTime = 1_800L,
            remitente = "Nuevo",
            monto = "50.00",
            textoCrudo = "t5",
            estado = EstadoPago.PENDIENTE,
            guardadoEn = 1_800L
        )
        dao.guardarYConfirmar(pNuevo)

        val actualizado = dao.observarPorRango(desdeMs = 1_000L, hastaMs = 2_000L).first()
        assertEquals(
            listOf("clave-fin", "clave-nuevo", "clave-medio", "clave-inicio"),
            actualizado.map { it.clave }
        )
    }
}
