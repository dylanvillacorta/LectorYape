package com.dylanvillacorta.lectoryape

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Parcelable
import android.service.notification.StatusBarNotification
import android.text.SpannableString
import android.text.style.StyleSpan
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.EstadoPago
import com.dylanvillacorta.lectoryape.data.IdempotenciaPagos
import com.dylanvillacorta.lectoryape.data.LectorYapeDatabase
import com.dylanvillacorta.lectoryape.data.PagoDao
import com.dylanvillacorta.lectoryape.data.PagoEntity
import com.dylanvillacorta.lectoryape.listener.EncoladorPublicacion
import com.dylanvillacorta.lectoryape.listener.LimpiadorNotificaciones
import com.dylanvillacorta.lectoryape.listener.NotificationLogFormatter
import com.dylanvillacorta.lectoryape.listener.NotificationRecordExtractor
import com.dylanvillacorta.lectoryape.listener.ProcesadorNotificacion
import com.dylanvillacorta.lectoryape.listener.ProcesadorPagoRoom
import com.dylanvillacorta.lectoryape.listener.ResultadoProcesamiento
import com.dylanvillacorta.lectoryape.listener.YapeNotificationListenerService
import com.dylanvillacorta.lectoryape.sync.EncoladorLimpieza
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YapeNotificationListenerServiceTest {

    @Test
    fun servicioDeclaradoConPermisoBindNotificationListener() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val component = ComponentName(context, YapeNotificationListenerService::class.java)
        val packageManager = context.packageManager

        val serviceInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getServiceInfo(component, PackageManager.ComponentInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getServiceInfo(component, 0)
        }

        assertEquals(
            Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE,
            serviceInfo.permission
        )
        assertTrue(serviceInfo.exported)
    }

    @Test
    fun extractorToleraExtrasNulos() {
        val notif = Notification()
        notif.extras = null

        val record = NotificationRecordExtractor.fromNotification(
            packageName = "com.bcp.innovacxion.yapeapp",
            key = "key-null-extras",
            id = 1,
            tag = null,
            postTimeMs = 1795791930000L,
            isOngoing = false,
            isClearable = true,
            notification = notif
        )

        assertTrue(record.extras.isEmpty())
        val lines = NotificationLogFormatter.formatFullNotification(record)
        assertTrue(lines.any { it == "titulo=<null>" })
    }

    @Test
    fun extractorToleraBitmapSpansBundlesAnidadosYParcelableQueFalla() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val spannedTitle = SpannableString("Yape!").apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, 0)
        }
        val spannedText = SpannableString("María Núñez te envió S/ 88.50").apply {
            setSpan(StyleSpan(Typeface.ITALIC), 0, 5, 0)
        }
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val nestedBundle = Bundle().apply {
            putString("origen", "car")
            putBundle("subNivel", Bundle().apply { putInt("codigo", 7) })
        }

        val extras = Bundle().apply {
            putCharSequence(Notification.EXTRA_TITLE, spannedTitle)
            putCharSequence(Notification.EXTRA_TEXT, spannedText)
            putCharSequence(Notification.EXTRA_BIG_TEXT, "Detalle: ${"Pago S/ 88.50 ".repeat(350)}")
            putParcelable("custom.bitmap", bitmap)
            putBundle("custom.nested", nestedBundle)
            putParcelable("custom.parcelable", ThrowingToStringParcelable("ok"))
        }

        val notif = Notification.Builder(context, "test")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setExtras(extras)
            .build()

        val record = NotificationRecordExtractor.fromNotification(
            packageName = "com.bcp.innovacxion.yapeapp",
            key = "key-complex",
            id = 2,
            tag = "yape",
            postTimeMs = 1795791930000L,
            isOngoing = false,
            isClearable = true,
            notification = notif
        )

        val lines = NotificationLogFormatter.formatFullNotification(record)
        val joined = lines.joinToString("") { line ->
            line.replaceFirst(Regex("^\\[\\d+/\\d+] "), "")
        }

        assertTrue(joined.contains("titulo=Yape!"))
        assertTrue(joined.contains("texto=María Núñez te envió S/ 88.50"))
        assertTrue(joined.contains("bigText=Detalle: ${"Pago S/ 88.50 ".repeat(350)}"))
        assertTrue(joined.contains("Bitmap(8x8"))
        assertTrue(joined.contains("origen (String)=car"))
        assertTrue(joined.contains("codigo (Integer)=7"))
        assertTrue(joined.contains("IllegalStateException"))
        lines.forEach { line ->
            assertTrue(line.length <= NotificationLogFormatter.MAX_LOG_LINE_LENGTH)
        }
        bitmap.recycle()
    }

    @Test
    fun extractorToleraBundleConBadParcelableAlDesparcelar() {
        val rawBundle = Bundle().apply {
            putParcelable("roto", ThrowingUnparcelParcelable())
        }
        val parcel = Parcel.obtain()
        val unparceledBundle = try {
            rawBundle.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            Bundle.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }

        // Al leer keySet()/get() con el ClassLoader por defecto o fallar unparcel, no debe lanzar.
        val extracted = NotificationRecordExtractor.extractExtrasMap(unparceledBundle)
        assertTrue(extracted.isNotEmpty())
    }

    @Test
    fun cancelaSoloNotificacionSimuladaDeShellYMantieneOtraApp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val targetContext = instrumentation.targetContext
        val component = "${targetContext.packageName}/${YapeNotificationListenerService::class.java.name}"

        val notificationManager = targetContext.getSystemService(NotificationManager::class.java)
        val channelId = "test-otra-app"
        notificationManager.createNotificationChannel(
            NotificationChannel(channelId, "Pruebas otra app", NotificationManager.IMPORTANCE_DEFAULT)
        )

        val otraAppNotifId = 9901
        val shellTagPosted = "yape-test-b08-posted-${System.currentTimeMillis()}"
        val shellTagConnected = "yape-test-b08-conn-${System.currentTimeMillis()}"
        var procesadorOriginal: ProcesadorNotificacion? = null

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runShellCommand(
                    uiAutomation,
                    "pm grant ${targetContext.packageName} ${Manifest.permission.POST_NOTIFICATIONS}"
                )
            }

            // Asegurar estado inicial desconectado y publicar una notificacion pendiente antes de enlazar
            // para verificar la red de seguridad de onListenerConnected().
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            assertTrue(
                "El servicio debio desconectarse antes de la prueba",
                esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
            )

            // 1. Publicar una notificacion desde otro paquete (la propia app debug, distinta a Yape y shell).
            val otraAppNotif = Notification.Builder(targetContext, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Otra app")
                .setContentText("Mensaje de prueba que no debe cancelarse")
                .build()
            notificationManager.notify(otraAppNotifId, otraAppNotif)

            assertTrue(
                "La notificacion de otra app debe estar activa inicialmente",
                esperarCondicion(timeoutMs = 5000) {
                    notificationManager.activeNotifications.any { it.id == otraAppNotifId }
                }
            )

            // Publicar una notificacion simulada acumulada antes de permitir el listener.
            val salidaConn = runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext 'Ana Torres te envio un pago por S/ 15.00. El cod. de seguridad es: 111' " +
                    "-t 'Confirmación de Pago' $shellTagConnected 'Ana Torres te envio un pago por S/ 15.00. El cod. de seguridad es: 111' 2>&1"
            )
            assertTrue(
                "La notificacion acumulada ($shellTagConnected) debe estar activa antes de conectar. Salida: $salidaConn",
                esperarCondicion(timeoutMs = 5000) {
                    notificacionShellActiva(uiAutomation, shellTagConnected)
                }
            )

            // 2. Habilitar el listener y esperar deterministamente a que onListenerConnected() complete.
            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                "El NotificationListenerService debio conectarse dentro del tiempo limite",
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )

            // La red de seguridad de onListenerConnected() debio cancelar la notificacion acumulada.
            assertTrue(
                "La notificacion acumulada ($shellTagConnected) debio cancelarse en onListenerConnected",
                esperarCondicion(timeoutMs = 16000) {
                    !notificacionShellActiva(uiAutomation, shellTagConnected)
                }
            )

            // 3. Registrar tags procesados y publicar una notificacion simulada en caliente (onNotificationPosted).
            val servicioActivo = YapeNotificationListenerService.obtenerInstanciaActiva()
            assertTrue("Debe existir instancia activa del servicio conectado", servicioActivo != null)
            val tagsProcesados = CopyOnWriteArrayList<String?>()
            val original = servicioActivo!!.procesador
            procesadorOriginal = original
            servicioActivo.procesador = ProcesadorNotificacion { sbn ->
                tagsProcesados.add(sbn.tag)
                original.procesar(sbn)
            }

            val salidaPosted = runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext 'Juan Perez te envio un pago por S/ 25.50. El cod. de seguridad es: 222' " +
                    "-t 'Confirmación de Pago' $shellTagPosted 'Juan Perez te envio un pago por S/ 25.50. El cod. de seguridad es: 222' 2>&1"
            )
            assertTrue(
                "cmd notification post no debio fallar. Salida: $salidaPosted",
                !salidaPosted.contains("Error", ignoreCase = true) &&
                    !salidaPosted.contains("Unknown", ignoreCase = true)
            )

            // 4. Comprobar que el listener proceso la simulada y desaparece de las activas.
            assertTrue(
                "El listener debio procesar la notificacion simulada ($shellTagPosted)",
                esperarCondicion(timeoutMs = 10000) { tagsProcesados.contains(shellTagPosted) }
            )
            val shellCancelada = esperarCondicion(timeoutMs = 16000) {
                !notificacionShellActiva(uiAutomation, shellTagPosted)
            }
            assertTrue(
                "La notificacion simulada ($shellTagPosted) debio ser cancelada tras procesarse",
                shellCancelada
            )

            // 5. Llamar cancelNotification sobre una key inexistente no debe lanzar excepcion.
            servicioActivo.cancelNotification("0|com.bcp.innovacxion.yapeapp|999999|inexistente|1")

            // 6. Comprobar que la de la otra app sigue presente intacta.
            assertTrue(
                "La notificacion de otra app ($otraAppNotifId) no debio cancelarse",
                notificationManager.activeNotifications.any { it.id == otraAppNotifId }
            )
        } finally {
            procesadorOriginal?.let { original ->
                YapeNotificationListenerService.obtenerInstanciaActiva()?.procesador = original
            }
            limpiarNotificacionesShellSiQuedan(shellTagPosted, shellTagConnected)
            notificationManager.cancel(otraAppNotifId)
            notificationManager.deleteNotificationChannel(channelId)
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    @Test
    fun persistePagoEnRoomAntesDeCancelarYEvitaDuplicados() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val targetContext = instrumentation.targetContext
        val component = "${targetContext.packageName}/${YapeNotificationListenerService::class.java.name}"
        val db = LectorYapeDatabase.getInstance(targetContext)
        val dao = db.pagoDao()
        val deviceId = ConfiguracionLocal(targetContext).obtenerDeviceId()

        val shellTag = "yape-test-b10-${System.currentTimeMillis()}"
        var procesadorOriginal: ProcesadorNotificacion? = null
        var encoladorOriginal: EncoladorPublicacion? = null

        try {
            db.clearAllTables()

            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            assertTrue(
                "El servicio debio desconectarse antes de la prueba",
                esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
            )

            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                "El NotificationListenerService debio conectarse",
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )

            val servicioActivo = YapeNotificationListenerService.obtenerInstanciaActiva()
            assertTrue("Debe existir instancia activa del servicio", servicioActivo != null)

            val sbnCapturado = AtomicReference<StatusBarNotification?>(null)
            val clavesEncoladas = CopyOnWriteArrayList<String>()

            encoladorOriginal = servicioActivo!!.encoladorPublicacion
            servicioActivo.encoladorPublicacion = EncoladorPublicacion { clave ->
                clavesEncoladas.add(clave)
            }

            val original = servicioActivo.procesador
            procesadorOriginal = original
            servicioActivo.procesador = ProcesadorNotificacion { sbn ->
                if (sbn.tag == shellTag) {
                    sbnCapturado.compareAndSet(null, sbn)
                }
                original.procesar(sbn)
            }

            val textoSimulado = "María Núñez te envió un pago por S/ 1,250.5. El cód. de seguridad es: 123"
            val salidaPosted = runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext '$textoSimulado' " +
                    "-t 'Confirmación de Pago' $shellTag '$textoSimulado' 2>&1"
            )
            assertTrue(
                "cmd notification post no debio fallar. Salida: $salidaPosted",
                !salidaPosted.contains("Error", ignoreCase = true) &&
                    !salidaPosted.contains("Unknown", ignoreCase = true)
            )

            assertTrue(
                "La notificacion simulada ($shellTag) debio cancelarse tras guardarse en Room",
                esperarCondicion(timeoutMs = 16000) {
                    sbnCapturado.get() != null && !notificacionShellActiva(uiAutomation, shellTag)
                }
            )

            val sbn = sbnCapturado.get()!!
            val claveEsperada = IdempotenciaPagos.calcularClave(
                deviceId = deviceId,
                notifKey = sbn.key,
                postTime = sbn.postTime
            )

            val pendientes = runBlocking { dao.obtenerPorEstadoOrdenado() }
            assertEquals(1, pendientes.size)
            val pago = pendientes.first()
            assertEquals(claveEsperada, pago.clave)
            assertEquals(sbn.key, pago.notifKey)
            assertEquals(sbn.postTime, pago.postTime)
            assertEquals("María Núñez", pago.remitente)
            assertEquals("1250.50", pago.monto)
            assertEquals("Confirmación de Pago\n$textoSimulado", pago.textoCrudo)
            assertEquals(EstadoPago.PENDIENTE, pago.estado)
            assertEquals(listOf(claveEsperada), clavesEncoladas.toList())

            // Publicar dos veces con la misma key y postTime no debe crear dos filas.
            servicioActivo.onNotificationPosted(sbn)
            Thread.sleep(500)
            val totalPendientes = runBlocking { dao.contarPorEstado(EstadoPago.PENDIENTE) }
            assertEquals(1, totalPendientes)
        } finally {
            YapeNotificationListenerService.obtenerInstanciaActiva()?.let { servicio ->
                procesadorOriginal?.let { servicio.procesador = it }
                encoladorOriginal?.let { servicio.encoladorPublicacion = it }
            }
            limpiarNotificacionesShellSiQuedan(shellTag)
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    @Test
    fun procesaFormatoRealDeYapeEIgnoraResumenDeGrupoVacio() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val targetContext = instrumentation.targetContext
        val component = "${targetContext.packageName}/${YapeNotificationListenerService::class.java.name}"
        val db = LectorYapeDatabase.getInstance(targetContext)
        val dao = db.pagoDao()

        val shellTag = "yape-test-b18-${System.currentTimeMillis()}"
        val shellTagSinEsquema = "$shellTag-sinesquema"
        var procesadorOriginal: ProcesadorNotificacion? = null
        var encoladorOriginal: EncoladorPublicacion? = null
        var canceladorOriginal: ((String) -> Unit)? = null

        try {
            db.clearAllTables()

            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            assertTrue(
                "El servicio debio desconectarse antes de la prueba",
                esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
            )

            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                "El NotificationListenerService debio conectarse",
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )

            val servicioActivo = YapeNotificationListenerService.obtenerInstanciaActiva()!!
            val sbnCapturado = AtomicReference<StatusBarNotification?>(null)
            val sbnSinEsquemaCapturado = AtomicReference<StatusBarNotification?>(null)
            val keysProcesadas = CopyOnWriteArrayList<String?>()
            val keysCanceladas = CopyOnWriteArrayList<String>()

            encoladorOriginal = servicioActivo.encoladorPublicacion
            servicioActivo.encoladorPublicacion = EncoladorPublicacion { _ -> }

            val originalCancelador = servicioActivo.cancelador
            canceladorOriginal = originalCancelador
            servicioActivo.cancelador = { key ->
                keysCanceladas.add(key)
                originalCancelador.invoke(key)
            }

            val original = servicioActivo.procesador
            procesadorOriginal = original
            servicioActivo.procesador = ProcesadorNotificacion { sbn ->
                keysProcesadas.add(sbn.key)
                if (sbn.tag == shellTag) {
                    sbnCapturado.compareAndSet(null, sbn)
                }
                if (sbn.tag == shellTagSinEsquema) {
                    sbnSinEsquemaCapturado.compareAndSet(null, sbn)
                }
                original.procesar(sbn)
            }

            val textoReal = "Marta Rio* te envió un pago por S/ 0.1. El cód. de seguridad es: 264"
            val salidaPosted = runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext '$textoReal' " +
                    "-t 'Confirmación de Pago' $shellTag '$textoReal' 2>&1"
            )
            assertTrue(
                "cmd notification post no debio fallar. Salida: $salidaPosted",
                !salidaPosted.contains("Error", ignoreCase = true) &&
                    !salidaPosted.contains("Unknown", ignoreCase = true)
            )

            assertTrue(
                "La notificacion real ($shellTag) debio cancelarse tras guardarse en Room",
                esperarCondicion(timeoutMs = 16000) {
                    sbnCapturado.get() != null && !notificacionShellActiva(uiAutomation, shellTag)
                }
            )

            // Enviar resumen de grupo vacio (como el ranker_group que publica Android para Yape).
            val notifResumen = Notification.Builder(targetContext, "test-group")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setGroup("ranker_group")
                .setGroupSummary(true)
                .build()
            assertTrue(
                "La notificacion de prueba debe tener FLAG_GROUP_SUMMARY",
                (notifResumen.flags and Notification.FLAG_GROUP_SUMMARY) != 0
            )
            @Suppress("DEPRECATION")
            val sbnResumen = StatusBarNotification(
                "com.bcp.innovacxion.yapeapp",
                "com.bcp.innovacxion.yapeapp",
                Int.MAX_VALUE,
                "ranker_group",
                android.os.Process.myUid(),
                0,
                0,
                notifResumen,
                android.os.Process.myUserHandle(),
                System.currentTimeMillis()
            )
            servicioActivo.onNotificationPosted(sbnResumen)
            Thread.sleep(500)

            val pendientes = runBlocking { dao.obtenerPorEstadoOrdenado() }
            assertEquals(1, pendientes.size)
            val pago = pendientes.first()
            assertEquals("Marta Rio*", pago.remitente)
            assertEquals("0.10", pago.monto)
            assertEquals("264", pago.codigo)
            assertEquals(
                com.dylanvillacorta.lectoryape.esquemas.CatalogoEsquemas.YAPE_PAGO_CON_CODIGO_V1.id,
                pago.esquema
            )
            assertEquals("Confirmación de Pago\n$textoReal", pago.textoCrudo)
            assertFalse(
                "El resumen de grupo no debe llegar al procesador",
                keysProcesadas.contains(sbnResumen.key)
            )
            assertFalse(
                "El resumen de grupo no debe cancelarse",
                keysCanceladas.contains(sbnResumen.key)
            )

            // Notificacion vacia de Yape (sin titulo, texto ni bigText) se ignora sin guardar ni cancelar.
            val notifVacia = Notification.Builder(targetContext, "test-group")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .build()
            @Suppress("DEPRECATION")
            val sbnVacia = StatusBarNotification(
                "com.bcp.innovacxion.yapeapp",
                "com.bcp.innovacxion.yapeapp",
                8801,
                null,
                android.os.Process.myUid(),
                0,
                0,
                notifVacia,
                android.os.Process.myUserHandle(),
                System.currentTimeMillis()
            )
            servicioActivo.onNotificationPosted(sbnVacia)
            Thread.sleep(300)
            assertEquals(1, runBlocking { dao.obtenerPorEstadoOrdenado() }.size)
            assertFalse("La notificacion vacia no debe llegar al procesador", keysProcesadas.contains(sbnVacia.key))
            assertFalse("La notificacion vacia no debe cancelarse", keysCanceladas.contains(sbnVacia.key))

            // Notificacion de Yape con titulo de pago pero texto que no encaja en ningun esquema (PAQUETE_SIN_ESQUEMA):
            // se guarda con remitente y monto nulos y textoCrudo intacto, y luego se cancela.
            val textoSinEsquema = "Pago recibido por canal desconocido 20%"
            val salidaSinEsquema = runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext '$textoSinEsquema' " +
                    "-t 'Confirmación de Pago' $shellTagSinEsquema '$textoSinEsquema' 2>&1"
            )
            assertTrue(
                "cmd notification post no debio fallar. Salida: $salidaSinEsquema",
                !salidaSinEsquema.contains("Error", ignoreCase = true) &&
                    !salidaSinEsquema.contains("Unknown", ignoreCase = true)
            )
            assertTrue(
                "La notificacion PAQUETE_SIN_ESQUEMA ($shellTagSinEsquema) debio guardarse y cancelarse",
                esperarCondicion(timeoutMs = 16000) {
                    sbnSinEsquemaCapturado.get() != null &&
                        !notificacionShellActiva(uiAutomation, shellTagSinEsquema) &&
                        runBlocking { dao.obtenerPorEstadoOrdenado().size == 2 }
                }
            )
            val todos = runBlocking { dao.obtenerPorEstadoOrdenado() }
            assertEquals(2, todos.size)
            val sinEsquema = todos.first { it.textoCrudo.contains(textoSinEsquema) }
            assertEquals(null, sinEsquema.remitente)
            assertEquals(null, sinEsquema.monto)
            assertEquals(null, sinEsquema.codigo)
            assertEquals(PagoEntity.ESQUEMA_PAQUETE_SIN_ESQUEMA, sinEsquema.esquema)
            assertEquals("Confirmación de Pago\n$textoSinEsquema", sinEsquema.textoCrudo)
        } finally {
            YapeNotificationListenerService.obtenerInstanciaActiva()?.let { servicio ->
                procesadorOriginal?.let { servicio.procesador = it }
                encoladorOriginal?.let { servicio.encoladorPublicacion = it }
                canceladorOriginal?.let { servicio.cancelador = it }
            }
            limpiarNotificacionesShellSiQuedan(shellTag, "$shellTag-sinesquema")
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    @Test
    fun getActiveNotificationsIgnoraResumenDeGrupoRealDeAndroidSinPerderPagos() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val targetContext = instrumentation.targetContext
        val component = "${targetContext.packageName}/${YapeNotificationListenerService::class.java.name}"
        val db = LectorYapeDatabase.getInstance(targetContext)
        val dao = db.pagoDao()
        val prefix = "yape-test-group-${System.currentTimeMillis()}"
        val tags = (1..4).map { "$prefix-$it" }

        try {
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            assertTrue(
                "El servicio debio desconectarse antes de la prueba",
                esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
            )

            // Publicar 4 notificaciones reales simuladas mientras el listener esta desconectado
            // para que Android cree automaticamente el resumen ranker_group (FLAG_GROUP_SUMMARY).
            tags.forEachIndexed { idx, tag ->
                val n = idx + 1
                val texto = "Cliente Grupo $n* te envió un pago por S/ $n.5. El cód. de seguridad es: 10$n"
                val out = runShScript(
                    uiAutomation,
                    "cmd notification post -S bigtext --bigtext '$texto' -t 'Confirmación de Pago' $tag '$texto' 2>&1"
                )
                assertTrue(
                    "cmd notification post no debio fallar. Salida: $out",
                    !out.contains("Error", ignoreCase = true) && !out.contains("Unknown", ignoreCase = true)
                )
            }

            assertTrue(
                "Deben existir las 4 notificaciones y el resumen ranker_group de Android",
                esperarCondicion(timeoutMs = 5000) {
                    val dump = runShellCommand(uiAutomation, "dumpsys notification --noredact")
                    tags.all { dump.contains(it) } && dump.contains("ranker_group")
                }
            )

            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                "El NotificationListenerService debio conectarse",
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )

            // Al conectarse, getActiveNotifications() procesa y cancela solo los 4 pagos;
            // el resumen de grupo no genera fila extra y Android retira ranker_group sin errores.
            assertTrue(
                "Las 4 notificaciones debieron guardarse y cancelarse sin contar ranker_group",
                esperarCondicion(timeoutMs = 16000) {
                    tags.none { notificacionShellActiva(uiAutomation, it) } &&
                        runBlocking { dao.obtenerPorEstadoOrdenado().size == 4 }
                }
            )
            Thread.sleep(500)
            val guardados = runBlocking { dao.obtenerPorEstadoOrdenado() }
            assertEquals(4, guardados.size)
            assertTrue(
                guardados.all { pago ->
                    val rem = pago.remitente
                    rem != null && rem.startsWith("Cliente Grupo ") && rem.endsWith("*")
                }
            )
        } finally {
            limpiarNotificacionesShellSiQuedan(*tags.toTypedArray())
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    @Test
    fun errorDeRoomDevuelveFallidoYNoCancelaNotificacion() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val targetContext = instrumentation.targetContext
        val component = "${targetContext.packageName}/${YapeNotificationListenerService::class.java.name}"

        val shellTag = "yape-test-room-fail-${System.currentTimeMillis()}"
        var procesadorOriginal: ProcesadorNotificacion? = null

        try {
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            assertTrue(
                "El servicio debio desconectarse antes de la prueba",
                esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
            )

            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                "El NotificationListenerService debio conectarse",
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )

            val servicioActivo = YapeNotificationListenerService.obtenerInstanciaActiva()!!
            val encoladorLlamado = AtomicBoolean(false)
            val procesadoEnHiloPrincipal = AtomicBoolean(true)
            val procesadorFallo = ProcesadorPagoRoom(
                daoProvider = {
                    object : PagoDao {
                        override suspend fun insertarSiNoExiste(pago: PagoEntity): Long {
                            procesadoEnHiloPrincipal.set(
                                Thread.currentThread() == Looper.getMainLooper().thread
                            )
                            throw IllegalStateException("Error simulado de Room")
                        }

                        override suspend fun existePorClave(clave: String): Boolean = false
                        override suspend fun obtenerPorClave(clave: String): PagoEntity? = null
                        override suspend fun obtenerPorEstadoOrdenado(estado: EstadoPago): List<PagoEntity> = emptyList()
                        override suspend fun marcarPublicado(clave: String, seqServidor: Long, publicadoEn: Long): Int = 0
                        override suspend fun contarPorEstado(estado: EstadoPago): Int = 0
                        override fun observarRecientes(limite: Int): kotlinx.coroutines.flow.Flow<List<PagoEntity>> =
                            kotlinx.coroutines.flow.emptyFlow()
                        override fun observarPorRango(
                            desdeMs: Long,
                            hastaMs: Long
                        ): kotlinx.coroutines.flow.Flow<List<PagoEntity>> =
                            kotlinx.coroutines.flow.emptyFlow()
                        override suspend fun borrarPublicadosAnterioresA(corteEnMs: Long): Int = 0
                    }
                },
                configuracionProvider = { ConfiguracionLocal(targetContext) },
                encoladorProvider = { EncoladorPublicacion { encoladorLlamado.set(true) } }
            )

            val intentado = AtomicBoolean(false)
            procesadorOriginal = servicioActivo.procesador
            servicioActivo.procesador = ProcesadorNotificacion { sbn ->
                val res = procesadorFallo.procesar(sbn)
                if (sbn.tag == shellTag) {
                    intentado.set(true)
                }
                res
            }

            runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext 'Ana Torres te envio un pago por S/ 15.00. El cod. de seguridad es: 111' " +
                    "-t 'Confirmación de Pago' $shellTag 'Ana Torres te envio un pago por S/ 15.00. El cod. de seguridad es: 111' 2>&1"
            )

            assertTrue(
                "El procesador debio intentar persistir la notificacion ($shellTag)",
                esperarCondicion(timeoutMs = 10000) { intentado.get() }
            )
            Thread.sleep(400)

            assertFalse("Room nunca debe ejecutarse en el hilo principal", procesadoEnHiloPrincipal.get())
            assertFalse("No debe encolar publicacion si fallo Room", encoladorLlamado.get())
            assertTrue(
                "La notificacion ($shellTag) NO debe cancelarse si falla Room",
                notificacionShellActiva(uiAutomation, shellTag)
            )
        } finally {
            YapeNotificationListenerService.obtenerInstanciaActiva()?.let { servicio ->
                procesadorOriginal?.let { servicio.procesador = it }
            }
            limpiarNotificacionesShellSiQuedan(shellTag)
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    @Test
    fun onDestroyCancelaScopeSinCancelarNotificacionYRedDeSeguridadLaRecuperaAlReconectar() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val targetContext = instrumentation.targetContext
        val component = "${targetContext.packageName}/${YapeNotificationListenerService::class.java.name}"
        val db = LectorYapeDatabase.getInstance(targetContext)

        val shellTag = "yape-test-destroy-${System.currentTimeMillis()}"

        try {
            db.clearAllTables()

            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            assertTrue(
                "El servicio debio desconectarse antes de la prueba",
                esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
            )

            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                "El servicio debio conectarse",
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )

            val servicioActivo = YapeNotificationListenerService.obtenerInstanciaActiva()!!
            val cancelacionesTrasDestroy = AtomicBoolean(false)
            servicioActivo.cancelador = { _ -> cancelacionesTrasDestroy.set(true) }

            // Simular destruccion del servicio: cancela serviceScope antes de que llegue otra notificacion.
            instrumentation.runOnMainSync {
                servicioActivo.onDestroy()
            }

            // Desconectar y publicar la notificacion mientras el servicio esta destruido/desconectado.
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            val textoSimulado = "Carlos Ruiz te envió un pago por S/ 33.00. El cód. de seguridad es: 456"
            runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext '$textoSimulado' " +
                    "-t 'Confirmación de Pago' $shellTag '$textoSimulado' 2>&1"
            )
            assertTrue(
                "La notificacion ($shellTag) debe permanecer activa sin cancelar mientras el servicio no esta conectado",
                esperarCondicion(timeoutMs = 5000) { notificacionShellActiva(uiAutomation, shellTag) }
            )
            assertFalse(cancelacionesTrasDestroy.get())

            // Al reconectar, la red de seguridad de onListenerConnected la persiste y la cancela.
            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                "El servicio debio reconectarse",
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )
            assertTrue(
                "La red de seguridad debio cancelar la notificacion ($shellTag) tras guardarla",
                esperarCondicion(timeoutMs = 16000) { !notificacionShellActiva(uiAutomation, shellTag) }
            )

            val pendientes = runBlocking { db.pagoDao().obtenerPorEstadoOrdenado() }
            assertEquals(1, pendientes.size)
            assertEquals("Carlos Ruiz", pendientes.first().remitente)
            assertEquals("33.00", pendientes.first().monto)
        } finally {
            limpiarNotificacionesShellSiQuedan(shellTag)
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    @Test
    fun reconexionesDelListenerMantienenPeriodoDeLimpiezaSinReiniciarlo() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val targetContext = instrumentation.targetContext
        val component = "${targetContext.packageName}/${YapeNotificationListenerService::class.java.name}"
        val wm = WorkManager.getInstance(targetContext)

        try {
            wm.cancelUniqueWork(EncoladorLimpieza.NOMBRE_TRABAJO_PERIODICO).result.get()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            assertTrue(
                "El servicio debio desconectarse antes de la prueba",
                esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
            )

            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                "El NotificationListenerService debio conectarse",
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )

            val umbralPeriodoMs = System.currentTimeMillis() + java.util.concurrent.TimeUnit.HOURS.toMillis(1)
            assertTrue(
                "La limpieza diaria debio quedar programada para el siguiente periodo",
                esperarCondicion(timeoutMs = 10000) {
                    val info = wm.getWorkInfosForUniqueWork(EncoladorLimpieza.NOMBRE_TRABAJO_PERIODICO)
                        .get()
                        .firstOrNull()
                    info != null &&
                        info.state == WorkInfo.State.ENQUEUED &&
                        info.nextScheduleTimeMillis > umbralPeriodoMs
                }
            )
            val primero = wm.getWorkInfosForUniqueWork(EncoladorLimpieza.NOMBRE_TRABAJO_PERIODICO)
                .get()
                .single()

            // Simular desconexion y reconexion del listener.
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            assertTrue(
                "El servicio debio desconectarse",
                esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
            )
            Thread.sleep(150)

            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                "El servicio debio reconectarse",
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )
            Thread.sleep(250)

            val trasReconexion = wm.getWorkInfosForUniqueWork(EncoladorLimpieza.NOMBRE_TRABAJO_PERIODICO).get()
            assertEquals(1, trasReconexion.size)
            val segundo = trasReconexion.single()
            assertEquals(primero.id, segundo.id)
            assertEquals(primero.nextScheduleTimeMillis, segundo.nextScheduleTimeMillis)
            assertEquals(WorkInfo.State.ENQUEUED, segundo.state)
        } finally {
            wm.cancelUniqueWork(EncoladorLimpieza.NOMBRE_TRABAJO_PERIODICO).result.get()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    @Test
    fun ignoraNoEsPagoSinGuardarNiCancelarYReconocePagoDesdeOtraBilletera() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val targetContext = instrumentation.targetContext
        val component = "${targetContext.packageName}/${YapeNotificationListenerService::class.java.name}"
        val db = LectorYapeDatabase.getInstance(targetContext)
        val dao = db.pagoDao()

        val prefix = "yape-test-b20-${System.currentTimeMillis()}"
        val tagPromoConn = "$prefix-promo-conn"
        val tagPromoPosted = "$prefix-promo-posted"
        val tagOtraBilletera = "$prefix-otra-billetera"
        var procesadorOriginal: ProcesadorNotificacion? = null
        var encoladorOriginal: EncoladorPublicacion? = null

        try {
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            assertTrue(
                "El servicio debio desconectarse antes de la prueba",
                esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
            )

            // Promocion acumulada antes de conectar (para verificar getActiveNotifications)
            val textoPromoConn = "Gana hasta S/ 3,000 con la ruleta"
            runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext '$textoPromoConn' " +
                    "-t 'Tu Claro se yapea' $tagPromoConn '$textoPromoConn' 2>&1"
            )
            assertTrue(
                "La promocion acumulada debe estar activa antes de conectar",
                esperarCondicion(timeoutMs = 5000) { notificacionShellActiva(uiAutomation, tagPromoConn) }
            )

            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                "El servicio debio conectarse",
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )

            val servicioActivo = YapeNotificationListenerService.obtenerInstanciaActiva()!!
            val clavesEncoladas = CopyOnWriteArrayList<String>()
            val tagsProcesados = CopyOnWriteArrayList<String?>()

            encoladorOriginal = servicioActivo.encoladorPublicacion
            servicioActivo.encoladorPublicacion = EncoladorPublicacion { clave ->
                clavesEncoladas.add(clave)
            }

            val original = servicioActivo.procesador
            procesadorOriginal = original
            servicioActivo.procesador = ProcesadorNotificacion { sbn ->
                tagsProcesados.add(sbn.tag)
                original.procesar(sbn)
            }

            // Promocion en caliente (onNotificationPosted)
            val textoPromoPosted = "Participa por S/ 500 cada semana"
            runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext '$textoPromoPosted' " +
                    "-t 'Envía platita y GANA' $tagPromoPosted '$textoPromoPosted' 2>&1"
            )
            assertTrue(
                "La promocion en caliente debio pasar por el procesador",
                esperarCondicion(timeoutMs = 10000) { tagsProcesados.contains(tagPromoPosted) }
            )
            Thread.sleep(400)

            assertEquals(0, runBlocking { dao.obtenerPorEstadoOrdenado() }.size)
            assertTrue("Las promociones no deben encolar publicacion", clavesEncoladas.isEmpty())
            assertTrue("La promocion acumulada debe seguir activa", notificacionShellActiva(uiAutomation, tagPromoConn))
            assertTrue("La promocion en caliente debe seguir activa", notificacionShellActiva(uiAutomation, tagPromoPosted))

            // Pago desde otra billetera -> se guarda, se encola y se cancela
            val textoOtraBilletera = "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5"
            runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext '$textoOtraBilletera' " +
                    "-t 'Confirmación de Pago' $tagOtraBilletera '$textoOtraBilletera' 2>&1"
            )
            assertTrue(
                "El pago desde otra billetera debio cancelarse tras guardarse",
                esperarCondicion(timeoutMs = 16000) {
                    !notificacionShellActiva(uiAutomation, tagOtraBilletera) &&
                        runBlocking { dao.obtenerPorEstadoOrdenado().size == 1 }
                }
            )

            val guardados = runBlocking { dao.obtenerPorEstadoOrdenado() }
            assertEquals(1, guardados.size)
            val pago = guardados.first()
            assertEquals("MARTA SOFIA RIOS CALLE", pago.remitente)
            assertEquals("19.50", pago.monto)
            assertEquals(null, pago.codigo)
            assertEquals(
                com.dylanvillacorta.lectoryape.esquemas.CatalogoEsquemas.YAPE_PAGO_OTRA_BILLETERA_V1.id,
                pago.esquema
            )
            assertEquals("Confirmación de Pago\n$textoOtraBilletera", pago.textoCrudo)
            assertEquals(EstadoPago.PENDIENTE, pago.estado)
            assertEquals(listOf(pago.clave), clavesEncoladas.toList())
            assertTrue("La promocion acumulada debe seguir visible", notificacionShellActiva(uiAutomation, tagPromoConn))
            assertTrue("La promocion en caliente debe seguir visible", notificacionShellActiva(uiAutomation, tagPromoPosted))
        } finally {
            YapeNotificationListenerService.obtenerInstanciaActiva()?.let { servicio ->
                procesadorOriginal?.let { servicio.procesador = it }
                encoladorOriginal?.let { servicio.encoladorPublicacion = it }
            }
            limpiarNotificacionesShellSiQuedan(tagPromoConn, tagPromoPosted, tagOtraBilletera)
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    @Test
    fun procesadorEnModoReleaseNoRegistraTituloNiTextoDeNoEsPagoEnLogcat() {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val db = LectorYapeDatabase.getInstance(targetContext)
        val dao = db.pagoDao()
        db.clearAllTables()

        val logs = mutableListOf<String>()
        val encoladas = mutableListOf<String>()
        val procesadorRelease = ProcesadorPagoRoom(
            daoProvider = { dao },
            configuracionProvider = { ConfiguracionLocal(targetContext) },
            encoladorProvider = { EncoladorPublicacion { clave -> encoladas.add(clave) } },
            allowShell = false,
            logInfo = { _, msg -> logs.add(msg) }
        )

        val tituloPromo = "Tu Claro se yapea"
        val textoPromo = "Gana hasta S/ 3,000 con la ruleta secreta"
        val notif = Notification.Builder(targetContext, "test-promo")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(tituloPromo)
            .setContentText(textoPromo)
            .setStyle(Notification.BigTextStyle().bigText(textoPromo))
            .build()
        @Suppress("DEPRECATION")
        val sbn = StatusBarNotification(
            "com.bcp.innovacxion.yapeapp",
            "com.bcp.innovacxion.yapeapp",
            7701,
            null,
            android.os.Process.myUid(),
            0,
            0,
            notif,
            android.os.Process.myUserHandle(),
            System.currentTimeMillis()
        )

        val resultado = procesadorRelease.procesar(sbn)
        assertEquals(ResultadoProcesamiento.FALLIDO, resultado)
        assertEquals(0, runBlocking { dao.obtenerPorEstadoOrdenado() }.size)
        assertTrue(encoladas.isEmpty())
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("NO_ES_PAGO"))
        assertFalse("Logcat NO_ES_PAGO no debe incluir titulo", logs.single().contains(tituloPromo))
        assertFalse("Logcat NO_ES_PAGO no debe incluir texto", logs.single().contains(textoPromo))
        db.clearAllTables()
    }

    @Test
    fun procesadorGuardaIdsExactosDeCatalogoYDejaCodigoNuloEnOtraBilleteraYSinEsquema() {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val db = LectorYapeDatabase.getInstance(targetContext)
        val dao = db.pagoDao()
        db.clearAllTables()

        val procesador = ProcesadorPagoRoom(
            daoProvider = { dao },
            configuracionProvider = { ConfiguracionLocal(targetContext) },
            encoladorProvider = { EncoladorPublicacion { } },
            allowShell = false,
            logInfo = { _, _ -> }
        )

        fun sbn(id: Int, postTime: Long, titulo: String, texto: String): StatusBarNotification {
            val notif = Notification.Builder(targetContext, "test-esquemas")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(titulo)
                .setContentText(texto)
                .setStyle(Notification.BigTextStyle().bigText(texto))
                .build()
            @Suppress("DEPRECATION")
            return StatusBarNotification(
                "com.bcp.innovacxion.yapeapp",
                "com.bcp.innovacxion.yapeapp",
                id,
                null,
                android.os.Process.myUid(),
                0,
                0,
                notif,
                android.os.Process.myUserHandle(),
                postTime
            )
        }

        assertEquals(
            ResultadoProcesamiento.CONFIRMADO,
            procesador.procesar(
                sbn(
                    id = 101,
                    postTime = 1_795_757_100_000L,
                    titulo = "Confirmación de Pago",
                    texto = "Marta Rio* te envió un pago por S/ 10.5. El cód. de seguridad es: 264"
                )
            )
        )
        assertEquals(
            ResultadoProcesamiento.CONFIRMADO,
            procesador.procesar(
                sbn(
                    id = 102,
                    postTime = 1_795_757_200_000L,
                    titulo = "Confirmación de Pago",
                    texto = "Yape! COMERCIO 482 SAC te envió un pago por S/ 19.5"
                )
            )
        )
        assertEquals(
            ResultadoProcesamiento.CONFIRMADO,
            procesador.procesar(
                sbn(
                    id = 103,
                    postTime = 1_795_757_300_000L,
                    titulo = "Confirmación de Pago",
                    texto = "Nuevo formato con codigo 999 por S/ 50.00"
                )
            )
        )

        val guardados = runBlocking { dao.obtenerPorEstadoOrdenado() }
        assertEquals(3, guardados.size)

        assertEquals(
            com.dylanvillacorta.lectoryape.esquemas.CatalogoEsquemas.YAPE_PAGO_CON_CODIGO_V1.id,
            guardados[0].esquema
        )
        assertEquals("264", guardados[0].codigo)

        assertEquals(
            com.dylanvillacorta.lectoryape.esquemas.CatalogoEsquemas.YAPE_PAGO_OTRA_BILLETERA_V1.id,
            guardados[1].esquema
        )
        assertEquals("COMERCIO 482 SAC", guardados[1].remitente)
        assertEquals(null, guardados[1].codigo)

        assertEquals(PagoEntity.ESQUEMA_PAQUETE_SIN_ESQUEMA, guardados[2].esquema)
        assertEquals(null, guardados[2].codigo)

        db.clearAllTables()
    }

    @Test
    fun retieneNotificacionAlrededorDe10sMientrasGuardaYEncolaDeInmediato() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val targetContext = instrumentation.targetContext
        val component = "${targetContext.packageName}/${YapeNotificationListenerService::class.java.name}"
        val db = LectorYapeDatabase.getInstance(targetContext)
        val dao = db.pagoDao()

        val shellTag = "yape-test-b24-retraso-${System.currentTimeMillis()}"
        var encoladorOriginal: EncoladorPublicacion? = null

        try {
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            assertTrue(
                "El servicio debio desconectarse antes de la prueba",
                esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
            )

            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                "El servicio debio conectarse",
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )

            val servicioActivo = YapeNotificationListenerService.obtenerInstanciaActiva()!!
            assertEquals(LimpiadorNotificaciones.RETRASO_CANCELACION_MS, servicioActivo.retrasoCancelacionMs)
            val clavesEncoladas = CopyOnWriteArrayList<String>()
            encoladorOriginal = servicioActivo.encoladorPublicacion
            servicioActivo.encoladorPublicacion = EncoladorPublicacion { clave ->
                clavesEncoladas.add(clave)
            }

            val inicioMs = System.currentTimeMillis()
            val textoReal = "Marta Rio* te envió un pago por S/ 0.1. El cód. de seguridad es: 264"
            val salida = runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext '$textoReal' " +
                    "-t 'Confirmación de Pago' $shellTag '$textoReal' 2>&1"
            )
            assertTrue(
                "cmd notification post no debio fallar. Salida: $salida",
                !salida.contains("Error", ignoreCase = true) &&
                    !salida.contains("Unknown", ignoreCase = true)
            )

            // Guardado en Room y encolado inmediato (mucho antes de los 10 s).
            assertTrue(
                "Debe guardar y encolar de inmediato sin esperar los 10 s",
                esperarCondicion(timeoutMs = 3000) {
                    runBlocking { dao.obtenerPorEstadoOrdenado().size == 1 } &&
                        clavesEncoladas.size == 1
                }
            )

            // A los 5 s tras publicar, la notificacion debe seguir visible.
            val faltanPara5s = (inicioMs + 5000L) - System.currentTimeMillis()
            if (faltanPara5s > 0L) {
                Thread.sleep(faltanPara5s)
            }
            assertTrue(
                "La notificacion ($shellTag) debe seguir activa a los 5 s",
                notificacionShellActiva(uiAutomation, shellTag)
            )

            // A los 12-15 s ya debe haberse cancelado.
            assertTrue(
                "La notificacion ($shellTag) debio cancelarse despues de ~10 s",
                esperarCondicion(timeoutMs = 10000) { !notificacionShellActiva(uiAutomation, shellTag) }
            )
        } finally {
            YapeNotificationListenerService.obtenerInstanciaActiva()?.let { servicio ->
                encoladorOriginal?.let { servicio.encoladorPublicacion = it }
            }
            limpiarNotificacionesShellSiQuedan(shellTag)
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    @Test
    fun rafagaDe5PagosSeGuardaEncolaYSeCancelaTras10SegundosSinDuplicados() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val targetContext = instrumentation.targetContext
        val component = "${targetContext.packageName}/${YapeNotificationListenerService::class.java.name}"
        val db = LectorYapeDatabase.getInstance(targetContext)
        val dao = db.pagoDao()

        val prefix = "yape-test-b24-rafaga-${System.currentTimeMillis()}"
        val tags = (1..5).map { "$prefix-$it" }
        var encoladorOriginal: EncoladorPublicacion? = null

        try {
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            assertTrue(
                esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
            )
            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )

            val servicioActivo = YapeNotificationListenerService.obtenerInstanciaActiva()!!
            val clavesEncoladas = CopyOnWriteArrayList<String>()
            encoladorOriginal = servicioActivo.encoladorPublicacion
            servicioActivo.encoladorPublicacion = EncoladorPublicacion { clave ->
                clavesEncoladas.add(clave)
            }

            val inicioMs = System.currentTimeMillis()
            val scriptRafaga = buildString {
                tags.forEachIndexed { idx, tag ->
                    val n = idx + 1
                    val texto = "Cliente Rafaga $n* te envió un pago por S/ $n.50. El cód. de seguridad es: 30$n"
                    appendLine("cmd notification post -S bigtext --bigtext '$texto' -t 'Confirmación de Pago' $tag '$texto' 2>&1")
                }
            }
            val salida = runShScript(uiAutomation, scriptRafaga)
            assertTrue(
                "Rafaga cmd notification post no debio fallar. Salida: $salida",
                !salida.contains("Error", ignoreCase = true) && !salida.contains("Unknown", ignoreCase = true)
            )
            val finEnvioMs = System.currentTimeMillis()
            assertTrue(
                "La rafaga de 5 pagos debe enviarse rapido (< 3 s)",
                (finEnvioMs - inicioMs) < 3000L
            )

            assertTrue(
                "Los 5 pagos deben guardarse y encolarse antes de los 10 s",
                esperarCondicion(timeoutMs = 4000) {
                    runBlocking { dao.obtenerPorEstadoOrdenado().size == 5 } &&
                        clavesEncoladas.distinct().size == 5
                }
            )

            val faltanPara5s = (inicioMs + 5000L) - System.currentTimeMillis()
            if (faltanPara5s > 0L) {
                Thread.sleep(faltanPara5s)
            }
            assertTrue(
                "Las 5 notificaciones deben seguir activas alrededor de los 5 s",
                tags.all { notificacionShellActiva(uiAutomation, it) }
            )

            assertTrue(
                "Las 5 notificaciones deben cancelarse tras ~10 s sin duplicados",
                esperarCondicion(timeoutMs = 12000) {
                    tags.none { notificacionShellActiva(uiAutomation, it) }
                }
            )
            assertEquals(5, runBlocking { dao.obtenerPorEstadoOrdenado().size })
            assertEquals(5, clavesEncoladas.size)
        } finally {
            YapeNotificationListenerService.obtenerInstanciaActiva()?.let { servicio ->
                encoladorOriginal?.let { servicio.encoladorPublicacion = it }
            }
            limpiarNotificacionesShellSiQuedan(*tags.toTypedArray())
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    @Test
    fun reenvioYRetiroManualDuranteEsperaNoDuplicanNiFallan() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val targetContext = instrumentation.targetContext
        val component = "${targetContext.packageName}/${YapeNotificationListenerService::class.java.name}"
        val db = LectorYapeDatabase.getInstance(targetContext)
        val dao = db.pagoDao()

        val shellTag = "yape-test-b24-manual-${System.currentTimeMillis()}"
        var procesadorOriginal: ProcesadorNotificacion? = null
        var encoladorOriginal: EncoladorPublicacion? = null
        var canceladorOriginal: ((String) -> Unit)? = null

        try {
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            assertTrue(
                esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
            )
            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )

            val servicioActivo = YapeNotificationListenerService.obtenerInstanciaActiva()!!
            val sbnCapturado = AtomicReference<StatusBarNotification?>(null)
            val cancelacionesProgramadas = CopyOnWriteArrayList<String>()

            encoladorOriginal = servicioActivo.encoladorPublicacion
            servicioActivo.encoladorPublicacion = EncoladorPublicacion { }

            val origCancel = servicioActivo.cancelador
            canceladorOriginal = origCancel
            servicioActivo.cancelador = { key ->
                cancelacionesProgramadas.add(key)
                origCancel(key)
            }

            val origProc = servicioActivo.procesador
            procesadorOriginal = origProc
            servicioActivo.procesador = ProcesadorNotificacion { sbn ->
                if (sbn.tag == shellTag) {
                    sbnCapturado.compareAndSet(null, sbn)
                }
                origProc.procesar(sbn)
            }

            val texto = "Diego Ram* te envió un pago por S/ 10.5. El cód. de seguridad es: 356"
            runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext '$texto' -t 'Confirmación de Pago' $shellTag '$texto' 2>&1"
            )

            assertTrue(
                "Debe guardar el pago antes de los 10 s",
                esperarCondicion(timeoutMs = 4000) {
                    sbnCapturado.get() != null && runBlocking { dao.obtenerPorEstadoOrdenado().size == 1 }
                }
            )

            // Reenvio de la misma notificacion durante la espera: no duplica en Room.
            val sbn = sbnCapturado.get()!!
            servicioActivo.onNotificationPosted(sbn)
            Thread.sleep(300)
            assertEquals(1, runBlocking { dao.obtenerPorEstadoOrdenado().size })

            // Simular retiro manual antes de los 10 s (cancela en el sistema -> onNotificationRemoved).
            servicioActivo.cancelNotification(sbn.key)
            assertTrue(
                "La notificacion debio desaparecer tras retiro manual",
                esperarCondicion(timeoutMs = 4000) { !notificacionShellActiva(uiAutomation, shellTag) }
            )

            // Esperar mas alla de los 10 s y confirmar que no hubo cancelacion tardia ni error.
            Thread.sleep(LimpiadorNotificaciones.RETRASO_CANCELACION_MS + 1000L)
            assertTrue(
                "El temporizador pendiente debio cancelarse al retirarse la notificacion manualmente",
                cancelacionesProgramadas.isEmpty()
            )
            assertEquals(1, runBlocking { dao.obtenerPorEstadoOrdenado().size })
        } finally {
            YapeNotificationListenerService.obtenerInstanciaActiva()?.let { servicio ->
                procesadorOriginal?.let { servicio.procesador = it }
                encoladorOriginal?.let { servicio.encoladorPublicacion = it }
                canceladorOriginal?.let { servicio.cancelador = it }
            }
            limpiarNotificacionesShellSiQuedan(shellTag)
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    @Test
    fun notificacionSimuladaConCincoSegundosConfiguradosSigueActivaADosSegundosYYaNoEstaAOchoSegundos() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = instrumentation.uiAutomation
        val component = ComponentName(context, YapeNotificationListenerService::class.java).flattenToString()
        val db = LectorYapeDatabase.getInstance(context)
        val dao = db.pagoDao()
        val config = ConfiguracionLocal(context)
        val shellTag = "yape-test-b27-5s-${System.currentTimeMillis()}"
        var encoladorOriginal: EncoladorPublicacion? = null

        try {
            db.clearAllTables()
            config.guardarRetrasoCancelacionSegundos(5)
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            assertTrue(
                "El servicio debio desconectarse antes de la prueba",
                esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
            )

            runShellCommand(uiAutomation, "cmd notification allow_listener $component")
            assertTrue(
                "El servicio debio conectarse",
                esperarCondicion(timeoutMs = 10000) { YapeNotificationListenerService.estaConectado() }
            )

            val servicioActivo = YapeNotificationListenerService.obtenerInstanciaActiva()!!
            assertEquals(5_000L, servicioActivo.retrasoCancelacionMs)
            val clavesEncoladas = CopyOnWriteArrayList<String>()
            encoladorOriginal = servicioActivo.encoladorPublicacion
            servicioActivo.encoladorPublicacion = EncoladorPublicacion { clave ->
                clavesEncoladas.add(clave)
            }

            val inicioMs = System.currentTimeMillis()
            val textoReal = "Marta Rio* te envió un pago por S/ 0.1. El cód. de seguridad es: 264"
            val salida = runShScript(
                uiAutomation,
                "cmd notification post -S bigtext --bigtext '$textoReal' " +
                    "-t 'Confirmación de Pago' $shellTag '$textoReal' 2>&1"
            )
            assertTrue(
                "cmd notification post no debio fallar. Salida: $salida",
                !salida.contains("Error", ignoreCase = true) &&
                    !salida.contains("Unknown", ignoreCase = true)
            )

            assertTrue(
                "Debe guardar y encolar de inmediato",
                esperarCondicion(timeoutMs = 3000) {
                    runBlocking { dao.obtenerPorEstadoOrdenado().size == 1 } &&
                        clavesEncoladas.size == 1
                }
            )

            val faltanPara2s = (inicioMs + 2000L) - System.currentTimeMillis()
            if (faltanPara2s > 0L) {
                Thread.sleep(faltanPara2s)
            }
            assertTrue(
                "La notificacion ($shellTag) debe seguir activa a los 2 s",
                notificacionShellActiva(uiAutomation, shellTag)
            )

            val faltanPara8s = (inicioMs + 8000L) - System.currentTimeMillis()
            if (faltanPara8s > 0L) {
                Thread.sleep(faltanPara8s)
            }
            assertFalse(
                "La notificacion ($shellTag) ya no debe estar activa a los 8 s",
                notificacionShellActiva(uiAutomation, shellTag)
            )
        } finally {
            YapeNotificationListenerService.obtenerInstanciaActiva()?.let { servicio ->
                encoladorOriginal?.let { servicio.encoladorPublicacion = it }
            }
            context.getSharedPreferences(ConfiguracionLocal.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(ConfiguracionLocal.KEY_RETRASO_CANCELACION_SEGUNDOS)
                .commit()
            limpiarNotificacionesShellSiQuedan(shellTag)
            db.clearAllTables()
            runShellCommand(uiAutomation, "cmd notification disallow_listener $component")
            esperarCondicion(timeoutMs = 5000) { !YapeNotificationListenerService.estaConectado() }
        }
    }

    private fun notificacionShellActiva(uiAutomation: android.app.UiAutomation, tag: String): Boolean {
        val dump = runShellCommand(uiAutomation, "dumpsys notification --noredact")
        return dump.lineSequence().any { line ->
            line.contains("NotificationRecord(") && line.contains(tag)
        }
    }

    private fun limpiarNotificacionesShellSiQuedan(vararg tags: String) {
        val servicio = YapeNotificationListenerService.obtenerInstanciaActiva() ?: return
        val tagSet = tags.toSet()
        runCatching {
            servicio.activeNotifications
                ?.filter { it.packageName == NotificationLogFormatter.SHELL_PACKAGE_NAME && it.tag in tagSet }
                ?.forEach { servicio.cancelNotification(it.key) }
        }
    }

    private fun runShellCommand(uiAutomation: android.app.UiAutomation, command: String): String {
        val pfd = uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    private fun runShScript(uiAutomation: android.app.UiAutomation, script: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val fds = uiAutomation.executeShellCommandRw("sh")
            val stdout = fds[0]
            val stdin = fds[1]
            ParcelFileDescriptor.AutoCloseOutputStream(stdin).bufferedWriter().use { writer ->
                writer.write(script)
                writer.newLine()
                writer.write("exit")
                writer.newLine()
            }
            return ParcelFileDescriptor.AutoCloseInputStream(stdout).bufferedReader().use { it.readText() }
        }
        return runShellCommand(uiAutomation, script)
    }

    private fun esperarCondicion(timeoutMs: Long, condicion: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condicion()) return true
            Thread.sleep(250)
        }
        return condicion()
    }

    private class ThrowingToStringParcelable(private val value: String) : Parcelable {
        override fun describeContents(): Int = 0
        override fun writeToParcel(dest: Parcel, flags: Int) {
            dest.writeString(value)
        }
        override fun toString(): String = throw IllegalStateException("toString fallo")

        companion object {
            @JvmField
            val CREATOR: Parcelable.Creator<ThrowingToStringParcelable> =
                object : Parcelable.Creator<ThrowingToStringParcelable> {
                    override fun createFromParcel(source: Parcel): ThrowingToStringParcelable {
                        return ThrowingToStringParcelable(source.readString() ?: "")
                    }
                    override fun newArray(size: Int): Array<ThrowingToStringParcelable?> {
                        return arrayOfNulls(size)
                    }
                }
        }
    }

    private class ThrowingUnparcelParcelable : Parcelable {
        override fun describeContents(): Int = 0
        override fun writeToParcel(dest: Parcel, flags: Int) {
            dest.writeInt(1)
        }

        companion object {
            @JvmField
            val CREATOR: Parcelable.Creator<ThrowingUnparcelParcelable> =
                object : Parcelable.Creator<ThrowingUnparcelParcelable> {
                    override fun createFromParcel(source: Parcel): ThrowingUnparcelParcelable {
                        throw IllegalArgumentException("unparcel fallo")
                    }
                    override fun newArray(size: Int): Array<ThrowingUnparcelParcelable?> {
                        return arrayOfNulls(size)
                    }
                }
        }
    }
}
