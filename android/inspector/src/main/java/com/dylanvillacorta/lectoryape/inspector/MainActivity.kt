package com.dylanvillacorta.lectoryape.inspector

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.time.ZonedDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {

    private lateinit var store: NotificationLogStore
    private lateinit var txtAccessStatus: TextView
    private lateinit var txtCount: TextView
    private lateinit var txtYapeStats: TextView
    private lateinit var txtEmpty: TextView
    private lateinit var listRecords: ListView
    private lateinit var btnFilterTodas: Button
    private lateinit var btnFilterYape: Button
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
        setContentView(R.layout.activity_main)

        store = NotificationLogStore.getInstance(applicationContext)
        txtAccessStatus = findViewById(R.id.txtAccessStatus)
        txtCount = findViewById(R.id.txtCount)
        txtYapeStats = findViewById(R.id.txtYapeStats)
        txtEmpty = findViewById(R.id.txtEmpty)
        listRecords = findViewById(R.id.listRecords)
        btnFilterTodas = findViewById(R.id.btnFilterTodas)
        btnFilterYape = findViewById(R.id.btnFilterYape)
        btnFilterSinEsquema = findViewById(R.id.btnFilterSinEsquema)

        btnFilterTodas.setOnClickListener { setFilter(FiltroLista.TODAS) }
        btnFilterYape.setOnClickListener { setFilter(FiltroLista.SOLO_YAPE) }
        btnFilterSinEsquema.setOnClickListener { setFilter(FiltroLista.SOLO_SIN_ESQUEMA) }
        updateFilterButtons()

        adapter = RecordAdapter(items)
        listRecords.adapter = adapter
        listRecords.setOnItemClickListener { _, _, position, _ ->
            val item = adapter.getItem(position) ?: return@setOnItemClickListener
            val intent = Intent(this, DetailActivity::class.java).apply {
                if (item.rawJsonLine.length > DetailActivity.INTENT_JSON_CHAR_LIMIT) {
                    DetailActivity.pendingLargeJson = item.rawJsonLine
                    putExtra(DetailActivity.EXTRA_USE_PENDING_JSON, true)
                } else {
                    putExtra(DetailActivity.EXTRA_RAW_JSON, item.rawJsonLine)
                }
                putExtra(DetailActivity.EXTRA_RESOLVED_CATEGORIA, item.reconocimiento.categoria.name)
                putExtra(DetailActivity.EXTRA_RESOLVED_ESQUEMA_ID, item.reconocimiento.esquemaId)
                putExtra(DetailActivity.EXTRA_RESOLVED_REMITENTE, item.reconocimiento.remitente)
                putExtra(DetailActivity.EXTRA_RESOLVED_MONTO, item.reconocimiento.monto)
                putExtra(DetailActivity.EXTRA_RESOLVED_CODIGO, item.reconocimiento.codigoSeguridad)
                putExtra(DetailActivity.EXTRA_RESOLVED_VERSION, item.reconocimiento.version)
                putExtra(DetailActivity.EXTRA_RESOLVED_ERROR, item.reconocimiento.error)
            }
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnOpenSettings).setOnClickListener {
            openNotificationSettings()
        }
        findViewById<Button>(R.id.btnExport).setOnClickListener { startExport() }
        findViewById<Button>(R.id.btnShare).setOnClickListener { startShare() }
        findViewById<Button>(R.id.btnClear).setOnClickListener { confirmClear() }
    }

    override fun onStart() {
        super.onStart()
        store.addChangeListener(storeListener)
    }

    override fun onResume() {
        super.onResume()
        updateAccessStatus()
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

    private fun openNotificationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            try {
                val appIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", packageName, null)
                }
                startActivity(appIntent)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateAccessStatus() {
        val granted = isNotificationAccessGranted()
        txtAccessStatus.setText(
            if (granted) R.string.status_access_granted else R.string.status_access_denied
        )
        txtAccessStatus.setTextColor(if (granted) 0xFF146C43.toInt() else 0xFFB02A37.toInt())
    }

    private fun isNotificationAccessGranted(): Boolean {
        val component = ComponentName(this, InspectorNotificationListenerService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
            if (nm != null) {
                return nm.isNotificationListenerAccessGranted(component)
            }
        }
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return flat.split(':').any { it == component.flattenToString() }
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
            btnFilterYape to FiltroLista.SOLO_YAPE,
            btnFilterSinEsquema to FiltroLista.SOLO_SIN_ESQUEMA,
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
                    limit = NotificationLogStore.DEFAULT_UI_MAX_RECORDS,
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
                                R.string.records_count_capped,
                                page.totalCount,
                                page.summariesNewestFirst.size,
                            )
                        filtro != FiltroLista.TODAS && page.filteredTotalCount > page.summariesNewestFirst.size ->
                            getString(
                                R.string.records_count_filtered_capped,
                                page.totalCount,
                                page.filteredTotalCount,
                                page.summariesNewestFirst.size,
                            )
                        filtro != FiltroLista.TODAS ->
                            getString(
                                R.string.records_count_filtered,
                                page.totalCount,
                                page.filteredTotalCount,
                            )
                        else ->
                            getString(R.string.records_count, page.totalCount)
                    }
                    txtYapeStats.text = if (page.contadoresYape.errores > 0) {
                        getString(
                            R.string.yape_stats_with_errors,
                            page.contadoresYape.reconocidas,
                            page.contadoresYape.sinEsquema,
                            page.contadoresYape.ignoradas,
                            page.contadoresYape.errores,
                        )
                    } else {
                        getString(
                            R.string.yape_stats,
                            page.contadoresYape.reconocidas,
                            page.contadoresYape.sinEsquema,
                            page.contadoresYape.ignoradas,
                        )
                    }
                    if (page.summariesNewestFirst.isEmpty()) {
                        txtEmpty.setText(if (page.totalCount == 0) R.string.empty_list else R.string.empty_filtered)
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

    private fun startExport() {
        if (ioExecutor.isShutdown) return
        ioExecutor.execute {
            val hasData = store.hasRecords()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!hasData) {
                    Toast.makeText(this, R.string.nothing_to_export, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val nowLima = ZonedDateTime.now(ZoneId.of("America/Lima"))
                val timestamp = nowLima.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
                val suggestedName = "inspector-notificaciones-$timestamp.jsonl"
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TITLE, suggestedName)
                }
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQUEST_EXPORT_DOCUMENT)
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_EXPORT_DOCUMENT && resultCode == RESULT_OK) {
            val uri: Uri = data?.data ?: return
            writeExportToUri(uri)
        }
    }

    private fun writeExportToUri(uri: Uri) {
        if (ioExecutor.isShutdown) return
        ioExecutor.execute {
            val result = runCatching {
                contentResolver.openOutputStream(uri)?.use { out ->
                    store.exportTo(out)
                } ?: error("OutputStream nulo")
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result.isSuccess) {
                    Toast.makeText(this, R.string.export_success, Toast.LENGTH_SHORT).show()
                } else {
                    val msg = result.exceptionOrNull()?.message ?: "error desconocido"
                    Toast.makeText(this, getString(R.string.export_error, msg), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun startShare() {
        if (ioExecutor.isShutdown) return
        ioExecutor.execute {
            val payload = store.buildSharePayload()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (payload.totalCount == 0) {
                    Toast.makeText(this, R.string.nothing_to_share, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                if (payload.includedCount == 0) {
                    Toast.makeText(this, R.string.share_record_too_large, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                if (payload.truncated) {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.share_truncated_title)
                        .setMessage(
                            getString(
                                R.string.share_truncated_message,
                                payload.includedCount,
                                payload.totalCount,
                            )
                        )
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.share_continue) { _, _ ->
                            launchShareChooser(payload.text)
                        }
                        .show()
                } else {
                    launchShareChooser(payload.text)
                }
            }
        }
    }

    private fun launchShareChooser(text: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(sendIntent, getString(R.string.share_chooser_title)))
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_confirm_title)
            .setMessage(R.string.clear_confirm_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.clear_confirm_yes) { _, _ ->
                store.clearAsync()
            }
            .show()
    }

    private class ViewHolder(
        val txtCategoria: TextView,
        val txtHeader: TextView,
        val txtApp: TextView,
        val txtTitle: TextView,
    )

    private inner class RecordAdapter(
        data: List<RecordSummary>,
    ) : ArrayAdapter<RecordSummary>(this, 0, data) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view: View
            val holder: ViewHolder
            if (convertView == null) {
                view = LayoutInflater.from(context)
                    .inflate(R.layout.item_notification_record, parent, false)
                holder = ViewHolder(
                    txtCategoria = view.findViewById(R.id.txtItemCategoria),
                    txtHeader = view.findViewById(R.id.txtItemHeader),
                    txtApp = view.findViewById(R.id.txtItemApp),
                    txtTitle = view.findViewById(R.id.txtItemTitle),
                )
                view.tag = holder
            } else {
                view = convertView
                holder = view.tag as ViewHolder
            }

            val item = getItem(position) ?: return view
            val limaTime = formatDisplayTime(item.capturadoEnIso)
            val appDisplay = if (item.appName != null) {
                "${item.appName} (${item.packageName})"
            } else {
                item.packageName
            }
            val presentacion = InspectorReconocimiento.presentarFila(
                reconocimiento = item.reconocimiento,
                title = item.title,
                textoVisible = item.textoVisible,
                evento = item.evento,
                appDisplay = appDisplay,
                tiempoDisplay = limaTime,
            )

            view.setBackgroundColor(presentacion.fondoColor)
            view.contentDescription = presentacion.contentDescription
            if (presentacion.etiqueta != null) {
                holder.txtCategoria.visibility = View.VISIBLE
                holder.txtCategoria.text = presentacion.etiqueta
                holder.txtCategoria.setTextColor(presentacion.etiquetaColor)
            } else {
                holder.txtCategoria.visibility = View.GONE
            }

            holder.txtHeader.text = "$limaTime · ${item.evento}"
            holder.txtApp.text = appDisplay
            holder.txtTitle.text = presentacion.detalle
            return view
        }

        private fun formatDisplayTime(iso: String): String {
            val tIndex = iso.indexOf('T')
            if (tIndex < 0 || tIndex + 9 > iso.length) return iso
            return iso.substring(tIndex + 1, minOf(tIndex + 9, iso.length))
        }
    }

    companion object {
        private const val REQUEST_EXPORT_DOCUMENT = 1001
        private const val RELOAD_DEBOUNCE_MS = 150L
    }
}
