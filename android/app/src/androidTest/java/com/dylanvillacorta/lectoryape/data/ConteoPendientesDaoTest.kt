package com.dylanvillacorta.lectoryape.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConteoPendientesDaoTest {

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
    fun contarPorEstadoPendienteReflejaInsercionesYPublicaciones() = runTest {
        assertEquals(0, dao.contarPorEstado(EstadoPago.PENDIENTE))

        dao.guardarYConfirmar(
            PagoEntity(
                clave = "clave-p1",
                notifKey = "k1",
                postTime = 1000L,
                remitente = "Ana",
                monto = "10.00",
                textoCrudo = "Ana te envio S/ 10.00",
                estado = EstadoPago.PENDIENTE,
                guardadoEn = 1001L
            )
        )
        dao.guardarYConfirmar(
            PagoEntity(
                clave = "clave-p2",
                notifKey = "k2",
                postTime = 2000L,
                remitente = "Luis",
                monto = "20.00",
                textoCrudo = "Luis te envio S/ 20.00",
                estado = EstadoPago.PENDIENTE,
                guardadoEn = 2001L
            )
        )
        dao.guardarYConfirmar(
            PagoEntity(
                clave = "clave-pub",
                notifKey = "k3",
                postTime = 3000L,
                remitente = "Eva",
                monto = "30.00",
                textoCrudo = "Eva te envio S/ 30.00",
                estado = EstadoPago.PUBLICADO,
                guardadoEn = 3001L,
                publicadoEn = 3002L,
                seqServidor = 1L
            )
        )

        assertEquals(2, dao.contarPorEstado(EstadoPago.PENDIENTE))

        dao.marcarPublicado(clave = "clave-p1", seqServidor = 2L, publicadoEn = 4000L)
        assertEquals(1, dao.contarPorEstado(EstadoPago.PENDIENTE))
    }
}
