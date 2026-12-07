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
    fun borraSoloPublicadosConMasDe10DiasYConservaPendientesYSinFecha() = runTest {
        val ahoraMs = 1_750_000_000_000L
        val unaHoraMs = 60L * 60L * 1000L
        val unDiaMs = 24L * unaHoraMs
        val corteEnMs = LimpiadorPagosLocales.calcularCorteMs(ahoraMs)

        // 1. Publicado de hace 11 dias: debe borrarse.
        val publicadoViejo = pago(
            clave = "pub-2-dias",
            estado = EstadoPago.PUBLICADO,
            postTime = ahoraMs - 11 * unDiaMs,
            guardadoEn = ahoraMs - 11 * unDiaMs,
            publicadoEn = ahoraMs - 11 * unDiaMs,
            seqServidor = 1L
        )
        // 2. Publicado insertado como pendiente y marcado publicado via DAO (11 dias): debe borrarse.
        val publicadoViaTransicion = pago(
            clave = "pub-via-transicion",
            estado = EstadoPago.PENDIENTE,
            postTime = ahoraMs - 11 * unDiaMs,
            guardadoEn = ahoraMs - 11 * unDiaMs,
            publicadoEn = null,
            seqServidor = null
        )
        // 3. Publicado un milisegundo antes del corte (10 dias + 1ms): debe borrarse.
        val publicadoUnMsAntes = pago(
            clave = "pub-un-ms-antes-corte",
            estado = EstadoPago.PUBLICADO,
            postTime = corteEnMs - 1L,
            guardadoEn = corteEnMs - 1L,
            publicadoEn = corteEnMs - 1L,
            seqServidor = 2L
        )
        // 4. Publicado exactamente en el corte (10 dias exactos): debe conservarse.
        val publicadoEnCorte = pago(
            clave = "pub-en-corte",
            estado = EstadoPago.PUBLICADO,
            postTime = corteEnMs,
            guardadoEn = corteEnMs,
            publicadoEn = corteEnMs,
            seqServidor = 3L
        )
        // 5. Publicado de hace 1 hora: debe conservarse.
        val publicadoReciente = pago(
            clave = "pub-1-hora",
            estado = EstadoPago.PUBLICADO,
            postTime = ahoraMs - unaHoraMs,
            guardadoEn = ahoraMs - unaHoraMs,
            publicadoEn = ahoraMs - unaHoraMs,
            seqServidor = 4L
        )
        // 6. Pendiente de hace 15 dias: nunca debe borrarse.
        val pendienteViejo = pago(
            clave = "pend-10-dias",
            estado = EstadoPago.PENDIENTE,
            postTime = ahoraMs - 15 * unDiaMs,
            guardadoEn = ahoraMs - 15 * unDiaMs,
            publicadoEn = null,
            seqServidor = null
        )
        // 7. Pendiente antiguo incluso con publicado_en antiguo no nulo: nunca debe borrarse.
        val pendienteConFechaVieja = pago(
            clave = "pend-con-fecha-vieja",
            estado = EstadoPago.PENDIENTE,
            postTime = ahoraMs - 15 * unDiaMs,
            guardadoEn = ahoraMs - 15 * unDiaMs,
            publicadoEn = ahoraMs - 15 * unDiaMs,
            seqServidor = null
        )
        // 8. Publicado sin publicado_en: no debe borrarse.
        val publicadoSinFecha = pago(
            clave = "pub-sin-fecha",
            estado = EstadoPago.PUBLICADO,
            postTime = ahoraMs - 15 * unDiaMs,
            guardadoEn = ahoraMs - 15 * unDiaMs,
            publicadoEn = null,
            seqServidor = 5L
        )

        listOf(
            publicadoViejo,
            publicadoViaTransicion,
            publicadoUnMsAntes,
            publicadoEnCorte,
            publicadoReciente,
            pendienteViejo,
            pendienteConFechaVieja,
            publicadoSinFecha
        ).forEach { dao.guardarYConfirmar(it) }

        assertEquals(
            1,
            dao.marcarPublicado(
                clave = "pub-via-transicion",
                seqServidor = 6L,
                publicadoEn = ahoraMs - 11 * unDiaMs
            )
        )

        // Comprobar que el TypeConverter del DAO guardo exactamente los literales esperados en SQLite.
        db.openHelper.readableDatabase.query(
            "SELECT clave, estado FROM pagos WHERE clave IN ('pub-via-transicion', 'pend-10-dias')"
        ).use { cursor ->
            val estadosEnSqlite = mutableMapOf<String, String>()
            while (cursor.moveToNext()) {
                estadosEnSqlite[cursor.getString(0)] = cursor.getString(1)
            }
            assertEquals(PagoEntity.ESTADO_PUBLICADO, estadosEnSqlite["pub-via-transicion"])
            assertEquals(PagoEntity.ESTADO_PENDIENTE, estadosEnSqlite["pend-10-dias"])
        }

        val limpiador = LimpiadorPagosLocales(
            repositorio = { corte -> dao.borrarPublicadosAnterioresA(corte) },
            reloj = { ahoraMs }
        )

        val borrados = limpiador.limpiar()

        assertEquals(3, borrados)
        assertNull(dao.obtenerPorClave("pub-2-dias"))
        assertNull(dao.obtenerPorClave("pub-via-transicion"))
        assertNull(dao.obtenerPorClave("pub-un-ms-antes-corte"))
        assertNotNull(dao.obtenerPorClave("pub-en-corte"))
        assertNotNull(dao.obtenerPorClave("pub-1-hora"))
        assertNotNull(dao.obtenerPorClave("pend-10-dias"))
        assertNotNull(dao.obtenerPorClave("pend-con-fecha-vieja"))
        assertNotNull(dao.obtenerPorClave("pub-sin-fecha"))
        assertEquals(2, dao.contarPorEstado(EstadoPago.PENDIENTE))
        assertEquals(3, dao.contarPorEstado(EstadoPago.PUBLICADO))
    }

    @Test
    fun respetaLimiteExactoDe10DiasEnZonaAmericaLimaYNuncaBorraPendiente() = runTest {
        val lima = LimpiadorPagosLocales.ZONA_LIMA
        val ahoraLima = java.time.ZonedDateTime.of(2026, 11, 26, 23, 30, 0, 0, lima)
        val ahoraMs = ahoraLima.toInstant().toEpochMilli()
        val corteEnMs = ahoraLima.minusDays(10).toInstant().toEpochMilli()

        dao.guardarYConfirmar(
            pago(
                clave = "pub-lima-expirado",
                estado = EstadoPago.PUBLICADO,
                postTime = corteEnMs - 1L,
                guardadoEn = corteEnMs - 1L,
                publicadoEn = corteEnMs - 1L,
                seqServidor = 10L
            )
        )
        dao.guardarYConfirmar(
            pago(
                clave = "pub-lima-en-limite",
                estado = EstadoPago.PUBLICADO,
                postTime = corteEnMs,
                guardadoEn = corteEnMs,
                publicadoEn = corteEnMs,
                seqServidor = 11L
            )
        )
        dao.guardarYConfirmar(
            pago(
                clave = "pend-lima-muy-antiguo",
                estado = EstadoPago.PENDIENTE,
                postTime = ahoraLima.minusDays(60).toInstant().toEpochMilli(),
                guardadoEn = ahoraLima.minusDays(60).toInstant().toEpochMilli(),
                publicadoEn = null,
                seqServidor = null
            )
        )

        val borrados = LimpiadorPagosLocales(
            repositorio = { corte -> dao.borrarPublicadosAnterioresA(corte) },
            reloj = { ahoraMs }
        ).limpiar()

        assertEquals(1, borrados)
        assertNull(dao.obtenerPorClave("pub-lima-expirado"))
        assertNotNull(dao.obtenerPorClave("pub-lima-en-limite"))
        assertNotNull(dao.obtenerPorClave("pend-lima-muy-antiguo"))
    }
}
