package com.dylanvillacorta.lectoryape.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationAccessCheckerTest {

    private val serviceClass =
        "com.dylanvillacorta.lectoryape.listener.YapeNotificationListenerService"

    @Test
    fun devuelveFalseSiListaEsNulaOVacia() {
        assertFalse(NotificationAccessChecker.isEnabledInFlatList(null, "com.dylanvillacorta.lectoryape", serviceClass))
        assertFalse(NotificationAccessChecker.isEnabledInFlatList("", "com.dylanvillacorta.lectoryape", serviceClass))
        assertFalse(NotificationAccessChecker.isEnabledInFlatList("  :  ", "com.dylanvillacorta.lectoryape", serviceClass))
    }

    @Test
    fun reconoceNombreCompletoYAbreviado() {
        val fullList = "com.otro/com.otro.Svc:com.dylanvillacorta.lectoryape.debug/$serviceClass"
        assertTrue(
            NotificationAccessChecker.isEnabledInFlatList(
                fullList,
                "com.dylanvillacorta.lectoryape.debug",
                serviceClass
            )
        )

        val shortList = "com.dylanvillacorta.lectoryape/.listener.YapeNotificationListenerService"
        assertTrue(
            NotificationAccessChecker.isEnabledInFlatList(
                shortList,
                "com.dylanvillacorta.lectoryape",
                serviceClass
            )
        )
    }

    @Test
    fun noConfundePaqueteDebugConRelease() {
        val releaseOnly = "com.dylanvillacorta.lectoryape/$serviceClass"
        assertFalse(
            NotificationAccessChecker.isEnabledInFlatList(
                releaseOnly,
                "com.dylanvillacorta.lectoryape.debug",
                serviceClass
            )
        )
    }
}
