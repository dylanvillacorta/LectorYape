package com.dylanvillacorta.lectoryape.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import com.dylanvillacorta.lectoryape.BuildConfig
import com.dylanvillacorta.lectoryape.R
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.EstadoPruebaConexion
import com.dylanvillacorta.lectoryape.data.ResultadoPruebaConexion
import com.dylanvillacorta.lectoryape.keepalive.AccionPostNotificaciones
import com.dylanvillacorta.lectoryape.keepalive.EstadoPostNotificaciones
import com.dylanvillacorta.lectoryape.keepalive.KeepalivePolicy
import com.dylanvillacorta.lectoryape.keepalive.KeepaliveService
import com.dylanvillacorta.lectoryape.keepalive.RequisitoFaltante
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Paquete ui: pantalla de configuracion y acceso al visor de eventos.
 * Solo lee data y configuracion; nunca importa listener, net ni sync.
 */
class ConfigActivity : Activity() {

    private lateinit var configuracionLocal: ConfiguracionLocal
    private lateinit var scrollView: ScrollView
    private lateinit var permisosTodoListoText: TextView
    private lateinit var avisosContainer: LinearLayout
    private lateinit var serverUrlInput: EditText
    private lateinit var tokenInput: EditText
    private lateinit var tokenWarningText: TextView
    private lateinit var saveStatusText: TextView
    private lateinit var connectionTestStatusText: TextView
    private lateinit var retrasoActualText: TextView
    private lateinit var retrasoSegundosInput: EditText
    private lateinit var retrasoStatusText: TextView
    private lateinit var notificationAccessStatusText: TextView
    private lateinit var batteryOptimizationStatusText: TextView
    private lateinit var switchModoDiagnostico: Switch

    private var observacionScope: CoroutineScope? = null
    private var guiaDialog: AlertDialog? = null
    private var guiaAbiertaRequisito: RequisitoFaltante? = null
    private var solicitudPermisoEnCurso: Boolean = false
    private var ultimoLanzamientoActividadMs: Long = -DEBOUNCE_NAVEGACION_MS
    private var callbackAtrasApi33: Any? = null
    private var navegacionAtrasEjecutada: Boolean = false

    internal var lanzadorIntent: (Intent) -> Unit = { intent -> startActivity(intent) }
    internal var solicitadorPermiso: (Array<String>, Int) -> Unit = { permisos, code ->
        requestPermissions(permisos, code)
    }
    internal var proveedorRationalePostNotificaciones: () -> Boolean = {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
    }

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

        scrollView = findViewById(R.id.sv_config)
        permisosTodoListoText = findViewById(R.id.tv_permisos_todo_listo)
        avisosContainer = findViewById(R.id.ll_avisos_permisos)
        serverUrlInput = findViewById(R.id.et_server_url)
        tokenInput = findViewById(R.id.et_token_app)
        tokenWarningText = findViewById(R.id.tv_token_warning)
        saveStatusText = findViewById(R.id.tv_save_status)
        connectionTestStatusText = findViewById(R.id.tv_connection_test_status)
        retrasoActualText = findViewById(R.id.tv_retraso_actual)
        retrasoSegundosInput = findViewById(R.id.et_retraso_cancelacion_segundos)
        retrasoStatusText = findViewById(R.id.tv_retraso_status)

        cargarConfiguracionInicial()

        findViewById<Button>(R.id.btn_save_config).setOnClickListener {
            guardarConfiguracionDesdeFormulario()
        }

        findViewById<Button>(R.id.btn_test_connection).setOnClickListener {
            probarConexion()
        }

        mapOf(
            R.id.btn_retraso_inmediato to 0,
            R.id.btn_retraso_5s to 5,
            R.id.btn_retraso_10s to 10,
            R.id.btn_retraso_30s to 30,
            R.id.btn_retraso_60s to 60
        ).forEach { (botonId, segundos) ->
            findViewById<Button>(botonId).setOnClickListener {
                aplicarRetraso(segundos)
            }
        }

        findViewById<Button>(R.id.btn_aplicar_retraso).setOnClickListener {
            aplicarRetrasoDesdeCampo()
        }

        notificationAccessStatusText = findViewById(R.id.tv_notification_access_status)
        val openSettingsButton = findViewById<Button>(R.id.btn_open_notification_settings)
        openSettingsButton.setOnClickListener {
            if (puedeLanzarActividad()) {
                abrirIntentConRespaldo(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        batteryOptimizationStatusText = findViewById(R.id.tv_battery_optimization_status)
        val requestBatteryButton = findViewById<Button>(R.id.btn_request_battery_optimization)
        requestBatteryButton.setOnClickListener {
            if (puedeLanzarActividad()) {
                solicitarExencionBateria()
            }
        }

        switchModoDiagnostico = findViewById(R.id.sw_modo_diagnostico)
        actualizarSwitchModoDiagnostico()
        findViewById<Button>(R.id.btn_abrir_diagnostico).setOnClickListener {
            if (puedeLanzarActividad()) {
                lanzadorIntent(Intent(this, DiagnosticoActivity::class.java))
            }
        }

        if (savedInstanceState != null) {
            solicitudPermisoEnCurso = savedInstanceState.getBoolean(
                STATE_SOLICITUD_PERMISO_EN_CURSO,
                false
            )
            val requisitoGuardado = savedInstanceState.getString(STATE_GUIA_REQUISITO)
                ?.let { nombre -> RequisitoFaltante.entries.firstOrNull { it.name == nombre } }
            if (requisitoGuardado != null) {
                mostrarGuiaPermiso(requisitoGuardado)
            }
        } else {
            solicitarPermisoPostNotificacionesSiFalta()
        }
        KeepaliveService.iniciarSiNoCorre(this)
        KeepaliveService.actualizarNotificacionSiCorre(this)
        actualizarTextoRetrasoActual(configuracionLocal.obtenerRetrasoCancelacionSegundos())
        actualizarEstadoPermisoNotificaciones()
        actualizarEstadoExencionBateria()
        actualizarSwitchModoDiagnostico()
        actualizarAvisosPermisos()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registrarCallbackAtrasApi33()
        }
    }

    override fun onStart() {
        super.onStart()
        observacionScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        observacionScope = scope
        scope.launch {
            launch {
                configuracionLocal.observarResultadoPruebaConexion().collectLatest { resultado ->
                    mostrarResultadoPruebaConexion(resultado)
                }
            }
            launch {
                KeepaliveService.observarEstadoActivo()
                    .drop(1)
                    .collectLatest {
                        actualizarAvisosPermisos()
                    }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        solicitudPermisoEnCurso = false
        ultimoLanzamientoActividadMs = -DEBOUNCE_NAVEGACION_MS
        if (tienePermisoPostNotificaciones()) {
            guardarEstadoPostNotificaciones(EstadoPostNotificaciones())
        }
        KeepaliveService.iniciarSiNoCorre(this)
        KeepaliveService.actualizarNotificacionSiCorre(this)
        actualizarTextoRetrasoActual(configuracionLocal.obtenerRetrasoCancelacionSegundos())
        actualizarEstadoPermisoNotificaciones()
        actualizarEstadoExencionBateria()
        actualizarSwitchModoDiagnostico()
        actualizarAvisosPermisos()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registrarCallbackAtrasApi33()
        }
    }

    override fun onPause() {
        ultimoLanzamientoActividadMs = -DEBOUNCE_NAVEGACION_MS
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    @SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        // En API < 36 sin android:enableOnBackInvokedCallback="true", el sistema sigue llamando
        // a onBackPressed(); en API 36+ (targetSdk >= 36) invoca el OnBackInvokedCallback.
        manejarNavegacionAtras()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun registrarCallbackAtrasApi33() {
        if (callbackAtrasApi33 != null) return
        val callback = OnBackInvokedCallback {
            manejarNavegacionAtras()
        }
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            callback
        )
        callbackAtrasApi33 = callback
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun desregistrarCallbackAtrasApi33() {
        val callback = callbackAtrasApi33 as? OnBackInvokedCallback ?: return
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
        callbackAtrasApi33 = null
    }

    private fun actualizarSwitchModoDiagnostico() {
        switchModoDiagnostico.setOnCheckedChangeListener(null)
        switchModoDiagnostico.isChecked = configuracionLocal.obtenerModoDiagnostico()
        switchModoDiagnostico.setOnCheckedChangeListener { _, isChecked ->
            configuracionLocal.guardarModoDiagnostico(isChecked)
        }
    }

    internal fun manejarNavegacionAtras() {
        if (navegacionAtrasEjecutada || isFinishing || isDestroyed) {
            return
        }
        if (guiaDialog?.isShowing == true) {
            guiaDialog?.dismiss()
            return
        }
        navegacionAtrasEjecutada = true
        if (isTaskRoot) {
            lanzadorIntent(
                Intent(this, VisorEventosActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
            )
        }
        finish()
    }

    internal fun simularOnBackInvokedParaPruebas() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (callbackAtrasApi33 as? OnBackInvokedCallback)?.onBackInvoked()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (guiaDialog?.isShowing == true) {
            guiaAbiertaRequisito?.let { outState.putString(STATE_GUIA_REQUISITO, it.name) }
        }
        outState.putBoolean(STATE_SOLICITUD_PERMISO_EN_CURSO, solicitudPermisoEnCurso)
    }

    override fun onStop() {
        observacionScope?.cancel()
        observacionScope = null
        super.onStop()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            desregistrarCallbackAtrasApi33()
        }
        guiaDialog?.setOnDismissListener(null)
        guiaDialog?.dismiss()
        guiaDialog = null
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_POST_NOTIFICATIONS) {
            solicitudPermisoEnCurso = false
            val concedido = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED ||
                tienePermisoPostNotificaciones()
            val nuevoEstado = KeepalivePolicy.registrarResultadoPostNotificaciones(
                concedido = concedido,
                huboRespuestaExplicita = grantResults.isNotEmpty(),
                debeMostrarRationaleDespues = proveedorRationalePostNotificaciones(),
                estadoPrevio = obtenerEstadoPostNotificaciones()
            )
            guardarEstadoPostNotificaciones(nuevoEstado)
            if (concedido) {
                KeepaliveService.iniciar(this)
            }
            KeepaliveService.actualizarNotificacionSiCorre(this)
            actualizarAvisosPermisos()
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
        val retrasoActual = configuracionLocal.obtenerRetrasoCancelacionSegundos()
        actualizarTextoRetrasoActual(retrasoActual)
        retrasoSegundosInput.setText(retrasoActual.toString())
    }

    private fun actualizarTextoRetrasoActual(segundos: Int) {
        retrasoActualText.text = if (segundos == 0) {
            getString(R.string.retraso_actual_inmediato)
        } else {
            getString(R.string.retraso_actual_segundos_format, segundos)
        }
    }

    private fun aplicarRetraso(segundos: Int) {
        configuracionLocal.guardarRetrasoCancelacionSegundos(segundos)
        retrasoSegundosInput.error = null
        retrasoSegundosInput.setText(segundos.toString())
        actualizarTextoRetrasoActual(segundos)
        retrasoStatusText.text = getString(R.string.retraso_guardado_message)
        retrasoStatusText.setTextColor(COLOR_ESTADO_EXITO)
        retrasoStatusText.visibility = View.VISIBLE
    }

    private fun aplicarRetrasoDesdeCampo() {
        when (val resultado = ValidadorRetrasoCancelacion.validar(retrasoSegundosInput.text?.toString())) {
            is ResultadoValidacionRetraso.Valido -> aplicarRetraso(resultado.segundos)
            is ResultadoValidacionRetraso.Invalido -> {
                retrasoStatusText.text = resultado.mensajeError
                retrasoStatusText.setTextColor(COLOR_ESTADO_ERROR)
                retrasoStatusText.visibility = View.VISIBLE
            }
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
        saveStatusText.setTextColor(COLOR_ESTADO_EXITO)
        saveStatusText.visibility = View.VISIBLE
        KeepaliveService.actualizarNotificacionSiCorre(this)
        actualizarAvisosPermisos()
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
            connectionTestStatusText.setTextColor(COLOR_ESTADO_ERROR)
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
            EstadoPruebaConexion.EXITO -> COLOR_ESTADO_EXITO
            EstadoPruebaConexion.ERROR -> COLOR_ESTADO_ERROR
        }
        connectionTestStatusText.setTextColor(color)
    }

    private fun tienePermisoPostNotificaciones(): Boolean =
        KeepaliveService.tienePermisoPostNotificaciones(this)

    private fun solicitarPermisoPostNotificacionesSiFalta() {
        val concedido = tienePermisoPostNotificaciones()
        if (concedido) {
            guardarEstadoPostNotificaciones(EstadoPostNotificaciones())
            return
        }
        if (KeepalivePolicy.debeSolicitarPermisoPostNotificacionesAlAbrir(
                sdkInt = Build.VERSION.SDK_INT,
                permisoConcedido = false,
                estado = obtenerEstadoPostNotificaciones()
            )
        ) {
            solicitarDialogoPostNotificaciones()
        }
    }

    private fun solicitarDialogoPostNotificaciones() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || solicitudPermisoEnCurso) {
            return
        }
        solicitudPermisoEnCurso = true
        solicitadorPermiso(
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            REQUEST_CODE_POST_NOTIFICATIONS
        )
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
            lanzadorIntent(requestIntent)
        } catch (_: ActivityNotFoundException) {
            abrirIntentConRespaldo(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun actualizarAvisosPermisos() {
        val faltantes = KeepaliveService.evaluarFaltantes(this)
        if (faltantes.isEmpty()) {
            permisosTodoListoText.visibility = View.VISIBLE
            avisosContainer.visibility = View.GONE
            avisosContainer.removeAllViews()
            return
        }

        permisosTodoListoText.visibility = View.GONE
        avisosContainer.visibility = View.VISIBLE
        avisosContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)
        for (requisito in faltantes) {
            val itemView = inflater.inflate(R.layout.item_aviso_permiso, avisosContainer, false)
            val tituloView = itemView.findViewById<TextView>(R.id.tv_aviso_titulo)
            val resumenView = itemView.findViewById<TextView>(R.id.tv_aviso_resumen)
            val verGuiaBtn = itemView.findViewById<Button>(R.id.btn_ver_guia)
            val abrirAjustesBtn = itemView.findViewById<Button>(R.id.btn_abrir_ajustes)

            val tituloTexto = getString(tituloAvisoPara(requisito))
            tituloView.text = tituloTexto
            resumenView.setText(resumenAvisoPara(requisito))
            verGuiaBtn.contentDescription = getString(R.string.cd_ver_guia_format, tituloTexto)
            abrirAjustesBtn.contentDescription =
                getString(R.string.cd_abrir_ajustes_format, tituloTexto)
            verGuiaBtn.setOnClickListener { mostrarGuiaPermiso(requisito) }
            abrirAjustesBtn.setOnClickListener { abrirAjusteParaRequisito(requisito) }
            avisosContainer.addView(itemView)
        }
    }

    private fun tituloAvisoPara(requisito: RequisitoFaltante): Int = when (requisito) {
        RequisitoFaltante.ACCESO_NOTIFICACIONES -> R.string.aviso_titulo_acceso_notificaciones
        RequisitoFaltante.PERMISO_POST_NOTIFICATIONS -> R.string.aviso_titulo_post_notifications
        RequisitoFaltante.EXENCION_BATERIA -> R.string.aviso_titulo_exencion_bateria
        RequisitoFaltante.SERVICIO_ACTIVO -> R.string.aviso_titulo_servicio_activo
        RequisitoFaltante.CONFIGURACION_SERVIDOR -> R.string.aviso_titulo_configuracion_servidor
    }

    private fun resumenAvisoPara(requisito: RequisitoFaltante): Int = when (requisito) {
        RequisitoFaltante.ACCESO_NOTIFICACIONES -> R.string.aviso_resumen_acceso_notificaciones
        RequisitoFaltante.PERMISO_POST_NOTIFICATIONS -> R.string.aviso_resumen_post_notifications
        RequisitoFaltante.EXENCION_BATERIA -> R.string.aviso_resumen_exencion_bateria
        RequisitoFaltante.SERVICIO_ACTIVO -> R.string.aviso_resumen_servicio_activo
        RequisitoFaltante.CONFIGURACION_SERVIDOR -> R.string.aviso_resumen_configuracion_servidor
    }

    private fun mostrarGuiaPermiso(requisito: RequisitoFaltante) {
        if (isFinishing || isDestroyed || guiaDialog?.isShowing == true) {
            return
        }
        val (tituloRes, cuerpoRes) = when (requisito) {
            RequisitoFaltante.ACCESO_NOTIFICACIONES ->
                R.string.guia_titulo_acceso_notificaciones to R.string.guia_cuerpo_acceso_notificaciones
            RequisitoFaltante.PERMISO_POST_NOTIFICATIONS ->
                R.string.guia_titulo_post_notifications to R.string.guia_cuerpo_post_notifications
            RequisitoFaltante.EXENCION_BATERIA ->
                R.string.guia_titulo_exencion_bateria to R.string.guia_cuerpo_exencion_bateria
            RequisitoFaltante.SERVICIO_ACTIVO ->
                R.string.guia_titulo_servicio_activo to R.string.guia_cuerpo_servicio_activo
            RequisitoFaltante.CONFIGURACION_SERVIDOR ->
                R.string.guia_titulo_configuracion_servidor to R.string.guia_cuerpo_configuracion_servidor
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(tituloRes)
            .setMessage(cuerpoRes)
            .setPositiveButton(R.string.btn_cerrar, null)
        if (requisito == RequisitoFaltante.ACCESO_NOTIFICACIONES) {
            builder.setNeutralButton(R.string.btn_abrir_info_app) { _, _ ->
                if (puedeLanzarActividad()) {
                    abrirDetallesDeApp()
                }
            }
        }
        guiaAbiertaRequisito = requisito
        val dialog = builder.create()
        dialog.setOnDismissListener {
            if (guiaDialog === dialog) {
                guiaDialog = null
                guiaAbiertaRequisito = null
            }
        }
        guiaDialog = dialog
        dialog.show()
    }

    private fun abrirAjusteParaRequisito(requisito: RequisitoFaltante) {
        when (requisito) {
            RequisitoFaltante.ACCESO_NOTIFICACIONES -> {
                if (puedeLanzarActividad()) {
                    abrirIntentConRespaldo(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            }
            RequisitoFaltante.PERMISO_POST_NOTIFICATIONS -> {
                val accion = KeepalivePolicy.decidirAccionPostNotificaciones(
                    sdkInt = Build.VERSION.SDK_INT,
                    permisoConcedido = tienePermisoPostNotificaciones(),
                    debeMostrarRationale = proveedorRationalePostNotificaciones(),
                    estado = obtenerEstadoPostNotificaciones()
                )
                when (accion) {
                    AccionPostNotificaciones.SOLICITAR_DIALOGO -> solicitarDialogoPostNotificaciones()
                    AccionPostNotificaciones.ABRIR_AJUSTES_NOTIFICACIONES_APP -> {
                        if (puedeLanzarActividad()) {
                            abrirAjustesNotificacionesApp()
                        }
                    }
                    AccionPostNotificaciones.NO_APLICA -> actualizarAvisosPermisos()
                }
            }
            RequisitoFaltante.EXENCION_BATERIA -> {
                if (puedeLanzarActividad()) {
                    solicitarExencionBateria()
                }
            }
            RequisitoFaltante.SERVICIO_ACTIVO -> {
                KeepaliveService.iniciar(this)
                actualizarAvisosPermisos()
            }
            RequisitoFaltante.CONFIGURACION_SERVIDOR -> {
                val objetivo = if (serverUrlInput.text.isNullOrBlank()) serverUrlInput else tokenInput
                objetivo.requestFocus()
                scrollView.post {
                    if (!isFinishing && !isDestroyed) {
                        scrollView.smoothScrollTo(0, objetivo.top)
                    }
                }
            }
        }
    }

    private fun abrirAjustesNotificacionesApp() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        }
        abrirIntentConRespaldo(intent)
    }

    private fun abrirIntentConRespaldo(intent: Intent) {
        try {
            lanzadorIntent(intent)
        } catch (_: ActivityNotFoundException) {
            abrirDetallesDeApp()
        } catch (_: SecurityException) {
            abrirDetallesDeApp()
        }
    }

    private fun abrirDetallesDeApp() {
        val appDetails = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName")
        )
        try {
            lanzadorIntent(appDetails)
        } catch (_: ActivityNotFoundException) {
            // Equipo sin pantalla de detalles de aplicacion; evitar cierre inesperado.
        }
    }

    private fun puedeLanzarActividad(): Boolean {
        val ahora = SystemClock.elapsedRealtime()
        if (ahora - ultimoLanzamientoActividadMs < DEBOUNCE_NAVEGACION_MS) {
            return false
        }
        ultimoLanzamientoActividadMs = ahora
        return true
    }

    private fun obtenerEstadoPostNotificaciones(): EstadoPostNotificaciones {
        val prefs = getSharedPreferences(PREFS_UI_PERMISOS, Context.MODE_PRIVATE)
        return EstadoPostNotificaciones(
            denegaciones = prefs.getInt(KEY_POST_NOTIF_DENEGACIONES, 0),
            rechazadoPermanentemente = prefs.getBoolean(KEY_POST_NOTIF_RECHAZO_PERMANENTE, false)
        )
    }

    private fun guardarEstadoPostNotificaciones(estado: EstadoPostNotificaciones) {
        getSharedPreferences(PREFS_UI_PERMISOS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_POST_NOTIF_DENEGACIONES, estado.denegaciones)
            .putBoolean(KEY_POST_NOTIF_RECHAZO_PERMANENTE, estado.rechazadoPermanentemente)
            .apply()
    }

    private fun actualizarEstadoPermisoNotificaciones() {
        val activo = KeepaliveService.tieneAccesoANotificaciones(this)
        val estadoTexto = getString(
            if (activo) R.string.notification_access_active else R.string.notification_access_inactive
        )
        notificationAccessStatusText.text =
            getString(R.string.notification_access_label, estadoTexto)
    }

    private fun actualizarEstadoExencionBateria() {
        val exenta = KeepaliveService.tieneExencionBateria(this)
        val estadoTexto = getString(
            if (exenta) R.string.battery_optimization_exempt else R.string.battery_optimization_not_exempt
        )
        batteryOptimizationStatusText.text =
            getString(R.string.battery_optimization_label, estadoTexto)
    }

    internal fun dialogoGuiaMostrandose(): Boolean = guiaDialog?.isShowing == true

    internal fun despacharAtrasEnDialogoGuiaParaPruebas(): Boolean {
        val dialog = guiaDialog ?: return false
        @Suppress("DEPRECATION")
        dialog.onBackPressed()
        return true
    }

    companion object {
        private val COLOR_ESTADO_EXITO = Color.parseColor("#2E7D32")
        private val COLOR_ESTADO_ERROR = Color.parseColor("#B00020")
        private const val REQUEST_CODE_POST_NOTIFICATIONS = 1001
        private const val DEBOUNCE_NAVEGACION_MS = 500L
        private const val STATE_GUIA_REQUISITO = "state_guia_requisito"
        private const val STATE_SOLICITUD_PERMISO_EN_CURSO = "state_solicitud_permiso_en_curso"
        internal const val PREFS_UI_PERMISOS = "lectoryape_ui_permisos"
        private const val KEY_POST_NOTIF_DENEGACIONES = "post_notif_denegaciones"
        private const val KEY_POST_NOTIF_RECHAZO_PERMANENTE = "post_notif_rechazo_permanente"
    }
}
