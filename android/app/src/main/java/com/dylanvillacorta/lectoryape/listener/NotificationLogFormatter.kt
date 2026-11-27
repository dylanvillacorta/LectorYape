package com.dylanvillacorta.lectoryape.listener

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Politica de registro en Logcat segun el paquete de la notificacion.
 */
enum class LogPolicy {
    FULL,
    SUMMARY_ONLY,
    IGNORE
}

/**
 * Instantanea pura de una notificacion para formateo independiente del framework Android.
 */
data class NotificationLogRecord(
    val packageName: String,
    val key: String,
    val id: Int,
    val tag: String?,
    val postTimeMs: Long,
    val isOngoing: Boolean,
    val flags: Int,
    val category: String?,
    val isClearable: Boolean,
    val visibility: Int,
    val title: CharSequence?,
    val text: CharSequence?,
    val bigText: CharSequence?,
    val subText: CharSequence?,
    val textLines: List<CharSequence?>?,
    val infoText: CharSequence?,
    val hasPublicVersion: Boolean,
    val publicTitle: CharSequence?,
    val publicText: CharSequence?,
    val extras: Map<String, Any?>
)

/**
 * Formateador puro de logs para notificaciones de la Etapa 1.
 * No depende de clases de Android para poder probarse en JVM.
 */
object NotificationLogFormatter {

    const val LOG_TAG = "LectorYape"
    const val SHELL_PACKAGE_NAME = "com.android.shell"

    private val LIMA_ZONE: ZoneId = ZoneId.of("America/Lima")

    fun resolveLogPolicy(
        packageName: String?,
        yapePackageName: String,
        allowShell: Boolean,
        logOtherPackages: Boolean
    ): LogPolicy {
        if (packageName == yapePackageName) {
            return LogPolicy.FULL
        }
        if (allowShell && packageName == SHELL_PACKAGE_NAME) {
            return LogPolicy.FULL
        }
        return if (logOtherPackages) LogPolicy.SUMMARY_ONLY else LogPolicy.IGNORE
    }

    fun formatPostTimeLimaIso(postTimeMs: Long): String {
        return Instant.ofEpochMilli(postTimeMs)
            .atZone(LIMA_ZONE)
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
    }

    fun formatCharSequence(value: CharSequence?): String {
        if (value == null) return "<null>"
        return value.toString()
            .replace("\r", "\\r")
            .replace("\n", "\\n")
    }

    fun formatExtraValue(value: Any?): Pair<String, String> {
        return when (value) {
            null -> "null" to "<null>"
            is CharSequence -> value::class.java.simpleName to formatCharSequence(value)
            is Array<*> -> {
                val componentName = value.javaClass.componentType?.simpleName ?: "Any"
                val formatted = value.joinToString(prefix = "[", postfix = "]", separator = ", ") {
                    formatExtraValue(it).second
                }
                "Array<$componentName>" to formatted
            }
            is IntArray -> "IntArray" to value.joinToString(prefix = "[", postfix = "]", separator = ", ")
            is LongArray -> "LongArray" to value.joinToString(prefix = "[", postfix = "]", separator = ", ")
            is FloatArray -> "FloatArray" to value.joinToString(prefix = "[", postfix = "]", separator = ", ")
            is DoubleArray -> "DoubleArray" to value.joinToString(prefix = "[", postfix = "]", separator = ", ")
            is BooleanArray -> "BooleanArray" to value.joinToString(prefix = "[", postfix = "]", separator = ", ")
            is ByteArray -> {
                val hex = value.joinToString(prefix = "[", postfix = "]", separator = ", ") {
                    "%02x".format(it)
                }
                "ByteArray" to hex
            }
            is ShortArray -> "ShortArray" to value.joinToString(prefix = "[", postfix = "]", separator = ", ")
            is CharArray -> "CharArray" to value.joinToString(prefix = "[", postfix = "]", separator = ", ")
            is Collection<*> -> {
                val formatted = value.joinToString(prefix = "[", postfix = "]", separator = ", ") {
                    formatExtraValue(it).second
                }
                value::class.java.simpleName to formatted
            }
            else -> value::class.java.simpleName to formatCharSequence(value.toString())
        }
    }

    fun formatFullNotification(
        record: NotificationLogRecord,
        event: String = "POSTED"
    ): List<String> {
        val lines = mutableListOf<String>()
        lines.add("=== NOTIF $event ===")
        lines.add("paquete=${record.packageName}")
        lines.add("key=${record.key}")
        lines.add("id=${record.id}")
        lines.add("tag=${record.tag ?: "<null>"}")
        lines.add("postTimeMs=${record.postTimeMs}")
        lines.add("postTimeLima=${formatPostTimeLimaIso(record.postTimeMs)}")
        lines.add("isOngoing=${record.isOngoing}")
        lines.add("flags=${record.flags}")
        lines.add("categoria=${record.category ?: "<null>"}")
        lines.add("isClearable=${record.isClearable}")
        lines.add("visibilidad=${record.visibility}")
        lines.add("titulo=${formatCharSequence(record.title)}")
        lines.add("texto=${formatCharSequence(record.text)}")
        lines.add("bigText=${formatCharSequence(record.bigText)}")
        lines.add("subText=${formatCharSequence(record.subText)}")
        lines.add(
            "textLines=${
                record.textLines?.joinToString(prefix = "[", postfix = "]", separator = ", ") {
                    formatCharSequence(it)
                } ?: "<null>"
            }"
        )
        lines.add("infoText=${formatCharSequence(record.infoText)}")
        lines.add("publicVersionPresente=${record.hasPublicVersion}")
        if (record.hasPublicVersion) {
            lines.add("publicTitulo=${formatCharSequence(record.publicTitle)}")
            lines.add("publicTexto=${formatCharSequence(record.publicText)}")
        }
        lines.add("extras (${record.extras.size}):")
        record.extras.toSortedMap().forEach { (extraKey, extraValue) ->
            val (typeName, formattedValue) = formatExtraValue(extraValue)
            lines.add("  extra[$extraKey] ($typeName) = $formattedValue")
        }
        lines.add("=== FIN NOTIF $event ===")
        return lines
    }

    fun formatOtherPackageSummary(
        packageName: String?,
        postTimeMs: Long,
        event: String = "POSTED"
    ): String {
        val safePackage = packageName ?: "<null>"
        val limaIso = formatPostTimeLimaIso(postTimeMs)
        return "OTRO_PAQUETE $event paquete=$safePackage postTimeMs=$postTimeMs postTimeLima=$limaIso"
    }
}
