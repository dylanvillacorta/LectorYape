package com.dylanvillacorta.lectoryape.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.dylanvillacorta.lectoryape.R
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.diagnostico.DiagnosticoFileProvider
import com.dylanvillacorta.lectoryape.diagnostico.DiagnosticoLogStore
import com.dylanvillacorta.lectoryape.diagnostico.DiagnosticoReconocimiento
import com.dylanvillacorta.lectoryape.diagnostico.FiltroLista
import com.dylanvillacorta.lectoryape.diagnostico.RecordSummary
import java.io.File
import java.io.FileOutputStream
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pantalla de diagnostico de notificaciones de Yape.
 * Lee el log JSONL por streams en segundo plano y permite filtrar, inspeccionar,
 * exportar/compartir y borrar registros sin depender de listener ni net.
 */
class DiagnosticoActivity : Activity() {

    private lateinit var configuracionLocal: ConfiguracionLocal
    private lateinit var store: DiagnosticoLogStore
    private lateinit var txtEstadoModo: TextView
    private lateinit var txtCount: TextView
    private lateinit var txtStats: TextView
    private lateinit var txtEmpty: TextView
    private lateinit var listRecords: ListView
    private lateinit var btnFilterTodas: Button
    private lateinit var btnFilterReconocidas: Button
    private lateinit var btnFilterSinEsquema: Button
    private lateinit var adapter: RecordAdapter

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val items = ArrayList<RecordSummary>()
    private val reloadInFlight = AtomicBoolean(false)
    private val reloadQueued = AtomicBoolean(false)
    private var filtroActual: FiltroLista = FiltroLista.TODAS

    private val reloadRunnable = Runnable { reloadRecords() }

    private val storeListener: () -> Unit = {
        mainHandler.post { scheduleReload(immediate = false) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_diagnostico)

        configuracionLocal = ConfiguracionLocal(this)
        store = DiagnosticoLogStore.getInstance(applicationContext)

        txtEstadoModo = findViewById(R.id.tv_diagnostico_estado_modo)
        txtCount = findViewById(R.id.tv_diagnostico_count)
        txtStats = findViewById(R.id.tv_diagnostico_stats)
        txtEmpty = findViewById(R.id.tv_diagnostico_empty)
        listRecords = findViewById(R.id.list_diagnostico_records)
        btnFilterTodas = findViewById(R.id.btn_diagnostico_filter_todas)
        btnFilterReconocidas = findViewById(R.id.btn_diagnostico_filter_reconocidas)
        btnFilterSinEsquema = findViewById(R.id.btn_diagnostico_filter_sin_esquema)

        findViewById<Button>(R.id.btn_diagnostico_back).setOnClickListener { finish() }

        btnFilterTodas.setOnClickListener { setFilter(FiltroLista.TODAS) }
        btnFilterReconocidas.setOnClickListener { setFilter(FiltroLista.RECONOCIDAS) }
        btnFilterSinEsquema.setOnClickListener { setFilter(FiltroLista.SIN_ESQUEMA) }
        updateFilterButtons()

        adapter = RecordAdapter(items)
        listRecords.adapter = adapter
        listRecords.setOnItemClickListener { _, _, position, _ ->
            val item = adapter.getItem(position) ?: return@setOnItemClickListener
            val intent = Intent(this, DiagnosticoDetalleActivity::class.java).apply {
                if (item.rawJsonLine.length > DiagnosticoDetalleActivity.INTENT_JSON_CHAR_LIMIT) {
                    DiagnosticoDetalleActivity.pendingLargeJson = item.rawJsonLine
                    putExtra(DiagnosticoDetalleActivity.EXTRA_USE_PENDING_JSON, true)
                } else {
                    putExtra(DiagnosticoDetalleActivity.EXTRA_RAW_JSON, item.rawJsonLine)
                }
                putExtra(DiagnosticoDetalleActivity.EXTRA_RESOLVED_CATEGORIA, item.reconocimiento.categoria.name)
                putExtra(DiagnosticoDetalleActivity.EXTRA_RESOLVED_ESQUEMA_ID, item.reconocimiento.esquemaId)
                putExtra(DiagnosticoDetalleActivity.EXTRA_RESOLVED_REMITENTE, item.reconocimiento.remitente)
                putExtra(DiagnosticoDetalleActivity.EXTRA_RESOLVED_MONTO, item.reconocimiento.monto)
                putExtra(DiagnosticoDetalleActivity.EXTRA_RESOLVED_CODIGO, item.reconocimiento.codigoSeguridad)
                putExtra(DiagnosticoDetalleActivity.EXTRA_RESOLVED_VERSION, item.reconocimiento.version)
                putExtra(DiagnosticoDetalleActivity.EXTRA_RESOLVED_ERROR, item.reconocimiento.error)
            }
            startActivity(intent)
        }

        findViewById<Button>(R.id.btn_diagnostico_export_share).setOnClickListener {
            exportAndShare()
        }
        findViewById<Button>(R.id.btn_diagnostico_clear).setOnClickListener {
            confirmClear()
        }
    }

    override fun onStart() {
        super.onStart()
        store.addChangeListener(storeListener)
    }

    override fun onResume() {
        super.onResume()
        updateModeStatus()
        scheduleReload(immediate = true)
    }

    override fun onStop() {
        store.removeChangeListener(storeListener)
        mainHandler.removeCallbacks(reloadRunnable)
        super.onStop()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        ioExecutor.shutdown()
        super.onDestroy()
    }

    private fun updateModeStatus() {
        val activo = configuracionLocal.obtenerModoDiagnostico()
        txtEstadoModo.setText(
            if (activo) R.string.diagnostico_modo_activo else R.string.diagnostico_modo_inactivo
        )
        txtEstadoModo.setTextColor(if (activo) 0xFF146C43.toInt() else 0xFF6C757D.toInt())
    }

    private fun setFilter(nuevoFiltro: FiltroLista) {
        if (filtroActual == nuevoFiltro) return
        filtroActual = nuevoFiltro
        updateFilterButtons()
        scheduleReload(immediate = true)
    }

    private fun updateFilterButtons() {
        val mapping = listOf(
            btnFilterTodas to FiltroLista.TODAS,
            btnFilterReconocidas to FiltroLista.RECONOCIDAS,
            btnFilterSinEsquema to FiltroLista.SIN_ESQUEMA,
        )
        for ((button, filtro) in mapping) {
            val selected = filtro == filtroActual
            button.isSelected = selected
            button.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            button.alpha = if (selected) 1.0f else 0.6f
        }
    }

    private fun scheduleReload(immediate: Boolean) {
        mainHandler.removeCallbacks(reloadRunnable)
        if (immediate) {
            reloadRecords()
        } else {
            mainHandler.postDelayed(reloadRunnable, RELOAD_DEBOUNCE_MS)
        }
    }

    private fun reloadRecords() {
        if (ioExecutor.isShutdown) return
        if (!reloadInFlight.compareAndSet(false, true)) {
            reloadQueued.set(true)
            return
        }
        val filtro = filtroActual
        ioExecutor.execute {
            try {
                val page = store.readRecentSummariesPage(
                    limit = DiagnosticoLogStore.DEFAULT_UI_MAX_RECORDS,
                    filtro = filtro,
                )
                runOnUiThread {
                    if (isFinishing || isDestroyed || filtro != filtroActual) return@runOnUiThread
                    items.clear()
                    items.addAll(page.summariesNewestFirst)
                    adapter.notifyDataSetChanged()
                    txtCount.text = when {
                        filtro == FiltroLista.TODAS && page.totalCount > page.summariesNewestFirst.size ->
                            getString(
                                R.string.diagnostico_records_count_capped,
                                page.totalCount,
                                page.summariesNewestFirst.size,
                            )
                        filtro != FiltroLista.TODAS && page.filteredTotalCount > page.summariesNewestFirst.size ->
                            getString(
                                R.string.diagnostico_records_count_filtered_capped,
                                page.totalCount,
                                page.filteredTotalCount,
                                page.summariesNewestFirst.size,
                            )
                        filtro != FiltroLista.TODAS ->
                            getString(
                                R.string.diagnostico_records_count_filtered,
                                page.totalCount,
                                page.filteredTotalCount,
                            )
                        else ->
                            getString(R.string.diagnostico_records_count, page.totalCount)
                    }
                    txtStats.text = if (page.contadoresYape.errores > 0) {
                        getString(
                            R.string.diagnostico_yape_stats_with_errors,
                            page.contadoresYape.reconocidas,
                            page.contadoresYape.sinEsquema,
                            page.contadoresYape.ignoradas,
                            page.contadoresYape.errores,
                        )
                    } else {
                        getString(
                            R.string.diagnostico_yape_stats,
                            page.contadoresYape.reconocidas,
                            page.contadoresYape.sinEsquema,
                            page.contadoresYape.ignoradas,
                        )
                    }
                    if (page.summariesNewestFirst.isEmpty()) {
                        txtEmpty.setText(
                            if (page.totalCount == 0) {
                                R.string.diagnostico_empty_list
                            } else {
                                R.string.diagnostico_empty_filtered
                            }
                        )
                        txtEmpty.visibility = View.VISIBLE
                    } else {
                        txtEmpty.visibility = View.GONE
                    }
                }
            } catch (_: Throwable) {
                // Nunca tumbar la lista ante errores inesperados de lectura.
            } finally {
                reloadInFlight.set(false)
                if (reloadQueued.getAndSet(false)) {
                    mainHandler.post { reloadRecords() }
                }
            }
        }
    }

    private fun exportAndShare() {
        if (ioExecutor.isShutdown) return
        ioExecutor.execute {
            if (!store.hasRecords()) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Toast.makeText(this, R.string.diagnostico_nothing_to_export, Toast.LENGTH_SHORT).show()
                }
                return@execute
            }

            val timestamp = ZonedDateTime.now(ZoneId.of("America/Lima"))
                .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
            val fileName = "lectoryape-diagnostico-$timestamp.jsonl"

            val result = runCatching {
                val exportDir = DiagnosticoFileProvider.exportDirectory(this)
                exportDir.mkdirs()
                exportDir.listFiles()?.forEach { old ->
                    if (old.isFile) old.delete()
                }
                val shareFile = File(exportDir, fileName)
                FileOutputStream(shareFile, false).use { out ->
                    store.exportTo(out)
                }

                var savedToDownloads = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        try {
                            contentResolver.openOutputStream(uri)?.use { out ->
                                store.exportTo(out)
                            } ?: error("OutputStream nulo")
                            val doneValues = ContentValues().apply {
                                put(MediaStore.MediaColumns.IS_PENDING, 0)
                            }
                            contentResolver.update(uri, doneValues, null, null)
                            savedToDownloads = true
                        } catch (t: Throwable) {
                            contentResolver.delete(uri, null, null)
                            throw t
                        }
                    }
                }
                shareFile to savedToDownloads
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { (shareFile, savedToDownloads) ->
                    if (savedToDownloads) {
                        Toast.makeText(
                            this,
                            getString(R.string.diagnostico_export_saved_downloads, fileName),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    launchShareChooser(shareFile, fileName)
                }.onFailure { ex ->
                    val msg = ex.message ?: "error desconocido"
                    Toast.makeText(
                        this,
                        getString(R.string.diagnostico_export_error, msg),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private fun launchShareChooser(shareFile: File, fileName: String) {
        val contentUri = DiagnosticoFileProvider.uriForFile(this, shareFile)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            clipData = ClipData.newRawUri(fileName, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(
            Intent.createChooser(shareIntent, getString(R.string.diagnostico_share_chooser_title))
        )
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle(R.string.diagnostico_clear_confirm_title)
            .setMessage(R.string.diagnostico_clear_confirm_message)
            .setNegativeButton(R.string.diagnostico_cancel, null)
            .setPositiveButton(R.string.diagnostico_clear_confirm_yes) { _, _ ->
                store.clearAsync {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            scheduleReload(immediate = true)
                        }
                    }
                }
            }
            .show()
    }

    private inner class RecordAdapter(
        data: List<RecordSummary>,
    ) : ArrayAdapter<RecordSummary>(this, R.layout.item_diagnostico_record, data) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context)
                .inflate(R.layout.item_diagnostico_record, parent, false)
            val item = getItem(position) ?: return view

            val root = view.findViewById<View>(R.id.item_diagnostico_root)
            val txtCategoria = view.findViewById<TextView>(R.id.tv_item_diagnostico_categoria)
            val txtHeader = view.findViewById<TextView>(R.id.tv_item_diagnostico_header)
            val txtApp = view.findViewById<TextView>(R.id.tv_item_diagnostico_app)
            val txtTitle = view.findViewById<TextView>(R.id.tv_item_diagnostico_title)

            val appDisplay = item.appName?.takeIf { it.isNotBlank() } ?: item.packageName
            val timeShort = item.capturadoEnIso.takeIf { it.length >= 19 }?.substring(11, 19)
                ?: item.capturadoEnIso
            val presentacion = DiagnosticoReconocimiento.presentarFila(
                reconocimiento = item.reconocimiento,
                title = item.title,
                textoVisible = item.textoVisible,
                evento = item.evento,
                appDisplay = appDisplay,
                tiempoDisplay = timeShort,
            )

            root.setBackgroundColor(presentacion.fondoColor)
            if (presentacion.etiqueta != null) {
                txtCategoria.visibility = View.VISIBLE
                txtCategoria.text = presentacion.etiqueta
                txtCategoria.setTextColor(presentacion.etiquetaColor)
            } else {
                txtCategoria.visibility = View.GONE
            }
            txtHeader.text = "$timeShort · ${item.evento}"
            txtApp.text = "$appDisplay (${item.packageName})"
            txtTitle.text = presentacion.detalle
            root.contentDescription = presentacion.contentDescription
            return view
        }
    }

    companion object {
        private const val RELOAD_DEBOUNCE_MS = 250L
    }
}
