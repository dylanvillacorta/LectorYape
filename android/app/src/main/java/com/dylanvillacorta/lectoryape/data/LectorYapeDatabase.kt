package com.dylanvillacorta.lectoryape.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Base de datos local Room de LectorYape.
 * Prohibido fallbackToDestructiveMigration: perderia pagos pendientes de envio.
 */
@Database(
    entities = [PagoEntity::class],
    version = 2,
    exportSchema = true
)
@TypeConverters(LectorYapeConverters::class)
abstract class LectorYapeDatabase : RoomDatabase() {

    abstract fun pagoDao(): PagoDao

    companion object {
        const val DATABASE_NAME = "lectoryape.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pagos ADD COLUMN codigo TEXT")
                db.execSQL(
                    "ALTER TABLE pagos ADD COLUMN esquema TEXT NOT NULL DEFAULT '${PagoEntity.ESQUEMA_PAQUETE_SIN_ESQUEMA}'"
                )
            }
        }

        @Volatile
        private var instancia: LectorYapeDatabase? = null

        fun getInstance(context: Context): LectorYapeDatabase {
            return instancia ?: synchronized(this) {
                instancia ?: Room.databaseBuilder(
                    context.applicationContext,
                    LectorYapeDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instancia = it }
            }
        }
    }
}
