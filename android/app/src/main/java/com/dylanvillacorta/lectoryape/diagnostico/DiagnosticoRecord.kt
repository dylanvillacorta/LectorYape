package com.dylanvillacorta.lectoryape.diagnostico

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class CaptureEvent {
    POSTED,
    REMOVED,
    ACTIVA_AL_CONECTAR,
}

data class NotificationDetails(
    val channelId: String?,
    val category: String?,
    val flags: Int?,
    val visibility: Int?,
    val priority: Int?,
    val whenMs: Long?,
    val number: Int?,
    val tickerText: String?,
    val color: Int?,
    val group: String?,
    val sortKey: String?,
    val isGroupSummary: Boolean?,
    val actions: List<String?>,
    val extras: Map<String, Any?>,
    val publicVersion: NotificationDetails? = null,
)

data class CapturedNotification(
    val evento: CaptureEvent,
    val capturadoEnMs: Long,
    val postTimeMs: Long,
    val packageName: String?,
    val appName: String?,
    val opPkg: String?,
    val key: String?,
    val id: Int?,
    val tag: String?,
    val groupKey: String?,
    val overrideGroupKey: String?,
    val isOngoing: Boolean?,
    val isClearable: Boolean?,
    val isGroup: Boolean?,
    val userId: String?,
    val pantallaBloqueada: Boolean?,
    val pantallaEncendida: Boolean?,
    val notification: NotificationDetails?,
    val reconocimiento: RegistroReconocimiento? = null,
)

interface JsonEncoder {
    fun encodeLine(data: Map<String, Any?>): String
}

object OrgJsonEncoder : JsonEncoder {
    override fun encodeLine(data: Map<String, Any?>): String {
        return toJsonObject(data).toString()
    }

    private fun toJsonObject(map: Map<*, *>): JSONObject {
        val obj = JSONObject()
        for ((k, v) in map) {
            val key = k?.toString() ?: continue
            obj.put(key, toJsonValue(v))
        }
        return obj
    }

    private fun toJsonArray(list: Iterable<*>): JSONArray {
        val arr = JSONArray()
        for (item in list) {
            arr.put(toJsonValue(item))
        }
        return arr
    }

    private fun toJsonValue(value: Any?): Any {
        return when (value) {
            null -> JSONObject.NULL
            is Map<*, *> -> toJsonObject(value)
            is Iterable<*> -> toJsonArray(value)
            is Array<*> -> toJsonArray(value.asList())
            is Boolean, is Int, is Long, is String -> value
            is Byte -> value.toInt()
            is Short -> value.toInt()
            is Float -> if (value.isFinite()) value.toDouble() else value.toString()
            is Double -> if (value.isFinite()) value else value.toString()
            is Number -> {
                val d = value.toDouble()
                if (d.isFinite()) d else value.toString()
            }
            else -> value.toString()
        }
    }
}

object NotificationRecordSerializer {
    private val LIMA_ZONE: ZoneId = ZoneId.of("America/Lima")
    private val ISO_FORMATTER: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    fun formatLimaIso(epochMs: Long): String {
        return Instant.ofEpochMilli(epochMs)
            .atZone(LIMA_ZONE)
            .format(ISO_FORMATTER)
    }

    fun toMap(record: CapturedNotification): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        map["evento"] = record.evento.name
        map["capturado_en_ms"] = record.capturadoEnMs
        map["capturado_en_iso"] = formatLimaIso(record.capturadoEnMs)
        map["post_time_ms"] = record.postTimeMs
        map["post_time_iso"] = formatLimaIso(record.postTimeMs)
        map["package_name"] = record.packageName
        map["app_name"] = record.appName
        map["op_pkg"] = record.opPkg
        map["key"] = record.key
        map["id"] = record.id
        map["tag"] = record.tag
        map["group_key"] = record.groupKey
        map["override_group_key"] = record.overrideGroupKey
        map["is_ongoing"] = record.isOngoing
        map["is_clearable"] = record.isClearable
        map["is_group"] = record.isGroup
        map["user_id"] = record.userId
        map["pantalla_bloqueada"] = record.pantallaBloqueada
        map["pantalla_encendida"] = record.pantallaEncendida
        map["notification"] = record.notification?.let { detailsToMap(it, includePublicVersion = true) }
        record.reconocimiento?.let { rec ->
            map["reconocimiento"] = reconocimientoToMap(rec)
        }
        return map
    }

    private fun reconocimientoToMap(rec: RegistroReconocimiento): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        map["categoria"] = rec.categoria.name
        map["esquema_id"] = rec.esquemaId
        map["remitente"] = rec.remitente
        map["monto"] = rec.monto
        map["codigo_seguridad"] = rec.codigoSeguridad
        map["version"] = rec.version
        if (rec.error != null) {
            map["error"] = rec.error
        }
        return map
    }

    private fun detailsToMap(
        details: NotificationDetails,
        includePublicVersion: Boolean,
    ): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        map["channel_id"] = details.channelId
        map["category"] = details.category
        map["flags"] = details.flags
        map["visibility"] = details.visibility
        map["priority"] = details.priority
        map["when_ms"] = details.whenMs
        map["number"] = details.number
        map["ticker_text"] = details.tickerText
        map["color"] = details.color
        map["group"] = details.group
        map["sort_key"] = details.sortKey
        map["is_group_summary"] = details.isGroupSummary
        map["actions"] = details.actions
        map["extras"] = details.extras
        if (includePublicVersion) {
            map["public_version"] = details.publicVersion?.let {
                detailsToMap(it, includePublicVersion = false)
            }
        }
        return map
    }

    fun serialize(record: CapturedNotification, encoder: JsonEncoder = OrgJsonEncoder): String {
        return encoder.encodeLine(toMap(record))
    }
}
