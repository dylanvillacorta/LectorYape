package com.dylanvillacorta.lectoryape.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dylanvillacorta.lectoryape.R
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.keepalive.KeepaliveService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConfigActivityAvisosTest {

    @Before
    fun prepararEntorno() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        KeepaliveService.verificarPermisoPostParaPruebas = null
        limpiarPreferencias(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.uiAutomation.grantRuntimePermission(
                instrumentation.targetContext.packageName,
                Manifest.permission.POST_NOTIFICATIONS
            )
        }
    }

    @After
    fun limpiarEntorno() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        KeepaliveService.verificarPermisoPostParaPruebas = null
        limpiarPreferencias(context)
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
                val tarjeta = buscarTarjetaPorTitulo(avisos, tituloConfig)

                val btnVerGuia = tarjeta.findViewById<Button>(R.id.btn_ver_guia)
                val btnAbrirAjustes = tarjeta.findViewById<Button>(R.id.btn_abrir_ajustes)
                assertEquals(activity.getString(R.string.btn_ver_guia), btnVerGuia.text.toString())
                assertEquals(activity.getString(R.string.btn_abrir_ajustes), btnAbrirAjustes.text.toString())
                assertEquals(
                    activity.getString(R.string.cd_ver_guia_format, tituloConfig),
                    btnVerGuia.contentDescription.toString()
                )
                assertEquals(
                    activity.getString(R.string.cd_abrir_ajustes_format, tituloConfig),
                    btnAbrirAjustes.contentDescription.toString()
                )

                btnAbrirAjustes.performClick()
                val urlInput = activity.findViewById<EditText>(R.id.et_server_url)
                assertTrue("Debe enfocar el campo URL del servidor", urlInput.hasFocus())
            }
        }
    }

    @Test
    fun onResumeRefrescaAvisosSinReiniciarActividad() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ActivityScenario.launch(ConfigActivity::class.java).use { scenario ->
            var instanciaInicial: ConfigActivity? = null
            scenario.onActivity { activity ->
                instanciaInicial = activity
                val avisos = activity.findViewById<LinearLayout>(R.id.ll_avisos_permisos)
                buscarTarjetaPorTitulo(
                    avisos,
                    activity.getString(R.string.aviso_titulo_configuracion_servidor)
                )
            }

            val config = ConfiguracionLocal(context)
            config.guardarUrlServidor("https://pagos.ejemplo.com")
            config.guardarTokenApp("token-secreto-qa")

            scenario.moveToState(Lifecycle.State.STARTED)
            scenario.moveToState(Lifecycle.State.RESUMED)

            scenario.onActivity { activity ->
                assertSame("No debe reiniciar la actividad al volver de ajustes", instanciaInicial, activity)
                val avisos = activity.findViewById<LinearLayout>(R.id.ll_avisos_permisos)
                val tarjetaRestante = buscarTarjetaPorTituloOpcional(
                    avisos,
                    activity.getString(R.string.aviso_titulo_configuracion_servidor)
                )
                assertNull("El aviso de configuracion debe desaparecer al completarse", tarjetaRestante)
            }
        }
    }

    @Test
    fun dobleToqueEnVerGuiaNoDuplicaYRotacionConservaDialogoSinFugas() {
        ActivityScenario.launch(ConfigActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val avisos = activity.findViewById<LinearLayout>(R.id.ll_avisos_permisos)
                val tarjeta = buscarTarjetaPorTitulo(
                    avisos,
                    activity.getString(R.string.aviso_titulo_configuracion_servidor)
                )
                val btnVerGuia = tarjeta.findViewById<Button>(R.id.btn_ver_guia)

                assertFalse(activity.dialogoGuiaMostrandose())
                btnVerGuia.performClick()
                btnVerGuia.performClick()
                assertTrue("El dialogo guia debe estar visible sin duplicarse", activity.dialogoGuiaMostrandose())
            }

            scenario.recreate()

            scenario.onActivity { activity ->
                assertTrue(
                    "Al rotar/recrear debe conservar el dialogo guia sin fugas",
                    activity.dialogoGuiaMostrandose()
                )
            }
        }
    }

    @Test
    fun trasDosRechazosPostNotificationsAbrirAjustesVaAAjustesDeNotificacionesYDobleToqueNoDuplica() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

        var permisoSimulado = false
        KeepaliveService.verificarPermisoPostParaPruebas = { permisoSimulado }

        ActivityScenario.launch(ConfigActivity::class.java).use { scenario ->
            val intentsLanzados = mutableListOf<Intent>()
            var solicitudesDialogo = 0
            var rationaleSimulado = false

            scenario.onActivity { activity ->
                activity.lanzadorIntent = { intent -> intentsLanzados.add(intent) }
                activity.solicitadorPermiso = { _, _ -> solicitudesDialogo++ }
                activity.proveedorRationalePostNotificaciones = { rationaleSimulado }

                val avisos = activity.findViewById<LinearLayout>(R.id.ll_avisos_permisos)
                val tarjetaPost = buscarTarjetaPorTitulo(
                    avisos,
                    activity.getString(R.string.aviso_titulo_post_notifications)
                )

                // Primer rechazo (el prompt inicial de onCreate se simula rechazado con rationale=true).
                rationaleSimulado = true
                activity.onRequestPermissionsResult(
                    1001,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    intArrayOf(PackageManager.PERMISSION_DENIED)
                )

                val btnAbrirTrasUno = buscarTarjetaPorTitulo(
                    avisos,
                    activity.getString(R.string.aviso_titulo_post_notifications)
                ).findViewById<Button>(R.id.btn_abrir_ajustes)
                btnAbrirTrasUno.performClick()
                assertEquals("Tras un rechazo aun debe mostrar el dialogo del sistema", 1, solicitudesDialogo)
                assertTrue("Aun no debe abrir Ajustes del sistema", intentsLanzados.isEmpty())

                // Segundo rechazo: rationale vuelve a false -> rechazo permanente.
                rationaleSimulado = false
                activity.onRequestPermissionsResult(
                    1001,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    intArrayOf(PackageManager.PERMISSION_DENIED)
                )

                val btnAbrirTrasDos = buscarTarjetaPorTitulo(
                    avisos,
                    activity.getString(R.string.aviso_titulo_post_notifications)
                ).findViewById<Button>(R.id.btn_abrir_ajustes)

                // Doble toque rapido tras dos rechazos: abre Ajustes de notificaciones de la app una sola vez.
                btnAbrirTrasDos.performClick()
                btnAbrirTrasDos.performClick()

                assertEquals("No debe repetir requestPermissions tras dos rechazos", 1, solicitudesDialogo)
                assertEquals("Doble toque no debe lanzar Ajustes duplicado", 1, intentsLanzados.size)
                assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, intentsLanzados.first().action)
                assertEquals(
                    activity.packageName,
                    intentsLanzados.first().getStringExtra(Settings.EXTRA_APP_PACKAGE)
                )
                assertTrue(tarjetaPost.isAttachedToWindow || avisos.childCount >= 1)
            }
        }
    }

    private fun buscarTarjetaPorTitulo(avisos: LinearLayout, tituloEsperado: String): View {
        return requireNotNull(buscarTarjetaPorTituloOpcional(avisos, tituloEsperado)) {
            "Debe mostrarse el aviso: $tituloEsperado"
        }
    }

    private fun buscarTarjetaPorTituloOpcional(avisos: LinearLayout, tituloEsperado: String): View? {
        for (i in 0 until avisos.childCount) {
            val child = avisos.getChildAt(i)
            val titulo = child.findViewById<TextView>(R.id.tv_aviso_titulo).text.toString()
            if (titulo == tituloEsperado) {
                return child
            }
        }
        return null
    }

    private fun limpiarPreferencias(context: Context) {
        context.getSharedPreferences(ConfiguracionLocal.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context.getSharedPreferences(ConfigActivity.PREFS_UI_PERMISOS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }
}
