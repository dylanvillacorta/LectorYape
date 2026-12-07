package com.dylanvillacorta.lectoryape.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Resultado de intentar persistir un pago y confirmar su presencia en Room.
 */
enum class ResultadoGuardado {
    INSERTADO,
    YA_EXISTIA,
    ERROR
}

@Dao
interface PagoDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertarSiNoExiste(pago: PagoEntity): Long

    @Query("SELECT EXISTS(SELECT 1 FROM pagos WHERE clave = :clave)")
    suspend fun existePorClave(clave: String): Boolean

    @Query("SELECT * FROM pagos WHERE clave = :clave LIMIT 1")
    suspend fun obtenerPorClave(clave: String): PagoEntity?

    @Query("SELECT * FROM pagos WHERE estado = :estado ORDER BY post_time ASC, guardado_en ASC")
    suspend fun obtenerPorEstadoOrdenado(estado: EstadoPago = EstadoPago.PENDIENTE): List<PagoEntity>

    @Query(
        "UPDATE pagos SET estado = '${PagoEntity.ESTADO_PUBLICADO}', " +
            "publicado_en = :publicadoEn, seq_servidor = :seqServidor " +
            "WHERE clave = :clave AND estado = '${PagoEntity.ESTADO_PENDIENTE}'"
    )
    suspend fun marcarPublicado(
        clave: String,
        seqServidor: Long,
        publicadoEn: Long
    ): Int

    @Query("SELECT COUNT(*) FROM pagos WHERE estado = :estado")
    suspend fun contarPorEstado(estado: EstadoPago): Int

    @Query("SELECT * FROM pagos ORDER BY post_time DESC, guardado_en DESC LIMIT :limite")
    fun observarRecientes(limite: Int = 500): Flow<List<PagoEntity>>

    @Query(
        "SELECT * FROM pagos " +
            "WHERE post_time >= :desdeMs AND post_time <= :hastaMs " +
            "ORDER BY post_time DESC, guardado_en DESC"
    )
    fun observarPorRango(desdeMs: Long, hastaMs: Long): Flow<List<PagoEntity>>

    @Query(
        "DELETE FROM pagos WHERE estado = '${PagoEntity.ESTADO_PUBLICADO}' " +
            "AND publicado_en IS NOT NULL AND publicado_en < :corteEnMs"
    )
    suspend fun borrarPublicadosAnterioresA(corteEnMs: Long): Int

    /**
     * Inserta el pago con OnConflictStrategy.IGNORE y verifica explicitamente que la fila
     * exista en la tabla antes de confirmar el guardado.
     */
    @Transaction
    suspend fun guardarYConfirmar(pago: PagoEntity): ResultadoGuardado {
        val rowId = insertarSiNoExiste(pago)
        if (rowId != -1L) {
            return ResultadoGuardado.INSERTADO
        }
        return if (existePorClave(pago.clave)) {
            ResultadoGuardado.YA_EXISTIA
        } else {
            ResultadoGuardado.ERROR
        }
    }
}
