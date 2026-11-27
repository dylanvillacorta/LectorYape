package com.dylanvillacorta.lectoryape.ui

import android.content.Context
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dylanvillacorta.lectoryape.R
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
    }

    @After
    fun limpiarDespues() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LectorYapeDatabase.getInstance(context).clearAllTables()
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
}
