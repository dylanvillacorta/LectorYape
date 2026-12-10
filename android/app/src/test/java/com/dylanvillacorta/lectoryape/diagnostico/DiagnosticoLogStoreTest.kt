package com.dylanvillacorta.lectoryape.diagnostico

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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class DiagnosticoLogStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeCustomObject(private val body: String) {
        override fun toString(): String = body
    }

    private class ThrowingCustomObject {
        override fun toString(): String = throw IllegalStateException("fallo al leer toString")
    }

    @Test
    fun serialize_preservesUtf8CharactersIncludingEnieAccentsAndHashSubstitution() {
        val extras = linkedMapOf<String, Any?>(
            "android.title" to "Confirmación de Pago",
            "android.text" to "Elena Ñaup* te envió un pago por S/ 15.50. El cód. de seguridad es: 206",
            "android.bigText" to "Yape! CARLOS MU#OZ NÚÑEZ te envió un pago por S/ 40.00",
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
            pantallaBloqueada = false,
            pantallaEncendida = true,
            notification = NotificationDetails(
                channelId = "pagos",
                category = "msg",
                flags = 16,
                visibility = 0,
                priority = 1,
                whenMs = 1_764_383_999_000L,
                number = 1,
                tickerText = "Confirmación de Pago",
                color = -16777216,
                group = null,
                sortKey = null,
                isGroupSummary = false,
                actions = emptyList(),
                extras = extras,
                publicVersion = null,
            ),
            reconocimiento = RegistroReconocimiento(
                categoria = CategoriaDiagnostico.RECONOCIDA,
                esquemaId = "YAPE_PAGO_OTRA_BILLETERA_V1",
                remitente = "CARLOS MU#OZ NÚÑEZ",
                monto = "40.00",
                version = "0.4.0",
            ),
        )

        val encoded = NotificationRecordSerializer.serialize(record, PureKotlinTestJsonEncoder)
        val file = File(tempFolder.root, "utf8_roundtrip.jsonl")
        val store = DiagnosticoLogStore(file = file)
        store.appendSync(encoded)

        val lines = store.readLinesOldestFirst()
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("Confirmación de Pago"))
        assertTrue(lines[0].contains("Elena Ñaup*"))
        assertTrue(lines[0].contains("CARLOS MU#OZ NÚÑEZ"))

        val exportOut = ByteArrayOutputStream()
        store.exportTo(exportOut)
        val exported = exportOut.toString(Charsets.UTF_8.name())
        assertTrue(exported.contains("Confirmación de Pago"))
        assertTrue(exported.contains("Elena Ñaup*"))
        assertTrue(exported.contains("CARLOS MU#OZ NÚÑEZ"))
    }

    @Test
    fun logStore_rotatesAt5MbCap_discardingOldestAndKeepingNewest() {
        val file = File(tempFolder.root, "diagnostico_5mb.jsonl")
        assertEquals(5L * 1024L * 1024L, DiagnosticoLogStore.DEFAULT_MAX_BYTES)
        val store = DiagnosticoLogStore(
            file = file,
            maxRecords = 100_000,
            maxBytes = DiagnosticoLogStore.DEFAULT_MAX_BYTES,
        )

        // Cada linea ~10 KB -> 550 lineas superan 5 MB (~5.5 MB).
        val pad = "x".repeat(10_000)
        for (i in 1..550) {
            store.appendSync("{\"seq\":$i,\"remitente\":\"Marta Ñaup*\",\"pad\":\"$pad\"}")
        }

        assertTrue(file.length() <= DiagnosticoLogStore.DEFAULT_MAX_BYTES)
        val lines = store.readLinesOldestFirst()
        assertTrue(lines.size in 450..530)
        assertFalse(lines.first().contains("\"seq\":1,"))
        assertTrue(lines.last().contains("\"seq\":550,"))
    }

    @Test
    fun logStore_rotatesByRecordCount_discardingOldest() {
        val file = File(tempFolder.root, "diagnostico.jsonl")
        val store = DiagnosticoLogStore(file = file, maxRecords = 5, maxBytes = 1024 * 1024)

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
    fun logStore_recoversFromIncompleteTrailingLineAndOrphanTempFile() {
        val file = File(tempFolder.root, "crash_recovery.jsonl")
        val orphanTmp = File(tempFolder.root, "crash_recovery.jsonl.tmp")
        orphanTmp.writeText("basura temporal", Charsets.UTF_8)
        file.writeText("{\"seq\":1}\n{\"seq\":2,\"trun", Charsets.UTF_8)

        val store = DiagnosticoLogStore(file = file, maxRecords = 5000, maxBytes = 1024 * 1024)
        store.appendSync("{\"seq\":3}")

        assertFalse(orphanTmp.exists())
        val lines = store.readLinesOldestFirst()
        assertEquals(listOf("{\"seq\":1}", "{\"seq\":3}"), lines)
    }

    @Test
    fun logStore_appendAsync250Records_preservesAllInOrder() {
        val file = File(tempFolder.root, "burst_250.jsonl")
        val store = DiagnosticoLogStore(file = file, maxRecords = 5000, maxBytes = 5 * 1024 * 1024)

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
    fun convertExtraValue_preservesFullLongTextsAndHandlesThrowingValues() {
        val longString = "x".repeat(650)
        val nonTextual = NotificationExtractor.convertExtraValue(FakeCustomObject(longString)) as String
        assertTrue(nonTextual.startsWith(FakeCustomObject::class.java.name + ": "))
        assertEquals(500, nonTextual.substringAfter(": ").length)

        val longBigText = "BIG-" + "c".repeat(2000)
        assertEquals(longBigText, NotificationExtractor.convertExtraValue(StringBuilder(longBigText)))

        val throwingObjResult = NotificationExtractor.convertExtraValue(ThrowingCustomObject()) as String
        assertTrue(throwingObjResult.contains(ThrowingCustomObject::class.java.name))
    }

    @Test
    fun diagnosticoReconocimiento_cumpleFiltro_filtraTodasReconocidasYSinEsquema() {
        assertTrue(DiagnosticoReconocimiento.cumpleFiltro(CategoriaDiagnostico.RECONOCIDA, FiltroLista.TODAS))
        assertTrue(DiagnosticoReconocimiento.cumpleFiltro(CategoriaDiagnostico.PAQUETE_SIN_ESQUEMA, FiltroLista.TODAS))
        assertTrue(DiagnosticoReconocimiento.cumpleFiltro(CategoriaDiagnostico.NO_ES_PAGO, FiltroLista.TODAS))

        assertTrue(DiagnosticoReconocimiento.cumpleFiltro(CategoriaDiagnostico.RECONOCIDA, FiltroLista.RECONOCIDAS))
        assertFalse(DiagnosticoReconocimiento.cumpleFiltro(CategoriaDiagnostico.PAQUETE_SIN_ESQUEMA, FiltroLista.RECONOCIDAS))
        assertFalse(DiagnosticoReconocimiento.cumpleFiltro(CategoriaDiagnostico.NO_ES_PAGO, FiltroLista.RECONOCIDAS))

        assertTrue(DiagnosticoReconocimiento.cumpleFiltro(CategoriaDiagnostico.PAQUETE_SIN_ESQUEMA, FiltroLista.SIN_ESQUEMA))
        assertFalse(DiagnosticoReconocimiento.cumpleFiltro(CategoriaDiagnostico.RECONOCIDA, FiltroLista.SIN_ESQUEMA))
        assertFalse(DiagnosticoReconocimiento.cumpleFiltro(CategoriaDiagnostico.NO_ES_PAGO, FiltroLista.SIN_ESQUEMA))
    }

    @Test
    fun diagnosticoReconocimiento_presentarFila_muestraEtiquetasYEstados() {
        val recOk = RegistroReconocimiento(
            categoria = CategoriaDiagnostico.RECONOCIDA,
            esquemaId = "YAPE_PAGO_CON_CODIGO_V1",
            remitente = "Elena Ñaup*",
            monto = "15.50",
        )
        val filaOk = DiagnosticoReconocimiento.presentarFila(recOk, "Confirmación de Pago", null)
        assertEquals("YAPE · RECONOCIDA · YAPE_PAGO_CON_CODIGO_V1", filaOk.etiqueta)
        assertEquals("Elena Ñaup* · S/ 15.50", filaOk.detalle)

        val filaRemoved = DiagnosticoReconocimiento.presentarFila(
            recOk,
            "Confirmación de Pago",
            null,
            evento = CaptureEvent.REMOVED.name,
        )
        assertEquals("YAPE · RECONOCIDA · YAPE_PAGO_CON_CODIGO_V1 (eliminada)", filaRemoved.etiqueta)

        val recSin = RegistroReconocimiento(categoria = CategoriaDiagnostico.PAQUETE_SIN_ESQUEMA)
        val filaSin = DiagnosticoReconocimiento.presentarFila(recSin, "Confirmación de Pago", "Texto no reconocido")
        assertEquals("YAPE · SIN ESQUEMA", filaSin.etiqueta)
        assertEquals("Texto no reconocido", filaSin.detalle)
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
        assertNotNull(map["capturado_en_iso"])
    }

    private object PureKotlinTestJsonEncoder : JsonEncoder {
        override fun encodeLine(data: Map<String, Any?>): String = encodeMap(data)

        private fun encodeMap(map: Map<*, *>): String {
            val sb = StringBuilder("{")
            var first = true
            for ((k, v) in map) {
                if (!first) sb.append(',')
                first = false
                sb.append(quote(k?.toString() ?: ""))
                sb.append(':')
                sb.append(encodeValue(v))
            }
            sb.append('}')
            return sb.toString()
        }

        private fun encodeList(items: Iterable<*>): String {
            val sb = StringBuilder("[")
            var first = true
            for (item in items) {
                if (!first) sb.append(',')
                first = false
                sb.append(encodeValue(item))
            }
            sb.append(']')
            return sb.toString()
        }

        private fun encodeValue(value: Any?): String = when (value) {
            null -> "null"
            is Boolean, is Int, is Long, is Double -> value.toString()
            is Float -> value.toString()
            is Map<*, *> -> encodeMap(value)
            is Iterable<*> -> encodeList(value)
            is Array<*> -> encodeList(value.asList())
            else -> quote(value.toString())
        }

        private fun quote(s: String): String {
            val sb = StringBuilder("\"")
            for (c in s) {
                when (c) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> sb.append(c)
                }
            }
            sb.append('"')
            return sb.toString()
        }
    }
}
