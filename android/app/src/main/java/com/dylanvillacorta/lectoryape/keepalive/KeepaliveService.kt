package com.dylanvillacorta.lectoryape.keepalive

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import com.dylanvillacorta.lectoryape.BuildConfig
import com.dylanvillacorta.lectoryape.R
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.sync.EnviadorLatido
import com.dylanvillacorta.lectoryape.sync.PoliticaLatido
import com.dylanvillacorta.lectoryape.sync.ProbadorConexion
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Servicio en primer plano encargado de mantener vivo el proceso de LectorYape frente a
 * presion de memoria, Doze y reinicios del dispositivo.
 *
 * Usa `foregroundServiceType="specialUse"` para compatibilidad con `targetSdk 37` y arranque
 * desde `BOOT_COMPLETED` sin las restricciones temporales de `dataSync`.
 */
class KeepaliveService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val configuracionLocal by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        ConfiguracionLocal(applicationContext)
    }
    private val pruebaConexionEnCurso = AtomicBoolean(false)
    private val latidoLock = Any()
    private var latidoJob: Job? = null
    private var notificacionJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        asegurarCanalNotificacion(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        asegurarCanalNotificacion(this)
        val notification = construirNotificacion(this, configuracionLocal)
        iniciarEnPrimerPlano(notification)
        corriendo.set(true)
        estadoActivoFlow.value = true

        val permisoActivo = tieneAccesoANotificaciones(this)
        val ahoraMs = SystemClock.elapsedRealtime()
        val ultimoRebindMs = ultimoRebindElapsedMs.get()
        if (KeepalivePolicy.debeSolicitarRebind(permisoActivo, ahoraMs, ultimoRebindMs) &&
            ultimoRebindElapsedMs.compareAndSet(ultimoRebindMs, ahoraMs)
        ) {
            solicitarRebindListener(this)
        }

        // B12: punto de enganche para el bucle de latido cada 5 minutos (POST /v1/latidos desde sync).
        iniciarBucleLatidoSiCorresponde()

        if (intent?.action == ACTION_PROBAR_CONEXION) {
            ejecutarPruebaConexion(permisoActivo)
        }

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        corriendo.set(false)
        estadoActivoFlow.value = false
        ultimoTextoNotificacion = null
        synchronized(latidoLock) {
            latidoJob?.cancel()
            latidoJob = null
            notificacionJob?.cancel()
            notificacionJob = null
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ejecutarPruebaConexion(permisoNotificaciones: Boolean) {
        if (!pruebaConexionEnCurso.compareAndSet(false, true)) {
            return
        }
        serviceScope.launch {
            try {
                ProbadorConexion.desdeContexto(this@KeepaliveService)
                    .probar(
                        permisoNotificaciones = permisoNotificaciones,
                        versionApp = BuildConfig.VERSION_NAME
                    )
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                Log.w(LOG_TAG, "Error en prueba de conexion: ${ex.javaClass.simpleName}")
            } finally {
                pruebaConexionEnCurso.set(false)
            }
        }
    }

    private fun iniciarEnPrimerPlano(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            KeepalivePolicy.requiereTipoEnStartForeground(Build.VERSION.SDK_INT)
        ) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    /**
     * Inicia el bucle de latido cada 5 minutos hacia `POST /v1/latidos` usando `sync`.
     * Idempotente frente a multiples invocaciones de [onStartCommand]; se cancela en [onDestroy].
     */
    private fun iniciarBucleLatidoSiCorresponde() {
        synchronized(latidoLock) {
            val intervaloMs = intervaloLatidoMsOverride ?: PoliticaLatido.INTERVALO_LATIDO_MS
            val retardoInicialMs = retardoInicialLatidoMsOverride ?: PoliticaLatido.RETARDO_INICIAL_MS
            if (latidoJob?.isActive != true) {
                val enviador = crearEnviadorLatidoParaPruebas?.invoke(this)
                    ?: EnviadorLatido.desdeContexto(this) { tieneAccesoANotificaciones(this) }
                latidoJob = serviceScope.launch {
                    enviador.ejecutarBucle(
                        versionApp = BuildConfig.VERSION_NAME,
                        intervaloMs = intervaloMs,
                        retardoInicialMs = retardoInicialMs
                    )
                }
            }
            if (notificacionJob?.isActive != true) {
                notificacionJob = serviceScope.launch {
                    if (retardoInicialMs > 0L) {
                        delay(retardoInicialMs)
                    }
                    while (isActive) {
                        actualizarNotificacion(this@KeepaliveService, configuracionLocal)
                        delay(intervaloMs)
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_PROBAR_CONEXION =
            "com.dylanvillacorta.lectoryape.keepalive.ACTION_PROBAR_CONEXION"
        const val CHANNEL_ID = "lectoryape_keepalive"
        const val NOTIFICATION_ID = 1001
        private const val LOG_TAG = "LectorYapeKeepalive"
        private const val LISTENER_SERVICE_CLASS =
            "com.dylanvillacorta.lectoryape.listener.YapeNotificationListenerService"
        private const val VISOR_ACTIVITY_CLASS =
            "com.dylanvillacorta.lectoryape.ui.VisorEventosActivity"
        private const val ENABLED_NOTIFICATION_LISTENERS_KEY = "enabled_notification_listeners"

        private val corriendo = AtomicBoolean(false)
        private val estadoActivoFlow = MutableStateFlow(false)
        private val ultimoRebindElapsedMs = AtomicLong(-1L)

        @Volatile
        private var ultimoTextoNotificacion: String? = null

        @Volatile
        internal var intervaloLatidoMsOverride: Long? = null

        @Volatile
        internal var retardoInicialLatidoMsOverride: Long? = null

        @Volatile
        internal var crearEnviadorLatidoParaPruebas: ((Context) -> EnviadorLatido)? = null

        @Volatile
        internal var verificarPermisoPostParaPruebas: ((Context) -> Boolean)? = null

        fun estaCorriendo(): Boolean = corriendo.get()

        internal fun observarEstadoActivo(): StateFlow<Boolean> = estadoActivoFlow.asStateFlow()

        /**
         * Inicia el servicio en primer plano si aun no esta corriendo.
         * Punto de entrada seguro para `ui` sin importar `listener` ni `net`.
         */
        fun iniciarSiNoCorre(context: Context) {
            if (KeepalivePolicy.debeIniciarServicioDesdeUi(estaCorriendo())) {
                iniciar(context)
            }
        }

        /**
         * Reevalua y actualiza la notificacion fija si el servicio esta activo.
         */
        fun actualizarNotificacionSiCorre(context: Context) {
            if (estaCorriendo()) {
                actualizarNotificacion(context)
            }
        }

        /**
         * Evalua los requisitos operativos actuales del equipo.
         */
        fun evaluarFaltantes(context: Context): List<RequisitoFaltante> {
            return ComprobadorPermisos.evaluarFaltantes(
                obtenerEstadoSistema(context, servicioActivo = estaCorriendo())
            )
        }

        internal fun obtenerEstadoSistema(
            context: Context,
            servicioActivo: Boolean = estaCorriendo(),
            config: ConfiguracionLocal = ConfiguracionLocal(context)
        ): EstadoSistemaPermisos {
            return EstadoSistemaPermisos(
                sdkInt = Build.VERSION.SDK_INT,
                accesoNotificaciones = tieneAccesoANotificaciones(context),
                permisoPostNotificaciones = tienePermisoPostNotificaciones(context),
                exencionBateria = tieneExencionBateria(context),
                servicioActivo = servicioActivo,
                urlServidor = config.obtenerUrlServidor(),
                tokenApp = config.obtenerTokenApp()
            )
        }

        internal fun tienePermisoPostNotificaciones(context: Context): Boolean {
            verificarPermisoPostParaPruebas?.let { return it(context) }
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }

        internal fun tieneExencionBateria(context: Context): Boolean {
            val powerManager = context.getSystemService(PowerManager::class.java)
            return powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
        }

        /**
         * Arranca el servicio en primer plano usando `startForegroundService`.
         */
        fun iniciar(context: Context) {
            val appContext = context.applicationContext ?: context
            val intent = Intent(appContext, KeepaliveService::class.java)
            try {
                appContext.startForegroundService(intent)
            } catch (ex: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    ex is ForegroundServiceStartNotAllowedException
                ) {
                    Log.w(LOG_TAG, "No se pudo iniciar KeepaliveService desde segundo plano", ex)
                } else {
                    Log.e(LOG_TAG, "Error al iniciar KeepaliveService: ${ex.javaClass.simpleName}", ex)
                }
            }
        }

        internal fun asegurarCanalNotificacion(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val existing = manager.getNotificationChannel(CHANNEL_ID)
            if (existing != null) return

            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.keepalive_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.keepalive_channel_description)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }

        internal fun actualizarNotificacion(
            context: Context,
            config: ConfiguracionLocal = ConfiguracionLocal(context)
        ) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val faltantes = ComprobadorPermisos.evaluarFaltantes(
                obtenerEstadoSistema(context, servicioActivo = true, config = config)
            )
            val texto = construirTextoNotificacion(context, faltantes)
            // Evita construir PendingIntent/Notification y notificar cuando el estado no cambio.
            if (texto == ultimoTextoNotificacion) {
                return
            }
            val notification = construirNotificacionParaEstado(context, faltantes, texto)
            ultimoTextoNotificacion = texto
            manager.notify(NOTIFICATION_ID, notification)
        }

        internal fun construirTextoNotificacion(
            context: Context,
            faltantes: List<RequisitoFaltante>
        ): String {
            return ComprobadorPermisos.construirTextoNotificacion(
                faltantes = faltantes,
                textoNormal = context.getString(R.string.keepalive_notification_text),
                formatearFaltantes = { lista ->
                    context.getString(R.string.keepalive_notification_missing_format, lista)
                },
                nombreRequisito = { requisito ->
                    val resId = when (requisito) {
                        RequisitoFaltante.ACCESO_NOTIFICACIONES ->
                            R.string.keepalive_missing_notification_access
                        RequisitoFaltante.PERMISO_POST_NOTIFICATIONS ->
                            R.string.keepalive_missing_post_notifications
                        RequisitoFaltante.EXENCION_BATERIA ->
                            R.string.keepalive_missing_battery_optimization
                        RequisitoFaltante.SERVICIO_ACTIVO ->
                            R.string.keepalive_missing_service_active
                        RequisitoFaltante.CONFIGURACION_SERVIDOR ->
                            R.string.keepalive_missing_server_config
                    }
                    context.getString(resId)
                }
            )
        }

        internal fun construirNotificacion(
            context: Context,
            config: ConfiguracionLocal = ConfiguracionLocal(context)
        ): Notification {
            val faltantes = ComprobadorPermisos.evaluarFaltantes(
                obtenerEstadoSistema(context, servicioActivo = true, config = config)
            )
            val texto = construirTextoNotificacion(context, faltantes)
            ultimoTextoNotificacion = texto
            return construirNotificacionParaEstado(context, faltantes, texto)
        }

        internal fun construirIntentNotificacion(context: Context): Intent {
            return Intent().setComponent(
                ComponentName(context, VISOR_ACTIVITY_CLASS)
            ).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }

        internal fun construirNotificacionParaEstado(
            context: Context,
            faltantes: List<RequisitoFaltante>,
            texto: String = construirTextoNotificacion(context, faltantes)
        ): Notification {
            val launchIntent = construirIntentNotificacion(context)
            val pendingIntent = PendingIntent.getActivity(
                context,
                0,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = Notification.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.keepalive_notification_title))
                .setContentText(texto)
                .setSmallIcon(R.drawable.ic_keepalive_notification)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setContentIntent(pendingIntent)

            if (faltantes.isNotEmpty()) {
                builder.setStyle(Notification.BigTextStyle().bigText(texto))
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            return builder.build()
        }

        internal fun tieneAccesoANotificaciones(context: Context): Boolean {
            val listenerComponent = ComponentName(context, LISTENER_SERVICE_CLASS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                val manager = context.getSystemService(NotificationManager::class.java)
                if (manager != null) {
                    return manager.isNotificationListenerAccessGranted(listenerComponent)
                }
            }
            val enabledListeners = Settings.Secure.getString(
                context.contentResolver,
                ENABLED_NOTIFICATION_LISTENERS_KEY
            )
            return KeepalivePolicy.estaHabilitadoEnListaPlana(
                enabledListeners = enabledListeners,
                packageName = context.packageName,
                serviceClassName = LISTENER_SERVICE_CLASS
            )
        }

        internal fun solicitarRebindListener(context: Context) {
            val listenerComponent = ComponentName(context, LISTENER_SERVICE_CLASS)
            try {
                NotificationListenerService.requestRebind(listenerComponent)
                Log.i(LOG_TAG, "requestRebind solicitado para $listenerComponent")
            } catch (ex: Exception) {
                Log.w(LOG_TAG, "Error al solicitar requestRebind: ${ex.javaClass.simpleName}", ex)
            }
        }
    }
}
