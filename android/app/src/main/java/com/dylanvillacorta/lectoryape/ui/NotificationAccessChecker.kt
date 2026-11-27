package com.dylanvillacorta.lectoryape.ui

/**
 * Utilidad pura para verificar si un componente figura habilitado en
 * `Settings.Secure.ENABLED_NOTIFICATION_LISTENERS` (usado en API 26 y como respaldo).
 */
internal object NotificationAccessChecker {

    fun isEnabledInFlatList(
        enabledListeners: String?,
        packageName: String,
        serviceClassName: String
    ): Boolean {
        if (enabledListeners.isNullOrBlank()) return false
        return enabledListeners
            .split(':')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .any { entry -> matchesComponent(entry, packageName, serviceClassName) }
    }

    private fun matchesComponent(
        flattenedComponent: String,
        packageName: String,
        serviceClassName: String
    ): Boolean {
        val slashIndex = flattenedComponent.indexOf('/')
        if (slashIndex <= 0 || slashIndex >= flattenedComponent.lastIndex) return false
        val entryPackage = flattenedComponent.substring(0, slashIndex)
        val rawClass = flattenedComponent.substring(slashIndex + 1)
        if (entryPackage != packageName) return false
        val resolvedClass = if (rawClass.startsWith('.')) {
            entryPackage + rawClass
        } else {
            rawClass
        }
        return resolvedClass == serviceClassName
    }
}
