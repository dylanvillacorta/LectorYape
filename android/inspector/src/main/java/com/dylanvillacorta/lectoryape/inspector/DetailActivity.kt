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
        if (jsonObject != null) {
            val rec = InspectorReconocimiento.desdeJson(jsonObject)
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

    companion object {
        const val EXTRA_RAW_JSON = "extra_raw_json"
        const val EXTRA_USE_PENDING_JSON = "extra_use_pending_json"
        const val INTENT_JSON_CHAR_LIMIT = 200_000

        @Volatile
        var pendingLargeJson: String? = null
    }
}
