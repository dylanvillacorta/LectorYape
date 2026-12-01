package com.dylanvillacorta.lectoryape.inspector

import android.app.Notification
import android.app.Person
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import android.os.PersistableBundle
import android.text.SpannableString
import android.text.style.StyleSpan
import android.view.View
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dylanvillacorta.lectoryape.esquemas.CategoriaReconocimiento
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class InspectorInstrumentedTest {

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
            putCharSequence("text", "Te envio S/ 35.00")
            putLong("time", 1_764_384_000_000L)
            putCharSequence("sender", "Maria Lopez")
            putParcelable("sender_person", senderPerson)
            putBundle("extras", Bundle().apply { putString("origen", "yape") })
        }

        val spannedBigText = SpannableString("BIG-" + "x".repeat(900)).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, 3, 0)
        }
        val longTitleBig = "TITLE_BIG-" + "t".repeat(700)
        val longSubText = "SUB-" + "s".repeat(700)
        val longSummaryText = "SUMMARY-" + "u".repeat(700)
        val longInfoText = "INFO-" + "i".repeat(700)
        val longConvTitle = "CONV-" + "c".repeat(700)
        val longTextLine1 = "LINE1-" + "a".repeat(700)
        val longTextLine2 = "LINE2-" + "b".repeat(700)
        val longTicker = "TICKER-" + "k".repeat(700)

        val persistable = PersistableBundle().apply {
            putString("clave_persistable", "valor_ok")
        }
        val bitmap = Bitmap.createBitmap(16, 12, Bitmap.Config.ARGB_8888)
        val icon = Icon.createWithResource(context, android.R.drawable.ic_dialog_info)

        val extras = Bundle().apply {
            putParcelableArray(Notification.EXTRA_MESSAGES, arrayOf<Parcelable>(msg1))
            putCharSequence(Notification.EXTRA_BIG_TEXT, spannedBigText)
            putCharSequence(Notification.EXTRA_TITLE_BIG, longTitleBig)
            putCharSequence(Notification.EXTRA_SUB_TEXT, longSubText)
            putCharSequence(Notification.EXTRA_SUMMARY_TEXT, longSummaryText)
            putCharSequence(Notification.EXTRA_INFO_TEXT, longInfoText)
            putCharSequence(Notification.EXTRA_CONVERSATION_TITLE, longConvTitle)
            putCharSequenceArray(Notification.EXTRA_TEXT_LINES, arrayOf<CharSequence>(longTextLine1, longTextLine2))
            putParcelable("bitmap_extra", bitmap)
            putParcelable("icon_extra", icon)
            putParcelable("persistable_extra", persistable)
            putParcelable("broken_extra", BrokenParcelable())
            putString("null_after_check", "ok")
        }

        val extracted = NotificationExtractor.extractBundleExtras(extras)

        @Suppress("UNCHECKED_CAST")
        val messages = extracted[Notification.EXTRA_MESSAGES] as List<Map<String, Any?>>
        assertEquals(1, messages.size)
        assertEquals("Te envio S/ 35.00", messages[0]["text"])
        assertEquals("Maria Lopez", messages[0]["sender"])
        @Suppress("UNCHECKED_CAST")
        val personMap = messages[0]["sender_person"] as Map<String, Any?>
        assertEquals("Maria Lopez", personMap["name"])
        @Suppress("UNCHECKED_CAST")
        val msgExtras = messages[0]["extras"] as Map<String, Any?>
        assertEquals("yape", msgExtras["origen"])

        assertEquals("BIG-" + "x".repeat(900), extracted[Notification.EXTRA_BIG_TEXT])
        assertEquals(longTitleBig, extracted[Notification.EXTRA_TITLE_BIG])
        assertEquals(longSubText, extracted[Notification.EXTRA_SUB_TEXT])
        assertEquals(longSummaryText, extracted[Notification.EXTRA_SUMMARY_TEXT])
        assertEquals(longInfoText, extracted[Notification.EXTRA_INFO_TEXT])
        assertEquals(longConvTitle, extracted[Notification.EXTRA_CONVERSATION_TITLE])
        assertEquals(listOf(longTextLine1, longTextLine2), extracted[Notification.EXTRA_TEXT_LINES])
        assertEquals("Bitmap(16x12, config=ARGB_8888)", extracted["bitmap_extra"])
        @Suppress("UNCHECKED_CAST")
        val iconMap = extracted["icon_extra"] as Map<String, Any?>
        assertEquals("Icon", iconMap["_type"])
        assertEquals("RESOURCE", iconMap["type"])
        @Suppress("UNCHECKED_CAST")
        val persistableMap = extracted["persistable_extra"] as Map<String, Any?>
        assertEquals("valor_ok", persistableMap["clave_persistable"])
        assertTrue((extracted["broken_extra"] as String).contains("BrokenParcelable"))

        val parceled = Parcel.obtain()
        val unparceledBadBundle = try {
            val badInner = Bundle().apply {
                putParcelable("bad_parcelable", BrokenParcelable())
            }
            badInner.writeToParcel(parceled, 0)
            parceled.setDataPosition(0)
            Bundle.CREATOR.createFromParcel(parceled).apply {
                classLoader = null
            }
        } finally {
            parceled.recycle()
        }
        val badBundleExtracted = NotificationExtractor.extractBundleExtras(unparceledBadBundle)
        assertTrue(badBundleExtracted.isNotEmpty())
        assertTrue(badBundleExtracted.values.any { it.toString().contains("BadParcelable") || it.toString().contains("ClassNotFound") })

        val record = CapturedNotification(
            evento = CaptureEvent.POSTED,
            capturadoEnMs = 1_764_384_000_000L,
            postTimeMs = 1_764_384_000_000L,
            packageName = "com.bcp.innovacxion.yapeapp",
            appName = "Yape",
            opPkg = "com.bcp.innovacxion.yapeapp",
            key = "0|yape|1",
            id = 1,
            tag = null,
            groupKey = null,
            overrideGroupKey = null,
            isOngoing = false,
            isClearable = true,
            isGroup = false,
            userId = "UserHandle{0}",
            pantallaBloqueada = false,
            pantallaEncendida = true,
            notification = NotificationDetails(
                channelId = "pagos",
                category = null,
                flags = 0,
                visibility = 0,
                priority = 0,
                whenMs = 0L,
                number = 0,
                tickerText = longTicker,
                color = 0,
                group = null,
                sortKey = null,
                isGroupSummary = false,
                actions = emptyList(),
                extras = extracted,
                publicVersion = null,
            ),
        )
        val jsonLine = NotificationRecordSerializer.serialize(record)
        val parsed = JSONObject(jsonLine)
        assertEquals("UserHandle{0}", parsed.getString("user_id"))
        val notifObj = parsed.getJSONObject("notification")
        assertEquals(longTicker, notifObj.getString("ticker_text"))
        assertEquals(longTitleBig, notifObj.getJSONObject("extras").getString(Notification.EXTRA_TITLE_BIG))
    }

    @Test
    fun mainActivity_withoutNotificationAccess_rendersStatusButtonAndCapsAt500Of5000() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val store = NotificationLogStore.getInstance(context)
        store.clearSync()

        val logFile = File(context.filesDir, NotificationLogStore.FILE_NAME)
        val bulk = buildString {
            for (i in 1..5000) {
                append(
                    "{\"evento\":\"POSTED\",\"capturado_en_iso\":\"2026-11-28T23:00:00-05:00\"," +
                        "\"package_name\":\"com.example.app\",\"app_name\":\"App\"," +
                        "\"notification\":{\"extras\":{\"android.title\":\"Pago #$i\"}}}\n"
                )
            }
        }
        logFile.writeText(bulk)
        // Reiniciar cache interno leyendo la pagina o creando store; clearSync no hace falta si usamos un store nuevo,
        // pero MainActivity usa singleton: forzamos relectura via clear/append o reinicializando.
        // Como readRecentSummariesPage actualiza cachedRecordCount desde archivo, la carga de MainActivity vera los 5000.

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // Esperar a que ioExecutor cargue los 5000 registros en segundo plano.
            val deadline = System.currentTimeMillis() + 5000L
            var loaded = false
            while (System.currentTimeMillis() < deadline && !loaded) {
                scenario.onActivity { activity ->
                    val countText = activity.findViewById<TextView>(R.id.txtCount).text.toString()
                    val listView = activity.findViewById<ListView>(R.id.listRecords)
                    val accessView = activity.findViewById<TextView>(R.id.txtAccessStatus)
                    val btnSettings = activity.findViewById<Button>(R.id.btnOpenSettings)
                    assertNotNull(accessView)
                    assertEquals(View.VISIBLE, btnSettings.visibility)
                    assertTrue(btnSettings.isEnabled)
                    if (countText.contains("5000") && listView.adapter.count == 500) {
                        assertEquals("Pago #5000", (listView.adapter.getItem(0) as RecordSummary).title)
                        assertEquals("Pago #4501", (listView.adapter.getItem(499) as RecordSummary).title)
                        loaded = true
                    }
                }
                if (!loaded) Thread.sleep(100)
            }
            assertTrue("MainActivity debia mostrar 500 de 5000 registros", loaded)
        }
        store.clearSync()
    }

    @Test
    fun logStore_legacyRecordsWithoutReconocimiento_areRecognizedInMemoryWithoutRewritingFile() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val testFile = File(context.filesDir, "test_legacy_b19.jsonl")
        testFile.delete()

        val legacyLines = listOf(
            """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:00:00-05:00","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Marta Rio* te envió un pago por S/ 1.5. El cód. de seguridad es: 264"}}}""",
            """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:01:00-05:00","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Yape","android.text":"Marta Rio* te yapeó S/ 5 desde otra billetera"}}}""",
            """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:02:00-05:00","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":true,"extras":{}}}""",
            """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:03:00-05:00","package_name":"com.whatsapp","app_name":"WhatsApp","notification":{"is_group_summary":false,"extras":{"android.title":"Hola"}}}""",
        )
        val originalContent = legacyLines.joinToString("\n") + "\n"
        testFile.writeText(originalContent)

        val store = NotificationLogStore(file = testFile)
        val allPage = store.readRecentSummariesPage(limit = 500, filtro = FiltroLista.TODAS, permitirShell = false)
        assertEquals(4, allPage.totalCount)
        assertEquals(1, allPage.contadoresYape.reconocidas)
        assertEquals(1, allPage.contadoresYape.sinEsquema)
        assertEquals(1, allPage.contadoresYape.ignoradas)

        // Newest first
        assertEquals(CategoriaReconocimiento.OTRO_PAQUETE, allPage.summariesNewestFirst[0].reconocimiento.categoria)
        assertEquals(CategoriaReconocimiento.RESUMEN_DE_GRUPO, allPage.summariesNewestFirst[1].reconocimiento.categoria)
        assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, allPage.summariesNewestFirst[2].reconocimiento.categoria)
        assertEquals(CategoriaReconocimiento.RECONOCIDA, allPage.summariesNewestFirst[3].reconocimiento.categoria)
        assertEquals("YAPE_PAGO_CON_CODIGO_V1", allPage.summariesNewestFirst[3].reconocimiento.esquemaId)
        assertEquals("1.50", allPage.summariesNewestFirst[3].reconocimiento.monto)

        val onlyYape = store.readRecentSummariesPage(limit = 500, filtro = FiltroLista.SOLO_YAPE, permitirShell = false)
        assertEquals(3, onlyYape.summariesNewestFirst.size)

        val onlyUnmatched = store.readRecentSummariesPage(limit = 500, filtro = FiltroLista.SOLO_SIN_ESQUEMA, permitirShell = false)
        assertEquals(1, onlyUnmatched.summariesNewestFirst.size)
        assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, onlyUnmatched.summariesNewestFirst[0].reconocimiento.categoria)

        // Archivo intacto (sin reescribir)
        assertEquals(originalContent, testFile.readText())
        testFile.delete()
    }
}
