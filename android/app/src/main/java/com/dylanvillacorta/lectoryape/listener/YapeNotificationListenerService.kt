package com.dylanvillacorta.lectoryape.listener

import android.app.Notification
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.dylanvillacorta.lectoryape.BuildConfig
import com.dylanvillacorta.lectoryape.listener.NotificationLogFormatter.LOG_TAG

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
        val policy = NotificationLogFormatter.resolveLogPolicy(
            packageName = sbn.packageName,
            yapePackageName = BuildConfig.YAPE_PACKAGE_NAME,
            allowShell = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
            logOtherPackages = BuildConfig.LOG_OTHER_PACKAGES
        )
        when (policy) {
            LogPolicy.IGNORE -> return
            LogPolicy.SUMMARY_ONLY -> {
                Log.d(
                    LOG_TAG,
                    NotificationLogFormatter.formatOtherPackageSummary(
                        packageName = sbn.packageName,
                        postTimeMs = sbn.postTime,
                        event = "POSTED"
                    )
                )
            }
            LogPolicy.FULL -> {
                val record = toLogRecord(sbn)
                NotificationLogFormatter.formatFullNotification(record, event = "POSTED")
                    .forEach { line -> Log.i(LOG_TAG, line) }
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val policy = NotificationLogFormatter.resolveLogPolicy(
            packageName = sbn.packageName,
            yapePackageName = BuildConfig.YAPE_PACKAGE_NAME,
            allowShell = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
            logOtherPackages = BuildConfig.LOG_OTHER_PACKAGES
        )
        when (policy) {
            LogPolicy.IGNORE -> return
            LogPolicy.SUMMARY_ONLY -> {
                Log.d(
                    LOG_TAG,
                    NotificationLogFormatter.formatOtherPackageSummary(
                        packageName = sbn.packageName,
                        postTimeMs = sbn.postTime,
                        event = "REMOVED"
                    )
                )
            }
            LogPolicy.FULL -> {
                val limaIso = NotificationLogFormatter.formatPostTimeLimaIso(sbn.postTime)
                Log.i(
                    LOG_TAG,
                    "NOTIF REMOVED paquete=${sbn.packageName} key=${sbn.key} id=${sbn.id} " +
                        "postTimeMs=${sbn.postTime} postTimeLima=$limaIso"
                )
            }
        }
    }

    private fun toLogRecord(sbn: StatusBarNotification): NotificationLogRecord {
        val notification = sbn.notification
        val extras = notification.extras ?: Bundle.EMPTY
        val publicNotification = notification.publicVersion
        val publicExtras = publicNotification?.extras

        return NotificationLogRecord(
            packageName = sbn.packageName,
            key = sbn.key,
            id = sbn.id,
            tag = sbn.tag,
            postTimeMs = sbn.postTime,
            isOngoing = sbn.isOngoing,
            flags = notification.flags,
            category = notification.category,
            isClearable = sbn.isClearable,
            visibility = notification.visibility,
            title = extras.getCharSequence(Notification.EXTRA_TITLE),
            text = extras.getCharSequence(Notification.EXTRA_TEXT),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT),
            textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.toList(),
            infoText = extras.getCharSequence(Notification.EXTRA_INFO_TEXT),
            hasPublicVersion = publicNotification != null,
            publicTitle = publicExtras?.getCharSequence(Notification.EXTRA_TITLE),
            publicText = publicExtras?.getCharSequence(Notification.EXTRA_TEXT),
            extras = extractExtrasMap(extras)
        )
    }

    @Suppress("DEPRECATION")
    private fun extractExtrasMap(bundle: Bundle): Map<String, Any?> {
        val map = linkedMapOf<String, Any?>()
        for (key in bundle.keySet()) {
            map[key] = try {
                bundle.get(key)
            } catch (ex: RuntimeException) {
                "<error al leer extra: ${ex.javaClass.simpleName}>"
            }
        }
        return map
    }
}
