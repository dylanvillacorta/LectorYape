package com.dylanvillacorta.lectoryape.ui

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.widget.Button
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dylanvillacorta.lectoryape.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConfigActivityBatteryTest {

    @Before
    fun concederPermisoNotificaciones() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.uiAutomation.grantRuntimePermission(
                instrumentation.targetContext.packageName,
                Manifest.permission.POST_NOTIFICATIONS
            )
        }
    }

    @Test
    fun muestraEstadoExencionBateriaYRefrescaEnOnResume() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val powerManager = context.getSystemService(PowerManager::class.java)!!
        val expectedExempt = powerManager.isIgnoringBatteryOptimizations(context.packageName)
        val expectedText = context.getString(
            R.string.battery_optimization_label,
            context.getString(
                if (expectedExempt) R.string.battery_optimization_exempt else R.string.battery_optimization_not_exempt
            )
        )

        ActivityScenario.launch(ConfigActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val statusView = activity.findViewById<TextView>(R.id.tv_battery_optimization_status)
                val button = activity.findViewById<Button>(R.id.btn_request_battery_optimization)
                assertNotNull(button)
                assertEquals(expectedText, statusView.text.toString())
                statusView.text = "desactualizado"
            }
            scenario.moveToState(Lifecycle.State.STARTED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { activity ->
                val statusView = activity.findViewById<TextView>(R.id.tv_battery_optimization_status)
                assertEquals(expectedText, statusView.text.toString())
            }
        }
    }
}
