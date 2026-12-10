package com.dylanvillacorta.lectoryape.diagnostico

import android.content.Context
import com.dylanvillacorta.lectoryape.BuildConfig
import com.dylanvillacorta.lectoryape.esquemas.ReconocedorNotificaciones
import com.dylanvillacorta.lectoryape.esquemas.Reconocimiento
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
    val filteredTotalCount: Int = summariesNewestFirst.size,
)

/**
 * Almacenamiento JSON Lines en almacenamiento privado de la app con UTF-8 explicito,
 * lectura por streams y rotacion atomica al superar el tope de 5 MB o de registros.
 */
class DiagnosticoLogStore(
    private val file: File,
    private val maxRecords: Int = DEFAULT_MAX_RECORDS,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "diagnostico-jsonl-writer").apply { isDaemon = true }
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
        val bytes = (sanitizedLine + "\n").toByteArray(Charsets.UTF_8)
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
        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { reader ->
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
        evaluador: (String?, CharSequence?, CharSequence?, CharSequence?, Boolean) -> Reconocimiento =
            ReconocedorNotificaciones::reconocer,
        versionActual: String = BuildConfig.VERSION_NAME,
    ): RecentRecordsPage {
        val clampedLimit = limit.coerceAtLeast(1)
        val recentFilteredOldestFirst = ArrayDeque<RecordSummary>(clampedLimit)
        var total = 0
        var filteredTotal = 0
        var reconocidas = 0
        var sinEsquema = 0
        var ignoradas = 0
        var errores = 0
        val postedByKey = HashMap<NotifKey, RegistroReconocimiento>()
        val countedYapeKeys = HashSet<NotifKey>()
        val unresolvedRemovedKeys = HashSet<NotifKey>()
        var hasOutOfOrderPosted = false

        synchronized(this) {
            ensureInitializedAndSanitized()
            if (file.exists()) {
                BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isBlank()) continue
                        total++
                        val parsed = parseLine(
                            line = line,
                            permitirShell = permitirShell,
                            evaluador = evaluador,
                            postedByKey = postedByKey,
                            versionActual = versionActual,
                        )
                        val summary = parsed.summary
                        val notifKey = parsed.notifKey
                        if (summary.evento == CaptureEvent.REMOVED.name) {
                            if (notifKey != null && !parsed.resolvedFromPosted) {
                                unresolvedRemovedKeys.add(notifKey)
                            }
                        } else {
                            if (summary.evento == CaptureEvent.POSTED.name && notifKey != null) {
                                postedByKey[notifKey] = summary.reconocimiento
                                if (notifKey in unresolvedRemovedKeys) {
                                    hasOutOfOrderPosted = true
                                }
                            }
                            if (summary.evento == CaptureEvent.POSTED.name ||
                                summary.evento == CaptureEvent.ACTIVA_AL_CONECTAR.name
                            ) {
                                val shouldCount = notifKey == null || countedYapeKeys.add(notifKey)
                                if (shouldCount) {
                                    when (summary.reconocimiento.categoria) {
                                        CategoriaDiagnostico.RECONOCIDA -> reconocidas++
                                        CategoriaDiagnostico.PAQUETE_SIN_ESQUEMA -> sinEsquema++
                                        CategoriaDiagnostico.NO_ES_PAGO,
                                        CategoriaDiagnostico.RESUMEN_DE_GRUPO,
                                        CategoriaDiagnostico.VACIA -> ignoradas++
                                        CategoriaDiagnostico.ERROR_RECONOCIMIENTO ->
                                            if (DiagnosticoReconocimiento.esDeYape(
                                                    summary.reconocimiento.categoria,
                                                    parsed.rawPackageName,
                                                    permitirShell,
                                                )
                                            ) {
                                                errores++
                                            }
                                        CategoriaDiagnostico.OTRO_PAQUETE -> Unit
                                    }
                                }
                            }
                        }

                        if (DiagnosticoReconocimiento.cumpleFiltro(
                                summary.reconocimiento.categoria,
                                filtro,
                            )
                        ) {
                            filteredTotal++
                            if (recentFilteredOldestFirst.size == clampedLimit) {
                                recentFilteredOldestFirst.removeFirst()
                            }
                            recentFilteredOldestFirst.addLast(summary)
                        }
                    }
                }

                if (hasOutOfOrderPosted) {
                    recentFilteredOldestFirst.clear()
                    filteredTotal = 0
                    BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isBlank()) continue
                            val parsed = parseLine(
                                line = line,
                                permitirShell = permitirShell,
                                evaluador = evaluador,
                                postedByKey = postedByKey,
                                versionActual = versionActual,
                            )
                            val summary = parsed.summary
                            if (DiagnosticoReconocimiento.cumpleFiltro(
                                    summary.reconocimiento.categoria,
                                    filtro,
                                )
                            ) {
                                filteredTotal++
                                if (recentFilteredOldestFirst.size == clampedLimit) {
                                    recentFilteredOldestFirst.removeFirst()
                                }
                                recentFilteredOldestFirst.addLast(summary)
                            }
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
                errores = errores,
            ),
            filteredTotalCount = filteredTotal,
        )
    }

    fun readRecentSummariesNewestFirst(limit: Int = DEFAULT_UI_MAX_RECORDS): List<RecordSummary> {
        return readRecentSummariesPage(limit).summariesNewestFirst
    }

    @Synchronized
    fun exportTo(outputStream: OutputStream) {
        ensureInitializedAndSanitized()
        if (!file.exists()) return
        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { reader ->
            val writer = BufferedWriter(OutputStreamWriter(outputStream, Charsets.UTF_8))
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                writer.write(line)
                writer.write("\n")
            }
            writer.flush()
        }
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
        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { reader ->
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
        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { reader ->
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
            val lineSize = (line.toByteArray(Charsets.UTF_8).size + 1).toLong()
            if (totalBytes + lineSize > maxBytes && keptReversed.isNotEmpty()) {
                break
            }
            keptReversed.add(line)
            totalBytes += lineSize
        }

        val trimmed = keptReversed.asReversed()
        val tempFile = tempFileForTarget()
        FileOutputStream(tempFile, false).use { fos ->
            BufferedWriter(OutputStreamWriter(fos, Charsets.UTF_8)).use { writer ->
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

    private data class NotifKey(val key: String, val postTimeMs: Long)

    private data class ParsedLine(
        val summary: RecordSummary,
        val rawPackageName: String?,
        val notifKey: NotifKey?,
        val resolvedFromPosted: Boolean,
    )

    private fun extractNotifKey(obj: JSONObject): NotifKey? {
        val key = DiagnosticoReconocimiento.optNullableString(obj, "key") ?: return null
        val postTimeMs = (obj.opt("post_time_ms") as? Number)?.toLong() ?: return null
        return NotifKey(key, postTimeMs)
    }

    private fun parseLine(
        line: String,
        permitirShell: Boolean,
        evaluador: (String?, CharSequence?, CharSequence?, CharSequence?, Boolean) -> Reconocimiento,
        postedByKey: Map<NotifKey, RegistroReconocimiento>,
        versionActual: String,
    ): ParsedLine {
        return try {
            val obj = JSONObject(line)
            val evento = obj.optString("evento", "?")
            val capturadoEnIso = obj.optString("capturado_en_iso", "")
            val rawPackageName = DiagnosticoReconocimiento.optNullableString(obj, "package_name")
            val packageName = rawPackageName ?: "(sin paquete)"
            val appName = DiagnosticoReconocimiento.optNullableString(obj, "app_name")
            val notifObj = obj.optJSONObject("notification")
            val extrasObj = notifObj?.optJSONObject("extras")
            val title = DiagnosticoReconocimiento.optNullableString(extrasObj, "android.title")
            val textoLargo = DiagnosticoReconocimiento.optNullableString(extrasObj, "android.bigText")
            val texto = DiagnosticoReconocimiento.optNullableString(extrasObj, "android.text")
            val textoVisible = textoLargo ?: texto ?: title
            val notifKey = extractNotifKey(obj)
            val postedRec = if (evento == CaptureEvent.REMOVED.name && notifKey != null) {
                postedByKey[notifKey]
            } else {
                null
            }
            val reconocimiento = postedRec ?: DiagnosticoReconocimiento.desdeJson(
                obj = obj,
                permitirShell = permitirShell,
                evaluador = evaluador,
                versionActual = versionActual,
            )
            ParsedLine(
                summary = RecordSummary(
                    rawJsonLine = line,
                    evento = evento,
                    capturadoEnIso = capturadoEnIso,
                    packageName = packageName,
                    appName = appName,
                    title = title,
                    textoVisible = textoVisible,
                    reconocimiento = reconocimiento,
                ),
                rawPackageName = rawPackageName,
                notifKey = notifKey,
                resolvedFromPosted = postedRec != null,
            )
        } catch (_: Throwable) {
            ParsedLine(
                summary = RecordSummary(
                    rawJsonLine = line,
                    evento = "?",
                    capturadoEnIso = "",
                    packageName = "(línea inválida)",
                    appName = null,
                    title = null,
                    textoVisible = null,
                    reconocimiento = RegistroReconocimiento(
                        categoria = CategoriaDiagnostico.OTRO_PAQUETE,
                    ),
                ),
                rawPackageName = null,
                notifKey = null,
                resolvedFromPosted = false,
            )
        }
    }

    companion object {
        const val FILE_NAME = "diagnostico.jsonl"
        const val DEFAULT_MAX_RECORDS = 5000
        const val DEFAULT_UI_MAX_RECORDS = 500
        const val DEFAULT_MAX_BYTES = 5L * 1024L * 1024L

        @Volatile
        private var instance: DiagnosticoLogStore? = null

        fun getInstance(context: Context): DiagnosticoLogStore {
            return instance ?: synchronized(this) {
                instance ?: DiagnosticoLogStore(
                    file = File(context.applicationContext.filesDir, FILE_NAME),
                ).also { instance = it }
            }
        }
    }
}
