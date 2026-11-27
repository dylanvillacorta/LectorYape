package com.dylanvillacorta.lectoryape.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dylanvillacorta.lectoryape.sync.LimpiadorPagosLocales
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LimpiezaPagoDaoTest {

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

    private fun pago(
        clave: String,
        estado: EstadoPago,
        postTime: Long,
        guardadoEn: Long,
        publicadoEn: Long? = null,
        seqServidor: Long? = null
    ) = PagoEntity(
        clave = clave,
        notifKey = "0|yape|$clave",
        postTime = postTime,
        remitente = "Juan Perez",
        monto = "15.00",
        textoCrudo = "Yape! Juan Perez te envio S/ 15.00",
        estado = estado,
        guardadoEn = guardadoEn,
        publicadoEn = publicadoEn,
        seqServidor = seqServidor
    )

    @Test
    fun borraSoloPublicadosConMasDe24HorasYConservaPendientesYSinFecha() = runTest {
        val ahoraMs = 1_750_000_000_000L
        val unaHoraMs = 60L * 60L * 1000L
        val unDiaMs = 24L * unaHoraMs
        val corteEnMs = LimpiadorPagosLocales.calcularCorteMs(ahoraMs)

        // 1. Publicado de hace 2 dias: debe borrarse.
        val publicadoViejo = pago(
            clave = "pub-2-dias",
            estado = EstadoPago.PUBLICADO,
            postTime = ahoraMs - 2 * unDiaMs,
            guardadoEn = ahoraMs - 2 * unDiaMs,
            publicadoEn = ahoraMs - 2 * unDiaMs,
            seqServidor = 1L
        )
        // 2. Publicado de hace 1 hora: debe conservarse.
        val publicadoReciente = pago(
            clave = "pub-1-hora",
            estado = EstadoPago.PUBLICADO,
            postTime = ahoraMs - unaHoraMs,
            guardadoEn = ahoraMs - unaHoraMs,
            publicadoEn = ahoraMs - unaHoraMs,
            seqServidor = 2L
        )
        // 3. Pendiente de hace 10 dias: nunca debe borrarse.
        val pendienteViejo = pago(
            clave = "pend-10-dias",
            estado = EstadoPago.PENDIENTE,
            postTime = ahoraMs - 10 * unDiaMs,
            guardadoEn = ahoraMs - 10 * unDiaMs,
            publicadoEn = null,
            seqServidor = null
        )
        // 4. Publicado sin publicado_en: no debe borrarse.
        val publicadoSinFecha = pago(
            clave = "pub-sin-fecha",
            estado = EstadoPago.PUBLICADO,
            postTime = ahoraMs - 5 * unDiaMs,
            guardadoEn = ahoraMs - 5 * unDiaMs,
            publicadoEn = null,
            seqServidor = 3L
        )
        // 5. Publicado exactamente en el corte (no es anterior): debe conservarse.
        val publicadoEnCorte = pago(
            clave = "pub-en-corte",
            estado = EstadoPago.PUBLICADO,
            postTime = corteEnMs,
            guardadoEn = corteEnMs,
            publicadoEn = corteEnMs,
            seqServidor = 4L
        )

        listOf(
            publicadoViejo,
            publicadoReciente,
            pendienteViejo,
            publicadoSinFecha,
            publicadoEnCorte
        ).forEach { dao.guardarYConfirmar(it) }

        val limpiador = LimpiadorPagosLocales(
            repositorio = { corte -> dao.borrarPublicadosAnterioresA(corte) },
            reloj = { ahoraMs }
        )

        val borrados = limpiador.limpiar()

        assertEquals(1, borrados)
        assertNull(dao.obtenerPorClave("pub-2-dias"))
        assertNotNull(dao.obtenerPorClave("pub-1-hora"))
        assertNotNull(dao.obtenerPorClave("pend-10-dias"))
        assertNotNull(dao.obtenerPorClave("pub-sin-fecha"))
        assertNotNull(dao.obtenerPorClave("pub-en-corte"))
        assertEquals(1, dao.contarPorEstado(EstadoPago.PENDIENTE))
        assertEquals(3, dao.contarPorEstado(EstadoPago.PUBLICADO))
    }
}
