package com.dylanvillacorta.lectoryape.inspector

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
