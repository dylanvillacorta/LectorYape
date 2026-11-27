package com.dylanvillacorta.lectoryape.ui

import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import com.dylanvillacorta.lectoryape.BuildConfig
import com.dylanvillacorta.lectoryape.R

/**
 * Paquete ui: pantalla de configuracion y visor de eventos.
 * Solo lee data y configuracion; nunca importa listener ni net.
 */
class ConfigActivity : Activity() {

    private lateinit var notificationAccessStatusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_config)

        val versionText = findViewById<TextView>(R.id.tv_version)
        versionText.text = getString(R.string.version_format, BuildConfig.VERSION_NAME)

        notificationAccessStatusText = findViewById(R.id.tv_notification_access_status)
        val openSettingsButton = findViewById<Button>(R.id.btn_open_notification_settings)
        openSettingsButton.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        actualizarEstadoPermisoNotificaciones()
    }

    override fun onResume() {
        super.onResume()
        actualizarEstadoPermisoNotificaciones()
    }

    private fun actualizarEstadoPermisoNotificaciones() {
        val activo = tieneAccesoANotificaciones()
        val estadoTexto = getString(
            if (activo) R.string.notification_access_active else R.string.notification_access_inactive
        )
        notificationAccessStatusText.text =
            getString(R.string.notification_access_label, estadoTexto)
    }

    private fun tieneAccesoANotificaciones(): Boolean {
        val listenerComponent = ComponentName(this, LISTENER_SERVICE_CLASS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager != null) {
                return manager.isNotificationListenerAccessGranted(listenerComponent)
            }
        }
        val enabledListeners = Settings.Secure.getString(
            contentResolver,
            ENABLED_NOTIFICATION_LISTENERS_KEY
        )
        return NotificationAccessChecker.isEnabledInFlatList(
            enabledListeners = enabledListeners,
            packageName = packageName,
            serviceClassName = LISTENER_SERVICE_CLASS
        )
    }

    companion object {
        private const val LISTENER_SERVICE_CLASS =
            "com.dylanvillacorta.lectoryape.listener.YapeNotificationListenerService"
        private const val ENABLED_NOTIFICATION_LISTENERS_KEY =
            "enabled_notification_listeners"
    }
}
