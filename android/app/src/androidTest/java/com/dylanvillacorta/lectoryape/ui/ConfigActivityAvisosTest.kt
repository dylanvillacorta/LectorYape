package com.dylanvillacorta.lectoryape.ui

import android.Manifest
import android.content.Context
import android.os.Build
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dylanvillacorta.lectoryape.R
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConfigActivityAvisosTest {

    @Before
    fun prepararEntorno() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(ConfiguracionLocal.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.uiAutomation.grantRuntimePermission(
                instrumentation.targetContext.packageName,
                Manifest.permission.POST_NOTIFICATIONS
            )
        }
    }

    @Test
    fun muestraListaDeAvisosCuandoFaltanRequisitosYEnfocaFormularioDesdeAjustes() {
        ActivityScenario.launch(ConfigActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val avisos = activity.findViewById<LinearLayout>(R.id.ll_avisos_permisos)
                val todoListo = activity.findViewById<TextView>(R.id.tv_permisos_todo_listo)

                assertEquals(View.VISIBLE, avisos.visibility)
                assertEquals(View.GONE, todoListo.visibility)
                assertTrue("Debe mostrar al menos un aviso", avisos.childCount >= 1)

                val tituloConfig = activity.getString(R.string.aviso_titulo_configuracion_servidor)
                var tarjetaConfig: View? = null
                for (i in 0 until avisos.childCount) {
                    val child = avisos.getChildAt(i)
                    val titulo = child.findViewById<TextView>(R.id.tv_aviso_titulo).text.toString()
                    if (titulo == tituloConfig) {
                        tarjetaConfig = child
                        break
                    }
                }
                val tarjeta = requireNotNull(tarjetaConfig) {
                    "Debe mostrarse el aviso de configuracion de servidor"
                }

                val btnVerGuia = tarjeta.findViewById<Button>(R.id.btn_ver_guia)
                val btnAbrirAjustes = tarjeta.findViewById<Button>(R.id.btn_abrir_ajustes)
                assertEquals(activity.getString(R.string.btn_ver_guia), btnVerGuia.text.toString())
                assertEquals(activity.getString(R.string.btn_abrir_ajustes), btnAbrirAjustes.text.toString())

                btnAbrirAjustes.performClick()
                val urlInput = activity.findViewById<EditText>(R.id.et_server_url)
                assertTrue("Debe enfocar el campo URL del servidor", urlInput.hasFocus())
            }
        }
    }
}
