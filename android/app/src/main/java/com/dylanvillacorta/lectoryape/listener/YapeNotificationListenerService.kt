package com.dylanvillacorta.lectoryape.listener

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.dylanvillacorta.lectoryape.BuildConfig
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.LectorYapeDatabase
import com.dylanvillacorta.lectoryape.diagnostico.CaptureEvent
import com.dylanvillacorta.lectoryape.diagnostico.DiagnosticoLogStore
import com.dylanvillacorta.lectoryape.diagnostico.NotificationExtractor
import com.dylanvillacorta.lectoryape.diagnostico.NotificationRecordSerializer
import com.dylanvillacorta.lectoryape.listener.NotificationLogFormatter.LOG_TAG
import com.dylanvillacorta.lectoryape.sync.EncoladorLimpieza
import com.dylanvillacorta.lectoryape.sync.EncoladorPublicador
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Etapa 2: servicio de lectura y limpieza selectiva de notificaciones de Yape.
 * Procesa las notificaciones escuchadas y cancela unicamente cada notificacion ya procesada
 * mediante `cancelNotification(key)`, sin tocar otras apps.
 */
class YapeNotificationListenerService : NotificationListenerService() {

    private val coordinador = CoordinadorLimpieza()
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(serviceJob + Dispatchers.IO)

    private val configuracionLocal by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        ConfiguracionLocal(applicationContext)
    }

    private val pagoDao by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        LectorYapeDatabase.getInstance(applicationContext).pagoDao()
    }

    @Volatile
    internal var encoladorPublicacion: EncoladorPublicacion = EncoladorPublicacion { _ ->
        EncoladorPublicador.encolar(applicationContext)
    }

    @Volatile
    internal var procesador: ProcesadorNotificacion = ProcesadorPagoRoom(
        daoProvider = { pagoDao },
        configuracionProvider = { configuracionLocal },
        encoladorProvider = { encoladorPublicacion }
    )

    @Volatile
    internal var cancelador: (String) -> Unit = { key -> cancelNotification(key) }

    @Volatile
    internal var proveedorRetrasoCancelacionMs: () -> Long = {
        configuracionLocal.obtenerRetrasoCancelacionMs()
    }

    internal val retrasoCancelacionMs: Long
        get() = proveedorRetrasoCancelacionMs()

    @Volatile
    internal var verificarPermisoRebind: () -> Boolean = { tieneAccesoANotificaciones() }

    @Volatile
    internal var ejecutorRebind: (ComponentName) -> Unit = { component -> requestRebind(component) }

    @Volatile
    internal var relojRebindElapsedMs: () -> Long = { SystemClock.elapsedRealtime() }

    @Volatile
    internal var proveedorModoDiagnostico: () -> Boolean = {
        configuracionLocal.obtenerModoDiagnostico()
    }

    @Volatile
    internal var proveedorLogStoreDiagnostico: () -> DiagnosticoLogStore = {
        DiagnosticoLogStore.getInstance(applicationContext)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instanciaActiva = WeakReference(this)
        try {
            Log.i(
                LOG_TAG,
                "onListenerConnected: yapePackage=${BuildConfig.YAPE_PACKAGE_NAME}, " +
                    "allowShell=${BuildConfig.ALLOW_SHELL_NOTIFICATIONS}, " +
                    "logOtherPackages=${BuildConfig.LOG_OTHER_PACKAGES}"
            )
            val activas = try {
                activeNotifications
            } catch (ex: SecurityException) {
                Log.w(LOG_TAG, "onListenerConnected: SecurityException al consultar getActiveNotifications()", ex)
                null
            } catch (ex: Exception) {
                Log.e(
                    LOG_TAG,
                    "onListenerConnected: error al consultar getActiveNotifications(): ${ex.javaClass.simpleName}",
                    ex
                )
                null
            }

            if (activas == null) {
                Log.w(LOG_TAG, "onListenerConnected: getActiveNotifications() devolvio null; sin activas por revisar")
                return
            }

            Log.i(LOG_TAG, "onListenerConnected: revisando ${activas.size} notificaciones activas")
            for (sbn in activas) {
                if (sbn != null) {
                    despacharNotificacion(sbn, origen = "CONNECTED")
                }
            }
        } finally {
            conectado.set(true)
            runCatching {
                encoladorPublicacion.encolar("onListenerConnected")
            }.onFailure { ex ->
                Log.w(LOG_TAG, "onListenerConnected: no se pudo encolar publicador", ex)
            }
            runCatching {
                EncoladorLimpieza.programar(applicationContext)
            }.onFailure { ex ->
                Log.w(LOG_TAG, "onListenerConnected: no se pudo programar limpieza diaria", ex)
            }
        }
    }

    override fun onListenerDisconnected() {
        conectado.set(false)
        instanciaActiva = null
        super.onListenerDisconnected()
        Log.i(LOG_TAG, "onListenerDisconnected")
        solicitarRebindSeguro()
    }

    private fun solicitarRebindSeguro() {
        if (!verificarPermisoRebind()) {
            Log.i(LOG_TAG, "onListenerDisconnected: sin permiso de notificaciones; no se solicita rebind")
            return
        }
        val ahoraMs = relojRebindElapsedMs()
        val ultimoMs = ultimoRebindElapsedMs.get()
        if (ultimoMs >= 0L && (ahoraMs - ultimoMs) < REBIND_COOLDOWN_MS) {
            Log.i(LOG_TAG, "onListenerDisconnected: requestRebind omitido por enfriamiento")
            return
        }
        if (!ultimoRebindElapsedMs.compareAndSet(ultimoMs, ahoraMs)) {
            return
        }
        try {
            ejecutorRebind(ComponentName(this, YapeNotificationListenerService::class.java))
            Log.i(LOG_TAG, "onListenerDisconnected: requestRebind solicitado")
        } catch (ex: Exception) {
            Log.w(LOG_TAG, "onListenerDisconnected: error en requestRebind: ${ex.javaClass.simpleName}", ex)
        }
    }

    private fun tieneAccesoANotificaciones(): Boolean {
        val component = ComponentName(this, YapeNotificationListenerService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager != null) {
                return manager.isNotificationListenerAccessGranted(component)
            }
        }
        val enabledListeners = Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners"
        )
        if (enabledListeners.isNullOrBlank()) return false
        val fullName = component.flattenToString()
        val shortName = component.flattenToShortString()
        return enabledListeners.split(':').any { entry ->
            val trimmed = entry.trim()
            trimmed == fullName || trimmed == shortName
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        conectado.set(false)
        instanciaActiva = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        despacharNotificacion(sbn, origen = "POSTED")
    }

    private fun despacharNotificacion(sbn: StatusBarNotification, origen: String) {
        serviceScope.launch {
            manejarNotificacion(sbn, origen)
        }
    }

    private fun manejarNotificacion(sbn: StatusBarNotification, origen: String) {
        try {
            val policy = NotificationLogFormatter.resolveLogPolicy(
                packageName = sbn.packageName,
                yapePackageName = BuildConfig.YAPE_PACKAGE_NAME,
                allowShell = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
                logOtherPackages = BuildConfig.LOG_OTHER_PACKAGES
            )

            if (!LimpiadorNotificaciones.esPaqueteEscuchado(
                    packageName = sbn.packageName,
                    yapePackageName = BuildConfig.YAPE_PACKAGE_NAME,
                    allowShell = BuildConfig.ALLOW_SHELL_NOTIFICATIONS
                )
            ) {
                if (policy == LogPolicy.SUMMARY_ONLY) {
                    NotificationLogFormatter.splitForLogcat(
                        NotificationLogFormatter.formatOtherPackageSummary(
                            packageName = sbn.packageName,
                            postTimeMs = sbn.postTime,
                            event = origen
                        )
                    ).forEach { line -> Log.d(LOG_TAG, line) }
                    Log.d(
                        LOG_TAG,
                        "OMITIDA origen=$origen paquete=${sbn.packageName ?: "<null>"} " +
                            "id=${sbn.id} key=${sbn.key ?: "<null>"} motivo=paquete no escuchado"
                    )
                }
                return
            }

            registrarDiagnosticoSeguro(
                sbn = sbn,
                evento = if (origen == "CONNECTED") CaptureEvent.ACTIVA_AL_CONECTAR else CaptureEvent.POSTED,
            )

            val notificacion = sbn.notification
            val flags = notificacion?.flags ?: 0
            val extras = notificacion?.extras
            val motivoOmisionPrevia = LimpiadorNotificaciones.evaluarOmisionPrevia(
                flags = flags,
                isGroupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0,
                title = runCatching { extras?.getCharSequence(Notification.EXTRA_TITLE) }.getOrNull(),
                text = runCatching { extras?.getCharSequence(Notification.EXTRA_TEXT) }.getOrNull(),
                bigText = runCatching { extras?.getCharSequence(Notification.EXTRA_BIG_TEXT) }.getOrNull()
            )
            if (motivoOmisionPrevia != null) {
                Log.i(
                    LOG_TAG,
                    "OMITIDA origen=$origen paquete=${sbn.packageName ?: "<null>"} " +
                        "id=${sbn.id} key=${sbn.key ?: "<null>"} motivo=$motivoOmisionPrevia"
                )
                return
            }

            coordinador.procesarYProgramarLimpieza(
                packageName = sbn.packageName,
                yapePackageName = BuildConfig.YAPE_PACKAGE_NAME,
                allowShell = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
                isOngoing = sbn.isOngoing,
                isClearable = sbn.isClearable,
                key = sbn.key,
                postTime = sbn.postTime,
                scope = serviceScope,
                retrasoMs = proveedorRetrasoCancelacionMs(),
                procesar = {
                    try {
                        procesador.procesar(sbn)
                    } catch (ex: Exception) {
                        Log.e(
                            LOG_TAG,
                            "Error al procesar notificacion origen=$origen key=${sbn.key}: ${ex.javaClass.simpleName}",
                            ex
                        )
                        ResultadoProcesamiento.FALLIDO
                    }
                },
                alCancelar = { key ->
                    try {
                        cancelador(key)
                        Log.i(
                            LOG_TAG,
                            "CANCELADA origen=$origen paquete=${sbn.packageName} id=${sbn.id} key=$key"
                        )
                        true
                    } catch (ex: SecurityException) {
                        Log.w(LOG_TAG, "No se pudo cancelar key=$key: SecurityException", ex)
                        false
                    } catch (ex: Exception) {
                        Log.w(LOG_TAG, "No se pudo cancelar key=$key: ${ex.javaClass.simpleName}", ex)
                        false
                    }
                },
                alOmitir = { motivo ->
                    Log.i(
                        LOG_TAG,
                        "OMITIDA origen=$origen paquete=${sbn.packageName ?: "<null>"} " +
                            "id=${sbn.id} key=${sbn.key ?: "<null>"} motivo=$motivo"
                    )
                }
            )
        } catch (ex: Exception) {
            Log.e(LOG_TAG, "Error al manejar notificacion $origen: ${ex.javaClass.simpleName}", ex)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        try {
            if (LimpiadorNotificaciones.esPaqueteEscuchado(
                    packageName = sbn.packageName,
                    yapePackageName = BuildConfig.YAPE_PACKAGE_NAME,
                    allowShell = BuildConfig.ALLOW_SHELL_NOTIFICATIONS
                )
            ) {
                coordinador.cancelarEspera(sbn.key, sbn.postTime)
                if (proveedorModoDiagnostico()) {
                    serviceScope.launch {
                        registrarDiagnosticoSeguro(sbn, CaptureEvent.REMOVED)
                    }
                }
            }
            val policy = NotificationLogFormatter.resolveLogPolicy(
                packageName = sbn.packageName,
                yapePackageName = BuildConfig.YAPE_PACKAGE_NAME,
                allowShell = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
                logOtherPackages = BuildConfig.LOG_OTHER_PACKAGES
            )
            when (policy) {
                LogPolicy.IGNORE -> return
                LogPolicy.SUMMARY_ONLY -> {
                    NotificationLogFormatter.splitForLogcat(
                        NotificationLogFormatter.formatOtherPackageSummary(
                            packageName = sbn.packageName,
                            postTimeMs = sbn.postTime,
                            event = "REMOVED"
                        )
                    ).forEach { line -> Log.d(LOG_TAG, line) }
                }
                LogPolicy.FULL -> {
                    val limaIso = NotificationLogFormatter.formatPostTimeLimaIso(sbn.postTime)
                    NotificationLogFormatter.splitForLogcat(
                        "NOTIF REMOVED paquete=${sbn.packageName} key=${sbn.key} id=${sbn.id} " +
                            "postTimeMs=${sbn.postTime} postTimeLima=$limaIso"
                    ).forEach { line -> Log.i(LOG_TAG, line) }
                }
            }
        } catch (ex: Exception) {
            Log.e(LOG_TAG, "Error al procesar notificacion REMOVED: ${ex.javaClass.simpleName}", ex)
        }
    }

    private fun registrarDiagnosticoSeguro(sbn: StatusBarNotification, evento: CaptureEvent) {
        try {
            if (!proveedorModoDiagnostico()) return
            val record = NotificationExtractor.extract(
                context = applicationContext,
                sbn = sbn,
                evento = evento,
            )
            val line = NotificationRecordSerializer.serialize(record)
            proveedorLogStoreDiagnostico().appendAsync(line)
        } catch (t: Throwable) {
            Log.w(LOG_TAG, "Fallo no fatal en modo diagnostico: ${t.javaClass.simpleName}")
        }
    }

    companion object {
        private const val REBIND_COOLDOWN_MS = 30_000L

        private val conectado = AtomicBoolean(false)
        private val ultimoRebindElapsedMs = AtomicLong(-1L)

        @Volatile
        private var instanciaActiva: WeakReference<YapeNotificationListenerService>? = null

        internal fun estaConectado(): Boolean = conectado.get()

        internal fun obtenerInstanciaActiva(): YapeNotificationListenerService? = instanciaActiva?.get()

        internal fun reiniciarEnfriamientoRebindParaPruebas() {
            ultimoRebindElapsedMs.set(-1L)
        }
    }
}

/**
 * Extrae una instantanea segura de [StatusBarNotification] o [Notification] tolerando
 * `extras` nulo, `Parcelable` desconocidos, `Bitmap` y `Bundle` anidados.
 */
internal object NotificationRecordExtractor {

    private const val MAX_BUNDLE_DEPTH = 5

    fun toLogRecord(sbn: StatusBarNotification): NotificationLogRecord {
        return fromNotification(
            packageName = sbn.packageName ?: "<null>",
            key = sbn.key ?: "<null>",
            id = sbn.id,
            tag = sbn.tag,
            postTimeMs = sbn.postTime,
            isOngoing = sbn.isOngoing,
            isClearable = sbn.isClearable,
            notification = sbn.notification
        )
    }

    fun fromNotification(
        packageName: String,
        key: String,
        id: Int,
        tag: String?,
        postTimeMs: Long,
        isOngoing: Boolean,
        isClearable: Boolean,
        notification: Notification?
    ): NotificationLogRecord {
        val extras = notification?.extras
        val publicNotification = notification?.publicVersion
        val publicExtras = publicNotification?.extras

        return NotificationLogRecord(
            packageName = packageName,
            key = key,
            id = id,
            tag = tag,
            postTimeMs = postTimeMs,
            isOngoing = isOngoing,
            flags = notification?.flags ?: 0,
            category = notification?.category,
            isClearable = isClearable,
            visibility = notification?.visibility ?: 0,
            title = safeGetCharSequence(extras, Notification.EXTRA_TITLE),
            text = safeGetCharSequence(extras, Notification.EXTRA_TEXT),
            bigText = safeGetCharSequence(extras, Notification.EXTRA_BIG_TEXT),
            subText = safeGetCharSequence(extras, Notification.EXTRA_SUB_TEXT),
            textLines = safeGetCharSequenceArray(extras, Notification.EXTRA_TEXT_LINES),
            infoText = safeGetCharSequence(extras, Notification.EXTRA_INFO_TEXT),
            hasPublicVersion = publicNotification != null,
            publicTitle = safeGetCharSequence(publicExtras, Notification.EXTRA_TITLE),
            publicText = safeGetCharSequence(publicExtras, Notification.EXTRA_TEXT),
            extras = extractExtrasMap(extras)
        )
    }

    private fun safeGetCharSequence(bundle: Bundle?, key: String): CharSequence? {
        if (bundle == null) return null
        return try {
            bundle.getCharSequence(key)
        } catch (ex: Exception) {
            "<error al leer $key: ${ex.javaClass.simpleName}>"
        }
    }

    private fun safeGetCharSequenceArray(bundle: Bundle?, key: String): List<CharSequence?>? {
        if (bundle == null) return null
        return try {
            bundle.getCharSequenceArray(key)?.toList()
        } catch (ex: Exception) {
            listOf("<error al leer $key: ${ex.javaClass.simpleName}>")
        }
    }

    @Suppress("DEPRECATION")
    fun extractExtrasMap(
        bundle: Bundle?,
        depth: Int = 0,
        visited: MutableSet<Any> = Collections.newSetFromMap(IdentityHashMap())
    ): Map<String, Any?> {
        if (bundle == null) return emptyMap()
        if (depth >= MAX_BUNDLE_DEPTH) {
            return mapOf("<limite>" to "<profundidad maxima de Bundle>")
        }
        if (!visited.add(bundle)) {
            return mapOf("<ciclo>" to "<referencia circular en Bundle>")
        }
        val map = linkedMapOf<String, Any?>()
        try {
            val keys = try {
                bundle.keySet()
            } catch (ex: Exception) {
                map["<error>"] = "<error al leer extras: ${ex.javaClass.simpleName}>"
                return map
            }
            for (extraKey in keys) {
                map[extraKey] = try {
                    sanitizeExtraValue(bundle.get(extraKey), depth + 1, visited)
                } catch (ex: Exception) {
                    "<error al leer extra: ${ex.javaClass.simpleName}>"
                }
            }
        } finally {
            visited.remove(bundle)
        }
        return map
    }

    private fun sanitizeExtraValue(
        value: Any?,
        depth: Int,
        visited: MutableSet<Any>
    ): Any? {
        return when (value) {
            null -> null
            is Bundle -> extractExtrasMap(value, depth, visited)
            is Bitmap -> try {
                "Bitmap(${value.width}x${value.height}, config=${value.config}, recycled=${value.isRecycled})"
            } catch (ex: Exception) {
                "<error al leer Bitmap: ${ex.javaClass.simpleName}>"
            }
            is CharSequence -> value
            is Array<*> -> {
                if (value.javaClass.componentType == CharSequence::class.java) {
                    value
                } else if (depth >= MAX_BUNDLE_DEPTH) {
                    "<profundidad maxima>"
                } else {
                    Array(value.size) { index -> sanitizeExtraValue(value[index], depth + 1, visited) }
                }
            }
            is Collection<*> -> {
                if (depth >= MAX_BUNDLE_DEPTH) {
                    "<profundidad maxima>"
                } else {
                    value.map { sanitizeExtraValue(it, depth + 1, visited) }
                }
            }
            else -> value
        }
    }
}
