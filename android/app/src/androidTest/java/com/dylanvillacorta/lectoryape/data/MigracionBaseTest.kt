package com.dylanvillacorta.lectoryape.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigracionBaseTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        LectorYapeDatabase::class.java
    )

    @Test
    @Throws(IOException::class)
    fun migracionBaseVersion1CreaYAbreEsquemaExportado() = runTest {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                """
                INSERT INTO pagos (
                    clave, notif_key, post_time, remitente, monto,
                    texto_crudo, estado, guardado_en, publicado_en, seq_servidor
                ) VALUES (
                    'clave-migracion-1', '0|yape|1|null|1000', 1000, 'Ana', '15.00',
                    'Ana te envió S/ 15.00', 'pendiente', 1001, NULL, NULL
                )
                """.trimIndent()
            )
            close()
        }

        val db = Room.databaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            LectorYapeDatabase::class.java,
            TEST_DB
        ).build()
        try {
            helper.closeWhenFinished(db)
            val pago = db.pagoDao().obtenerPorClave("clave-migracion-1")
            assertNotNull(pago)
            assertEquals("Ana", pago!!.remitente)
            assertEquals("15.00", pago.monto)
            assertEquals(EstadoPago.PENDIENTE, pago.estado)
        } finally {
            db.close()
        }
    }

    @Test
    fun getInstanceDevuelveUnUnicoSingleton() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val instancia1 = LectorYapeDatabase.getInstance(context)
        val instancia2 = LectorYapeDatabase.getInstance(context.applicationContext)
        assertSame(instancia1, instancia2)
    }

    companion object {
        private const val TEST_DB = "lectoryape-migration-test.db"
    }
}
