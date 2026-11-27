package com.dylanvillacorta.lectoryape.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.dylanvillacorta.lectoryape.data.LectorYapeDatabase
import kotlinx.coroutines.CancellationException

/**
 * Worker periodico diario de WorkManager que elimina de Room los pagos publicados
 * hace mas de 24 horas, conservando siempre los pagos pendientes.
 */
class LimpiezaPagosWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return ejecutarLimpieza {
            val repositorio = repositorioParaPruebas
                ?: LectorYapeDatabase.getInstance(applicationContext).pagoDao().let { dao ->
                    RepositorioLimpiezaPagos { corteEnMs ->
                        dao.borrarPublicadosAnterioresA(corteEnMs)
                    }
                }
            LimpiadorPagosLocales(repositorio = repositorio).limpiar()
        }
    }

    companion object {
        const val LOG_TAG = "LectorYape"

        @Volatile
        internal var repositorioParaPruebas: RepositorioLimpiezaPagos? = null

        internal suspend fun ejecutarLimpieza(
            logInfo: (String) -> Unit = { mensaje -> Log.i(LOG_TAG, mensaje) },
            logError: (String, Throwable) -> Unit = { mensaje, ex -> Log.w(LOG_TAG, mensaje, ex) },
            accion: suspend () -> Int
        ): Result {
            return try {
                val borrados = accion()
                logInfo("Limpieza diaria completada: pagos publicados eliminados=$borrados")
                Result.success()
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                logError("Error al ejecutar limpieza diaria en Room; se programara reintento", ex)
                Result.retry()
            }
        }
    }
}
