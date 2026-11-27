package com.dylanvillacorta.lectoryape

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dylanvillacorta.lectoryape.ui.ConfigActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConfigActivityTest {

    @Test
    fun packageNameEsCorrecto() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(context.packageName.startsWith("com.dylanvillacorta.lectoryape"))
    }

    @Test
    fun muestraEstadoDePermisoYRefrescaEnOnResume() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(NotificationManager::class.java)!!
        val component = ComponentName(
            context,
            "com.dylanvillacorta.lectoryape.listener.YapeNotificationListenerService"
        )
        val expectedActive = manager.isNotificationListenerAccessGranted(component)
        val expectedText = context.getString(
            R.string.notification_access_label,
            context.getString(
                if (expectedActive) R.string.notification_access_active else R.string.notification_access_inactive
            )
        )

        ActivityScenario.launch(ConfigActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val statusView = activity.findViewById<TextView>(R.id.tv_notification_access_status)
                assertEquals(expectedText, statusView.text.toString())
                // Simula un texto desactualizado antes de pausar/reasumir para verificar onResume().
                statusView.text = "desactualizado"
            }
            scenario.moveToState(Lifecycle.State.STARTED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { activity ->
                val statusView = activity.findViewById<TextView>(R.id.tv_notification_access_status)
                assertEquals(expectedText, statusView.text.toString())
            }
        }
    }
}
