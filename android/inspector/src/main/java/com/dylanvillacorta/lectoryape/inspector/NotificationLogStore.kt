package com.dylanvillacorta.lectoryape.inspector

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

data class RecordSummary(
    val rawJsonLine: String,
    val evento: String,
    val capturadoEnIso: String,
    val packageName: String,
    val appName: String?,
    val title: String?,
)

data class SharePayload(
    val text: String,
    val truncated: Boolean,
    val includedCount: Int,
    val totalCount: Int,
)

class NotificationLogStore(
    private val file: File,
    private val maxRecords: Int = DEFAULT_MAX_RECORDS,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "inspector-jsonl-writer").apply { isDaemon = true }
    }
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun addChangeListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeChangeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        for (listener in listeners) {
            try {
                listener()
            } catch (_: Throwable) {
                // No propagar errores de observadores UI.
            }
        }
    }

    fun appendAsync(jsonLine: String) {
        executor.execute {
            appendSync(jsonLine)
            notifyListeners()
        }
    }

    fun clearAsync(onDone: (() -> Unit)? = null) {
        executor.execute {
            clearSync()
            notifyListeners()
            onDone?.invoke()
        }
    }

    @Synchronized
    fun appendSync(jsonLine: String) {
        val sanitizedLine = jsonLine.replace('\n', ' ').replace('\r', ' ')
        file.parentFile?.mkdirs()
        file.appendText(sanitizedLine + "\n", StandardCharsets.UTF_8)
        rotateIfNeeded()
    }

    @Synchronized
    fun clearSync() {
        if (file.exists()) {
            file.writeText("", StandardCharsets.UTF_8)
        }
    }

    @Synchronized
    fun readLinesOldestFirst(): List<String> {
        if (!file.exists()) return emptyList()
        return file.readLines(StandardCharsets.UTF_8).filter { it.isNotBlank() }
    }

    fun readRecentSummariesNewestFirst(): List<RecordSummary> {
        val lines = readLinesOldestFirst()
        val result = ArrayList<RecordSummary>(lines.size)
        for (i in lines.indices.reversed()) {
            val line = lines[i]
            result.add(parseSummary(line))
        }
        return result
    }

    fun readRawFileBytes(): ByteArray {
        synchronized(this) {
            return if (file.exists()) file.readBytes() else ByteArray(0)
        }
    }

    fun buildSharePayload(maxShareBytes: Int = DEFAULT_MAX_SHARE_BYTES): SharePayload {
        val lines = readLinesOldestFirst()
        if (lines.isEmpty()) {
            return SharePayload(text = "", truncated = false, includedCount = 0, totalCount = 0)
        }
        val selectedReversed = ArrayList<String>()
        var accumulatedBytes = 0
        for (i in lines.indices.reversed()) {
            val lineWithNewline = lines[i] + "\n"
            val lineBytes = lineWithNewline.toByteArray(StandardCharsets.UTF_8).size
            if (accumulatedBytes + lineBytes > maxShareBytes) {
                break
            }
            selectedReversed.add(lineWithNewline)
            accumulatedBytes += lineBytes
        }
        val truncated = selectedReversed.size < lines.size
        val text = buildString {
            for (i in selectedReversed.indices.reversed()) {
                append(selectedReversed[i])
            }
        }
        return SharePayload(
            text = text,
            truncated = truncated,
            includedCount = selectedReversed.size,
            totalCount = lines.size,
        )
    }

    private fun rotateIfNeeded() {
        if (!file.exists()) return
        val lines = file.readLines(StandardCharsets.UTF_8).filter { it.isNotBlank() }
        val needsCountTrim = lines.size > maxRecords
        val needsSizeTrim = file.length() > maxBytes
        if (!needsCountTrim && !needsSizeTrim) return

        var startIndex = if (lines.size > maxRecords) lines.size - maxRecords else 0
        var totalBytes = 0L
        val keptReversed = ArrayList<String>()
        for (i in lines.indices.reversed()) {
            if (i < startIndex) break
            val line = lines[i]
            val lineSize = (line.toByteArray(StandardCharsets.UTF_8).size + 1).toLong()
            if (totalBytes + lineSize > maxBytes && keptReversed.isNotEmpty()) {
                break
            }
            keptReversed.add(line)
            totalBytes += lineSize
        }

        val trimmed = keptReversed.asReversed()
        val tempFile = File(file.parentFile, "${file.name}.tmp")
        tempFile.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
            for (line in trimmed) {
                writer.write(line)
                writer.newLine()
            }
        }
        if (!tempFile.renameTo(file)) {
            file.writeText(tempFile.readText(StandardCharsets.UTF_8), StandardCharsets.UTF_8)
            tempFile.delete()
        }
    }

    private fun parseSummary(line: String): RecordSummary {
        return try {
            val obj = JSONObject(line)
            val evento = obj.optString("evento", "?")
            val capturadoEnIso = obj.optString("capturado_en_iso", "")
            val packageName = obj.optString("package_name", "(sin paquete)")
            val appName = obj.optString("app_name", "").takeIf { it.isNotBlank() && it != "null" }
            val notifObj = obj.optJSONObject("notification")
            val extrasObj = notifObj?.optJSONObject("extras")
            val title = extrasObj?.optString("android.title", "")
                ?.takeIf { it.isNotBlank() && it != "null" }
            RecordSummary(
                rawJsonLine = line,
                evento = evento,
                capturadoEnIso = capturadoEnIso,
                packageName = packageName,
                appName = appName,
                title = title,
            )
        } catch (_: Throwable) {
            RecordSummary(
                rawJsonLine = line,
                evento = "?",
                capturadoEnIso = "",
                packageName = "(linea invalida)",
                appName = null,
                title = null,
            )
        }
    }

    companion object {
        const val FILE_NAME = "notificaciones.jsonl"
        const val DEFAULT_MAX_RECORDS = 5000
        const val DEFAULT_MAX_BYTES = 20L * 1024L * 1024L
        const val DEFAULT_MAX_SHARE_BYTES = 400 * 1024

        @Volatile
        private var instance: NotificationLogStore? = null

        fun getInstance(context: Context): NotificationLogStore {
            return instance ?: synchronized(this) {
                instance ?: NotificationLogStore(
                    file = File(context.applicationContext.filesDir, FILE_NAME),
                ).also { instance = it }
            }
        }
    }
}
