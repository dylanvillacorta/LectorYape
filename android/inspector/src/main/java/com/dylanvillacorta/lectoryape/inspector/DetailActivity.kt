package com.dylanvillacorta.lectoryape.inspector

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

class DetailActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)

        val rawJson = if (intent.getBooleanExtra(EXTRA_USE_PENDING_JSON, false)) {
            pendingLargeJson.orEmpty().also { pendingLargeJson = null }
        } else {
            intent.getStringExtra(EXTRA_RAW_JSON).orEmpty()
        }
        val jsonObject = try {
            JSONObject(rawJson)
        } catch (_: Throwable) {
            null
        }
        val prettyJson = jsonObject?.toString(2) ?: rawJson

        val layoutReconocimiento = findViewById<LinearLayout>(R.id.layoutReconocimientoDetail)
        val resolvedRec = readResolvedReconocimientoFromIntent()
        if (jsonObject != null || resolvedRec != null) {
            val rec = resolvedRec ?: InspectorReconocimiento.desdeJson(jsonObject!!)
            findViewById<TextView>(R.id.txtDetailCategoria).text =
                getString(R.string.detail_categoria, rec.categoria.name)
            findViewById<TextView>(R.id.txtDetailEsquema).text =
                getString(R.string.detail_esquema, rec.esquemaId ?: "-")
            findViewById<TextView>(R.id.txtDetailRemitente).text =
                getString(R.string.detail_remitente, rec.remitente ?: "-")
            findViewById<TextView>(R.id.txtDetailMonto).text =
                getString(R.string.detail_monto, rec.monto?.let { "S/ $it" } ?: "-")
            findViewById<TextView>(R.id.txtDetailCodigo).text =
                getString(R.string.detail_codigo, rec.codigoSeguridad ?: "-")
            val txtError = findViewById<TextView>(R.id.txtDetailError)
            if (rec.error != null) {
                txtError.visibility = View.VISIBLE
                txtError.text = getString(R.string.detail_error, rec.error)
            } else {
                txtError.visibility = View.GONE
            }
        } else {
            layoutReconocimiento.visibility = View.GONE
        }

        findViewById<TextView>(R.id.txtJsonDetail).text = prettyJson
        findViewById<Button>(R.id.btnCopyJson).setOnClickListener {
            val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("notificacion_json", prettyJson))
            Toast.makeText(this, R.string.copied_json, Toast.LENGTH_SHORT).show()
        }
    }

    private fun readResolvedReconocimientoFromIntent(): RegistroReconocimiento? {
        val catName = intent.getStringExtra(EXTRA_RESOLVED_CATEGORIA) ?: return null
        val categoria = CategoriaInspector.entries.firstOrNull { it.name == catName } ?: return null
        return RegistroReconocimiento(
            categoria = categoria,
            esquemaId = intent.getStringExtra(EXTRA_RESOLVED_ESQUEMA_ID),
            remitente = intent.getStringExtra(EXTRA_RESOLVED_REMITENTE),
            monto = intent.getStringExtra(EXTRA_RESOLVED_MONTO),
            codigoSeguridad = intent.getStringExtra(EXTRA_RESOLVED_CODIGO),
            version = intent.getStringExtra(EXTRA_RESOLVED_VERSION),
            error = intent.getStringExtra(EXTRA_RESOLVED_ERROR),
        )
    }

    companion object {
        const val EXTRA_RAW_JSON = "extra_raw_json"
        const val EXTRA_USE_PENDING_JSON = "extra_use_pending_json"
        const val EXTRA_RESOLVED_CATEGORIA = "extra_resolved_categoria"
        const val EXTRA_RESOLVED_ESQUEMA_ID = "extra_resolved_esquema_id"
        const val EXTRA_RESOLVED_REMITENTE = "extra_resolved_remitente"
        const val EXTRA_RESOLVED_MONTO = "extra_resolved_monto"
        const val EXTRA_RESOLVED_CODIGO = "extra_resolved_codigo"
        const val EXTRA_RESOLVED_VERSION = "extra_resolved_version"
        const val EXTRA_RESOLVED_ERROR = "extra_resolved_error"
        const val INTENT_JSON_CHAR_LIMIT = 200_000

        @Volatile
        var pendingLargeJson: String? = null
    }
}
