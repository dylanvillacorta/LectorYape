package com.dylanvillacorta.lectoryape

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.ui.ConfigActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConfigActivityTest {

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
    fun packageNameEsCorrecto() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(context.packageName.startsWith("com.dylanvillacorta.lectoryape"))
    }

    @Test
    fun aplicacionDeshabilitaAceleracionHardwareParaPresupuestoMemoria() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val flags = context.applicationInfo.flags
        assertEquals(0, flags and ApplicationInfo.FLAG_HARDWARE_ACCELERATED)
    }

    @Test
    fun ayudantesDebugExigenPermisoDumpEnBuildDebug() {
        if (!BuildConfig.DEBUG) return
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = context.packageManager

        val activityInfo = pm.getActivityInfo(
            ComponentName(context, "com.dylanvillacorta.lectoryape.debug.DebugConfigActivity"),
            0
        )
        assertEquals(Manifest.permission.DUMP, activityInfo.permission)

        val receiverInfo = pm.getReceiverInfo(
            ComponentName(context, "com.dylanvillacorta.lectoryape.debug.DebugStatusReceiver"),
            0
        )
        assertEquals(Manifest.permission.DUMP, receiverInfo.permission)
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

    @Test
    fun muestraDeviceIdYGuardaUrlYTokenCifrado() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(ConfiguracionLocal.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        ActivityScenario.launch(ConfigActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val deviceIdText = activity.findViewById<TextView>(R.id.tv_device_id)
                val urlInput = activity.findViewById<EditText>(R.id.et_server_url)
                val tokenInput = activity.findViewById<EditText>(R.id.et_token_app)
                val saveButton = activity.findViewById<Button>(R.id.btn_save_config)

                assertNotNull(deviceIdText.text)
                assertTrue(deviceIdText.text.toString().isNotBlank())

                urlInput.setText("https://pagos.ejemplo.com")
                tokenInput.setText("token-prueba-ui")
                saveButton.performClick()
            }
        }

        val config = ConfiguracionLocal(context)
        assertEquals("https://pagos.ejemplo.com", config.obtenerUrlServidor())
        assertEquals("token-prueba-ui", config.obtenerTokenApp())
    }

    @Test
    fun campoDeTokenNoSeGuardaEnSavedInstanceStateAlRecrear() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(ConfiguracionLocal.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        val secretoNoGuardado = "token-secreto-sin-guardar-123"
        ActivityScenario.launch(ConfigActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val urlInput = activity.findViewById<EditText>(R.id.et_server_url)
                val tokenInput = activity.findViewById<EditText>(R.id.et_token_app)
                assertFalse(tokenInput.isSaveEnabled)
                urlInput.setText("https://pagos.ejemplo.com")
                tokenInput.setText(secretoNoGuardado)

                val outState = Bundle()
                InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(activity, outState)
                assertFalse(bundleContieneTexto(outState, secretoNoGuardado))
            }

            scenario.recreate()
            scenario.onActivity { activity ->
                val urlInput = activity.findViewById<EditText>(R.id.et_server_url)
                val tokenInput = activity.findViewById<EditText>(R.id.et_token_app)
                assertEquals("https://pagos.ejemplo.com", urlInput.text.toString())
                assertEquals("", tokenInput.text.toString())
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun bundleContieneTexto(bundle: Bundle, needle: String): Boolean {
        for (key in bundle.keySet()) {
            val value = bundle.get(key)
            when (value) {
                is Bundle -> if (bundleContieneTexto(value, needle)) return true
                is CharSequence -> if (value.toString().contains(needle)) return true
                else -> if (value?.toString()?.contains(needle) == true) return true
            }
        }
        return false
    }

    @Test
    fun networkSecurityConfigDebugPermiteSoloEmuladorYLocalhost() {
        if (!BuildConfig.DEBUG) return
        val policy = android.security.NetworkSecurityPolicy.getInstance()
        assertFalse(policy.isCleartextTrafficPermitted)
        assertTrue(policy.isCleartextTrafficPermitted("10.0.2.2"))
        assertTrue(policy.isCleartextTrafficPermitted("localhost"))
        assertFalse(policy.isCleartextTrafficPermitted("127.0.0.1"))
        assertFalse(policy.isCleartextTrafficPermitted("pagos.ejemplo.com"))
        assertFalse(policy.isCleartextTrafficPermitted("sub.localhost"))
    }

    @Test
    fun presetsYCampoRetrasoConAplicarActualizanValorGuardadoYTextoActual() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences(ConfiguracionLocal.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        try {
            ActivityScenario.launch(ConfigActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val actualText = activity.findViewById<TextView>(R.id.tv_retraso_actual)
                    val input = activity.findViewById<EditText>(R.id.et_retraso_cancelacion_segundos)
                    val status = activity.findViewById<TextView>(R.id.tv_retraso_status)
                    val btn5s = activity.findViewById<Button>(R.id.btn_retraso_5s)
                    val btnInmediato = activity.findViewById<Button>(R.id.btn_retraso_inmediato)
                    val btnAplicar = activity.findViewById<Button>(R.id.btn_aplicar_retraso)

                    assertEquals(
                        activity.getString(R.string.retraso_actual_segundos_format, 10),
                        actualText.text.toString()
                    )

                    btn5s.performClick()
                    assertEquals(5, ConfiguracionLocal(context).obtenerRetrasoCancelacionSegundos())
                    assertEquals(
                        activity.getString(R.string.retraso_actual_segundos_format, 5),
                        actualText.text.toString()
                    )
                    assertEquals("5", input.text.toString())

                    btnInmediato.performClick()
                    assertEquals(0, ConfiguracionLocal(context).obtenerRetrasoCancelacionSegundos())
                    assertEquals(
                        activity.getString(R.string.retraso_actual_inmediato),
                        actualText.text.toString()
                    )

                    input.setText("45")
                    btnAplicar.performClick()
                    assertEquals(45, ConfiguracionLocal(context).obtenerRetrasoCancelacionSegundos())
                    assertEquals(
                        activity.getString(R.string.retraso_actual_segundos_format, 45),
                        actualText.text.toString()
                    )

                    input.setText("301")
                    btnAplicar.performClick()
                    assertEquals(45, ConfiguracionLocal(context).obtenerRetrasoCancelacionSegundos())
                    assertEquals(
                        activity.getString(R.string.retraso_actual_segundos_format, 45),
                        actualText.text.toString()
                    )
                    assertEquals(android.view.View.VISIBLE, status.visibility)
                }
            }
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
