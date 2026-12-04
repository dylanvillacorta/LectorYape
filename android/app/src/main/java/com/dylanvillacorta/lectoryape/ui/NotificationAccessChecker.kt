package com.dylanvillacorta.lectoryape.ui

import com.dylanvillacorta.lectoryape.keepalive.KeepalivePolicy

/**
 * Utilidad pura para verificar si un componente figura habilitado en
 * `Settings.Secure.ENABLED_NOTIFICATION_LISTENERS` (usado en API 26 y como respaldo).
 */
internal object NotificationAccessChecker {

    fun isEnabledInFlatList(
        enabledListeners: String?,
        packageName: String,
        serviceClassName: String
    ): Boolean = KeepalivePolicy.estaHabilitadoEnListaPlana(
        enabledListeners = enabledListeners,
        packageName = packageName,
        serviceClassName = serviceClassName
    )
}
