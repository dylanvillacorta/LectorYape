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
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeepaliveServiceTest {

    @Test
    fun servicioDeclaraForegroundServiceTypeSpecialUse() {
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
    }

    @Test
    fun receptorBootCompletedDeclaradoParaActionBootCompleted() {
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
    fun manifiestoDeclaraPermisosRequeridos() {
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
    fun servicioArrancaEnPrimerPlanoYMuestraNotificacionFijaDeBajaImportancia() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val notificationManager = context.getSystemService(NotificationManager::class.java)!!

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

        context.stopService(Intent(context, KeepaliveService::class.java))
    }
}
