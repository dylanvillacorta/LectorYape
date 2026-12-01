package com.dylanvillacorta.lectoryape.inspector

import android.content.Context
import com.dylanvillacorta.lectoryape.esquemas.CategoriaReconocimiento
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.ArrayDeque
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
    val textoVisible: String?,
    val reconocimiento: RegistroReconocimiento,
)

data class RecentRecordsPage(
    val summariesNewestFirst: List<RecordSummary>,
    val totalCount: Int,
    val contadoresYape: ContadoresYape = ContadoresYape(0, 0, 0),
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
    private var cachedRecordCount: Int? = null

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
            try {
                appendSync(jsonLine)
            } catch (_: Throwable) {
                // No matar el hilo escritor ni propagar excepciones fuera del servicio.
            }
            notifyListeners()
        }
    }

    fun clearAsync(onDone: (() -> Unit)? = null) {
        executor.execute {
            try {
                clearSync()
            } catch (_: Throwable) {
                // Ignorar error de E/S al limpiar.
            }
            notifyListeners()
            onDone?.invoke()
        }
    }

    @Synchronized
    fun appendSync(jsonLine: String) {
        val currentCount = ensureInitializedAndSanitized()
        val sanitizedLine = jsonLine.replace('\n', ' ').replace('\r', ' ')
        val bytes = (sanitizedLine + "\n").toByteArray(StandardCharsets.UTF_8)
        file.parentFile?.mkdirs()
        FileOutputStream(file, true).use { out ->
            out.write(bytes)
            out.flush()
        }
        val newCount = currentCount + 1
        cachedRecordCount = newCount
        if (newCount > maxRecords || file.length() > maxBytes) {
            rotateIfNeeded()
        }
    }

    @Synchronized
    fun clearSync() {
        val tempFile = tempFileForTarget()
        if (tempFile.exists()) {
            tempFile.delete()
        }
        if (file.exists()) {
            file.parentFile?.mkdirs()
            FileOutputStream(tempFile, false).use { out ->
                out.flush()
            }
            replaceTargetAtomically(tempFile)
        }
        cachedRecordCount = 0
    }

    @Synchronized
    fun hasRecords(): Boolean {
        return ensureInitializedAndSanitized() > 0
    }

    @Synchronized
    fun readLinesOldestFirst(): List<String> {
        ensureInitializedAndSanitized()
        if (!file.exists()) return emptyList()
        val result = ArrayList<String>()
        BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isNotBlank()) {
                    result.add(line)
                }
            }
        }
        cachedRecordCount = result.size
        return result
    }

    fun readRecentSummariesPage(
        limit: Int = DEFAULT_UI_MAX_RECORDS,
        filtro: FiltroLista = FiltroLista.TODAS,
        permitirShell: Boolean = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
    ): RecentRecordsPage {
        val clampedLimit = limit.coerceAtLeast(1)
        val recentFilteredOldestFirst = ArrayDeque<RecordSummary>(clampedLimit)
        var total = 0
        var reconocidas = 0
        var sinEsquema = 0
        var ignoradas = 0
        synchronized(this) {
            ensureInitializedAndSanitized()
            if (file.exists()) {
                BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isBlank()) continue
                        total++
                        val summary = parseSummary(line, permitirShell)
                        when (summary.reconocimiento.categoria) {
                            CategoriaReconocimiento.RECONOCIDA -> reconocidas++
                            CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA -> sinEsquema++
                            CategoriaReconocimiento.RESUMEN_DE_GRUPO,
                            CategoriaReconocimiento.VACIA -> ignoradas++
                            CategoriaReconocimiento.OTRO_PAQUETE -> Unit
                        }
                        if (InspectorReconocimiento.cumpleFiltro(summary.reconocimiento.categoria, filtro)) {
                            if (recentFilteredOldestFirst.size == clampedLimit) {
                                recentFilteredOldestFirst.removeFirst()
                            }
                            recentFilteredOldestFirst.addLast(summary)
                        }
                    }
                }
            }
            cachedRecordCount = total
        }
        val summaries = ArrayList<RecordSummary>(recentFilteredOldestFirst.size)
        val descending = recentFilteredOldestFirst.descendingIterator()
        while (descending.hasNext()) {
            summaries.add(descending.next())
        }
        return RecentRecordsPage(
            summariesNewestFirst = summaries,
            totalCount = total,
            contadoresYape = ContadoresYape(
                reconocidas = reconocidas,
                sinEsquema = sinEsquema,
                ignoradas = ignoradas,
            ),
        )
    }

    fun readRecentSummariesNewestFirst(limit: Int = DEFAULT_UI_MAX_RECORDS): List<RecordSummary> {
        return readRecentSummariesPage(limit).summariesNewestFirst
    }

    @Synchronized
    fun exportTo(outputStream: OutputStream) {
        ensureInitializedAndSanitized()
        if (!file.exists()) return
        FileInputStream(file).use { input ->
            input.copyTo(outputStream)
        }
        outputStream.flush()
    }

    @Synchronized
    fun readRawFileBytes(): ByteArray {
        ensureInitializedAndSanitized()
        return if (file.exists()) file.readBytes() else ByteArray(0)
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

    private fun ensureInitializedAndSanitized(): Int {
        cachedRecordCount?.let { return it }
        val tempFile = tempFileForTarget()
        if (tempFile.exists()) {
            tempFile.delete()
        }
        if (!file.exists()) {
            cachedRecordCount = 0
            return 0
        }
        trimIncompleteTrailingLineIfNeeded()
        var count = 0
        BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isNotBlank()) {
                    count++
                }
            }
        }
        cachedRecordCount = count
        return count
    }

    private fun trimIncompleteTrailingLineIfNeeded() {
        val length = file.length()
        if (length <= 0L) return
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(length - 1)
            val lastByte = raf.read()
            if (lastByte == '\n'.code) return
            var pos = length - 2
            var truncateTo = 0L
            while (pos >= 0L) {
                raf.seek(pos)
                if (raf.read() == '\n'.code) {
                    truncateTo = pos + 1
                    break
                }
                pos--
            }
            raf.setLength(truncateTo)
        }
    }

    private fun rotateIfNeeded() {
        if (!file.exists()) {
            cachedRecordCount = 0
            return
        }
        val tailLines = ArrayDeque<String>(maxRecords.coerceAtLeast(1))
        var totalLinesInFile = 0
        BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                totalLinesInFile++
                if (maxRecords > 0) {
                    if (tailLines.size == maxRecords) {
                        tailLines.removeFirst()
                    }
                    tailLines.addLast(line)
                }
            }
        }
        val needsCountTrim = totalLinesInFile > maxRecords
        val needsSizeTrim = file.length() > maxBytes
        if (!needsCountTrim && !needsSizeTrim) {
            cachedRecordCount = totalLinesInFile
            return
        }

        var totalBytes = 0L
        val keptReversed = ArrayList<String>(tailLines.size)
        val descending = tailLines.descendingIterator()
        while (descending.hasNext()) {
            val line = descending.next()
            val lineSize = (line.toByteArray(StandardCharsets.UTF_8).size + 1).toLong()
            if (totalBytes + lineSize > maxBytes && keptReversed.isNotEmpty()) {
                break
            }
            keptReversed.add(line)
            totalBytes += lineSize
        }

        val trimmed = keptReversed.asReversed()
        val tempFile = tempFileForTarget()
        FileOutputStream(tempFile, false).use { fos ->
            BufferedWriter(OutputStreamWriter(fos, StandardCharsets.UTF_8)).use { writer ->
                for (line in trimmed) {
                    writer.write(line)
                    writer.write("\n")
                }
                writer.flush()
            }
            try {
                fos.fd.sync()
            } catch (_: Throwable) {
                // Algunos sistemas de archivos virtuales no soportan fsync.
            }
        }
        replaceTargetAtomically(tempFile)
        cachedRecordCount = trimmed.size
    }

    private fun tempFileForTarget(): File = File(file.parentFile, "${file.name}.tmp")

    private fun replaceTargetAtomically(tempFile: File) {
        if (tempFile.renameTo(file)) return
        try {
            Files.move(
                tempFile.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
            return
        } catch (_: Throwable) {
            // Ultimo recurso si el sistema de archivos rechaza move sobre destino existente.
        }
        FileInputStream(tempFile).use { input ->
            FileOutputStream(file, false).use { output ->
                input.copyTo(output)
                output.flush()
            }
        }
        tempFile.delete()
    }

    private fun parseSummary(line: String, permitirShell: Boolean): RecordSummary {
        return try {
            val obj = JSONObject(line)
            val evento = obj.optString("evento", "?")
            val capturadoEnIso = obj.optString("capturado_en_iso", "")
            val packageName = InspectorReconocimiento.optNullableString(obj, "package_name") ?: "(sin paquete)"
            val appName = InspectorReconocimiento.optNullableString(obj, "app_name")
            val notifObj = obj.optJSONObject("notification")
            val extrasObj = notifObj?.optJSONObject("extras")
            val title = InspectorReconocimiento.optNullableString(extrasObj, "android.title")
            val textoLargo = InspectorReconocimiento.optNullableString(extrasObj, "android.bigText")
            val texto = InspectorReconocimiento.optNullableString(extrasObj, "android.text")
            val textoVisible = textoLargo ?: texto ?: title
            val reconocimiento = InspectorReconocimiento.desdeJson(obj, permitirShell = permitirShell)
            RecordSummary(
                rawJsonLine = line,
                evento = evento,
                capturadoEnIso = capturadoEnIso,
                packageName = packageName,
                appName = appName,
                title = title,
                textoVisible = textoVisible,
                reconocimiento = reconocimiento,
            )
        } catch (_: Throwable) {
            RecordSummary(
                rawJsonLine = line,
                evento = "?",
                capturadoEnIso = "",
                packageName = "(linea invalida)",
                appName = null,
                title = null,
                textoVisible = null,
                reconocimiento = RegistroReconocimiento(
                    categoria = CategoriaReconocimiento.OTRO_PAQUETE,
                ),
            )
        }
    }

    companion object {
        const val FILE_NAME = "notificaciones.jsonl"
        const val DEFAULT_MAX_RECORDS = 5000
        const val DEFAULT_UI_MAX_RECORDS = 500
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
