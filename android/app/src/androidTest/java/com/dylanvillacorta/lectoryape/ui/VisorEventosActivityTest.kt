package com.dylanvillacorta.lectoryape.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dylanvillacorta.lectoryape.R
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.EstadoPago
import com.dylanvillacorta.lectoryape.data.LectorYapeDatabase
import com.dylanvillacorta.lectoryape.data.PagoEntity
import com.dylanvillacorta.lectoryape.keepalive.RequisitoFaltante
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VisorEventosActivityTest {

    @Before
    fun limpiarBase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LectorYapeDatabase.getInstance(context).clearAllTables()
        ConfiguracionLocal(context).limpiarUltimoErrorPublicacion()
    }

    @After
    fun limpiarDespues() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LectorYapeDatabase.getInstance(context).clearAllTables()
        ConfiguracionLocal(context).limpiarUltimoErrorPublicacion()
    }

    private fun inicioHoyLimaMs(): Long {
        return Instant.ofEpochMilli(System.currentTimeMillis())
            .atZone(CalculadoraFiltroPagos.ZONA_LIMA)
            .toLocalDate()
            .atStartOfDay(CalculadoraFiltroPagos.ZONA_LIMA)
            .toInstant()
            .toEpochMilli()
    }

    @Test
    fun muestraPagosOrdenadosDelMasRecienteAlMasAntiguo() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dao = LectorYapeDatabase.getInstance(context).pagoDao()
        val baseHoy = inicioHoyLimaMs() + 60_000L

        runBlocking {
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-antigua",
                    notifKey = "k1",
                    postTime = baseHoy,
                    remitente = "Ana Perez",
                    monto = "15.50",
                    textoCrudo = "Ana Perez te envio S/ 15.50",
                    estado = EstadoPago.PUBLICADO,
                    guardadoEn = baseHoy + 1_000L,
                    publicadoEn = baseHoy + 5_000L,
                    seqServidor = 42L
                )
            )
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-reciente",
                    notifKey = "k2",
                    postTime = baseHoy + 100_000L,
                    remitente = "Carlos Gomez",
                    monto = "80.00",
                    textoCrudo = "Carlos Gomez te envio S/ 80.00",
                    estado = EstadoPago.PENDIENTE,
                    guardadoEn = baseHoy + 101_000L
                )
            )
        }

        ActivityScenario.launch(VisorEventosActivity::class.java).use { scenario ->
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val deadline = System.currentTimeMillis() + 5_000L
            var itemCount = 0
            while (System.currentTimeMillis() < deadline) {
                scenario.onActivity { activity ->
                    val rv = activity.findViewById<RecyclerView>(R.id.rv_events)
                    itemCount = rv.adapter?.itemCount ?: 0
                }
                if (itemCount == 2) break
                Thread.sleep(100)
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val rv = activity.findViewById<RecyclerView>(R.id.rv_events)
                assertEquals(2, rv.adapter?.itemCount)

                val firstHolder = rv.findViewHolderForAdapterPosition(0)!!
                val secondHolder = rv.findViewHolderForAdapterPosition(1)!!

                assertEquals(
                    "Carlos Gomez",
                    firstHolder.itemView.findViewById<TextView>(R.id.tv_item_remitente).text.toString()
                )
                assertEquals(
                    "S/ 80.00",
                    firstHolder.itemView.findViewById<TextView>(R.id.tv_item_monto).text.toString()
                )
                assertEquals(
                    activity.getString(R.string.payment_status_pending),
                    firstHolder.itemView.findViewById<TextView>(R.id.tv_item_estado).text.toString()
                )

                assertEquals(
                    "Ana Perez",
                    secondHolder.itemView.findViewById<TextView>(R.id.tv_item_remitente).text.toString()
                )
                assertEquals(
                    "S/ 15.50",
                    secondHolder.itemView.findViewById<TextView>(R.id.tv_item_monto).text.toString()
                )
                assertTrue(
                    secondHolder.itemView.findViewById<TextView>(R.id.tv_item_seq).text.toString()
                        .contains("42")
                )
            }
        }
    }

    @Test
    fun muestraYOcultaUltimoErrorDePublicacion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config = ConfiguracionLocal(context)
        config.guardarUltimoErrorPublicacion(
            clavePago = "clave-err",
            codigoHttp = 400,
            detalle = "monto invalido",
            ocurridoEnMs = 1_795_757_445_000L
        )

        ActivityScenario.launch(VisorEventosActivity::class.java).use { scenario ->
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val errorView = activity.findViewById<TextView>(R.id.tv_last_publish_error)
                assertEquals(View.VISIBLE, errorView.visibility)
                assertTrue(errorView.text.toString().contains("400"))
                assertTrue(errorView.text.toString().contains("monto invalido"))
            }

            config.limpiarUltimoErrorPublicacion()
            val deadline = System.currentTimeMillis() + 3_000L
            var oculto = false
            while (System.currentTimeMillis() < deadline) {
                scenario.onActivity { activity ->
                    oculto = activity.findViewById<TextView>(R.id.tv_last_publish_error).visibility == View.GONE
                }
                if (oculto) break
                Thread.sleep(100)
            }
            assertTrue(oculto)
        }
    }

    @Test
    fun reciclaListaCon500PagosDelDiaCorrectamente() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dao = LectorYapeDatabase.getInstance(context).pagoDao()
        val baseHoy = inicioHoyLimaMs() + 60_000L

        runBlocking {
            for (i in 1..505) {
                val sinEsquema = i % 5 == 0
                dao.insertarSiNoExiste(
                    PagoEntity(
                        clave = "clave-$i",
                        notifKey = "k-$i",
                        postTime = baseHoy + i * 1_000L,
                        remitente = if (sinEsquema) null else "Remitente $i",
                        monto = if (sinEsquema) null else "10.00",
                        esquema = if (sinEsquema) {
                            PagoEntity.ESQUEMA_PAQUETE_SIN_ESQUEMA
                        } else if (i % 2 == 0) {
                            "YAPE_PAGO_OTRA_BILLETERA_V1"
                        } else {
                            "YAPE_PAGO_CON_CODIGO_V1"
                        },
                        textoCrudo = "Evento $i te envio S/ 10.00",
                        estado = EstadoPago.PENDIENTE,
                        guardadoEn = baseHoy + i * 1_000L
                    )
                )
            }
        }

        ActivityScenario.launch(VisorEventosActivity::class.java).use { scenario ->
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val deadline = System.currentTimeMillis() + 5_000L
            var itemCount = 0
            while (System.currentTimeMillis() < deadline) {
                scenario.onActivity { activity ->
                    itemCount = activity.findViewById<RecyclerView>(R.id.rv_events).adapter?.itemCount ?: 0
                }
                if (itemCount == 505) break
                Thread.sleep(100)
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val rv = activity.findViewById<RecyclerView>(R.id.rv_events)
                assertEquals(505, rv.adapter?.itemCount)
                val firstHolder = rv.findViewHolderForAdapterPosition(0)!!
                // El mas reciente es i=505 (sinEsquema = true)
                assertEquals(View.VISIBLE, firstHolder.itemView.findViewById<TextView>(R.id.tv_item_warning).visibility)

                // Desplazar hasta el final (posicion 504, i=1, esquema reconocido) para probar reciclado fluido.
                rv.scrollToPosition(504)
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val rv = activity.findViewHolderTarget(504)
                assertEquals(
                    "Remitente 1",
                    rv.itemView.findViewById<TextView>(R.id.tv_item_remitente).text.toString()
                )
                assertEquals(View.GONE, rv.itemView.findViewById<TextView>(R.id.tv_item_warning).visibility)
                assertEquals(View.GONE, rv.itemView.findViewById<TextView>(R.id.tv_item_texto_crudo).visibility)
                val bgNormal = (rv.itemView.background as android.graphics.drawable.ColorDrawable).color
                assertEquals(activity.getColor(R.color.pago_item_fondo_normal), bgNormal)

                activity.findViewById<RecyclerView>(R.id.rv_events).scrollToPosition(1)
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val holderNormalReciente = activity.findViewHolderTarget(1)
                assertEquals(
                    "Remitente 504",
                    holderNormalReciente.itemView.findViewById<TextView>(R.id.tv_item_remitente).text.toString()
                )
                assertEquals(View.GONE, holderNormalReciente.itemView.findViewById<TextView>(R.id.tv_item_warning).visibility)
                val bgNormal = (holderNormalReciente.itemView.background as android.graphics.drawable.ColorDrawable).color
                assertEquals(activity.getColor(R.color.pago_item_fondo_normal), bgNormal)
            }
        }
    }

    @Test
    fun resaltaEnNaranjaYMuestraWarningYTextoCrudoSoloParaPaqueteSinEsquemaConContrasteYContentDescription() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dao = LectorYapeDatabase.getInstance(context).pagoDao()
        val baseHoy = inicioHoyLimaMs() + 60_000L

        runBlocking {
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-con-codigo",
                    notifKey = "k-1",
                    postTime = baseHoy + 100_000L,
                    remitente = "Marta Rio*",
                    monto = "10.00",
                    codigo = "264",
                    esquema = "YAPE_PAGO_CON_CODIGO_V1",
                    textoCrudo = "Marta Rio* te envió un pago por S/ 10.00. El cód. de seguridad es: 264",
                    estado = EstadoPago.PUBLICADO,
                    guardadoEn = baseHoy + 101_000L,
                    publicadoEn = baseHoy + 102_000L,
                    seqServidor = 1L
                )
            )
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-otra-billetera",
                    notifKey = "k-2",
                    postTime = baseHoy + 200_000L,
                    remitente = "MARTA SOFIA RIOS",
                    monto = "19.50",
                    codigo = null,
                    esquema = "YAPE_PAGO_OTRA_BILLETERA_V1",
                    textoCrudo = "Yape! MARTA SOFIA RIOS te envió un pago por S/ 19.5",
                    estado = EstadoPago.PENDIENTE,
                    guardadoEn = baseHoy + 201_000L
                )
            )
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-sin-esquema",
                    notifKey = "k-3",
                    postTime = baseHoy + 300_000L,
                    remitente = null,
                    monto = null,
                    codigo = null,
                    esquema = PagoEntity.ESQUEMA_PAQUETE_SIN_ESQUEMA,
                    textoCrudo = "Formato nuevo no reconocido S/ 99.00",
                    estado = EstadoPago.PENDIENTE,
                    guardadoEn = baseHoy + 301_000L
                )
            )
        }

        ActivityScenario.launch(VisorEventosActivity::class.java).use { scenario ->
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val deadline = System.currentTimeMillis() + 5_000L
            var itemCount = 0
            while (System.currentTimeMillis() < deadline) {
                scenario.onActivity { activity ->
                    itemCount = activity.findViewById<RecyclerView>(R.id.rv_events).adapter?.itemCount ?: 0
                }
                if (itemCount == 3) break
                Thread.sleep(100)
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val rv = activity.findViewById<RecyclerView>(R.id.rv_events)
                assertEquals(3, rv.adapter?.itemCount)

                val sinEsquemaHolder = rv.findViewHolderForAdapterPosition(0)!!
                val otraBilleteraHolder = rv.findViewHolderForAdapterPosition(1)!!
                val conCodigoHolder = rv.findViewHolderForAdapterPosition(2)!!

                val warningSin = sinEsquemaHolder.itemView.findViewById<TextView>(R.id.tv_item_warning)
                val crudoSin = sinEsquemaHolder.itemView.findViewById<TextView>(R.id.tv_item_texto_crudo)
                val estadoSin = sinEsquemaHolder.itemView.findViewById<TextView>(R.id.tv_item_estado)
                val remitenteSin = sinEsquemaHolder.itemView.findViewById<TextView>(R.id.tv_item_remitente)
                assertEquals(View.VISIBLE, warningSin.visibility)
                assertEquals(activity.getString(R.string.payment_warning_unhandled), warningSin.text.toString())
                assertEquals(activity.getString(R.string.payment_warning_unhandled), warningSin.contentDescription.toString())
                assertEquals(View.VISIBLE, crudoSin.visibility)
                assertEquals("Formato nuevo no reconocido S/ 99.00", crudoSin.text.toString())
                val bgSin = (sinEsquemaHolder.itemView.background as android.graphics.drawable.ColorDrawable).color
                assertEquals(activity.getColor(R.color.pago_warning_fondo), bgSin)
                assertTrue(contrasteWcag(warningSin.currentTextColor, bgSin) >= 4.5)
                assertTrue(contrasteWcag(crudoSin.currentTextColor, bgSin) >= 4.5)
                assertTrue(contrasteWcag(estadoSin.currentTextColor, bgSin) >= 4.5)
                assertTrue(contrasteWcag(remitenteSin.currentTextColor, bgSin) >= 4.5)
                val cdSin = sinEsquemaHolder.itemView.contentDescription.toString()
                assertTrue(cdSin.contains("Warning no manejado"))
                assertTrue(cdSin.contains("Formato nuevo no reconocido S/ 99.00"))

                for (holderNormal in listOf(otraBilleteraHolder, conCodigoHolder)) {
                    val warning = holderNormal.itemView.findViewById<TextView>(R.id.tv_item_warning)
                    val crudo = holderNormal.itemView.findViewById<TextView>(R.id.tv_item_texto_crudo)
                    val estado = holderNormal.itemView.findViewById<TextView>(R.id.tv_item_estado)
                    assertEquals(View.GONE, warning.visibility)
                    assertEquals(View.GONE, crudo.visibility)
                    val bg = (holderNormal.itemView.background as android.graphics.drawable.ColorDrawable).color
                    assertEquals(activity.getColor(R.color.pago_item_fondo_normal), bg)
                    assertTrue(contrasteWcag(estado.currentTextColor, bg) >= 4.5)
                    val cd = holderNormal.itemView.contentDescription.toString()
                    assertTrue(cd.isNotBlank())
                    assertTrue(!cd.contains("Warning no manejado"))
                }
            }
        }
    }

    @Test
    fun filtraPorHoyAyerYRangoYCalculaResumenYAyudaRetencion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dao = LectorYapeDatabase.getInstance(context).pagoDao()
        val hoyInicio = inicioHoyLimaMs()
        val ayerInicio = hoyInicio - 24L * 60L * 60L * 1000L

        runBlocking {
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-hoy-1",
                    notifKey = "k-h1",
                    postTime = hoyInicio + 3_600_000L,
                    remitente = "Cliente Hoy",
                    monto = "25.50",
                    textoCrudo = "Cliente Hoy te envio S/ 25.50",
                    estado = EstadoPago.PUBLICADO,
                    guardadoEn = hoyInicio + 3_600_000L
                )
            )
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-hoy-sin-monto",
                    notifKey = "k-h2",
                    postTime = hoyInicio + 7_200_000L,
                    remitente = null,
                    monto = null,
                    esquema = PagoEntity.ESQUEMA_PAQUETE_SIN_ESQUEMA,
                    textoCrudo = "Texto sin monto",
                    estado = EstadoPago.PENDIENTE,
                    guardadoEn = hoyInicio + 7_200_000L
                )
            )
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-ayer",
                    notifKey = "k-a1",
                    postTime = ayerInicio + 3_600_000L,
                    remitente = "Cliente Ayer",
                    monto = "40.00",
                    textoCrudo = "Cliente Ayer te envio S/ 40.00",
                    estado = EstadoPago.PUBLICADO,
                    guardadoEn = ayerInicio + 3_600_000L
                )
            )
        }

        ActivityScenario.launch(VisorEventosActivity::class.java).use { scenario ->
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val deadline = System.currentTimeMillis() + 5_000L
            var countText = ""
            while (System.currentTimeMillis() < deadline) {
                scenario.onActivity { activity ->
                    countText = activity.findViewById<TextView>(R.id.tv_events_count).text.toString()
                }
                if (countText.contains("25.50")) break
                Thread.sleep(100)
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val periodText = activity.findViewById<TextView>(R.id.tv_events_period).text.toString()
                val summaryText = activity.findViewById<TextView>(R.id.tv_events_count).text.toString()
                val helpText = activity.findViewById<TextView>(R.id.tv_events_retention_help).text.toString()

                assertTrue(periodText.contains("Hoy"))
                assertTrue(summaryText.contains("2 pagos"))
                assertTrue(summaryText.contains("S/ 25.50"))
                assertTrue(summaryText.contains("1 sin monto"))
                assertTrue(helpText.contains(PagoEntity.DIAS_RETENCION_PUBLICADOS.toString()))

                activity.findViewById<Button>(R.id.btn_filter_yesterday).performClick()
            }

            val deadlineAyer = System.currentTimeMillis() + 5_000L
            var ayerText = ""
            while (System.currentTimeMillis() < deadlineAyer) {
                scenario.onActivity { activity ->
                    ayerText = activity.findViewById<TextView>(R.id.tv_events_count).text.toString()
                }
                if (ayerText.contains("40.00")) break
                Thread.sleep(100)
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val periodText = activity.findViewById<TextView>(R.id.tv_events_period).text.toString()
                val summaryText = activity.findViewById<TextView>(R.id.tv_events_count).text.toString()
                assertTrue(periodText.contains("Ayer"))
                assertTrue(summaryText.contains("1 pago"))
                assertTrue(summaryText.contains("S/ 40.00"))
                assertTrue(!summaryText.contains("sin monto"))

                val ayerFecha = Instant.ofEpochMilli(ayerInicio)
                    .atZone(CalculadoraFiltroPagos.ZONA_LIMA)
                    .toLocalDate()
                val hoyFecha = Instant.ofEpochMilli(hoyInicio)
                    .atZone(CalculadoraFiltroPagos.ZONA_LIMA)
                    .toLocalDate()
                activity.aplicarFiltro(
                    PeriodoFiltro.Rango(
                        inicio = LocalDateTime.of(ayerFecha.year, ayerFecha.monthValue, ayerFecha.dayOfMonth, 0, 0),
                        fin = LocalDateTime.of(hoyFecha.year, hoyFecha.monthValue, hoyFecha.dayOfMonth, 23, 59)
                    )
                )
            }

            val deadlineRango = System.currentTimeMillis() + 5_000L
            var rangoText = ""
            while (System.currentTimeMillis() < deadlineRango) {
                scenario.onActivity { activity ->
                    rangoText = activity.findViewById<TextView>(R.id.tv_events_count).text.toString()
                }
                if (rangoText.contains("65.50")) break
                Thread.sleep(100)
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val summaryText = activity.findViewById<TextView>(R.id.tv_events_count).text.toString()
                assertTrue(summaryText.contains("3 pagos"))
                assertTrue(summaryText.contains("S/ 65.50"))
                assertTrue(summaryText.contains("1 sin monto"))
            }
        }
    }

    @Test
    fun rotacionConservaFiltroAyerYRangoSeleccionado() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dao = LectorYapeDatabase.getInstance(context).pagoDao()
        val hoyInicio = inicioHoyLimaMs()
        val ayerInicio = hoyInicio - 24L * 60L * 60L * 1000L

        runBlocking {
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-rot-ayer",
                    notifKey = "k-ra",
                    postTime = ayerInicio + 3_600_000L,
                    remitente = "Cliente Ayer",
                    monto = "33.30",
                    textoCrudo = "Cliente Ayer te envio S/ 33.30",
                    estado = EstadoPago.PUBLICADO,
                    guardadoEn = ayerInicio + 3_600_000L
                )
            )
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-rot-hoy",
                    notifKey = "k-rh",
                    postTime = hoyInicio + 3_600_000L,
                    remitente = "Cliente Hoy",
                    monto = "11.10",
                    textoCrudo = "Cliente Hoy te envio S/ 11.10",
                    estado = EstadoPago.PENDIENTE,
                    guardadoEn = hoyInicio + 3_600_000L
                )
            )
        }

        ActivityScenario.launch(VisorEventosActivity::class.java).use { scenario ->
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                activity.findViewById<Button>(R.id.btn_filter_yesterday).performClick()
            }
            esperarTexto(scenario, R.id.tv_events_count, "33.30")

            scenario.recreate()
            instrumentation.waitForIdleSync()
            esperarTexto(scenario, R.id.tv_events_count, "33.30")

            scenario.onActivity { activity ->
                assertTrue(activity.findViewById<TextView>(R.id.tv_events_period).text.toString().contains("Ayer"))
                assertTrue(activity.findViewById<Button>(R.id.btn_filter_yesterday).isSelected)

                val ayerFecha = Instant.ofEpochMilli(ayerInicio).atZone(CalculadoraFiltroPagos.ZONA_LIMA).toLocalDate()
                val hoyFecha = Instant.ofEpochMilli(hoyInicio).atZone(CalculadoraFiltroPagos.ZONA_LIMA).toLocalDate()
                activity.aplicarFiltro(
                    PeriodoFiltro.Rango(
                        inicio = LocalDateTime.of(ayerFecha.year, ayerFecha.monthValue, ayerFecha.dayOfMonth, 0, 0),
                        fin = LocalDateTime.of(hoyFecha.year, hoyFecha.monthValue, hoyFecha.dayOfMonth, 23, 59)
                    )
                )
            }
            esperarTexto(scenario, R.id.tv_events_count, "44.40")

            scenario.recreate()
            instrumentation.waitForIdleSync()
            esperarTexto(scenario, R.id.tv_events_count, "44.40")

            scenario.onActivity { activity ->
                assertTrue(activity.findViewById<Button>(R.id.btn_filter_range).isSelected)
                assertTrue(activity.findViewById<TextView>(R.id.tv_events_count).text.toString().contains("2 pagos"))
            }
        }
    }

    @Test
    fun hoyCambiaAlNuevoDiaAlCruzarMedianocheLimaConPantallaAbiertaYEnOnResume() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dao = LectorYapeDatabase.getInstance(context).pagoDao()

        val antesMedianoche = ZonedDateTime.of(2026, 12, 7, 23, 59, 59, 0, CalculadoraFiltroPagos.ZONA_LIMA)
            .toInstant().toEpochMilli()
        val despuesMedianoche = ZonedDateTime.of(2026, 12, 8, 0, 0, 5, 0, CalculadoraFiltroPagos.ZONA_LIMA)
            .toInstant().toEpochMilli()

        runBlocking {
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-dia-7",
                    notifKey = "k-d7",
                    postTime = ZonedDateTime.of(2026, 12, 7, 23, 30, 0, 0, CalculadoraFiltroPagos.ZONA_LIMA)
                        .toInstant().toEpochMilli(),
                    remitente = "Cliente Dia 7",
                    monto = "18.00",
                    textoCrudo = "Dia 7",
                    estado = EstadoPago.PUBLICADO,
                    guardadoEn = antesMedianoche
                )
            )
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-dia-8",
                    notifKey = "k-d8",
                    postTime = ZonedDateTime.of(2026, 12, 8, 0, 0, 2, 0, CalculadoraFiltroPagos.ZONA_LIMA)
                        .toInstant().toEpochMilli(),
                    remitente = "Cliente Dia 8",
                    monto = "22.50",
                    textoCrudo = "Dia 8",
                    estado = EstadoPago.PENDIENTE,
                    guardadoEn = despuesMedianoche
                )
            )
        }

        ActivityScenario.launch(VisorEventosActivity::class.java).use { scenario ->
            var relojSimulado = antesMedianoche
            scenario.onActivity { activity ->
                activity.relojMs = { relojSimulado }
                activity.actualizarDiaSiCambio()
                // Reiniciar ciclo de observacion con el reloj antes de medianoche.
                activity.aplicarFiltro(PeriodoFiltro.Ayer)
                activity.aplicarFiltro(PeriodoFiltro.Hoy)
            }
            esperarTexto(scenario, R.id.tv_events_period, "07/12/2026")
            esperarTexto(scenario, R.id.tv_events_count, "18.00")

            // Avanzar mas alla de medianoche mientras la pantalla sigue abierta y volver a onResume (sin onStop/onStart).
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
            relojSimulado = despuesMedianoche
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)

            esperarTexto(scenario, R.id.tv_events_period, "08/12/2026")
            esperarTexto(scenario, R.id.tv_events_count, "22.50")

            scenario.onActivity { activity ->
                val summary = activity.findViewById<TextView>(R.id.tv_events_count).text.toString()
                assertTrue(summary.contains("1 pago"))
                assertTrue(summary.contains("S/ 22.50"))
            }
        }
    }

    @Test
    fun rangoInvalidoMuestraAvisoYConservaFiltroPrevio() {
        ActivityScenario.launch(VisorEventosActivity::class.java).use { scenario ->
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                activity.findViewById<Button>(R.id.btn_filter_yesterday).performClick()
            }
            esperarTexto(scenario, R.id.tv_events_period, "Ayer")

            var aplicado = true
            scenario.onActivity { activity ->
                val inicio = LocalDateTime.of(2026, 12, 7, 15, 0)
                val fin = LocalDateTime.of(2026, 12, 7, 10, 0)
                aplicado = activity.confirmarRangoSeleccionado(inicio, fin)
            }

            assertFalse("Un rango invalido no debe aplicarse", aplicado)
            scenario.onActivity { activity ->
                assertTrue(activity.findViewById<Button>(R.id.btn_filter_yesterday).isSelected)
                assertFalse(activity.findViewById<Button>(R.id.btn_filter_range).isSelected)
                assertTrue(activity.findViewById<TextView>(R.id.tv_events_period).text.toString().contains("Ayer"))
            }
        }
    }

    @Test
    fun consultaDe10DiasConVariosMilesDePagosSinLimite500YSumaExacta() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dao = LectorYapeDatabase.getInstance(context).pagoDao()
        val hoyInicio = inicioHoyLimaMs()
        val hace10Dias = hoyInicio - 9L * 24L * 60L * 60L * 1000L
        val totalPagos = 2_500

        runBlocking {
            for (i in 1..totalPagos) {
                val postTime = hace10Dias + i * 60_000L
                dao.insertarSiNoExiste(
                    PagoEntity(
                        clave = "clave-perf-$i",
                        notifKey = "k-p-$i",
                        postTime = postTime,
                        remitente = "Cliente $i",
                        monto = "10.50",
                        textoCrudo = "Cliente $i te envio S/ 10.50",
                        estado = EstadoPago.PUBLICADO,
                        guardadoEn = postTime
                    )
                )
            }
        }

        ActivityScenario.launch(VisorEventosActivity::class.java).use { scenario ->
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val inicioFecha = Instant.ofEpochMilli(hace10Dias).atZone(CalculadoraFiltroPagos.ZONA_LIMA).toLocalDate()
                val finFecha = Instant.ofEpochMilli(hoyInicio).atZone(CalculadoraFiltroPagos.ZONA_LIMA).toLocalDate()
                activity.aplicarFiltro(
                    PeriodoFiltro.Rango(
                        inicio = LocalDateTime.of(inicioFecha.year, inicioFecha.monthValue, inicioFecha.dayOfMonth, 0, 0),
                        fin = LocalDateTime.of(finFecha.year, finFecha.monthValue, finFecha.dayOfMonth, 23, 59)
                    )
                )
            }

            esperarTexto(scenario, R.id.tv_events_count, "26250.00", timeoutMs = 10_000L)
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val rv = activity.findViewById<RecyclerView>(R.id.rv_events)
                assertEquals(totalPagos, rv.adapter?.itemCount)
                val summary = activity.findViewById<TextView>(R.id.tv_events_count).text.toString()
                assertTrue(summary.contains("2500 pagos"))
                assertTrue(summary.contains("S/ 26250.00"))
            }
        }
    }

    private fun esperarTexto(
        scenario: ActivityScenario<VisorEventosActivity>,
        viewId: Int,
        subcadena: String,
        timeoutMs: Long = 5_000L
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        var ultimoTexto = ""
        while (System.currentTimeMillis() < deadline) {
            scenario.onActivity { activity ->
                ultimoTexto = activity.findViewById<TextView>(viewId).text.toString()
            }
            if (ultimoTexto.contains(subcadena)) return
            Thread.sleep(100)
        }
        assertTrue("Se esperaba '$subcadena' en viewId=$viewId, pero fue '$ultimoTexto'", ultimoTexto.contains(subcadena))
    }

    private fun VisorEventosActivity.findViewHolderTarget(position: Int): RecyclerView.ViewHolder {
        val rv = findViewById<RecyclerView>(R.id.rv_events)
        return rv.findViewHolderForAdapterPosition(position)!!
    }

    private fun contrasteWcag(fgColor: Int, bgColor: Int): Double {
        fun luminancia(color: Int): Double {
            fun canal(c: Int): Double {
                val s = c / 255.0
                return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
            }
            val r = canal(android.graphics.Color.red(color))
            val g = canal(android.graphics.Color.green(color))
            val b = canal(android.graphics.Color.blue(color))
            return 0.2126 * r + 0.7152 * g + 0.0722 * b
        }
        val l1 = luminancia(fgColor)
        val l2 = luminancia(bgColor)
        val masClara = maxOf(l1, l2)
        val masOscura = minOf(l1, l2)
        return (masClara + 0.05) / (masOscura + 0.05)
    }

    @Test
    fun intentLanzamientoPaquete_abreVisorEventosActivity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        assertEquals(VisorEventosActivity::class.java.name, launchIntent?.component?.className)
    }

    @Test
    fun botonConfiguracion_abreConfigActivity() {
        val monitor = InstrumentationRegistry.getInstrumentation().addMonitor(
            ConfigActivity::class.java.name,
            null,
            false
        )
        try {
            ActivityScenario.launch(VisorEventosActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.findViewById<Button>(R.id.btn_events_config).performClick()
                }
                val configActivity = InstrumentationRegistry.getInstrumentation()
                    .waitForMonitorWithTimeout(monitor, 5_000L)
                assertTrue(configActivity is ConfigActivity)
                configActivity?.finish()
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().removeMonitor(monitor)
        }
    }

    @Test
    fun avisoCompacto_visibleSiFaltaConfiguracion_yOcultoSiTodoEstaBien() {
        ActivityScenario.launch(VisorEventosActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.proveedorFaltantes = { listOf(RequisitoFaltante.CONFIGURACION_SERVIDOR) }
            }
            scenario.moveToState(Lifecycle.State.STARTED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { activity ->
                val warningView = activity.findViewById<TextView>(R.id.tv_events_config_warning)
                assertEquals(View.VISIBLE, warningView.visibility)
                assertEquals(
                    activity.getString(R.string.events_config_warning),
                    warningView.text.toString()
                )
                activity.proveedorFaltantes = { emptyList() }
            }
            scenario.moveToState(Lifecycle.State.STARTED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { activity ->
                val warningView = activity.findViewById<TextView>(R.id.tv_events_config_warning)
                assertEquals(View.GONE, warningView.visibility)
            }
        }
    }

    @Test
    fun avisoCompacto_alTocarloAbreConfigActivity() {
        val monitor = InstrumentationRegistry.getInstrumentation().addMonitor(
            ConfigActivity::class.java.name,
            null,
            false
        )
        try {
            ActivityScenario.launch(VisorEventosActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.proveedorFaltantes = { listOf(RequisitoFaltante.CONFIGURACION_SERVIDOR) }
                }
                scenario.moveToState(Lifecycle.State.STARTED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity { activity ->
                    val warningView = activity.findViewById<TextView>(R.id.tv_events_config_warning)
                    assertEquals(View.VISIBLE, warningView.visibility)
                    warningView.performClick()
                }
                val configActivity = InstrumentationRegistry.getInstrumentation()
                    .waitForMonitorWithTimeout(monitor, 5_000L)
                assertTrue(configActivity is ConfigActivity)
                configActivity?.finish()
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().removeMonitor(monitor)
        }
    }

    @Test
    fun volverAtrasDesdeConfiguracionAbiertaDesdeNotificacion_abreVisor() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(
                instrumentation.targetContext.packageName,
                Manifest.permission.POST_NOTIFICATIONS
            )
        }
        ActivityScenario.launch(ConfigActivity::class.java).use { scenario ->
            var intentLanzado: Intent? = null
            var estaTerminando = false
            scenario.onActivity { activity ->
                assertTrue(activity.isTaskRoot)
                activity.lanzadorIntent = { intent -> intentLanzado = intent }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    activity.simularOnBackInvokedParaPruebas()
                } else {
                    @Suppress("DEPRECATION")
                    activity.onBackPressed()
                }
                estaTerminando = activity.isFinishing
            }
            assertEquals(
                VisorEventosActivity::class.java.name,
                intentLanzado?.component?.className
            )
            assertTrue(estaTerminando)
        }
    }

    @Test
    fun volverAtrasDesdeConfiguracionAbiertaDesdeVisor_soloCierraConfiguracion() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(
                instrumentation.targetContext.packageName,
                Manifest.permission.POST_NOTIFICATIONS
            )
        }
        val monitor = instrumentation.addMonitor(
            ConfigActivity::class.java.name,
            null,
            false
        )
        var configActivity: ConfigActivity? = null
        try {
            ActivityScenario.launch(VisorEventosActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.findViewById<Button>(R.id.btn_events_config).performClick()
                }
                configActivity = instrumentation.waitForMonitorWithTimeout(monitor, 5_000L) as? ConfigActivity
                assertTrue(configActivity != null)
                var intentLanzado: Intent? = null
                var estaTerminando = false
                instrumentation.runOnMainSync {
                    val activity = configActivity!!
                    assertFalse(activity.isTaskRoot)
                    activity.lanzadorIntent = { intent -> intentLanzado = intent }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        activity.simularOnBackInvokedParaPruebas()
                    } else {
                        @Suppress("DEPRECATION")
                        activity.onBackPressed()
                    }
                    estaTerminando = activity.isFinishing
                }
                assertEquals(null, intentLanzado)
                assertTrue(estaTerminando)
            }
        } finally {
            configActivity?.finish()
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test
    fun atrasConGuiaDePermisosAbierta_cierraDialogoSinCerrarConfiguracion() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(ConfiguracionLocal.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(
                instrumentation.targetContext.packageName,
                Manifest.permission.POST_NOTIFICATIONS
            )
        }
        ActivityScenario.launch(ConfigActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val avisos = activity.findViewById<LinearLayout>(R.id.ll_avisos_permisos)
                val btnVerGuia = avisos.getChildAt(0).findViewById<Button>(R.id.btn_ver_guia)
                btnVerGuia.performClick()
                assertTrue(activity.dialogoGuiaMostrandose())

                // Atras sobre el dialogo abierto: cierra el dialogo sin cerrar ConfigActivity.
                assertTrue(activity.despacharAtrasEnDialogoGuiaParaPruebas())
                assertFalse(activity.dialogoGuiaMostrandose())
                assertFalse(activity.isFinishing)

                // Tambien si se invoca el callback de atras con el dialogo abierto, solo cierra el dialogo.
                btnVerGuia.performClick()
                assertTrue(activity.dialogoGuiaMostrandose())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    activity.simularOnBackInvokedParaPruebas()
                } else {
                    @Suppress("DEPRECATION")
                    activity.onBackPressed()
                }
                assertFalse(activity.dialogoGuiaMostrandose())
                assertFalse(activity.isFinishing)
            }
        }
    }

    @Test
    fun visorEventosDeclaraLaunchModeSingleTop() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val component = android.content.ComponentName(context, VisorEventosActivity::class.java)
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getActivityInfo(component, PackageManager.ComponentInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getActivityInfo(component, 0)
        }
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TOP, info.launchMode)
    }
}
