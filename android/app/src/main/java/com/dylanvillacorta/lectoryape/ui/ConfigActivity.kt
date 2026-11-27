package com.dylanvillacorta.lectoryape.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import com.dylanvillacorta.lectoryape.BuildConfig
import com.dylanvillacorta.lectoryape.R
import com.dylanvillacorta.lectoryape.keepalive.KeepalivePolicy
import com.dylanvillacorta.lectoryape.keepalive.KeepaliveService

/**
 * Paquete ui: pantalla de configuracion y visor de eventos.
 * Solo lee data y configuracion; nunca importa listener ni net.
 */
class ConfigActivity : Activity() {

    private lateinit var notificationAccessStatusText: TextView
    private lateinit var batteryOptimizationStatusText: TextView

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

        batteryOptimizationStatusText = findViewById(R.id.tv_battery_optimization_status)
        val requestBatteryButton = findViewById<Button>(R.id.btn_request_battery_optimization)
        requestBatteryButton.setOnClickListener {
            solicitarExencionBateria()
        }

        if (savedInstanceState == null && !estaEnPruebaInstrumentada()) {
            solicitarPermisoPostNotificacionesSiFalta()
        }
        KeepaliveService.iniciarSiNoCorre(this)
        actualizarEstadoPermisoNotificaciones()
        actualizarEstadoExencionBateria()
    }

    override fun onResume() {
        super.onResume()
        KeepaliveService.iniciarSiNoCorre(this)
        actualizarEstadoPermisoNotificaciones()
        actualizarEstadoExencionBateria()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_POST_NOTIFICATIONS &&
            grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        ) {
            KeepaliveService.iniciar(this)
        }
    }

    private fun estaEnPruebaInstrumentada(): Boolean {
        // Evita abrir el dialogo modal del sistema sobre ConfigActivity cuando AndroidJUnitRunner
        // ejecuta pruebas de ciclo de vida sin interaccion de UI; en APK debug/release normal no existe.
        return try {
            Class.forName("androidx.test.runner.AndroidJUnitRunner")
            true
        } catch (_: ClassNotFoundException) {
            false
        }
    }

    private fun solicitarPermisoPostNotificacionesSiFalta() {
        val concedido = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        if (KeepalivePolicy.debeSolicitarPermisoPostNotificaciones(Build.VERSION.SDK_INT, concedido)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQUEST_CODE_POST_NOTIFICATIONS
                )
            }
        }
    }

    // App de uso interno con instalacion directa del APK (fuera de Play Store): requiere
    // solicitar exencion de optimizaciones de bateria para mantener activo el listener ante Doze.
    @SuppressLint("BatteryLife")
    private fun solicitarExencionBateria() {
        val requestIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        try {
            startActivity(requestIntent)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }
    }

    private fun actualizarEstadoPermisoNotificaciones() {
        val activo = tieneAccesoANotificaciones()
        val estadoTexto = getString(
            if (activo) R.string.notification_access_active else R.string.notification_access_inactive
        )
        notificationAccessStatusText.text =
            getString(R.string.notification_access_label, estadoTexto)
    }

    private fun actualizarEstadoExencionBateria() {
        val powerManager = getSystemService(PowerManager::class.java)
        val exenta = powerManager?.isIgnoringBatteryOptimizations(packageName) == true
        val estadoTexto = getString(
            if (exenta) R.string.battery_optimization_exempt else R.string.battery_optimization_not_exempt
        )
        batteryOptimizationStatusText.text =
            getString(R.string.battery_optimization_label, estadoTexto)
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
        private const val REQUEST_CODE_POST_NOTIFICATIONS = 1001
    }
}
