package com.dylanvillacorta.lectoryape.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.dylanvillacorta.lectoryape.data.LectorYapeDatabase

/**
 * Worker periodico diario de WorkManager que elimina de Room los pagos publicados
 * hace mas de 24 horas, conservando siempre los pagos pendientes.
 */
class LimpiezaPagosWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val dao = LectorYapeDatabase.getInstance(applicationContext).pagoDao()
        val limpiador = LimpiadorPagosLocales(
            repositorio = RepositorioLimpiezaPagos { corteEnMs ->
                dao.borrarPublicadosAnterioresA(corteEnMs)
            }
        )
        val borrados = limpiador.limpiar()
        Log.i(LOG_TAG, "Limpieza diaria completada: pagos publicados eliminados=$borrados")
        return Result.success()
    }

    companion object {
        const val LOG_TAG = "LectorYape"
    }
}
