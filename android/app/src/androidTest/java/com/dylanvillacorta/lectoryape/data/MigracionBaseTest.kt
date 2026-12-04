package com.dylanvillacorta.lectoryape.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun migracion1A2ConservaPendientesYPublicadosYAsignaEsquemaPorDefecto() = runTest {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                """
                INSERT INTO pagos (
                    clave, notif_key, post_time, remitente, monto,
                    texto_crudo, estado, guardado_en, publicado_en, seq_servidor
                ) VALUES (
                    'clave-migracion-pendiente', '0|yape|1|null|1000', 1000, 'Ana', '15.00',
                    'Ana te envió S/ 15.00', 'pendiente', 1001, NULL, NULL
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO pagos (
                    clave, notif_key, post_time, remitente, monto,
                    texto_crudo, estado, guardado_en, publicado_en, seq_servidor
                ) VALUES (
                    'clave-migracion-publicado', '0|yape|2|null|2000', 2000, 'Luis', '25.00',
                    'Luis te envió S/ 25.00', 'publicado', 2001, 2005, 7
                )
                """.trimIndent()
            )
            close()
        }

        helper.runMigrationsAndValidate(TEST_DB, 2, true, LectorYapeDatabase.MIGRATION_1_2).close()

        val db = Room.databaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            LectorYapeDatabase::class.java,
            TEST_DB
        ).addMigrations(LectorYapeDatabase.MIGRATION_1_2).build()
        try {
            helper.closeWhenFinished(db)
            val pendiente = db.pagoDao().obtenerPorClave("clave-migracion-pendiente")
            assertNotNull(pendiente)
            assertEquals("Ana", pendiente!!.remitente)
            assertEquals("15.00", pendiente.monto)
            assertEquals(EstadoPago.PENDIENTE, pendiente.estado)
            assertNull(pendiente.codigo)
            assertEquals(PagoEntity.ESQUEMA_PAQUETE_SIN_ESQUEMA, pendiente.esquema)

            val publicado = db.pagoDao().obtenerPorClave("clave-migracion-publicado")
            assertNotNull(publicado)
            assertEquals("Luis", publicado!!.remitente)
            assertEquals("25.00", publicado.monto)
            assertEquals(EstadoPago.PUBLICADO, publicado.estado)
            assertEquals(7L, publicado.seqServidor)
            assertNull(publicado.codigo)
            assertEquals(PagoEntity.ESQUEMA_PAQUETE_SIN_ESQUEMA, publicado.esquema)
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
