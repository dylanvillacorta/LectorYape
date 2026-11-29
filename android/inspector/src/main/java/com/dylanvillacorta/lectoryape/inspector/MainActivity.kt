package com.dylanvillacorta.lectoryape.inspector

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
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

class MainActivity : Activity() {

    private lateinit var store: NotificationLogStore
    private lateinit var txtAccessStatus: TextView
    private lateinit var txtCount: TextView
    private lateinit var txtEmpty: TextView
    private lateinit var listRecords: ListView
    private lateinit var adapter: RecordAdapter

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val items = ArrayList<RecordSummary>()

    private val storeListener: () -> Unit = {
        runOnUiThread { reloadRecords() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        store = NotificationLogStore.getInstance(applicationContext)
        txtAccessStatus = findViewById(R.id.txtAccessStatus)
        txtCount = findViewById(R.id.txtCount)
        txtEmpty = findViewById(R.id.txtEmpty)
        listRecords = findViewById(R.id.listRecords)

        adapter = RecordAdapter(items)
        listRecords.adapter = adapter
        listRecords.setOnItemClickListener { _, _, position, _ ->
            val item = adapter.getItem(position) ?: return@setOnItemClickListener
            val intent = Intent(this, DetailActivity::class.java).apply {
                putExtra(DetailActivity.EXTRA_RAW_JSON, item.rawJsonLine)
            }
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnOpenSettings).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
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
        reloadRecords()
    }

    override fun onStop() {
        store.removeChangeListener(storeListener)
        super.onStop()
    }

    override fun onDestroy() {
        ioExecutor.shutdown()
        super.onDestroy()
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

    private fun reloadRecords() {
        ioExecutor.execute {
            val loaded = store.readRecentSummariesNewestFirst()
            runOnUiThread {
                items.clear()
                items.addAll(loaded)
                adapter.notifyDataSetChanged()
                txtCount.text = getString(R.string.records_count, loaded.size)
                txtEmpty.visibility = if (loaded.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun startExport() {
        ioExecutor.execute {
            val hasData = store.readLinesOldestFirst().isNotEmpty()
            runOnUiThread {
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
        ioExecutor.execute {
            val result = runCatching {
                val bytes = store.readRawFileBytes()
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: error("OutputStream nulo")
            }
            runOnUiThread {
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
        ioExecutor.execute {
            val payload = store.buildSharePayload()
            runOnUiThread {
                if (payload.totalCount == 0) {
                    Toast.makeText(this, R.string.nothing_to_share, Toast.LENGTH_SHORT).show()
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

    private inner class RecordAdapter(
        data: List<RecordSummary>,
    ) : ArrayAdapter<RecordSummary>(this, 0, data) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context)
                .inflate(R.layout.item_notification_record, parent, false)
            val item = getItem(position) ?: return view

            val txtHeader = view.findViewById<TextView>(R.id.txtItemHeader)
            val txtApp = view.findViewById<TextView>(R.id.txtItemApp)
            val txtTitle = view.findViewById<TextView>(R.id.txtItemTitle)

            val limaTime = formatDisplayTime(item.capturadoEnIso)
            txtHeader.text = "$limaTime · ${item.evento}"
            txtApp.text = if (item.appName != null) {
                "${item.appName} (${item.packageName})"
            } else {
                item.packageName
            }
            txtTitle.text = item.title ?: "(sin titulo)"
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
    }
}
