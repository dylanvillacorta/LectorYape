package com.dylanvillacorta.lectoryape.inspector

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

class DetailActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)

        val rawJson = intent.getStringExtra(EXTRA_RAW_JSON).orEmpty()
        val prettyJson = try {
            JSONObject(rawJson).toString(2)
        } catch (_: Throwable) {
            rawJson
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
    }
}
