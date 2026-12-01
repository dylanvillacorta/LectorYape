package com.dylanvillacorta.lectoryape.inspector

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.dylanvillacorta.lectoryape.esquemas.ReconocedorNotificaciones
import com.dylanvillacorta.lectoryape.esquemas.Reconocimiento

class InspectorNotificationListenerService : NotificationListenerService() {

    internal var evaluadorReconocimiento: (String?, CharSequence?, CharSequence?, CharSequence?, Boolean) -> Reconocimiento =
        ReconocedorNotificaciones::reconocer

    override fun onListenerConnected() {
        super.onListenerConnected()
        val store = NotificationLogStore.getInstance(applicationContext)
        val active = try {
            activeNotifications
        } catch (_: Throwable) {
            null
        } ?: return

        for (sbn in active) {
            if (sbn != null) {
                capture(sbn, CaptureEvent.ACTIVA_AL_CONECTAR, store)
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return
        capture(sbn, CaptureEvent.POSTED, NotificationLogStore.getInstance(applicationContext))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        if (sbn == null) return
        capture(sbn, CaptureEvent.REMOVED, NotificationLogStore.getInstance(applicationContext))
    }

    private fun capture(
        sbn: StatusBarNotification,
        event: CaptureEvent,
        store: NotificationLogStore,
    ) {
        try {
            val record = NotificationExtractor.extract(
                context = applicationContext,
                sbn = sbn,
                evento = event,
                evaluador = evaluadorReconocimiento,
            )
            val jsonLine = NotificationRecordSerializer.serialize(record)
            store.appendAsync(jsonLine)
        } catch (_: Throwable) {
            // Nunca tumbar el NotificationListenerService ni impedir capturas futuras.
        }
    }
}
