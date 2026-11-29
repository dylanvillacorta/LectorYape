package com.dylanvillacorta.lectoryape.inspector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class InspectorUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeCustomObject(private val body: String) {
        override fun toString(): String = body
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
            userId = 0,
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
            userId = 0,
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
