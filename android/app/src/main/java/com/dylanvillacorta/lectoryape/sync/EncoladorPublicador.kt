package com.dylanvillacorta.lectoryape.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Programa el trabajo unico de publicacion de pagos en WorkManager.
 *
 * Usa ExistingWorkPolicy.APPEND_OR_REPLACE para no interrumpir una peticion HTTP en curso
 * (como haria REPLACE) ni descartar un pago recien guardado mientras el worker esta por
 * terminar (como haria KEEP); si ya hay un worker ejecutandose, encadena una nueva
 * corrida al finalizar, y reemplaza cadenas fallidas/canceladas.
 */
object EncoladorPublicador {

    const val NOMBRE_TRABAJO_UNICO = "publicar_pagos_pendientes"
    private const val BACKOFF_INICIAL_SEGUNDOS = 30L

    fun crearSolicitud(): OneTimeWorkRequest {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        return OneTimeWorkRequestBuilder<PublicadorPagosWorker>()
            .setConstraints(constraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                BACKOFF_INICIAL_SEGUNDOS,
                TimeUnit.SECONDS
            )
            .build()
    }

    fun encolar(context: Context) {
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            NOMBRE_TRABAJO_UNICO,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            crearSolicitud()
        )
    }
}
