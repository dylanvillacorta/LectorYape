package com.dylanvillacorta.lectoryape.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Programa el trabajo periodico diario de limpieza local de pagos publicados en WorkManager.
 *
 * Usa ExistingPeriodicWorkPolicy.KEEP para no reprogramar ni reiniciar el temporizador
 * si el trabajo ya se encuentra registrado en WorkManager.
 */
object EncoladorLimpieza {

    const val NOMBRE_TRABAJO_PERIODICO = "limpieza_diaria_pagos"
    const val INTERVALO_HORAS = 24L

    fun crearSolicitud(): PeriodicWorkRequest {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
            .build()

        return PeriodicWorkRequestBuilder<LimpiezaPagosWorker>(
            INTERVALO_HORAS,
            TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .build()
    }

    fun programar(context: Context) {
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            NOMBRE_TRABAJO_PERIODICO,
            ExistingPeriodicWorkPolicy.KEEP,
            crearSolicitud()
        )
    }
}
