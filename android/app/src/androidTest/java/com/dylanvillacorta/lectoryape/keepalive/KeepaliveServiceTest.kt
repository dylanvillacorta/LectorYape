package com.dylanvillacorta.lectoryape.keepalive

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dylanvillacorta.lectoryape.R
import com.dylanvillacorta.lectoryape.listener.YapeNotificationListenerService
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

@FixMethodOrder(MethodSorters.NAME_ASCENDING)
@RunWith(AndroidJUnit4::class)
class KeepaliveServiceTest {

    @Test
    fun t03_servicioDeclaraForegroundServiceTypeSpecialUse() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val component = ComponentName(context, KeepaliveService::class.java)
        val pm = context.packageManager

        val serviceInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getServiceInfo(component, PackageManager.ComponentInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getServiceInfo(component, 0)
        }

        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            serviceInfo.foregroundServiceType
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val property = pm.getProperty("android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE", component)
            assertEquals(
                context.getString(R.string.keepalive_special_use_subtype),
                property.string
            )
        }
    }

    @Test
    fun t04_receptorBootCompletedDeclaradoParaActionBootCompleted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(context.packageName)

        val receivers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryBroadcastReceivers(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryBroadcastReceivers(intent, 0)
        }

        assertTrue(
            "BootCompletedReceiver debe estar declarado para ACTION_BOOT_COMPLETED",
            receivers.any { it.activityInfo.name == BootCompletedReceiver::class.java.name }
        )
    }

    @Test
    fun t05_manifiestoDeclaraPermisosRequeridos() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = context.packageManager
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }

        val permissions = pkgInfo.requestedPermissions?.toSet() ?: emptySet()
        assertTrue(permissions.contains(Manifest.permission.INTERNET))
        assertTrue(permissions.contains(Manifest.permission.FOREGROUND_SERVICE))
        assertTrue(permissions.contains(Manifest.permission.FOREGROUND_SERVICE_SPECIAL_USE))
        assertTrue(permissions.contains(Manifest.permission.RECEIVE_BOOT_COMPLETED))
        assertTrue(permissions.contains(Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS))
        assertTrue(permissions.contains(Manifest.permission.POST_NOTIFICATIONS))
    }

    @Test
    fun t01_servicioSigueEnPrimerPlanoSinFalloCuandoPostNotificationsEstaDenegado() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // No se usa pm revoke porque Android mata el proceso de la app en ejecucion al revocarlo;
        // en instalacion limpia de API 33 POST_NOTIFICATIONS inicia denegado por defecto.
        try {
            detenerKeepaliveYEsperar(context)
            KeepaliveService.iniciar(context)
            assertTrue(
                "KeepaliveService debe seguir arrancando aunque POST_NOTIFICATIONS este denegado",
                esperarCondicion(5_000L) { KeepaliveService.estaCorriendo() }
            )
        } finally {
            detenerKeepaliveYEsperar(context)
        }
    }

    @Test
    fun t02_servicioArrancaEnPrimerPlanoYMuestraNotificacionFijaDeBajaImportancia() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val notificationManager = context.getSystemService(NotificationManager::class.java)!!
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runShellCommand(
                instrumentation,
                "pm grant ${context.packageName} ${Manifest.permission.POST_NOTIFICATIONS}"
            )
        }

        try {
            KeepaliveService.iniciar(context)

            val deadline = System.currentTimeMillis() + 5_000L
            var activeNotif: Notification? = null
            while (System.currentTimeMillis() < deadline) {
                if (KeepaliveService.estaCorriendo()) {
                    val found = notificationManager.activeNotifications.firstOrNull {
                        it.id == KeepaliveService.NOTIFICATION_ID
                    }
                    if (found != null) {
                        activeNotif = found.notification
                        break
                    }
                }
                Thread.sleep(100)
            }

            assertTrue("KeepaliveService debe estar corriendo", KeepaliveService.estaCorriendo())
            assertNotNull("Debe existir la notificacion fija de KeepaliveService", activeNotif)
            assertTrue(
                "La notificacion debe ser ongoing",
                (activeNotif!!.flags and Notification.FLAG_ONGOING_EVENT) != 0
            )

            val channel = notificationManager.getNotificationChannel(KeepaliveService.CHANNEL_ID)
            assertNotNull("Debe existir el canal del servicio", channel)
            assertEquals(NotificationManager.IMPORTANCE_LOW, channel!!.importance)
        } finally {
            detenerKeepaliveYEsperar(context)
        }
    }

    @Test
    fun t06_servicioEsIdempotenteAnteArranquesRepetidosYNoExponeBinder() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val notificationManager = context.getSystemService(NotificationManager::class.java)!!
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runShellCommand(
                instrumentation,
                "pm grant ${context.packageName} ${Manifest.permission.POST_NOTIFICATIONS}"
            )
        }

        try {
            repeat(3) {
                KeepaliveService.iniciar(context)
            }
            assertTrue(
                "KeepaliveService debe estar corriendo tras arranques repetidos",
                esperarCondicion(5_000L) {
                    KeepaliveService.estaCorriendo() &&
                        notificationManager.activeNotifications.count {
                            it.id == KeepaliveService.NOTIFICATION_ID
                        } == 1
                }
            )
            val cantidad = notificationManager.activeNotifications.count {
                it.id == KeepaliveService.NOTIFICATION_ID
            }
            assertEquals(1, cantidad)
            assertNull(KeepaliveService().onBind(null))
        } finally {
            detenerKeepaliveYEsperar(context)
        }
    }

    @Test
    fun t07_bootCompletedReceiverIniciaServicioSoloConActionBootCompleted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val receiver = BootCompletedReceiver()

        try {
            detenerKeepaliveYEsperar(context)

            receiver.onReceive(context, Intent("com.dylanvillacorta.lectoryape.OTRA_ACCION"))
            Thread.sleep(400)
            assertFalse(
                "No debe iniciar KeepaliveService con una accion distinta a BOOT_COMPLETED",
                KeepaliveService.estaCorriendo()
            )

            receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
            assertTrue(
                "BootCompletedReceiver debe iniciar KeepaliveService con ACTION_BOOT_COMPLETED",
                esperarCondicion(5_000L) { KeepaliveService.estaCorriendo() }
            )
        } finally {
            detenerKeepaliveYEsperar(context)
        }
    }

    @Test
    fun t08_onListenerDisconnectedSolicitaRebindSoloConPermisoYSinBucles() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val targetContext = instrumentation.targetContext
        val component = "${targetContext.packageName}/${YapeNotificationListenerService::class.java.name}"

        var service: YapeNotificationListenerService? = null
        var origPermiso: (() -> Boolean)? = null
        var origEjecutor: ((ComponentName) -> Unit)? = null
        var origReloj: (() -> Long)? = null

        try {
            runShellCommand(instrumentation, "cmd notification disallow_listener $component")
            esperarCondicion(5_000L) { !YapeNotificationListenerService.estaConectado() }

            runShellCommand(instrumentation, "cmd notification allow_listener $component")
            assertTrue(
                "El listener debe conectarse para probar onListenerDisconnected",
                esperarCondicion(10_000L) { YapeNotificationListenerService.estaConectado() }
            )

            val activeService = YapeNotificationListenerService.obtenerInstanciaActiva()!!
            service = activeService
            origPermiso = activeService.verificarPermisoRebind
            origEjecutor = activeService.ejecutorRebind
            origReloj = activeService.relojRebindElapsedMs

            val rebinds = AtomicInteger(0)
            val ahora = AtomicLong(1_000L)
            var permiso = false

            YapeNotificationListenerService.reiniciarEnfriamientoRebindParaPruebas()
            activeService.verificarPermisoRebind = { permiso }
            activeService.ejecutorRebind = { rebinds.incrementAndGet() }
            activeService.relojRebindElapsedMs = { ahora.get() }

            // Sin permiso: no solicita rebind.
            instrumentation.runOnMainSync { activeService.onListenerDisconnected() }
            assertEquals(0, rebinds.get())

            // Con permiso: solicita rebind una vez.
            permiso = true
            instrumentation.runOnMainSync { activeService.onListenerDisconnected() }
            assertEquals(1, rebinds.get())

            // Dentro de la ventana de enfriamiento: evita bucle de rebind.
            ahora.set(5_000L)
            instrumentation.runOnMainSync { activeService.onListenerDisconnected() }
            assertEquals(1, rebinds.get())

            // Superado el enfriamiento: vuelve a permitir rebind.
            ahora.set(35_000L)
            instrumentation.runOnMainSync { activeService.onListenerDisconnected() }
            assertEquals(2, rebinds.get())
        } finally {
            service?.let { activeService ->
                origPermiso?.let { activeService.verificarPermisoRebind = it }
                origEjecutor?.let { activeService.ejecutorRebind = it }
                origReloj?.let { activeService.relojRebindElapsedMs = it }
            }
            YapeNotificationListenerService.reiniciarEnfriamientoRebindParaPruebas()
            uiAutomation.executeShellCommand("cmd notification disallow_listener $component").close()
            esperarCondicion(5_000L) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    @Test
    fun t09_detectaAccesoNotificacionesConPackageActualYExencionBateriaConPowerManager() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val component = "${context.packageName}/${YapeNotificationListenerService::class.java.name}"
        val powerManager = context.getSystemService(PowerManager::class.java)!!

        try {
            runShellCommand(instrumentation, "cmd notification disallow_listener $component")
            assertTrue(
                "Debe detectar acceso a notificaciones inactivo",
                esperarCondicion(5_000L) { !KeepaliveService.tieneAccesoANotificaciones(context) }
            )

            runShellCommand(instrumentation, "cmd notification allow_listener $component")
            assertTrue(
                "Debe detectar acceso a notificaciones activo usando packageName actual (.debug en debug)",
                esperarCondicion(5_000L) { KeepaliveService.tieneAccesoANotificaciones(context) }
            )

            assertEquals(
                powerManager.isIgnoringBatteryOptimizations(context.packageName),
                KeepaliveService.tieneExencionBateria(context)
            )
        } finally {
            instrumentation.uiAutomation
                .executeShellCommand("cmd notification disallow_listener $component")
                .close()
            esperarCondicion(5_000L) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    @Test
    fun t10_notificacionFijaUsaBigTextStyleConVariosFaltantesYVuelveANormalSinFaltantes() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val conFaltantes = KeepaliveService.construirNotificacionParaEstado(
            context = context,
            faltantes = listOf(
                RequisitoFaltante.ACCESO_NOTIFICACIONES,
                RequisitoFaltante.PERMISO_POST_NOTIFICATIONS,
                RequisitoFaltante.EXENCION_BATERIA,
                RequisitoFaltante.CONFIGURACION_SERVIDOR
            )
        )
        val textoFaltantes = conFaltantes.extras.getString(Notification.EXTRA_TEXT).orEmpty()
        val bigTextFaltantes = conFaltantes.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()

        assertTrue(textoFaltantes.startsWith("Falta activar:"))
        assertTrue(textoFaltantes.contains(context.getString(R.string.keepalive_missing_notification_access)))
        assertTrue(textoFaltantes.contains(context.getString(R.string.keepalive_missing_post_notifications)))
        assertTrue(textoFaltantes.contains(context.getString(R.string.keepalive_missing_battery_optimization)))
        assertTrue(textoFaltantes.contains(context.getString(R.string.keepalive_missing_server_config)))
        assertEquals(
            "Debe aplicar BigTextStyle cuando faltan requisitos para evitar truncado ilegible",
            textoFaltantes,
            bigTextFaltantes
        )
        assertNotNull(conFaltantes.contentIntent)
        assertEquals(context.packageName, conFaltantes.contentIntent.creatorPackage)

        val sinFaltantes = KeepaliveService.construirNotificacionParaEstado(
            context = context,
            faltantes = emptyList()
        )
        assertEquals(
            context.getString(R.string.keepalive_notification_text),
            sinFaltantes.extras.getString(Notification.EXTRA_TEXT)
        )
        assertNull(
            "No debe mantener BigTextStyle cuando ya no falta ningun requisito",
            sinFaltantes.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
        )
    }

    @Test
    fun t11_notificacionFijaAbreVisorEventosConYSinFaltantes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val expectedComponent = ComponentName(
            context,
            "com.dylanvillacorta.lectoryape.ui.VisorEventosActivity"
        )

        val launchIntent = KeepaliveService.construirIntentNotificacion(context)
        assertEquals(expectedComponent, launchIntent.component)
        assertTrue(
            "Debe incluir FLAG_ACTIVITY_NEW_TASK",
            (launchIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0
        )
        assertTrue(
            "Debe incluir FLAG_ACTIVITY_CLEAR_TOP",
            (launchIntent.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP) != 0
        )

        val conFaltantes = KeepaliveService.construirNotificacionParaEstado(
            context = context,
            faltantes = listOf(RequisitoFaltante.CONFIGURACION_SERVIDOR)
        )
        assertNotNull(conFaltantes.contentIntent)
        assertEquals(context.packageName, conFaltantes.contentIntent.creatorPackage)

        val sinFaltantes = KeepaliveService.construirNotificacionParaEstado(
            context = context,
            faltantes = emptyList()
        )
        assertNotNull(sinFaltantes.contentIntent)
        assertEquals(context.packageName, sinFaltantes.contentIntent.creatorPackage)
    }

    private fun detenerKeepaliveYEsperar(context: Context) {
        context.stopService(Intent(context, KeepaliveService::class.java))
        esperarCondicion(5_000L) { !KeepaliveService.estaCorriendo() }
    }

    private fun esperarCondicion(timeoutMs: Long, condicion: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condicion()) return true
            Thread.sleep(100)
        }
        return condicion()
    }

    private fun runShellCommand(instrumentation: android.app.Instrumentation, command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }
}
