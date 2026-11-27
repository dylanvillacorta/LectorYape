package com.dylanvillacorta.lectoryape.ui

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import com.dylanvillacorta.lectoryape.BuildConfig
import com.dylanvillacorta.lectoryape.R

/**
 * Paquete ui: pantalla de configuracion y visor de eventos.
 * Solo lee data y configuracion; nunca importa listener ni net.
 */
class ConfigActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_config)

        val versionText = findViewById<TextView>(R.id.tv_version)
        versionText.text = getString(R.string.version_format, BuildConfig.VERSION_NAME)
    }
}
