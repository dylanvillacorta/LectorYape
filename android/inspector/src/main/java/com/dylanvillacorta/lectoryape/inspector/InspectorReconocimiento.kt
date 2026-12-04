package com.dylanvillacorta.lectoryape.inspector

import com.dylanvillacorta.lectoryape.esquemas.CatalogoEsquemas
import com.dylanvillacorta.lectoryape.esquemas.CategoriaReconocimiento
import com.dylanvillacorta.lectoryape.esquemas.ReconocedorNotificaciones
import com.dylanvillacorta.lectoryape.esquemas.Reconocimiento
import org.json.JSONObject

enum class CategoriaInspector {
    RECONOCIDA,
    PAQUETE_SIN_ESQUEMA,
    NO_ES_PAGO,
    RESUMEN_DE_GRUPO,
    VACIA,
    OTRO_PAQUETE,
    ERROR_RECONOCIMIENTO;

    companion object {
        fun desdeEsquemas(categoria: CategoriaReconocimiento): CategoriaInspector {
            return when (categoria) {
                CategoriaReconocimiento.RECONOCIDA -> RECONOCIDA
                CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA -> PAQUETE_SIN_ESQUEMA
                CategoriaReconocimiento.NO_ES_PAGO -> NO_ES_PAGO
                CategoriaReconocimiento.RESUMEN_DE_GRUPO -> RESUMEN_DE_GRUPO
                CategoriaReconocimiento.VACIA -> VACIA
                CategoriaReconocimiento.OTRO_PAQUETE -> OTRO_PAQUETE
            }
        }
    }
}

data class RegistroReconocimiento(
    val categoria: CategoriaInspector,
    val esquemaId: String? = null,
    val remitente: String? = null,
    val monto: String? = null,
    val codigoSeguridad: String? = null,
    val version: String? = null,
    val error: String? = null,
)

enum class FiltroLista {
    TODAS,
    SOLO_YAPE,
    SOLO_SIN_ESQUEMA,
}

data class ContadoresYape(
    val reconocidas: Int,
    val sinEsquema: Int,
    val ignoradas: Int,
    val errores: Int = 0,
)

data class PresentacionFila(
    val etiqueta: String?,
    val detalle: String,
    val fondoColor: Int,
    val etiquetaColor: Int,
    val contentDescription: String = "",
)

object InspectorReconocimiento {

    const val PAQUETE_SHELL = "com.android.shell"
    const val MAX_ERROR_LENGTH = 200

    private const val COLOR_FONDO_RECONOCIDA = 0xFFE8F5E9.toInt()
    private const val COLOR_ETIQUETA_RECONOCIDA = 0xFF146C43.toInt()
    private const val COLOR_FONDO_SIN_ESQUEMA = 0xFFFFF3CD.toInt()
    private const val COLOR_ETIQUETA_SIN_ESQUEMA = 0xFF664D03.toInt()
    private const val COLOR_FONDO_IGNORADA = 0xFFECEFF1.toInt()
    private const val COLOR_ETIQUETA_IGNORADA = 0xFF495057.toInt()
    private const val COLOR_FONDO_OTRO = 0x00000000
    private const val COLOR_ETIQUETA_OTRO = 0xFF444444.toInt()

    fun paqueteEfectivo(
        packageName: String?,
        permitirShell: Boolean = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
    ): String? {
        if (permitirShell && packageName == PAQUETE_SHELL) {
            return CatalogoEsquemas.PAQUETE_YAPE
        }
        return packageName
    }

    fun reconocer(
        packageName: String?,
        titulo: CharSequence?,
        texto: CharSequence?,
        textoLargo: CharSequence?,
        esResumenDeGrupo: Boolean = false,
        versionInspector: String? = BuildConfig.VERSION_NAME,
        permitirShell: Boolean = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
        evaluador: (String?, CharSequence?, CharSequence?, CharSequence?, Boolean) -> Reconocimiento =
            ReconocedorNotificaciones::reconocer,
    ): RegistroReconocimiento {
        return try {
            val resultado = evaluador(
                paqueteEfectivo(packageName, permitirShell),
                titulo,
                texto,
                textoLargo,
                esResumenDeGrupo,
            )
            RegistroReconocimiento(
                categoria = CategoriaInspector.desdeEsquemas(resultado.categoria),
                esquemaId = resultado.esquemaId,
                remitente = resultado.remitente,
                monto = resultado.monto,
                codigoSeguridad = resultado.codigoSeguridad,
                version = versionInspector,
            )
        } catch (t: Throwable) {
            RegistroReconocimiento(
                categoria = CategoriaInspector.ERROR_RECONOCIMIENTO,
                version = versionInspector,
                error = formatearErrorAcotado(t),
            )
        }
    }

    fun desdeJson(
        obj: JSONObject,
        permitirShell: Boolean = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
        evaluador: (String?, CharSequence?, CharSequence?, CharSequence?, Boolean) -> Reconocimiento =
            ReconocedorNotificaciones::reconocer,
        versionActual: String = BuildConfig.VERSION_NAME,
    ): RegistroReconocimiento {
        val recObj = obj.optJSONObject("reconocimiento")
        var versionGuardada: String? = null
        if (recObj != null) {
            versionGuardada = optNullableString(recObj, "version")
            val catNombre = optNullableString(recObj, "categoria")
            val categoria = catNombre?.let { nombre ->
                CategoriaInspector.entries.firstOrNull { it.name == nombre }
            }
            if (categoria != null && (categoria != CategoriaInspector.PAQUETE_SIN_ESQUEMA || versionGuardada == versionActual)) {
                return RegistroReconocimiento(
                    categoria = categoria,
                    esquemaId = optNullableString(recObj, "esquema_id"),
                    remitente = optNullableString(recObj, "remitente"),
                    monto = optNullableString(recObj, "monto"),
                    codigoSeguridad = optNullableString(recObj, "codigo_seguridad"),
                    version = versionGuardada,
                    error = optNullableString(recObj, "error")?.let(::acotarMensaje),
                )
            }
        }

        val packageName = optNullableString(obj, "package_name")
        val notifObj = obj.optJSONObject("notification")
        val isGroupSummary = notifObj?.optBoolean("is_group_summary", false) == true
        val extrasObj = notifObj?.optJSONObject("extras")
        val titulo = optNullableString(extrasObj, "android.title")
        val texto = optNullableString(extrasObj, "android.text")
        val textoLargo = optNullableString(extrasObj, "android.bigText")

        return reconocer(
            packageName = packageName,
            titulo = titulo,
            texto = texto,
            textoLargo = textoLargo,
            esResumenDeGrupo = isGroupSummary,
            versionInspector = versionGuardada,
            permitirShell = permitirShell,
            evaluador = evaluador,
        )
    }

    fun cumpleFiltro(
        categoria: CategoriaInspector,
        filtro: FiltroLista,
        packageName: String? = null,
        permitirShell: Boolean = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
    ): Boolean {
        return when (filtro) {
            FiltroLista.TODAS -> true
            FiltroLista.SOLO_YAPE -> when (categoria) {
                CategoriaInspector.OTRO_PAQUETE -> false
                CategoriaInspector.ERROR_RECONOCIMIENTO ->
                    packageName == null || paqueteEfectivo(packageName, permitirShell) == CatalogoEsquemas.PAQUETE_YAPE
                else -> true
            }
            FiltroLista.SOLO_SIN_ESQUEMA -> categoria == CategoriaInspector.PAQUETE_SIN_ESQUEMA
        }
    }

    fun esDeYape(
        categoria: CategoriaInspector,
        packageName: String?,
        permitirShell: Boolean = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
    ): Boolean {
        return when (categoria) {
            CategoriaInspector.OTRO_PAQUETE -> false
            CategoriaInspector.ERROR_RECONOCIMIENTO ->
                packageName != null && paqueteEfectivo(packageName, permitirShell) == CatalogoEsquemas.PAQUETE_YAPE
            else -> true
        }
    }

    fun presentarFila(
        reconocimiento: RegistroReconocimiento,
        title: String?,
        textoVisible: String?,
        evento: String? = null,
        appDisplay: String? = null,
        tiempoDisplay: String? = null,
    ): PresentacionFila {
        val esRemoved = evento == CaptureEvent.REMOVED.name
        val base = when (reconocimiento.categoria) {
            CategoriaInspector.RECONOCIDA -> {
                val esquema = reconocimiento.esquemaId ?: "-"
                val remitente = reconocimiento.remitente ?: "-"
                val monto = reconocimiento.monto ?: "-"
                val etiqueta = if (esRemoved) {
                    "YAPE · RECONOCIDA · $esquema (eliminada)"
                } else {
                    "YAPE · RECONOCIDA · $esquema"
                }
                Triple(
                    etiqueta,
                    "$remitente · S/ $monto",
                    if (esRemoved) COLOR_FONDO_IGNORADA to COLOR_ETIQUETA_IGNORADA
                    else COLOR_FONDO_RECONOCIDA to COLOR_ETIQUETA_RECONOCIDA,
                )
            }
            CategoriaInspector.PAQUETE_SIN_ESQUEMA -> {
                val texto = textoVisible?.takeIf { it.isNotBlank() }
                    ?: title?.takeIf { it.isNotBlank() }
                    ?: "(sin texto)"
                val etiqueta = if (esRemoved) {
                    "YAPE · SIN ESQUEMA (eliminada)"
                } else {
                    "YAPE · SIN ESQUEMA"
                }
                Triple(
                    etiqueta,
                    texto,
                    if (esRemoved) COLOR_FONDO_IGNORADA to COLOR_ETIQUETA_IGNORADA
                    else COLOR_FONDO_SIN_ESQUEMA to COLOR_ETIQUETA_SIN_ESQUEMA,
                )
            }
            CategoriaInspector.NO_ES_PAGO -> {
                val detalle = title?.takeIf { it.isNotBlank() }
                    ?: textoVisible?.takeIf { it.isNotBlank() }
                    ?: "(sin contenido)"
                val etiqueta = if (esRemoved) {
                    "YAPE · NO ES PAGO (promoción, eliminada)"
                } else {
                    "YAPE · NO ES PAGO (promoción)"
                }
                Triple(
                    etiqueta,
                    detalle,
                    COLOR_FONDO_IGNORADA to COLOR_ETIQUETA_IGNORADA,
                )
            }
            CategoriaInspector.RESUMEN_DE_GRUPO,
            CategoriaInspector.VACIA -> {
                val etiqueta = if (esRemoved) {
                    "YAPE · IGNORADA (resumen de grupo o vacía, eliminada)"
                } else {
                    "YAPE · IGNORADA (resumen de grupo o vacía)"
                }
                Triple(
                    etiqueta,
                    title?.takeIf { it.isNotBlank() } ?: "(sin contenido)",
                    COLOR_FONDO_IGNORADA to COLOR_ETIQUETA_IGNORADA,
                )
            }
            CategoriaInspector.ERROR_RECONOCIMIENTO -> {
                val etiqueta = if (esRemoved) {
                    "ERROR DE RECONOCIMIENTO (eliminada)"
                } else {
                    "ERROR DE RECONOCIMIENTO"
                }
                val detalle = reconocimiento.error?.takeIf { it.isNotBlank() }
                    ?: textoVisible?.takeIf { it.isNotBlank() }
                    ?: "(error de reconocimiento)"
                Triple(
                    etiqueta,
                    detalle,
                    if (esRemoved) COLOR_FONDO_IGNORADA to COLOR_ETIQUETA_IGNORADA
                    else COLOR_FONDO_SIN_ESQUEMA to COLOR_ETIQUETA_SIN_ESQUEMA,
                )
            }
            CategoriaInspector.OTRO_PAQUETE -> {
                Triple(
                    null,
                    title?.takeIf { it.isNotBlank() } ?: "(sin titulo)",
                    COLOR_FONDO_OTRO to COLOR_ETIQUETA_OTRO,
                )
            }
        }

        val etiqueta = base.first
        val detalle = base.second
        val (fondoColor, etiquetaColor) = base.third
        val partesDescripcion = buildList {
            add(etiqueta ?: "Otra aplicacion")
            tiempoDisplay?.takeIf { it.isNotBlank() }?.let(::add)
            evento?.takeIf { it.isNotBlank() }?.let(::add)
            appDisplay?.takeIf { it.isNotBlank() }?.let(::add)
            add(detalle)
        }
        return PresentacionFila(
            etiqueta = etiqueta,
            detalle = detalle,
            fondoColor = fondoColor,
            etiquetaColor = etiquetaColor,
            contentDescription = partesDescripcion.joinToString(separator = ", "),
        )
    }

    internal fun formatearErrorAcotado(t: Throwable): String {
        val nombre = try {
            t.javaClass.simpleName.ifBlank { t.javaClass.name }
        } catch (_: Throwable) {
            "Throwable"
        }
        val mensaje = try {
            t.message?.replace('\n', ' ')?.replace('\r', ' ')?.trim().orEmpty()
        } catch (_: Throwable) {
            ""
        }
        val completo = if (mensaje.isNotEmpty()) "$nombre: $mensaje" else nombre
        return acotarMensaje(completo)
    }

    private fun acotarMensaje(texto: String): String {
        val limpio = texto.replace('\n', ' ').replace('\r', ' ').trim()
        return if (limpio.length > MAX_ERROR_LENGTH) {
            limpio.take(MAX_ERROR_LENGTH - 3) + "..."
        } else {
            limpio
        }
    }

    fun optNullableString(obj: JSONObject?, key: String): String? {
        if (obj == null || obj.isNull(key)) return null
        return obj.optString(key, "").takeIf { it.isNotBlank() && it != "null" }
    }
}
