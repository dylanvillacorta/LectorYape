package com.dylanvillacorta.lectoryape.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConfiguracionLocalTest {

    @Before
    fun limpiarPreferencias() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(ConfiguracionLocal.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun deviceIdSeGeneraUnaSolaVezYNoSeRegenera() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config1 = ConfiguracionLocal(context)
        val id1 = config1.obtenerDeviceId()
        assertNotNull(UUID.fromString(id1))

        val config2 = ConfiguracionLocal(context)
        val id2 = config2.obtenerDeviceId()
        assertEquals(id1, id2)
    }

    @Test
    fun deviceIdEsUnicoAnteLlamadasConcurrentes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hilos = 12
        val inicio = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(hilos)
        try {
            val futuros = (1..hilos).map {
                pool.submit<String> {
                    assertTrue(inicio.await(5, TimeUnit.SECONDS))
                    ConfiguracionLocal(context).obtenerDeviceId()
                }
            }
            inicio.countDown()
            val ids = futuros.map { it.get(5, TimeUnit.SECONDS) }
            assertEquals(1, ids.toSet().size)
            assertNotNull(UUID.fromString(ids.first()))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun guardaYLeeUrlYTokenCifradoSinGuardarEnClaro() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences(ConfiguracionLocal.PREFS_NAME, Context.MODE_PRIVATE)
        val config = ConfiguracionLocal(context)

        config.guardarUrlServidor("https://yape.ejemplo.com")
        config.guardarTokenApp("token-secreto-test")

        assertEquals("https://yape.ejemplo.com", config.obtenerUrlServidor())
        assertEquals("token-secreto-test", config.obtenerTokenApp())
        assertFalse(prefs.contains(ConfiguracionLocal.KEY_TOKEN_APP))
        val valorCifrado = prefs.getString(ConfiguracionLocal.KEY_TOKEN_APP_CIFRADO, null)
        assertNotNull(valorCifrado)
        assertNotEquals("token-secreto-test", valorCifrado)
    }

    @Test
    fun siSePierdeLaClaveDelKeystoreTrataElTokenComoAusenteSinCrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config = ConfiguracionLocal(context)
        config.guardarTokenApp("token-antes-de-perder-clave")
        assertEquals("token-antes-de-perder-clave", config.obtenerTokenApp())

        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(CifradorTokenKeystore.KEY_ALIAS)) {
            keyStore.deleteEntry(CifradorTokenKeystore.KEY_ALIAS)
        }

        assertNull(config.obtenerTokenApp())
        assertTrue(config.tokenRequiereReingreso())
    }

    @Test
    fun migraTokenEnClaroDeDesarrolloACifradoYBorraElValorEnClaro() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences(ConfiguracionLocal.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(ConfiguracionLocal.KEY_TOKEN_APP, "token-desarrollo-legado")
            .commit()

        val config = ConfiguracionLocal(context)
        val leido = config.obtenerTokenApp()

        assertEquals("token-desarrollo-legado", leido)
        assertFalse(prefs.contains(ConfiguracionLocal.KEY_TOKEN_APP))
        assertTrue(prefs.contains(ConfiguracionLocal.KEY_TOKEN_APP_CIFRADO))
        assertEquals("token-desarrollo-legado", config.obtenerTokenApp())
    }
}
