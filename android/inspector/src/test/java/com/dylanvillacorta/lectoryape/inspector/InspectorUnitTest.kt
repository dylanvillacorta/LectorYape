package com.dylanvillacorta.lectoryape.inspector

import com.dylanvillacorta.lectoryape.esquemas.CatalogoEsquemas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class InspectorUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeCustomObject(private val body: String) {
        override fun toString(): String = body
    }

    private class ThrowingCustomObject {
        override fun toString(): String = throw IllegalStateException("fallo al leer toString")
    }

    private class ThrowingCharSequence : CharSequence {
        override val length: Int = 5
        override fun get(index: Int): Char = 'a'
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = "a"
        override fun toString(): String = throw RuntimeException("span corrupto")
    }

    @Test
    fun serialize_withTextualArraysNullsAndNonTextualExtras_formatsAllFields() {
        val longString = "x".repeat(650)
        val nonTextual = NotificationExtractor.convertExtraValue(FakeCustomObject(longString)) as String
        assertTrue(nonTextual.startsWith(FakeCustomObject::class.java.name + ": "))
        val toStringPart = nonTextual.substringAfter(": ")
        assertEquals(500, toStringPart.length)

        val extras = linkedMapOf<String, Any?>(
            "android.title" to "Yape!",
            "android.text" to "Juan Perez te envio un pago por S/ 25.00",
            "android.bigText" to "Juan Perez te envio un pago por S/ 25.00. Nro op 123456",
            "android.subText" to null,
            "android.textLines" to NotificationExtractor.convertExtraValue(
                arrayOf<CharSequence>("Linea 1", "Linea 2")
            ),
            "android.largeIcon" to nonTextual,
        )

        val record = CapturedNotification(
            evento = CaptureEvent.POSTED,
            capturadoEnMs = 1_764_384_000_000L,
            postTimeMs = 1_764_383_999_000L,
            packageName = "com.bcp.innovacxion.yapeapp",
            appName = "Yape",
            opPkg = "com.bcp.innovacxion.yapeapp",
            key = "0|com.bcp.innovacxion.yapeapp|1|null|10234",
            id = 1,
            tag = null,
            groupKey = "0|com.bcp.innovacxion.yapeapp|g|null|10234",
            overrideGroupKey = null,
            isOngoing = false,
            isClearable = true,
            isGroup = false,
            userId = "UserHandle{0}",
            pantallaBloqueada = true,
            pantallaEncendida = false,
            notification = NotificationDetails(
                channelId = "pagos",
                category = "msg",
                flags = 16,
                visibility = 0,
                priority = 1,
                whenMs = 1_764_383_999_000L,
                number = 1,
                tickerText = "Nuevo yape",
                color = -16777216,
                group = null,
                sortKey = null,
                isGroupSummary = false,
                actions = listOf("Ver"),
                extras = extras,
                publicVersion = NotificationDetails(
                    channelId = "pagos",
                    category = "msg",
                    flags = 0,
                    visibility = 1,
                    priority = 0,
                    whenMs = 1_764_383_999_000L,
                    number = 0,
                    tickerText = null,
                    color = 0,
                    group = null,
                    sortKey = null,
                    isGroupSummary = false,
                    actions = emptyList(),
                    extras = mapOf("android.title" to "Contenido oculto"),
                    publicVersion = null,
                ),
            ),
        )

        val map = NotificationRecordSerializer.toMap(record)
        assertEquals("POSTED", map["evento"])
        assertEquals("com.bcp.innovacxion.yapeapp", map["package_name"])
        assertEquals("Yape", map["app_name"])
        assertEquals("UserHandle{0}", map["user_id"])
        assertNull(map["tag"])
        assertEquals(true, map["pantalla_bloqueada"])
        assertEquals(false, map["pantalla_encendida"])
        assertTrue((map["capturado_en_iso"] as String).endsWith("-05:00"))
        assertTrue((map["post_time_iso"] as String).endsWith("-05:00"))

        @Suppress("UNCHECKED_CAST")
        val notifMap = map["notification"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val extrasMap = notifMap["extras"] as Map<String, Any?>
        assertEquals("Yape!", extrasMap["android.title"])
        assertEquals(listOf("Linea 1", "Linea 2"), extrasMap["android.textLines"])
        assertNull(extrasMap["android.subText"])
        assertTrue(extrasMap.containsKey("android.subText"))
        assertEquals(nonTextual, extrasMap["android.largeIcon"])

        @Suppress("UNCHECKED_CAST")
        val pubMap = notifMap["public_version"] as Map<String, Any?>
        assertNotNull(pubMap)
        @Suppress("UNCHECKED_CAST")
        val pubExtras = pubMap["extras"] as Map<String, Any?>
        assertEquals("Contenido oculto", pubExtras["android.title"])

        val encoded = NotificationRecordSerializer.serialize(record, PureKotlinTestJsonEncoder)
        assertTrue(encoded.contains("\"android.title\":\"Yape!\""))
        assertTrue(encoded.contains("\"user_id\":\"UserHandle{0}\""))
        assertTrue(encoded.contains("\"public_version\":{\"channel_id\":\"pagos\""))
    }

    @Test
    fun serialize_withoutPublicVersion_setsPublicVersionToNull() {
        val record = CapturedNotification(
            evento = CaptureEvent.ACTIVA_AL_CONECTAR,
            capturadoEnMs = 1_764_384_000_000L,
            postTimeMs = 1_764_384_000_000L,
            packageName = "com.android.shell",
            appName = null,
            opPkg = null,
            key = "k1",
            id = 42,
            tag = "t1",
            groupKey = null,
            overrideGroupKey = null,
            isOngoing = false,
            isClearable = true,
            isGroup = false,
            userId = "UserHandle{0}",
            pantallaBloqueada = false,
            pantallaEncendida = true,
            notification = NotificationDetails(
                channelId = "default",
                category = null,
                flags = 0,
                visibility = 0,
                priority = 0,
                whenMs = 0L,
                number = 0,
                tickerText = null,
                color = 0,
                group = null,
                sortKey = null,
                isGroupSummary = false,
                actions = emptyList(),
                extras = emptyMap(),
                publicVersion = null,
            ),
        )

        val map = NotificationRecordSerializer.toMap(record)
        @Suppress("UNCHECKED_CAST")
        val notifMap = map["notification"] as Map<String, Any?>
        assertTrue(notifMap.containsKey("public_version"))
        assertNull(notifMap["public_version"])

        val encoded = NotificationRecordSerializer.serialize(record, PureKotlinTestJsonEncoder)
        assertTrue(encoded.contains("\"public_version\":null"))
    }

    @Test
    fun convertExtraValue_preservesFullLongTextsAndHandlesThrowingValues() {
        val longLine1 = "L1-" + "a".repeat(1600)
        val longLine2 = "L2-" + "b".repeat(1600)
        val longBigText = "BIG-" + "c".repeat(2000)
        val longTitleBig = "TB-" + "d".repeat(1200)
        val longSubText = "SUB-" + "e".repeat(1200)
        val longSummary = "SUM-" + "f".repeat(1200)
        val longInfo = "INF-" + "g".repeat(1200)
        val longConv = "CONV-" + "h".repeat(1200)
        val longTicker = "TICK-" + "i".repeat(1200)

        assertEquals(longBigText, NotificationExtractor.convertExtraValue(StringBuilder(longBigText)))
        assertEquals(longTitleBig, NotificationExtractor.convertExtraValue(longTitleBig))
        assertEquals(longSubText, NotificationExtractor.convertExtraValue(longSubText))
        assertEquals(longSummary, NotificationExtractor.convertExtraValue(longSummary))
        assertEquals(longInfo, NotificationExtractor.convertExtraValue(longInfo))
        assertEquals(longConv, NotificationExtractor.convertExtraValue(longConv))
        assertEquals(longTicker, NotificationExtractor.convertExtraValue(longTicker))
        assertEquals(
            listOf(longLine1, longLine2),
            NotificationExtractor.convertExtraValue(arrayOf<CharSequence>(longLine1, longLine2)),
        )

        val throwingObjResult = NotificationExtractor.convertExtraValue(ThrowingCustomObject()) as String
        assertTrue(throwingObjResult.contains(ThrowingCustomObject::class.java.name))

        val throwingSeqResult = NotificationExtractor.convertExtraValue(ThrowingCharSequence()) as String
        assertTrue(throwingSeqResult.contains(ThrowingCharSequence::class.java.name))

        val nestedList = listOf(listOf(listOf(listOf(listOf(listOf(listOf("profundo")))))))
        val boundedResult = NotificationExtractor.convertExtraValue(nestedList)
        assertNotNull(boundedResult)
    }

    @Test
    fun logStore_rotatesByRecordCount_discardingOldest() {
        val file = File(tempFolder.root, "notificaciones.jsonl")
        val store = NotificationLogStore(file = file, maxRecords = 5, maxBytes = 1024 * 1024)

        for (i in 1..8) {
            store.appendSync("{\"seq\":$i}")
        }

        val lines = store.readLinesOldestFirst()
        assertEquals(5, lines.size)
        assertEquals(
            listOf("{\"seq\":4}", "{\"seq\":5}", "{\"seq\":6}", "{\"seq\":7}", "{\"seq\":8}"),
            lines,
        )
    }

    @Test
    fun logStore_rotatesByByteSize_discardingOldestAndKeepingAtLeastNewest() {
        val file = File(tempFolder.root, "size_rot.jsonl")
        // Cada linea tiene ~22 bytes + \n = 23 bytes; con maxBytes = 50 deben caber 2 lineas.
        val store = NotificationLogStore(file = file, maxRecords = 5000, maxBytes = 50)

        for (i in 1..5) {
            store.appendSync("{\"seq\":$i,\"pad\":\"123456\"}")
        }

        val lines = store.readLinesOldestFirst()
        assertEquals(2, lines.size)
        assertEquals("{\"seq\":4,\"pad\":\"123456\"}", lines[0])
        assertEquals("{\"seq\":5,\"pad\":\"123456\"}", lines[1])
        assertTrue(file.length() <= 50)

        // Si un solo registro excede maxBytes, igual conserva ese ultimo registro sin vaciar el archivo.
        store.appendSync("{\"seq\":6,\"pad\":\"${"z".repeat(80)}\"}")
        val afterLarge = store.readLinesOldestFirst()
        assertEquals(1, afterLarge.size)
        assertTrue(afterLarge[0].contains("\"seq\":6"))
    }

    @Test
    fun logStore_recoversFromIncompleteTrailingLineAndOrphanTempFile() {
        val file = File(tempFolder.root, "crash_recovery.jsonl")
        val orphanTmp = File(tempFolder.root, "crash_recovery.jsonl.tmp")
        orphanTmp.writeText("basura temporal", StandardCharsets.UTF_8)
        file.writeText("{\"seq\":1}\n{\"seq\":2,\"trun", StandardCharsets.UTF_8)

        val store = NotificationLogStore(file = file, maxRecords = 5000, maxBytes = 1024 * 1024)
        store.appendSync("{\"seq\":3}")

        assertFalse(orphanTmp.exists())
        val lines = store.readLinesOldestFirst()
        assertEquals(listOf("{\"seq\":1}", "{\"seq\":3}"), lines)
    }

    @Test
    fun logStore_appendAsync250Records_preservesAllInOrder() {
        val file = File(tempFolder.root, "burst_250.jsonl")
        val store = NotificationLogStore(file = file, maxRecords = 5000, maxBytes = 10 * 1024 * 1024)

        val latch = CountDownLatch(250)
        store.addChangeListener { latch.countDown() }

        for (i in 1..250) {
            store.appendAsync("{\"seq\":$i}")
        }

        assertTrue(latch.await(10, TimeUnit.SECONDS))
        val lines = store.readLinesOldestFirst()
        assertEquals(250, lines.size)
        assertEquals("{\"seq\":1}", lines.first())
        assertEquals("{\"seq\":250}", lines.last())
    }

    @Test
    fun logStore_readRecentSummariesPage_capsAt500WhileReturningTotalCount() {
        val file = File(tempFolder.root, "page_5000.jsonl")
        val store = NotificationLogStore(file = file, maxRecords = 5000, maxBytes = 20 * 1024 * 1024)

        val content = buildString {
            for (i in 1..5000) {
                append("{\"seq\":").append(i).append("}\n")
            }
        }
        file.writeText(content, StandardCharsets.UTF_8)

        val page = store.readRecentSummariesPage(limit = 500)
        assertEquals(5000, page.totalCount)
        assertEquals(500, page.summariesNewestFirst.size)
        assertEquals("{\"seq\":5000}", page.summariesNewestFirst.first().rawJsonLine)
        assertEquals("{\"seq\":4501}", page.summariesNewestFirst.last().rawJsonLine)

        val exported = ByteArrayOutputStream()
        store.exportTo(exported)
        val exportedLines = exported.toString(StandardCharsets.UTF_8.name())
            .lines()
            .filter { it.isNotBlank() }
        assertEquals(5000, exportedLines.size)
        assertEquals("{\"seq\":1}", exportedLines.first())
        assertEquals("{\"seq\":5000}", exportedLines.last())
    }

    @Test
    fun logStore_sharePayload_truncatesAboveLimitKeepingNewest() {
        val file = File(tempFolder.root, "share.jsonl")
        val store = NotificationLogStore(file = file, maxRecords = 5000, maxBytes = 1024 * 1024)

        for (i in 1..5) {
            store.appendSync("{\"seq\":$i,\"pad\":\"${"a".repeat(20)}\"}")
        }

        val full = store.buildSharePayload(maxShareBytes = 10_000)
        assertFalse(full.truncated)
        assertEquals(5, full.includedCount)

        val partial = store.buildSharePayload(maxShareBytes = 80)
        assertTrue(partial.truncated)
        assertEquals(2, partial.includedCount)
        assertEquals(5, partial.totalCount)
        assertTrue(partial.text.contains("\"seq\":4"))
        assertTrue(partial.text.contains("\"seq\":5"))
        assertFalse(partial.text.contains("\"seq\":3"))

        val singleTooLarge = store.buildSharePayload(maxShareBytes = 10)
        assertTrue(singleTooLarge.truncated)
        assertEquals(0, singleTooLarge.includedCount)
        assertEquals(5, singleTooLarge.totalCount)
        assertEquals("", singleTooLarge.text)
    }

    @Test
    fun serialize_withReconocimiento_includesAllReconocimientoFields() {
        val reconocimiento = InspectorReconocimiento.reconocer(
            packageName = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Marta Rio* te envió un pago por S/ 1.5. El cód. de seguridad es: 264",
            textoLargo = null,
            esResumenDeGrupo = false,
            versionInspector = "0.2.0",
            permitirShell = false,
        )
        assertEquals(CategoriaInspector.RECONOCIDA, reconocimiento.categoria)
        assertEquals("YAPE_PAGO_CON_CODIGO_V1", reconocimiento.esquemaId)
        assertEquals("Marta Rio*", reconocimiento.remitente)
        assertEquals("1.50", reconocimiento.monto)
        assertEquals("264", reconocimiento.codigoSeguridad)
        assertEquals("0.2.0", reconocimiento.version)

        val record = CapturedNotification(
            evento = CaptureEvent.POSTED,
            capturadoEnMs = 1_764_384_000_000L,
            postTimeMs = 1_764_384_000_000L,
            packageName = CatalogoEsquemas.PAQUETE_YAPE,
            appName = "Yape",
            opPkg = CatalogoEsquemas.PAQUETE_YAPE,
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
            notification = null,
            reconocimiento = reconocimiento,
        )

        val map = NotificationRecordSerializer.toMap(record)
        @Suppress("UNCHECKED_CAST")
        val recMap = map["reconocimiento"] as Map<String, Any?>
        assertEquals("RECONOCIDA", recMap["categoria"])
        assertEquals("YAPE_PAGO_CON_CODIGO_V1", recMap["esquema_id"])
        assertEquals("Marta Rio*", recMap["remitente"])
        assertEquals("1.50", recMap["monto"])
        assertEquals("264", recMap["codigo_seguridad"])
        assertEquals("0.2.0", recMap["version"])

        val encoded = NotificationRecordSerializer.serialize(record, PureKotlinTestJsonEncoder)
        assertTrue(encoded.contains("\"reconocimiento\":{"))
        assertTrue(encoded.contains("\"categoria\":\"RECONOCIDA\""))
        assertTrue(encoded.contains("\"esquema_id\":\"YAPE_PAGO_CON_CODIGO_V1\""))
        assertTrue(encoded.contains("\"version\":\"0.2.0\""))
    }

    @Test
    fun reconocer_shellPackage_onlyTreatedAsYapeWhenDebugAllowed() {
        val enDebug = InspectorReconocimiento.reconocer(
            packageName = InspectorReconocimiento.PAQUETE_SHELL,
            titulo = "Confirmación de Pago",
            texto = "Marta Rio* te envió un pago por S/ 1.5. El cód. de seguridad es: 264",
            textoLargo = null,
            esResumenDeGrupo = false,
            versionInspector = "0.2.0",
            permitirShell = true,
        )
        assertEquals(CategoriaInspector.RECONOCIDA, enDebug.categoria)
        assertEquals("YAPE_PAGO_CON_CODIGO_V1", enDebug.esquemaId)

        val enRelease = InspectorReconocimiento.reconocer(
            packageName = InspectorReconocimiento.PAQUETE_SHELL,
            titulo = "Confirmación de Pago",
            texto = "Marta Rio* te envió un pago por S/ 1.5. El cód. de seguridad es: 264",
            textoLargo = null,
            esResumenDeGrupo = false,
            versionInspector = "0.2.0",
            permitirShell = false,
        )
        assertEquals(CategoriaInspector.OTRO_PAQUETE, enRelease.categoria)
        assertNull(enRelease.esquemaId)
    }

    @Test
    fun reconocer_exceptionInEvaluator_returnsErrorReconocimientoWithBoundedMessage() {
        val longMsg = "fallo\ninesperado " + "x".repeat(500)
        val rec = InspectorReconocimiento.reconocer(
            packageName = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Marta Rio* te envió un pago por S/ 1.5.",
            textoLargo = null,
            esResumenDeGrupo = false,
            versionInspector = "0.2.0",
            permitirShell = false,
            evaluador = { _, _, _, _, _ -> throw IllegalStateException(longMsg) },
        )

        assertEquals(CategoriaInspector.ERROR_RECONOCIMIENTO, rec.categoria)
        assertNull(rec.esquemaId)
        assertEquals("0.2.0", rec.version)
        val errMsg = rec.error
        assertNotNull(errMsg)
        assertTrue(errMsg!!.startsWith("IllegalStateException: fallo inesperado"))
        assertTrue(errMsg.length <= InspectorReconocimiento.MAX_ERROR_LENGTH)
        assertFalse(errMsg.contains('\n'))

        val record = CapturedNotification(
            evento = CaptureEvent.POSTED,
            capturadoEnMs = 1_764_384_000_000L,
            postTimeMs = 1_764_384_000_000L,
            packageName = CatalogoEsquemas.PAQUETE_YAPE,
            appName = "Yape",
            opPkg = CatalogoEsquemas.PAQUETE_YAPE,
            key = "0|yape|err",
            id = 99,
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
        val encoded = NotificationRecordSerializer.serialize(record, PureKotlinTestJsonEncoder)
        assertTrue(encoded.contains("\"categoria\":\"ERROR_RECONOCIMIENTO\""))
        assertTrue(encoded.contains("\"error\":"))
    }

    @Test
    fun presentarFila_mapsAllCategoriesToAccessibleLabelsDetailsColorsAndContrast() {
        val reconocida = InspectorReconocimiento.presentarFila(
            reconocimiento = RegistroReconocimiento(
                categoria = CategoriaInspector.RECONOCIDA,
                esquemaId = "YAPE_PAGO_CON_CODIGO_V1",
                remitente = "Marta Rio*",
                monto = "1.50",
                codigoSeguridad = "264",
                version = "0.2.0",
            ),
            title = "Confirmación de Pago",
            textoVisible = "Marta Rio* te envió un pago por S/ 1.5.",
            evento = "POSTED",
            appDisplay = "Yape (com.bcp.innovacxion.yapeapp)",
            tiempoDisplay = "10:00:00",
        )
        assertEquals("YAPE · RECONOCIDA · YAPE_PAGO_CON_CODIGO_V1", reconocida.etiqueta)
        assertEquals("Marta Rio* · S/ 1.50", reconocida.detalle)
        assertEquals(0xFFE8F5E9.toInt(), reconocida.fondoColor)
        assertTrue(wcagContrastRatio(reconocida.etiquetaColor, reconocida.fondoColor) >= 4.5)
        assertTrue(wcagContrastRatio(0xFF212121.toInt(), reconocida.fondoColor) >= 4.5)
        assertTrue(wcagContrastRatio(0xFF444444.toInt(), reconocida.fondoColor) >= 4.5)
        assertTrue(reconocida.contentDescription.contains("YAPE · RECONOCIDA · YAPE_PAGO_CON_CODIGO_V1"))
        assertTrue(reconocida.contentDescription.contains("Marta Rio* · S/ 1.50"))

        val removedReconocida = InspectorReconocimiento.presentarFila(
            reconocimiento = RegistroReconocimiento(
                categoria = CategoriaInspector.RECONOCIDA,
                esquemaId = "YAPE_PAGO_CON_CODIGO_V1",
                remitente = "Marta Rio*",
                monto = "1.50",
                codigoSeguridad = "264",
                version = "0.2.0",
            ),
            title = "Confirmación de Pago",
            textoVisible = "Marta Rio* te envió un pago por S/ 1.5.",
            evento = "REMOVED",
            appDisplay = "Yape (com.bcp.innovacxion.yapeapp)",
            tiempoDisplay = "10:00:05",
        )
        assertEquals("YAPE · RECONOCIDA · YAPE_PAGO_CON_CODIGO_V1 (eliminada)", removedReconocida.etiqueta)
        assertEquals(0xFFECEFF1.toInt(), removedReconocida.fondoColor)
        assertTrue(wcagContrastRatio(removedReconocida.etiquetaColor, removedReconocida.fondoColor) >= 4.5)
        assertTrue(removedReconocida.contentDescription.contains("REMOVED"))

        val sinEsquema = InspectorReconocimiento.presentarFila(
            reconocimiento = RegistroReconocimiento(
                categoria = CategoriaInspector.PAQUETE_SIN_ESQUEMA,
                version = "0.2.0",
            ),
            title = "Yape",
            textoVisible = "Marta Rio* te yapeó S/ 5 desde otra billetera",
            evento = "POSTED",
        )
        assertEquals("YAPE · SIN ESQUEMA", sinEsquema.etiqueta)
        assertEquals("Marta Rio* te yapeó S/ 5 desde otra billetera", sinEsquema.detalle)
        assertEquals(0xFFFFF3CD.toInt(), sinEsquema.fondoColor)
        assertTrue(wcagContrastRatio(sinEsquema.etiquetaColor, sinEsquema.fondoColor) >= 4.5)
        assertTrue(wcagContrastRatio(0xFF212121.toInt(), sinEsquema.fondoColor) >= 4.5)
        assertTrue(wcagContrastRatio(0xFF444444.toInt(), sinEsquema.fondoColor) >= 4.5)

        val resumen = InspectorReconocimiento.presentarFila(
            reconocimiento = RegistroReconocimiento(
                categoria = CategoriaInspector.RESUMEN_DE_GRUPO,
                version = "0.2.0",
            ),
            title = null,
            textoVisible = null,
        )
        assertEquals("YAPE · IGNORADA (resumen de grupo o vacía)", resumen.etiqueta)
        assertEquals(0xFFECEFF1.toInt(), resumen.fondoColor)
        assertTrue(wcagContrastRatio(resumen.etiquetaColor, resumen.fondoColor) >= 4.5)
        assertTrue(wcagContrastRatio(0xFF212121.toInt(), resumen.fondoColor) >= 4.5)
        assertTrue(wcagContrastRatio(0xFF444444.toInt(), resumen.fondoColor) >= 4.5)

        val vacia = InspectorReconocimiento.presentarFila(
            reconocimiento = RegistroReconocimiento(
                categoria = CategoriaInspector.VACIA,
                version = "0.2.0",
            ),
            title = null,
            textoVisible = null,
        )
        assertEquals("YAPE · IGNORADA (resumen de grupo o vacía)", vacia.etiqueta)
        assertEquals(0xFFECEFF1.toInt(), vacia.fondoColor)

        val errorRec = InspectorReconocimiento.presentarFila(
            reconocimiento = RegistroReconocimiento(
                categoria = CategoriaInspector.ERROR_RECONOCIMIENTO,
                version = "0.2.0",
                error = "IllegalStateException: fallo",
            ),
            title = "Confirmación de Pago",
            textoVisible = null,
            evento = "POSTED",
        )
        assertEquals("ERROR DE RECONOCIMIENTO", errorRec.etiqueta)
        assertEquals("IllegalStateException: fallo", errorRec.detalle)
        assertEquals(0xFFFFF3CD.toInt(), errorRec.fondoColor)
        assertTrue(wcagContrastRatio(errorRec.etiquetaColor, errorRec.fondoColor) >= 4.5)

        val otro = InspectorReconocimiento.presentarFila(
            reconocimiento = RegistroReconocimiento(
                categoria = CategoriaInspector.OTRO_PAQUETE,
                version = "0.2.0",
            ),
            title = "Mensaje de WhatsApp",
            textoVisible = "Hola",
            evento = "POSTED",
            appDisplay = "WhatsApp (com.whatsapp)",
        )
        assertNull(otro.etiqueta)
        assertEquals("Mensaje de WhatsApp", otro.detalle)
        assertEquals(0x00000000, otro.fondoColor)
        assertTrue(otro.contentDescription.contains("WhatsApp"))
        assertTrue(otro.contentDescription.contains("Mensaje de WhatsApp"))
    }

    @Test
    fun cumpleFiltro_filtersCorrectlyByCategory() {
        assertTrue(InspectorReconocimiento.cumpleFiltro(CategoriaInspector.OTRO_PAQUETE, FiltroLista.TODAS))
        assertFalse(InspectorReconocimiento.cumpleFiltro(CategoriaInspector.OTRO_PAQUETE, FiltroLista.SOLO_YAPE))
        assertTrue(InspectorReconocimiento.cumpleFiltro(CategoriaInspector.RECONOCIDA, FiltroLista.SOLO_YAPE))
        assertTrue(InspectorReconocimiento.cumpleFiltro(CategoriaInspector.PAQUETE_SIN_ESQUEMA, FiltroLista.SOLO_YAPE))
        assertTrue(InspectorReconocimiento.cumpleFiltro(CategoriaInspector.RESUMEN_DE_GRUPO, FiltroLista.SOLO_YAPE))
        assertTrue(InspectorReconocimiento.cumpleFiltro(CategoriaInspector.VACIA, FiltroLista.SOLO_YAPE))
        assertTrue(
            InspectorReconocimiento.cumpleFiltro(
                CategoriaInspector.ERROR_RECONOCIMIENTO,
                FiltroLista.SOLO_YAPE,
                packageName = CatalogoEsquemas.PAQUETE_YAPE,
            )
        )
        assertFalse(
            InspectorReconocimiento.cumpleFiltro(
                CategoriaInspector.ERROR_RECONOCIMIENTO,
                FiltroLista.SOLO_YAPE,
                packageName = "com.whatsapp",
            )
        )
        assertFalse(InspectorReconocimiento.cumpleFiltro(CategoriaInspector.RECONOCIDA, FiltroLista.SOLO_SIN_ESQUEMA))
        assertFalse(InspectorReconocimiento.cumpleFiltro(CategoriaInspector.NO_ES_PAGO, FiltroLista.SOLO_SIN_ESQUEMA))
        assertTrue(InspectorReconocimiento.cumpleFiltro(CategoriaInspector.NO_ES_PAGO, FiltroLista.SOLO_YAPE))
        assertTrue(InspectorReconocimiento.cumpleFiltro(CategoriaInspector.PAQUETE_SIN_ESQUEMA, FiltroLista.SOLO_SIN_ESQUEMA))
    }

    @Test
    fun presentarFila_noEsPago_usaGrisYEtiquetaPromocion() {
        val noEsPago = InspectorReconocimiento.presentarFila(
            reconocimiento = RegistroReconocimiento(
                categoria = CategoriaInspector.NO_ES_PAGO,
                version = "0.3.0",
            ),
            title = "Tu Claro se yapea",
            textoVisible = "Gana hasta S/ 3,000 con la ruleta",
        )
        assertEquals("YAPE · NO ES PAGO (promoción)", noEsPago.etiqueta)
        assertEquals("Tu Claro se yapea", noEsPago.detalle)
        assertEquals(0xFFECEFF1.toInt(), noEsPago.fondoColor)
        assertEquals(0xFF495057.toInt(), noEsPago.etiquetaColor)
        assertTrue(wcagContrastRatio(noEsPago.etiquetaColor, noEsPago.fondoColor) >= 4.5)
    }

    private fun wcagContrastRatio(fgColor: Int, bgColor: Int): Double {
        fun channel(c: Int): Double {
            val s = (c and 0xFF) / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        fun luminance(color: Int): Double {
            val r = channel(color shr 16)
            val g = channel(color shr 8)
            val b = channel(color)
            return 0.2126 * r + 0.7152 * g + 0.0722 * b
        }
        val l1 = luminance(fgColor)
        val l2 = luminance(bgColor)
        return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    }

    private object PureKotlinTestJsonEncoder : JsonEncoder {
        override fun encodeLine(data: Map<String, Any?>): String = encodeMap(data)

        private fun encodeValue(value: Any?): String = when (value) {
            null -> "null"
            is String -> "\"${escape(value)}\""
            is Boolean, is Number -> value.toString()
            is Map<*, *> -> encodeMap(value)
            is Iterable<*> -> value.joinToString(prefix = "[", postfix = "]", separator = ",") {
                encodeValue(it)
            }
            is Array<*> -> value.joinToString(prefix = "[", postfix = "]", separator = ",") {
                encodeValue(it)
            }
            else -> "\"${escape(value.toString())}\""
        }

        private fun encodeMap(map: Map<*, *>): String {
            return map.entries.joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
                "\"${escape(k.toString())}\":${encodeValue(v)}"
            }
        }

        private fun escape(s: String): String = buildString {
            for (ch in s) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(ch)
                }
            }
        }
    }
}
