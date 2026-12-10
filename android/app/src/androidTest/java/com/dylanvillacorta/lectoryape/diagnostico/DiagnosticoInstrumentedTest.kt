package com.dylanvillacorta.lectoryape.diagnostico

import android.Manifest
import android.app.Notification
import android.app.Person
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Parcelable
import android.os.PersistableBundle
import android.text.SpannableString
import android.text.style.StyleSpan
import android.widget.ListView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dylanvillacorta.lectoryape.R
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.listener.YapeNotificationListenerService
import com.dylanvillacorta.lectoryape.ui.DiagnosticoActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream

@RunWith(AndroidJUnit4::class)
class DiagnosticoInstrumentedTest {

    private class BrokenParcelable : Parcelable {
        override fun describeContents(): Int = 0
        override fun writeToParcel(dest: Parcel, flags: Int) {}
        override fun toString(): String = throw IllegalStateException("parcelable corrupto")

        companion object CREATOR : Parcelable.Creator<BrokenParcelable> {
            override fun createFromParcel(source: Parcel): BrokenParcelable = BrokenParcelable()
            override fun newArray(size: Int): Array<BrokenParcelable?> = arrayOfNulls(size)
        }
    }

    @Test
    fun extractBundleExtras_handlesMessagingStylePersonBundlesBitmapsIconSpansAndErrors() {
        val context: Context = ApplicationProvider.getApplicationContext()

        val senderPerson = Person.Builder()
            .setName("Maria Lopez")
            .setKey("sender-1")
            .build()

        val msg1 = Bundle().apply {
            putCharSequence("text", "Te envío S/ 35.00")
            putLong("time", 1_764_384_000_000L)
            putCharSequence("sender", "Maria Lopez")
            putParcelable("sender_person", senderPerson)
            putBundle("extras", Bundle().apply { putString("origen", "yape") })
        }

        val spannedBigText = SpannableString("BIG-" + "x".repeat(900)).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, 3, 0)
        }
        val persistable = PersistableBundle().apply {
            putString("clave_persistable", "valor_ok")
        }
        val bitmap = Bitmap.createBitmap(16, 12, Bitmap.Config.ARGB_8888)
        val icon = Icon.createWithResource(context, android.R.drawable.ic_dialog_info)

        val extras = Bundle().apply {
            putParcelableArray(Notification.EXTRA_MESSAGES, arrayOf<Parcelable>(msg1))
            putCharSequence(Notification.EXTRA_BIG_TEXT, spannedBigText)
            putParcelable("bitmap_extra", bitmap)
            putParcelable("icon_extra", icon)
            putParcelable("persistable_extra", persistable)
            putParcelable("broken_extra", BrokenParcelable())
        }

        val extracted = NotificationExtractor.extractBundleExtras(extras)

        @Suppress("UNCHECKED_CAST")
        val messages = extracted[Notification.EXTRA_MESSAGES] as List<Map<String, Any?>>
        assertEquals(1, messages.size)
        assertEquals("Te envío S/ 35.00", messages[0]["text"])
        assertEquals("Maria Lopez", messages[0]["sender"])

        assertEquals("BIG-" + "x".repeat(900), extracted[Notification.EXTRA_BIG_TEXT])
        assertEquals("Bitmap(16x12, config=ARGB_8888)", extracted["bitmap_extra"])
        assertTrue((extracted["broken_extra"] as String).contains("BrokenParcelable"))
        bitmap.recycle()
    }

    @Test
    fun logStore_filtersTodasReconocidasSinEsquemaAndStats() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val testFile = File(context.filesDir, "test_filtros_diagnostico.jsonl")
        testFile.delete()

        val lines = listOf(
            """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:00:00-05:00","post_time_ms":1000,"key":"k1","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Marta Ñaup* te envió un pago por S/ 1.5. El cód. de seguridad es: 264"}}}""",
            """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:01:00-05:00","post_time_ms":2000,"key":"k2","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Formato desconocido S/ 5"}}}""",
            """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:02:00-05:00","post_time_ms":3000,"key":"k3","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Promo Yape","android.text":"Gana premios"}}}""",
            """{"evento":"REMOVED","capturado_en_iso":"2026-11-30T10:03:00-05:00","post_time_ms":1000,"key":"k1","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{}}}""",
        )
        testFile.writeText(lines.joinToString("\n") + "\n", Charsets.UTF_8)

        val store = DiagnosticoLogStore(file = testFile)
        val allPage = store.readRecentSummariesPage(limit = 500, filtro = FiltroLista.TODAS, permitirShell = false)
        assertEquals(4, allPage.totalCount)
        assertEquals(1, allPage.contadoresYape.reconocidas)
        assertEquals(1, allPage.contadoresYape.sinEsquema)
        assertEquals(1, allPage.contadoresYape.ignoradas)

        val recognizedPage = store.readRecentSummariesPage(limit = 500, filtro = FiltroLista.RECONOCIDAS, permitirShell = false)
        assertEquals(2, recognizedPage.summariesNewestFirst.size) // POSTED k1 + REMOVED k1 que hereda categoria

        val unmatchedPage = store.readRecentSummariesPage(limit = 500, filtro = FiltroLista.SIN_ESQUEMA, permitirShell = false)
        assertEquals(1, unmatchedPage.summariesNewestFirst.size)
        assertEquals(CategoriaDiagnostico.PAQUETE_SIN_ESQUEMA, unmatchedPage.summariesNewestFirst[0].reconocimiento.categoria)

        testFile.delete()
    }

    @Test
    fun diagnosticoActivity_rendersRecordsFiltersAndStats() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val store = DiagnosticoLogStore.getInstance(context)
        store.clearSync()
        store.appendSync(
            """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:00:00-05:00","post_time_ms":1000,"key":"k1","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Elena Ñaup* te envió un pago por S/ 12.00. El cód. de seguridad es: 123"}}}"""
        )

        ActivityScenario.launch(DiagnosticoActivity::class.java).use { scenario ->
            val deadline = System.currentTimeMillis() + 5000L
            var loaded = false
            while (System.currentTimeMillis() < deadline && !loaded) {
                scenario.onActivity { activity ->
                    val countText = activity.findViewById<TextView>(R.id.tv_diagnostico_count).text.toString()
                    val listView = activity.findViewById<ListView>(R.id.list_diagnostico_records)
                    if (countText.contains("1") && listView.adapter.count == 1) {
                        loaded = true
                    }
                }
                if (!loaded) Thread.sleep(100)
            }
            assertTrue("DiagnosticoActivity debia mostrar 1 registro", loaded)
        }
        store.clearSync()
    }

    @Test
    fun listener_modoDiagnosticoApagadoNoCreaArchivoYEncendidoRegistraPagoSimulado() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val targetContext = instrumentation.targetContext
        val component = "${targetContext.packageName}/${YapeNotificationListenerService::class.java.name}"
        val config = ConfiguracionLocal(targetContext)
        val diagFile = File(targetContext.filesDir, DiagnosticoLogStore.FILE_NAME)

        val tagOff = "diag-test-off-${System.currentTimeMillis()}"
        val tagOn = "diag-test-on-${System.currentTimeMillis()}"

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runShellCommand(
                    uiAutomation,
                    "pm grant ${targetContext.packageName} ${Manifest.permission.POST_NOTIFICATIONS}",
                )
            }

            config.guardarModoDiagnostico(false)
            config.guardarRetrasoCancelacionSegundos(0)
            DiagnosticoLogStore.getInstance(targetContext).clearSync()
            diagFile.delete()
            assertFalse(diagFile.exists())

            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                "El listener debio conectarse",
                esperarCondicion(10_000) { YapeNotificationListenerService.estaConectado() },
            )

            // 1. Con modo apagado, simular pago -> NO debe crear archivo.
            val salidaOff = runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext 'Elena Ñaup* te envió un pago por S/ 10.00. El cód. de seguridad es: 111' " +
                    "-t 'Confirmación de Pago' $tagOff 'Elena Ñaup* te envió un pago por S/ 10.00. El cód. de seguridad es: 111' 2>&1",
            )
            assertTrue(
                "cmd notification post (off) no debio fallar. Salida: $salidaOff",
                !salidaOff.contains("Error", ignoreCase = true) && !salidaOff.contains("Unknown", ignoreCase = true),
            )
            Thread.sleep(1500)
            assertFalse("Con modo diagnostico apagado no debe crearse archivo", diagFile.exists())

            // 2. Encender modo diagnostico y simular pago -> SI debe crearse y registrar el pago.
            config.guardarModoDiagnostico(true)
            val salidaOn = runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext 'Carlos Mu#oz te envió un pago por S/ 20.00. El cód. de seguridad es: 222' " +
                    "-t 'Confirmación de Pago' $tagOn 'Carlos Mu#oz te envió un pago por S/ 20.00. El cód. de seguridad es: 222' 2>&1",
            )
            assertTrue(
                "cmd notification post (on) no debio fallar. Salida: $salidaOn",
                !salidaOn.contains("Error", ignoreCase = true) && !salidaOn.contains("Unknown", ignoreCase = true),
            )
            assertTrue(
                "Con modo diagnostico encendido debe registrarse el pago simulado en diagnostico.jsonl",
                esperarCondicion(10_000) {
                    diagFile.exists() && diagFile.readText(Charsets.UTF_8).contains("Carlos Mu#oz")
                },
            )
        } finally {
            config.guardarModoDiagnostico(false)
            DiagnosticoLogStore.getInstance(targetContext).clearSync()
            diagFile.delete()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            esperarCondicion(5000) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    private fun runShScript(uiAutomation: android.app.UiAutomation, script: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val fds = uiAutomation.executeShellCommandRw("sh")
            val stdout = fds[0]
            val stdin = fds[1]
            ParcelFileDescriptor.AutoCloseOutputStream(stdin).bufferedWriter().use { writer ->
                writer.write(script)
                writer.newLine()
                writer.write("exit")
                writer.newLine()
            }
            return ParcelFileDescriptor.AutoCloseInputStream(stdout).bufferedReader().use { it.readText() }
        }
        return runShellCommand(uiAutomation, script)
    }

    private fun runShellCommand(uiAutomation: android.app.UiAutomation, command: String): String {
        val pfd: ParcelFileDescriptor = uiAutomation.executeShellCommand(command)
        return FileInputStream(pfd.fileDescriptor).bufferedReader().use { it.readText() }
    }

    private fun esperarCondicion(timeoutMs: Long, condicion: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condicion()) return true
            Thread.sleep(100)
        }
        return condicion()
    }
}
