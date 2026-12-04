package com.dylanvillacorta.lectoryape.ui

import android.content.Context
import android.view.View
import android.widget.TextView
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
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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

    @Test
    fun muestraPagosOrdenadosDelMasRecienteAlMasAntiguo() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dao = LectorYapeDatabase.getInstance(context).pagoDao()

        runBlocking {
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-antigua",
                    notifKey = "k1",
                    postTime = 1_795_757_400_000L,
                    remitente = "Ana Perez",
                    monto = "15.50",
                    textoCrudo = "Ana Perez te envio S/ 15.50",
                    estado = EstadoPago.PUBLICADO,
                    guardadoEn = 1_795_757_401_000L,
                    publicadoEn = 1_795_757_405_000L,
                    seqServidor = 42L
                )
            )
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-reciente",
                    notifKey = "k2",
                    postTime = 1_795_757_500_000L,
                    remitente = "Carlos Gomez",
                    monto = "80.00",
                    textoCrudo = "Carlos Gomez te envio S/ 80.00",
                    estado = EstadoPago.PENDIENTE,
                    guardadoEn = 1_795_757_501_000L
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
    fun limitaListaA500PagosMasRecientes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dao = LectorYapeDatabase.getInstance(context).pagoDao()

        runBlocking {
            for (i in 1..505) {
                val sinEsquema = i % 5 == 0
                dao.insertarSiNoExiste(
                    PagoEntity(
                        clave = "clave-$i",
                        notifKey = "k-$i",
                        postTime = 1_795_757_000_000L + i * 1_000L,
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
                        guardadoEn = 1_795_757_000_000L + i * 1_000L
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
                if (itemCount == VisorEventosActivity.LIMITE_PAGOS_RECIENTES) break
                Thread.sleep(100)
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val rv = activity.findViewById<RecyclerView>(R.id.rv_events)
                assertEquals(500, rv.adapter?.itemCount)
                val firstHolder = rv.findViewHolderForAdapterPosition(0)!!
                // El mas reciente es i=505 (sinEsquema = true)
                assertEquals(View.VISIBLE, firstHolder.itemView.findViewById<TextView>(R.id.tv_item_warning).visibility)

                // Desplazar hasta el final (posicion 499, i=6, esquema reconocido) para probar reciclado fluido.
                rv.scrollToPosition(499)
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val rv = activity.findViewHolderTarget(499)
                assertEquals(
                    "Remitente 6",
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

        runBlocking {
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-con-codigo",
                    notifKey = "k-1",
                    postTime = 1_795_757_300_000L,
                    remitente = "Marta Rio*",
                    monto = "10.00",
                    codigo = "264",
                    esquema = "YAPE_PAGO_CON_CODIGO_V1",
                    textoCrudo = "Marta Rio* te envió un pago por S/ 10.00. El cód. de seguridad es: 264",
                    estado = EstadoPago.PUBLICADO,
                    guardadoEn = 1_795_757_301_000L,
                    publicadoEn = 1_795_757_302_000L,
                    seqServidor = 1L
                )
            )
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-otra-billetera",
                    notifKey = "k-2",
                    postTime = 1_795_757_400_000L,
                    remitente = "MARTA SOFIA RIOS",
                    monto = "19.50",
                    codigo = null,
                    esquema = "YAPE_PAGO_OTRA_BILLETERA_V1",
                    textoCrudo = "Yape! MARTA SOFIA RIOS te envió un pago por S/ 19.5",
                    estado = EstadoPago.PENDIENTE,
                    guardadoEn = 1_795_757_401_000L
                )
            )
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-sin-esquema",
                    notifKey = "k-3",
                    postTime = 1_795_757_500_000L,
                    remitente = null,
                    monto = null,
                    codigo = null,
                    esquema = PagoEntity.ESQUEMA_PAQUETE_SIN_ESQUEMA,
                    textoCrudo = "Formato nuevo no reconocido S/ 99.00",
                    estado = EstadoPago.PENDIENTE,
                    guardadoEn = 1_795_757_501_000L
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
}
