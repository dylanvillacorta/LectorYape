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
                dao.insertarSiNoExiste(
                    PagoEntity(
                        clave = "clave-$i",
                        notifKey = "k-$i",
                        postTime = 1_795_757_000_000L + i * 1_000L,
                        remitente = "Remitente $i",
                        monto = "10.00",
                        textoCrudo = "Remitente $i te envio S/ 10.00",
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
                    assertEquals(
                    "Remitente 505",
                    firstHolder.itemView.findViewById<TextView>(R.id.tv_item_remitente).text.toString()
                )
            }
        }
    }

    @Test
    fun resaltaEnNaranjaYMuestraWarningYTextoCrudoParaPaqueteSinEsquema() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dao = LectorYapeDatabase.getInstance(context).pagoDao()

        runBlocking {
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-con-esquema",
                    notifKey = "k-1",
                    postTime = 1_795_757_400_000L,
                    remitente = "Marta Rio*",
                    monto = "10.00",
                    codigo = "264",
                    esquema = "YAPE_PAGO_CON_CODIGO_V1",
                    textoCrudo = "Marta Rio* te envió un pago por S/ 10.00. El cód. de seguridad es: 264",
                    estado = EstadoPago.PUBLICADO,
                    guardadoEn = 1_795_757_401_000L,
                    publicadoEn = 1_795_757_402_000L,
                    seqServidor = 1L
                )
            )
            dao.insertarSiNoExiste(
                PagoEntity(
                    clave = "clave-sin-esquema",
                    notifKey = "k-2",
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
                if (itemCount == 2) break
                Thread.sleep(100)
            }
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                val rv = activity.findViewById<RecyclerView>(R.id.rv_events)
                assertEquals(2, rv.adapter?.itemCount)

                val sinEsquemaHolder = rv.findViewHolderForAdapterPosition(0)!!
                val conEsquemaHolder = rv.findViewHolderForAdapterPosition(1)!!

                val warningSin = sinEsquemaHolder.itemView.findViewById<TextView>(R.id.tv_item_warning)
                val crudoSin = sinEsquemaHolder.itemView.findViewById<TextView>(R.id.tv_item_texto_crudo)
                assertEquals(View.VISIBLE, warningSin.visibility)
                assertEquals(activity.getString(R.string.payment_warning_unhandled), warningSin.text.toString())
                assertEquals(View.VISIBLE, crudoSin.visibility)
                assertEquals("Formato nuevo no reconocido S/ 99.00", crudoSin.text.toString())
                val bgSin = (sinEsquemaHolder.itemView.background as android.graphics.drawable.ColorDrawable).color
                assertEquals(activity.getColor(R.color.pago_warning_fondo), bgSin)

                val warningCon = conEsquemaHolder.itemView.findViewById<TextView>(R.id.tv_item_warning)
                val crudoCon = conEsquemaHolder.itemView.findViewById<TextView>(R.id.tv_item_texto_crudo)
                assertEquals(View.GONE, warningCon.visibility)
                assertEquals(View.GONE, crudoCon.visibility)
                val bgCon = (conEsquemaHolder.itemView.background as android.graphics.drawable.ColorDrawable).color
                assertEquals(activity.getColor(R.color.pago_item_fondo_normal), bgCon)
            }
        }
    }
}
