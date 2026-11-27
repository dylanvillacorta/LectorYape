package com.dylanvillacorta.lectoryape.listener

import android.app.Notification
import android.graphics.Bitmap
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.dylanvillacorta.lectoryape.BuildConfig
import com.dylanvillacorta.lectoryape.listener.NotificationLogFormatter.LOG_TAG
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Etapa 1: servicio de lectura de notificaciones para validar paquete y formato real de Yape.
 * En esta etapa NO guarda en Room, NO cancela notificaciones y NO realiza llamadas de red.
 */
class YapeNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(
            LOG_TAG,
            "onListenerConnected: yapePackage=${BuildConfig.YAPE_PACKAGE_NAME}, " +
                "allowShell=${BuildConfig.ALLOW_SHELL_NOTIFICATIONS}, " +
                "logOtherPackages=${BuildConfig.LOG_OTHER_PACKAGES}"
        )
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.i(LOG_TAG, "onListenerDisconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        try {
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
                            event = "POSTED"
                        )
                    ).forEach { line -> Log.d(LOG_TAG, line) }
                }
                LogPolicy.FULL -> {
                    val record = NotificationRecordExtractor.toLogRecord(sbn)
                    NotificationLogFormatter.formatFullNotification(record, event = "POSTED")
                        .forEach { line -> Log.i(LOG_TAG, line) }
                }
            }
        } catch (ex: Exception) {
            Log.e(LOG_TAG, "Error al procesar notificacion POSTED: ${ex.javaClass.simpleName}", ex)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        try {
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
