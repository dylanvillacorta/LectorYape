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

        val migrada = helper.runMigrationsAndValidate(TEST_DB, 2, true, LectorYapeDatabase.MIGRATION_1_2)
        val columnasMigradas = leerColumnasPagos(migrada)
        migrada.close()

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

            val columnasRuntime = leerColumnasPagos(db.openHelper.readableDatabase)
            assertEquals(columnasMigradas, columnasRuntime)
        } finally {
            db.close()
        }
    }

    @Test
    @Throws(IOException::class)
    fun instalacionNuevaVersion2CoincideConTablaMigradaYAceptaPagos() = runTest {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(FRESH_DB)

        val esquemaExportadoV2 = helper.createDatabase(FRESH_DB, 2)
        val columnasDesdeJson = leerColumnasPagos(esquemaExportadoV2)
        esquemaExportadoV2.close()

        context.deleteDatabase(FRESH_DB)
        val dbNueva = Room.databaseBuilder(
            context,
            LectorYapeDatabase::class.java,
            FRESH_DB
        ).build()
        try {
            helper.closeWhenFinished(dbNueva)
            val nuevo = PagoEntity(
                clave = "a".repeat(128),
                notifKey = "0|com.bcp.innovacxion.yapeapp|1|null|1000",
                postTime = 3000L,
                remitente = "Marta Rio*",
                monto = "12.50",
                codigo = "264",
                esquema = "YAPE_PAGO_CON_CODIGO_V1",
                textoCrudo = "Marta Rio* te envió un pago por S/ 12.50. El cód. de seguridad es: 264",
                estado = EstadoPago.PENDIENTE,
                guardadoEn = 3001L
            )
            assertEquals(ResultadoGuardado.INSERTADO, dbNueva.pagoDao().guardarYConfirmar(nuevo))
            val leido = dbNueva.pagoDao().obtenerPorClave(nuevo.clave)
            assertNotNull(leido)
            assertEquals("264", leido!!.codigo)
            assertEquals("YAPE_PAGO_CON_CODIGO_V1", leido.esquema)

            val columnasInstalacionNueva = leerColumnasPagos(dbNueva.openHelper.readableDatabase)
            assertEquals(columnasDesdeJson, columnasInstalacionNueva)
            assertEquals("'PAQUETE_SIN_ESQUEMA'", columnasInstalacionNueva["esquema"]?.defaultValue)
        } finally {
            dbNueva.close()
            context.deleteDatabase(FRESH_DB)
        }
    }

    private data class ColumnaSqlite(
        val nombre: String,
        val tipo: String,
        val notNull: Int,
        val defaultValue: String?,
        val pk: Int
    )

    private fun leerColumnasPagos(db: androidx.sqlite.db.SupportSQLiteDatabase): Map<String, ColumnaSqlite> {
        val resultado = linkedMapOf<String, ColumnaSqlite>()
        db.query("PRAGMA table_info(`pagos`)").use { cursor ->
            val idxName = cursor.getColumnIndexOrThrow("name")
            val idxType = cursor.getColumnIndexOrThrow("type")
            val idxNotNull = cursor.getColumnIndexOrThrow("notnull")
            val idxDflt = cursor.getColumnIndexOrThrow("dflt_value")
            val idxPk = cursor.getColumnIndexOrThrow("pk")
            while (cursor.moveToNext()) {
                val nombre = cursor.getString(idxName)
                resultado[nombre] = ColumnaSqlite(
                    nombre = nombre,
                    tipo = cursor.getString(idxType),
                    notNull = cursor.getInt(idxNotNull),
                    defaultValue = if (cursor.isNull(idxDflt)) null else cursor.getString(idxDflt),
                    pk = cursor.getInt(idxPk)
                )
            }
        }
        return resultado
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
        private const val FRESH_DB = "lectoryape-fresh-v2-test.db"
    }
}
