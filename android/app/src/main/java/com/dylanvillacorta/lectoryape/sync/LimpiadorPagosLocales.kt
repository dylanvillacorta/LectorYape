package com.dylanvillacorta.lectoryape.sync

/**
 * Abstraccion de persistencia para pruebas JVM puras de la limpieza local.
 */
fun interface RepositorioLimpiezaPagos {
    suspend fun borrarPublicadosAnterioresA(corteEnMs: Long): Int
}

/**
 * Logica pura de limpieza diaria de pagos ya publicados con mas de 24 horas.
 */
class LimpiadorPagosLocales(
    private val repositorio: RepositorioLimpiezaPagos,
    private val reloj: RelojPublicador = RelojPublicador { System.currentTimeMillis() }
) {
    suspend fun limpiar(): Int {
        val corteEnMs = calcularCorteMs(reloj.ahoraMs())
        return repositorio.borrarPublicadosAnterioresA(corteEnMs)
    }

    companion object {
        const val RETENCION_MS: Long = 24L * 60L * 60L * 1000L

        fun calcularCorteMs(ahoraMs: Long): Long = ahoraMs - RETENCION_MS
    }
}
