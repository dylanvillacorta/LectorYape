package com.dylanvillacorta.lectoryape.inspector

import android.app.Notification
import android.app.Person
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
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
import com.dylanvillacorta.lectoryape.esquemas.CatalogoEsquemas
import com.dylanvillacorta.lectoryape.esquemas.CategoriaReconocimiento
import com.dylanvillacorta.lectoryape.esquemas.Reconocimiento
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets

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
            """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:01:00-05:00","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Marta Rio* te yapeó S/ 5 desde otra billetera"}}}""",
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
        assertEquals(CategoriaInspector.OTRO_PAQUETE, allPage.summariesNewestFirst[0].reconocimiento.categoria)
        assertEquals(CategoriaInspector.RESUMEN_DE_GRUPO, allPage.summariesNewestFirst[1].reconocimiento.categoria)
        assertEquals(CategoriaInspector.PAQUETE_SIN_ESQUEMA, allPage.summariesNewestFirst[2].reconocimiento.categoria)
        assertEquals(CategoriaInspector.RECONOCIDA, allPage.summariesNewestFirst[3].reconocimiento.categoria)
        assertEquals("YAPE_PAGO_CON_CODIGO_V1", allPage.summariesNewestFirst[3].reconocimiento.esquemaId)
        assertEquals("1.50", allPage.summariesNewestFirst[3].reconocimiento.monto)

        val onlyYape = store.readRecentSummariesPage(limit = 500, filtro = FiltroLista.SOLO_YAPE, permitirShell = false)
        assertEquals(3, onlyYape.summariesNewestFirst.size)

        val onlyUnmatched = store.readRecentSummariesPage(limit = 500, filtro = FiltroLista.SOLO_SIN_ESQUEMA, permitirShell = false)
        assertEquals(1, onlyUnmatched.summariesNewestFirst.size)
        assertEquals(CategoriaInspector.PAQUETE_SIN_ESQUEMA, onlyUnmatched.summariesNewestFirst[0].reconocimiento.categoria)

        // Archivo intacto (sin reescribir)
        assertEquals(originalContent, testFile.readText())
        testFile.delete()
    }

    @Test
    fun logStore_removedInheritsPostedCategoryAndIsExcludedFromUniqueYapeCounters() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val testFile = File(context.filesDir, "test_removed_dedup_b19.jsonl")
        testFile.delete()

        val lines = listOf(
            // Pago 1: POSTED reconocida + ACTIVA_AL_CONECTAR duplicada + REMOVED correspondiente (con extras vacios)
            """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:00:00-05:00","post_time_ms":1000,"key":"0|yape|1","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Marta Rio* te envió un pago por S/ 1.5. El cód. de seguridad es: 264"}},"reconocimiento":{"categoria":"RECONOCIDA","esquema_id":"YAPE_PAGO_CON_CODIGO_V1","remitente":"Marta Rio*","monto":"1.50","codigo_seguridad":"264","version":"0.2.0"}}""",
            """{"evento":"ACTIVA_AL_CONECTAR","capturado_en_iso":"2026-11-30T10:00:01-05:00","post_time_ms":1000,"key":"0|yape|1","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Marta Rio* te envió un pago por S/ 1.5. El cód. de seguridad es: 264"}},"reconocimiento":{"categoria":"RECONOCIDA","esquema_id":"YAPE_PAGO_CON_CODIGO_V1","remitente":"Marta Rio*","monto":"1.50","codigo_seguridad":"264","version":"0.2.0"}}""",
            """{"evento":"REMOVED","capturado_en_iso":"2026-11-30T10:00:02-05:00","post_time_ms":1000,"key":"0|yape|1","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{}}}""",
            // Pago 2: REMOVED huerfano (sin POSTED en archivo) -> se evalua en memoria
            """{"evento":"REMOVED","capturado_en_iso":"2026-11-30T10:01:00-05:00","post_time_ms":2000,"key":"0|yape|2","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Hugo Álv* te envió un pago por S/ 2. El cód. de seguridad es: 353"}}}""",
            // Pago 3: ACTIVA_AL_CONECTAR sin POSTED previo (debe contarse una vez)
            """{"evento":"ACTIVA_AL_CONECTAR","capturado_en_iso":"2026-11-30T10:02:00-05:00","post_time_ms":3000,"key":"0|yape|3","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Formato nuevo sin esquema"}}}""",
        )
        testFile.writeText(lines.joinToString("\n") + "\n")

        val store = NotificationLogStore(file = testFile)
        val page = store.readRecentSummariesPage(limit = 500, filtro = FiltroLista.TODAS, permitirShell = false)

        assertEquals(5, page.totalCount)
        assertEquals(1, page.contadoresYape.reconocidas)
        assertEquals(1, page.contadoresYape.sinEsquema)
        assertEquals(0, page.contadoresYape.ignoradas)

        // Newest first: index 2 es el REMOVED de Pago 1 (heredo RECONOCIDA del POSTED aunque sus extras estaban vacios)
        val removedConPosted = page.summariesNewestFirst[2]
        assertEquals(CaptureEvent.REMOVED.name, removedConPosted.evento)
        assertEquals(CategoriaInspector.RECONOCIDA, removedConPosted.reconocimiento.categoria)
        assertEquals("YAPE_PAGO_CON_CODIGO_V1", removedConPosted.reconocimiento.esquemaId)

        val presRemoved = InspectorReconocimiento.presentarFila(
            reconocimiento = removedConPosted.reconocimiento,
            title = removedConPosted.title,
            textoVisible = removedConPosted.textoVisible,
            evento = removedConPosted.evento,
        )
        assertNotEquals(0xFFE8F5E9.toInt(), presRemoved.fondoColor)
        assertNotEquals(0xFFFFF3CD.toInt(), presRemoved.fondoColor)
        assertTrue(presRemoved.etiqueta?.contains("RECONOCIDA") == true)

        // Pago 2 REMOVED sin POSTED: evaluado en memoria como RECONOCIDA, tampoco colorea como pago nuevo
        val removedSinPosted = page.summariesNewestFirst[1]
        assertEquals(CategoriaInspector.RECONOCIDA, removedSinPosted.reconocimiento.categoria)
        val presOrphan = InspectorReconocimiento.presentarFila(
            reconocimiento = removedSinPosted.reconocimiento,
            title = removedSinPosted.title,
            textoVisible = removedSinPosted.textoVisible,
            evento = removedSinPosted.evento,
        )
        assertNotEquals(0xFFE8F5E9.toInt(), presOrphan.fondoColor)
        testFile.delete()
    }

    @Test
    fun logStore_reevaluaSinEsquemaDeVersionAnteriorSinReescribirArchivo() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val testFile = File(context.filesDir, "test_reeval_b20.jsonl")
        testFile.delete()

        val lines = listOf(
            // 1. Pago de otra billetera guardado en 0.2.0 como PAQUETE_SIN_ESQUEMA -> debe re-evaluarse como RECONOCIDA
            """{"evento":"POSTED","capturado_en_iso":"2026-12-01T10:00:00-05:00","post_time_ms":1000,"key":"0|yape|10","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 15","android.bigText":"Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 15"}},"reconocimiento":{"categoria":"PAQUETE_SIN_ESQUEMA","version":"0.2.0"}}""",
            // 2. Promocion guardada en 0.2.0 como PAQUETE_SIN_ESQUEMA -> debe re-evaluarse como NO_ES_PAGO (en ignoradas)
            """{"evento":"POSTED","capturado_en_iso":"2026-12-01T10:01:00-05:00","post_time_ms":2000,"key":"0|yape|11","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Tu Claro se yapea","android.text":"Gana hasta S/ 3,000 con la ruleta"}},"reconocimiento":{"categoria":"PAQUETE_SIN_ESQUEMA","version":"0.2.0"}}""",
            // 3. REMOVED de la promocion con extras vacios -> hereda NO_ES_PAGO de su POSTED y no duplica contador
            """{"evento":"REMOVED","capturado_en_iso":"2026-12-01T10:01:05-05:00","post_time_ms":2000,"key":"0|yape|11","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{}}}""",
            // 4. Registro guardado sin campo version -> debe re-evaluarse como RECONOCIDA
            """{"evento":"POSTED","capturado_en_iso":"2026-12-01T10:01:30-05:00","post_time_ms":2500,"key":"0|yape|11b","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Yape! LUIS PEREZ te envió un pago por S/ 7"}},"reconocimiento":{"categoria":"PAQUETE_SIN_ESQUEMA"}}""",
            // 5. Registro guardado en version actual (0.3.0) como PAQUETE_SIN_ESQUEMA -> se respeta sin re-evaluar
            """{"evento":"POSTED","capturado_en_iso":"2026-12-03T10:02:00-05:00","post_time_ms":3000,"key":"0|yape|12","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Formato desconocido"}},"reconocimiento":{"categoria":"PAQUETE_SIN_ESQUEMA","version":"0.3.0"}}""",
        )
        val originalContent = lines.joinToString("\n") + "\n"
        testFile.writeText(originalContent)

        val store = NotificationLogStore(file = testFile)
        val page = store.readRecentSummariesPage(
            limit = 500,
            filtro = FiltroLista.TODAS,
            permitirShell = false,
            versionActual = "0.3.0",
        )
        assertEquals(5, page.totalCount)
        assertEquals(2, page.contadoresYape.reconocidas)
        assertEquals(1, page.contadoresYape.sinEsquema)
        assertEquals(1, page.contadoresYape.ignoradas)

        // Newest first
        assertEquals(CategoriaInspector.PAQUETE_SIN_ESQUEMA, page.summariesNewestFirst[0].reconocimiento.categoria)
        assertEquals(CategoriaInspector.RECONOCIDA, page.summariesNewestFirst[1].reconocimiento.categoria)
        assertEquals("YAPE_PAGO_OTRA_BILLETERA_V1", page.summariesNewestFirst[1].reconocimiento.esquemaId)
        assertEquals("7.00", page.summariesNewestFirst[1].reconocimiento.monto)
        assertEquals(CaptureEvent.REMOVED.name, page.summariesNewestFirst[2].evento)
        assertEquals(CategoriaInspector.NO_ES_PAGO, page.summariesNewestFirst[2].reconocimiento.categoria)
        assertEquals(CategoriaInspector.NO_ES_PAGO, page.summariesNewestFirst[3].reconocimiento.categoria)
        assertEquals(CategoriaInspector.RECONOCIDA, page.summariesNewestFirst[4].reconocimiento.categoria)
        assertEquals("YAPE_PAGO_OTRA_BILLETERA_V1", page.summariesNewestFirst[4].reconocimiento.esquemaId)
        assertEquals("MARTA SOFIA RIOS CALLE", page.summariesNewestFirst[4].reconocimiento.remitente)
        assertEquals("15.00", page.summariesNewestFirst[4].reconocimiento.monto)

        // Solo sin esquema excluye NO_ES_PAGO y RECONOCIDA
        val soloSinEsquema = store.readRecentSummariesPage(
            limit = 500,
            filtro = FiltroLista.SOLO_SIN_ESQUEMA,
            permitirShell = false,
            versionActual = "0.3.0",
        )
        assertEquals(1, soloSinEsquema.summariesNewestFirst.size)
        assertEquals(CategoriaInspector.PAQUETE_SIN_ESQUEMA, soloSinEsquema.summariesNewestFirst[0].reconocimiento.categoria)

        // Archivo intacto
        assertEquals(originalContent, testFile.readText())
        testFile.delete()
    }

    @Test
    fun desdeJson_reevaluaCuandoVersionFaltaOEsDistintaALaActual() {
        var evaluaciones = 0
        val evaluadorEspia: (String?, CharSequence?, CharSequence?, CharSequence?, Boolean) -> Reconocimiento =
            { _, _, _, _, _ ->
                evaluaciones++
                Reconocimiento(
                    categoria = CategoriaReconocimiento.RECONOCIDA,
                    esquemaId = "YAPE_PAGO_OTRA_BILLETERA_V1",
                    remitente = "MARTA SOFIA RIOS CALLE",
                    monto = "15.00",
                    textoCrudo = "Confirmación de Pago\nYape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 15",
                )
            }

        val baseNotif = JSONObject()
            .put("is_group_summary", false)
            .put(
                "extras",
                JSONObject()
                    .put("android.title", "Confirmación de Pago")
                    .put("android.text", "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 15"),
            )

        // 1. Version distinta de la actual (0.2.0 vs 0.3.0) -> re-evalua incluso si no era PAQUETE_SIN_ESQUEMA
        val objOtraVersion = JSONObject()
            .put("package_name", CatalogoEsquemas.PAQUETE_YAPE)
            .put("notification", baseNotif)
            .put("reconocimiento", JSONObject().put("categoria", "NO_ES_PAGO").put("version", "0.2.0"))
        val resOtraVersion = InspectorReconocimiento.desdeJson(
            obj = objOtraVersion,
            permitirShell = false,
            evaluador = evaluadorEspia,
            versionActual = "0.3.0",
        )
        assertEquals(1, evaluaciones)
        assertEquals(CategoriaInspector.RECONOCIDA, resOtraVersion.categoria)

        // 2. Version faltante -> re-evalua
        val objSinVersion = JSONObject()
            .put("package_name", CatalogoEsquemas.PAQUETE_YAPE)
            .put("notification", baseNotif)
            .put("reconocimiento", JSONObject().put("categoria", "PAQUETE_SIN_ESQUEMA"))
        val resSinVersion = InspectorReconocimiento.desdeJson(
            obj = objSinVersion,
            permitirShell = false,
            evaluador = evaluadorEspia,
            versionActual = "0.3.0",
        )
        assertEquals(2, evaluaciones)
        assertEquals(CategoriaInspector.RECONOCIDA, resSinVersion.categoria)

        // 3. Version igual a la actual (0.3.0) -> conserva el guardado sin re-evaluar
        val objVersionActual = JSONObject()
            .put("package_name", CatalogoEsquemas.PAQUETE_YAPE)
            .put("notification", baseNotif)
            .put("reconocimiento", JSONObject().put("categoria", "PAQUETE_SIN_ESQUEMA").put("version", "0.3.0"))
        val resVersionActual = InspectorReconocimiento.desdeJson(
            obj = objVersionActual,
            permitirShell = false,
            evaluador = evaluadorEspia,
            versionActual = "0.3.0",
        )
        assertEquals(2, evaluaciones)
        assertEquals(CategoriaInspector.PAQUETE_SIN_ESQUEMA, resVersionActual.categoria)
    }

    @Test
    fun logStore_andExtractor_captureRecognizerExceptionWithoutCrashing() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val testFile = File(context.filesDir, "test_error_rec_b19.jsonl")
        testFile.delete()

        val rec = InspectorReconocimiento.reconocer(
            packageName = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Marta Rio* te envió un pago por S/ 1.5.",
            textoLargo = null,
            esResumenDeGrupo = false,
            versionInspector = "0.2.0",
            permitirShell = false,
            evaluador = { _, _, _, _, _ -> throw RuntimeException("error simulado " + "z".repeat(400)) },
        )
        assertEquals(CategoriaInspector.ERROR_RECONOCIMIENTO, rec.categoria)
        assertNotNull(rec.error)
        assertTrue(rec.error!!.length <= InspectorReconocimiento.MAX_ERROR_LENGTH)

        val captured = CapturedNotification(
            evento = CaptureEvent.POSTED,
            capturadoEnMs = 1_764_384_000_000L,
            postTimeMs = 1_764_384_000_000L,
            packageName = CatalogoEsquemas.PAQUETE_YAPE,
            appName = "Yape",
            opPkg = CatalogoEsquemas.PAQUETE_YAPE,
            key = "0|yape|err",
            id = 77,
            tag = null,
            groupKey = null,
            overrideGroupKey = null,
            isOngoing = false,
            isClearable = true,
            isGroup = false,
            userId = "UserHandle{0}",
            pantallaBloqueada = false,
            pantallaEncendida = true,
            notification = null,
            reconocimiento = rec,
        )
        val jsonLine = NotificationRecordSerializer.serialize(captured)
        val store = NotificationLogStore(file = testFile)
        store.appendSync(jsonLine)

        // Tambien probar excepcion al evaluar un registro legacy sin reconocimiento al leer la lista
        store.appendSync(
            """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:05:00-05:00","post_time_ms":5000,"key":"0|yape|leg_err","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Hola"}}}"""
        )

        val page = store.readRecentSummariesPage(
            limit = 500,
            filtro = FiltroLista.TODAS,
            permitirShell = false,
            evaluador = { _, _, _, _, _ -> throw IllegalArgumentException("fallo al leer lista") },
        )
        assertEquals(2, page.totalCount)
        assertEquals(2, page.contadoresYape.errores)
        assertEquals(CategoriaInspector.ERROR_RECONOCIMIENTO, page.summariesNewestFirst[0].reconocimiento.categoria)
        assertEquals(CategoriaInspector.ERROR_RECONOCIMIENTO, page.summariesNewestFirst[1].reconocimiento.categoria)
        testFile.delete()
    }

    @Test
    fun mainActivity_5000MixedRecords_switchesFiltersCappedAt500WithContentDescriptions() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val store = NotificationLogStore.getInstance(context)
        store.clearSync()

        // 5000 registros mezclados:
        // 1..1000: Yape RECONOCIDA (POSTED)
        // 1001..1600: Yape PAQUETE_SIN_ESQUEMA (POSTED)
        // 1601..2000: Yape REMOVED de los primeros 400 (no cuentan como pagos nuevos)
        // 2001..2200: Yape RESUMEN_DE_GRUPO (POSTED)
        // 2201..5000: OTRO_PAQUETE (POSTED)
        val logFile = File(context.filesDir, NotificationLogStore.FILE_NAME)
        val bulk = buildString {
            for (i in 1..1000) {
                append(
                    """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:00:00-05:00","post_time_ms":${10000 + i},"key":"0|yape|$i","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Marta Rio* te envió un pago por S/ 1.5. El cód. de seguridad es: 264"}},"reconocimiento":{"categoria":"RECONOCIDA","esquema_id":"YAPE_PAGO_CON_CODIGO_V1","remitente":"Marta Rio*","monto":"1.50","codigo_seguridad":"264","version":"0.2.0"}}"""
                ).append('\n')
            }
            for (i in 1001..1600) {
                append(
                    """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:01:00-05:00","post_time_ms":${10000 + i},"key":"0|yape|$i","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{"android.title":"Confirmación de Pago","android.text":"Sin esquema #$i"}},"reconocimiento":{"categoria":"PAQUETE_SIN_ESQUEMA","version":"0.2.0"}}"""
                ).append('\n')
            }
            for (i in 1..400) {
                append(
                    """{"evento":"REMOVED","capturado_en_iso":"2026-11-30T10:02:00-05:00","post_time_ms":${10000 + i},"key":"0|yape|$i","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":false,"extras":{}}}"""
                ).append('\n')
            }
            for (i in 2001..2200) {
                append(
                    """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:03:00-05:00","post_time_ms":${10000 + i},"key":"0|yape|$i","package_name":"com.bcp.innovacxion.yapeapp","app_name":"Yape","notification":{"is_group_summary":true,"extras":{}},"reconocimiento":{"categoria":"RESUMEN_DE_GRUPO","version":"0.2.0"}}"""
                ).append('\n')
            }
            for (i in 2201..5000) {
                append(
                    """{"evento":"POSTED","capturado_en_iso":"2026-11-30T10:04:00-05:00","post_time_ms":${10000 + i},"key":"0|other|$i","package_name":"com.example.app","app_name":"App","notification":{"is_group_summary":false,"extras":{"android.title":"Msg #$i"}},"reconocimiento":{"categoria":"OTRO_PAQUETE","version":"0.2.0"}}"""
                ).append('\n')
            }
        }
        logFile.writeText(bulk)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // 1. Filtro TODAS: 500 de 5000 y contadores exactos (1000, 600, 200)
            waitUntil(scenario) { activity ->
                val countText = activity.findViewById<TextView>(R.id.txtCount).text.toString()
                val statsText = activity.findViewById<TextView>(R.id.txtYapeStats).text.toString()
                val listView = activity.findViewById<ListView>(R.id.listRecords)
                countText.contains("5000") &&
                    statsText.contains("1000 reconocidas") &&
                    statsText.contains("600 sin esquema") &&
                    statsText.contains("200 ignoradas") &&
                    listView.adapter.count == 500
            }

            // Verificar contentDescription en primera fila visible
            scenario.onActivity { activity ->
                val listView = activity.findViewById<ListView>(R.id.listRecords)
                val rowView = listView.adapter.getView(0, null, listView)
                assertFalse(rowView.contentDescription.isNullOrBlank())
                assertTrue(rowView.contentDescription.toString().contains("Msg #5000"))
            }

            // 2. Cambiar a SOLO_YAPE: limite 500 filas visibles
            scenario.onActivity { activity ->
                activity.findViewById<Button>(R.id.btnFilterYape).performClick()
            }
            waitUntil(scenario) { activity ->
                val listView = activity.findViewById<ListView>(R.id.listRecords)
                val countText = activity.findViewById<TextView>(R.id.txtCount).text.toString()
                listView.adapter.count == 500 &&
                    countText.contains("2200") &&
                    (listView.adapter.getItem(0) as RecordSummary).reconocimiento.categoria != CategoriaInspector.OTRO_PAQUETE
            }

            // 3. Cambiar a SOLO_SIN_ESQUEMA: limite 500 de 600 filas visibles
            scenario.onActivity { activity ->
                activity.findViewById<Button>(R.id.btnFilterSinEsquema).performClick()
            }
            waitUntil(scenario) { activity ->
                val listView = activity.findViewById<ListView>(R.id.listRecords)
                val countText = activity.findViewById<TextView>(R.id.txtCount).text.toString()
                listView.adapter.count == 500 &&
                    countText.contains("600") &&
                    (listView.adapter.getItem(0) as RecordSummary).reconocimiento.categoria == CategoriaInspector.PAQUETE_SIN_ESQUEMA &&
                    (listView.adapter.getItem(0) as RecordSummary).textoVisible == "Sin esquema #1600"
            }

            // Verificar JSONL exportado valido
            val exported = ByteArrayOutputStream()
            store.exportTo(exported)
            val exportedLines = exported.toString(StandardCharsets.UTF_8.name())
                .lines()
                .filter { it.isNotBlank() }
            assertEquals(5000, exportedLines.size)
            val firstObj = JSONObject(exportedLines.first())
            assertTrue(firstObj.has("reconocimiento"))
            assertEquals("RECONOCIDA", firstObj.getJSONObject("reconocimiento").getString("categoria"))
        }
        store.clearSync()
    }

    @Test
    fun resolveAppName_systemAppWithLauncher_returnsNonNullOnApi33() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, 0)
        }
        val systemLauncherPkg = resolved
            .mapNotNull { it.activityInfo?.applicationInfo }
            .firstOrNull { appInfo ->
                appInfo.packageName != context.packageName &&
                    (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            }?.packageName
        assertNotNull("Debe existir al menos una app del sistema con lanzador en el emulador", systemLauncherPkg)

        val appName = NotificationExtractor.resolveAppName(context, systemLauncherPkg)
        assertNotNull("app_name no debe ser nulo para $systemLauncherPkg", appName)
        assertTrue(appName!!.isNotBlank())
    }

    private fun waitUntil(
        scenario: ActivityScenario<MainActivity>,
        timeoutMs: Long = 8000L,
        predicate: (MainActivity) -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        var satisfied = false
        while (System.currentTimeMillis() < deadline && !satisfied) {
            scenario.onActivity { activity ->
                if (predicate(activity)) {
                    satisfied = true
                }
            }
            if (!satisfied) Thread.sleep(100)
        }
        assertTrue("No se cumplio la condicion dentro de ${timeoutMs}ms", satisfied)
    }
}
