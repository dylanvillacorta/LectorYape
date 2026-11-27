package com.dylanvillacorta.lectoryape.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * Base de datos local Room de LectorYape.
 * Prohibido fallbackToDestructiveMigration: perderia pagos pendientes de envio.
 */
@Database(
    entities = [PagoEntity::class],
    version = 1,
    exportSchema = true
)
@TypeConverters(LectorYapeConverters::class)
abstract class LectorYapeDatabase : RoomDatabase() {

    abstract fun pagoDao(): PagoDao

    companion object {
        const val DATABASE_NAME = "lectoryape.db"

        @Volatile
        private var instancia: LectorYapeDatabase? = null

        fun getInstance(context: Context): LectorYapeDatabase {
            return instancia ?: synchronized(this) {
                instancia ?: Room.databaseBuilder(
                    context.applicationContext,
                    LectorYapeDatabase::class.java,
                    DATABASE_NAME
                ).build().also { instancia = it }
            }
        }
    }
}
