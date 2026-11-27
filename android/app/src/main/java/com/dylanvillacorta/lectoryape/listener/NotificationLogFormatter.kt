package com.dylanvillacorta.lectoryape.listener

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.IdentityHashMap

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
    const val MAX_LOG_LINE_LENGTH = 3500
    private const val MAX_EXTRA_DEPTH = 5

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
        val raw = try {
            value.toString()
        } catch (ex: Exception) {
            return "<error al leer ${safeClassName(value)}: ${ex.javaClass.simpleName}>"
        }
        return raw
            .replace("\r", "\\r")
            .replace("\n", "\\n")
    }

    fun formatExtraValue(value: Any?): Pair<String, String> {
        val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        return formatExtraValueInternal(value, depth = 0, visited = visited)
    }

    private fun formatExtraValueInternal(
        value: Any?,
        depth: Int,
        visited: MutableSet<Any>
    ): Pair<String, String> {
        if (value == null) return "null" to "<null>"
        if (value is CharSequence) {
            return safeClassName(value) to formatCharSequence(value)
        }
        if (depth >= MAX_EXTRA_DEPTH) {
            return safeClassName(value) to "<profundidad maxima>"
        }
        return try {
            when (value) {
                is Array<*> -> {
                    if (!visited.add(value)) return "Array" to "<referencia circular>"
                    try {
                        val componentName = value.javaClass.componentType?.simpleName
                            ?.takeIf { it.isNotBlank() } ?: "Any"
                        val formatted = value.joinToString(prefix = "[", postfix = "]", separator = ", ") {
                            formatExtraValueInternal(it, depth + 1, visited).second
                        }
                        "Array<$componentName>" to formatted
                    } finally {
                        visited.remove(value)
                    }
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
                    val typeName = safeClassName(value)
                    if (!visited.add(value)) return typeName to "<referencia circular>"
                    try {
                        val formatted = value.joinToString(prefix = "[", postfix = "]", separator = ", ") {
                            formatExtraValueInternal(it, depth + 1, visited).second
                        }
                        typeName to formatted
                    } finally {
                        visited.remove(value)
                    }
                }
                is Map<*, *> -> {
                    val typeName = safeClassName(value)
                    if (!visited.add(value)) return typeName to "<referencia circular>"
                    try {
                        val formatted = value.entries
                            .sortedBy { safeEntryKey(it.key) }
                            .joinToString(prefix = "{", postfix = "}", separator = ", ") { (k, v) ->
                                val (entryType, entryVal) = formatExtraValueInternal(v, depth + 1, visited)
                                "${safeEntryKey(k)} ($entryType)=$entryVal"
                            }
                        typeName to formatted
                    } finally {
                        visited.remove(value)
                    }
                }
                else -> safeClassName(value) to formatCharSequence(value.toString())
            }
        } catch (ex: Exception) {
            safeClassName(value) to "<error al leer extra: ${ex.javaClass.simpleName}>"
        }
    }

    private fun safeEntryKey(key: Any?): String {
        if (key == null) return "<null>"
        return try {
            formatCharSequence(key.toString())
        } catch (ex: Exception) {
            "<error clave: ${ex.javaClass.simpleName}>"
        }
    }

    private fun safeClassName(value: Any): String {
        val simple = value::class.java.simpleName
        return if (simple.isNotBlank()) simple else value::class.java.name
    }

    fun formatFullNotification(
        record: NotificationLogRecord,
        event: String = "POSTED",
        maxLineLength: Int = MAX_LOG_LINE_LENGTH
    ): List<String> {
        val rawLines = mutableListOf<String>()
        rawLines.add("=== NOTIF $event ===")
        rawLines.add("paquete=${record.packageName}")
        rawLines.add("key=${record.key}")
        rawLines.add("id=${record.id}")
        rawLines.add("tag=${record.tag ?: "<null>"}")
        rawLines.add("postTimeMs=${record.postTimeMs}")
        rawLines.add("postTimeLima=${formatPostTimeLimaIso(record.postTimeMs)}")
        rawLines.add("isOngoing=${record.isOngoing}")
        rawLines.add("flags=${record.flags}")
        rawLines.add("categoria=${record.category ?: "<null>"}")
        rawLines.add("isClearable=${record.isClearable}")
        rawLines.add("visibilidad=${record.visibility}")
        rawLines.add("titulo=${formatCharSequence(record.title)}")
        rawLines.add("texto=${formatCharSequence(record.text)}")
        rawLines.add("bigText=${formatCharSequence(record.bigText)}")
        rawLines.add("subText=${formatCharSequence(record.subText)}")
        rawLines.add(
            "textLines=${
                record.textLines?.joinToString(prefix = "[", postfix = "]", separator = ", ") {
                    formatCharSequence(it)
                } ?: "<null>"
            }"
        )
        rawLines.add("infoText=${formatCharSequence(record.infoText)}")
        rawLines.add("publicVersionPresente=${record.hasPublicVersion}")
        if (record.hasPublicVersion) {
            rawLines.add("publicTitulo=${formatCharSequence(record.publicTitle)}")
            rawLines.add("publicTexto=${formatCharSequence(record.publicText)}")
        }
        rawLines.add("extras (${record.extras.size}):")
        record.extras.toSortedMap().forEach { (extraKey, extraValue) ->
            val (typeName, formattedValue) = formatExtraValue(extraValue)
            rawLines.add("  extra[$extraKey] ($typeName) = $formattedValue")
        }
        rawLines.add("=== FIN NOTIF $event ===")
        return rawLines.flatMap { splitForLogcat(it, maxLineLength = maxLineLength) }
    }

    /**
     * Parte lineas largas para evitar el corte de Logcat (~4000 caracteres/bytes por entrada)
     * preservando pares surrogados UTF-16 y acotando tanto caracteres como bytes UTF-8.
     */
    fun splitForLogcat(
        line: String,
        maxLineLength: Int = MAX_LOG_LINE_LENGTH,
        maxUtf8Bytes: Int = maxLineLength
    ): List<String> {
        require(maxLineLength >= 20) { "maxLineLength debe ser al menos 20" }
        require(maxUtf8Bytes >= 20) { "maxUtf8Bytes debe ser al menos 20" }
        val totalBytes = utf8ByteLength(line)
        if (line.length <= maxLineLength && totalBytes <= maxUtf8Bytes) {
            return listOf(line)
        }

        var estimatedParts = maxOf(
            (line.length + maxLineLength - 1) / maxLineLength,
            (totalBytes + maxUtf8Bytes - 1) / maxUtf8Bytes,
            2
        )
        while (true) {
            val reservedPrefixLen = "[$estimatedParts/$estimatedParts] ".length
            val chunkMaxChars = (maxLineLength - reservedPrefixLen).coerceAtLeast(1)
            val chunkMaxBytes = (maxUtf8Bytes - reservedPrefixLen).coerceAtLeast(4)
            val chunks = sliceChunks(line, chunkMaxChars, chunkMaxBytes)
            if (chunks.size <= estimatedParts) {
                val total = chunks.size
                return chunks.mapIndexed { idx, chunk -> "[${idx + 1}/$total] $chunk" }
            }
            estimatedParts = chunks.size
        }
    }

    private fun sliceChunks(text: String, maxChars: Int, maxBytes: Int): List<String> {
        val chunks = mutableListOf<String>()
        var index = 0
        while (index < text.length) {
            val start = index
            var charsUsed = 0
            var bytesUsed = 0
            while (index < text.length) {
                val codePoint = text.codePointAt(index)
                val charCount = Character.charCount(codePoint)
                val cpBytes = utf8ByteCount(codePoint)
                if (charsUsed > 0 && (charsUsed + charCount > maxChars || bytesUsed + cpBytes > maxBytes)) {
                    break
                }
                charsUsed += charCount
                bytesUsed += cpBytes
                index += charCount
            }
            chunks.add(text.substring(start, index))
        }
        return chunks
    }

    private fun utf8ByteLength(text: String): Int {
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            bytes += utf8ByteCount(cp)
            i += Character.charCount(cp)
        }
        return bytes
    }

    private fun utf8ByteCount(codePoint: Int): Int {
        return when {
            codePoint <= 0x7F -> 1
            codePoint <= 0x7FF -> 2
            codePoint <= 0xFFFF -> 3
            else -> 4
        }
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
