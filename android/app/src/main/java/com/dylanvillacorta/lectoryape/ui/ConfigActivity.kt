package com.dylanvillacorta.lectoryape.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.dylanvillacorta.lectoryape.BuildConfig
import com.dylanvillacorta.lectoryape.R
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.EstadoPruebaConexion
import com.dylanvillacorta.lectoryape.data.ResultadoPruebaConexion
import com.dylanvillacorta.lectoryape.keepalive.KeepalivePolicy
import com.dylanvillacorta.lectoryape.keepalive.KeepaliveService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Paquete ui: pantalla de configuracion y acceso al visor de eventos.
 * Solo lee data y configuracion; nunca importa listener, net ni sync.
 */
class ConfigActivity : Activity() {

    private lateinit var configuracionLocal: ConfiguracionLocal
    private lateinit var serverUrlInput: EditText
    private lateinit var tokenInput: EditText
    private lateinit var tokenWarningText: TextView
    private lateinit var saveStatusText: TextView
    private lateinit var connectionTestStatusText: TextView
    private lateinit var notificationAccessStatusText: TextView
    private lateinit var batteryOptimizationStatusText: TextView

    private var observacionScope: CoroutineScope? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_config)

        configuracionLocal = ConfiguracionLocal(this)

        val versionText = findViewById<TextView>(R.id.tv_version)
        versionText.text = getString(R.string.version_format, BuildConfig.VERSION_NAME)

        val deviceIdText = findViewById<TextView>(R.id.tv_device_id)
        deviceIdText.text = getString(
            R.string.device_id_format,
            configuracionLocal.obtenerDeviceId()
        )

        serverUrlInput = findViewById(R.id.et_server_url)
        tokenInput = findViewById(R.id.et_token_app)
        tokenWarningText = findViewById(R.id.tv_token_warning)
        saveStatusText = findViewById(R.id.tv_save_status)
        connectionTestStatusText = findViewById(R.id.tv_connection_test_status)

        cargarConfiguracionInicial()

        findViewById<Button>(R.id.btn_save_config).setOnClickListener {
            guardarConfiguracionDesdeFormulario()
        }

        findViewById<Button>(R.id.btn_test_connection).setOnClickListener {
            probarConexion()
        }

        findViewById<Button>(R.id.btn_open_events).setOnClickListener {
            startActivity(Intent(this, VisorEventosActivity::class.java))
        }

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

        if (savedInstanceState == null) {
            solicitarPermisoPostNotificacionesSiFalta()
        }
        KeepaliveService.iniciarSiNoCorre(this)
        actualizarEstadoPermisoNotificaciones()
        actualizarEstadoExencionBateria()
    }

    override fun onStart() {
        super.onStart()
        observacionScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        observacionScope = scope
        scope.launch {
            configuracionLocal.observarResultadoPruebaConexion().collectLatest { resultado ->
                mostrarResultadoPruebaConexion(resultado)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        KeepaliveService.iniciarSiNoCorre(this)
        actualizarEstadoPermisoNotificaciones()
        actualizarEstadoExencionBateria()
    }

    override fun onStop() {
        observacionScope?.cancel()
        observacionScope = null
        super.onStop()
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

    private fun cargarConfiguracionInicial() {
        configuracionLocal.obtenerUrlServidor()?.let { url ->
            serverUrlInput.setText(url)
        }
        val tokenActual = configuracionLocal.obtenerTokenApp()
        if (tokenActual != null) {
            tokenInput.setText(tokenActual)
            tokenWarningText.visibility = View.GONE
        } else if (configuracionLocal.tokenRequiereReingreso()) {
            tokenWarningText.visibility = View.VISIBLE
        } else {
            tokenWarningText.visibility = View.GONE
        }
    }

    private fun guardarConfiguracionDesdeFormulario(): Boolean {
        saveStatusText.visibility = View.GONE

        val urlCruda = serverUrlInput.text?.toString()
        val resultadoUrl = ValidadorUrlConfig.validar(
            urlCruda = urlCruda,
            permitirHttpDebug = BuildConfig.DEBUG
        )
        val urlNormalizada = when (resultadoUrl) {
            is ResultadoValidacionUrl.Valida -> {
                serverUrlInput.error = null
                resultadoUrl.urlNormalizada
            }
            is ResultadoValidacionUrl.Invalida -> {
                serverUrlInput.error = resultadoUrl.mensajeError
                return false
            }
        }

        val token = tokenInput.text?.toString()?.trim().orEmpty()
        if (token.isEmpty()) {
            tokenInput.error = getString(R.string.error_token_required)
            return false
        }
        tokenInput.error = null

        configuracionLocal.guardarUrlServidor(urlNormalizada)
        configuracionLocal.guardarTokenApp(token)
        tokenWarningText.visibility = View.GONE
        saveStatusText.text = getString(R.string.config_saved_message)
        saveStatusText.setTextColor(Color.parseColor("#2E7D32"))
        saveStatusText.visibility = View.VISIBLE
        return true
    }

    private fun probarConexion() {
        if (!guardarConfiguracionDesdeFormulario()) {
            return
        }
        val intent = Intent(KeepaliveService.ACTION_PROBAR_CONEXION).apply {
            component = ComponentName(this@ConfigActivity, KeepaliveService::class.java)
        }
        try {
            startForegroundService(intent)
        } catch (ex: Exception) {
            connectionTestStatusText.text = getString(
                R.string.connection_status_format,
                FormateadorEventoPago.formatearFechaLima(System.currentTimeMillis()),
                ex.message ?: ex.javaClass.simpleName
            )
            connectionTestStatusText.setTextColor(Color.parseColor("#B00020"))
        }
    }

    private fun mostrarResultadoPruebaConexion(resultado: ResultadoPruebaConexion?) {
        if (resultado == null) {
            connectionTestStatusText.text = getString(R.string.connection_status_none)
            connectionTestStatusText.setTextColor(Color.DKGRAY)
            return
        }
        val horaLima = FormateadorEventoPago.formatearFechaLima(resultado.probadoEnMs)
        connectionTestStatusText.text = getString(
            R.string.connection_status_format,
            horaLima,
            resultado.detalle
        )
        val color = when (resultado.estado) {
            EstadoPruebaConexion.EN_PROGRESO -> Color.DKGRAY
            EstadoPruebaConexion.EXITO -> Color.parseColor("#2E7D32")
            EstadoPruebaConexion.ERROR -> Color.parseColor("#B00020")
        }
        connectionTestStatusText.setTextColor(color)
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
