package com.dylanvillacorta.lectoryape.inspector

import com.dylanvillacorta.lectoryape.esquemas.CatalogoEsquemas
import com.dylanvillacorta.lectoryape.esquemas.CategoriaReconocimiento
import com.dylanvillacorta.lectoryape.esquemas.ReconocedorNotificaciones
import org.json.JSONObject

data class RegistroReconocimiento(
    val categoria: CategoriaReconocimiento,
    val esquemaId: String? = null,
    val remitente: String? = null,
    val monto: String? = null,
    val codigoSeguridad: String? = null,
    val version: String? = null,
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
)

data class PresentacionFila(
    val etiqueta: String?,
    val detalle: String,
    val fondoColor: Int,
    val etiquetaColor: Int,
)

object InspectorReconocimiento {

    const val PAQUETE_SHELL = "com.android.shell"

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
    ): RegistroReconocimiento {
        val resultado = ReconocedorNotificaciones.reconocer(
            paquete = paqueteEfectivo(packageName, permitirShell),
            titulo = titulo,
            texto = texto,
            textoLargo = textoLargo,
            esResumenDeGrupo = esResumenDeGrupo,
        )
        return RegistroReconocimiento(
            categoria = resultado.categoria,
            esquemaId = resultado.esquemaId,
            remitente = resultado.remitente,
            monto = resultado.monto,
            codigoSeguridad = resultado.codigoSeguridad,
            version = versionInspector,
        )
    }

    fun desdeJson(
        obj: JSONObject,
        permitirShell: Boolean = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
    ): RegistroReconocimiento {
        val recObj = obj.optJSONObject("reconocimiento")
        if (recObj != null) {
            val catNombre = optNullableString(recObj, "categoria")
            val categoria = catNombre?.let { nombre ->
                CategoriaReconocimiento.entries.firstOrNull { it.name == nombre }
            }
            if (categoria != null) {
                return RegistroReconocimiento(
                    categoria = categoria,
                    esquemaId = optNullableString(recObj, "esquema_id"),
                    remitente = optNullableString(recObj, "remitente"),
                    monto = optNullableString(recObj, "monto"),
                    codigoSeguridad = optNullableString(recObj, "codigo_seguridad"),
                    version = optNullableString(recObj, "version"),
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
            versionInspector = null,
            permitirShell = permitirShell,
        )
    }

    fun cumpleFiltro(categoria: CategoriaReconocimiento, filtro: FiltroLista): Boolean {
        return when (filtro) {
            FiltroLista.TODAS -> true
            FiltroLista.SOLO_YAPE -> categoria != CategoriaReconocimiento.OTRO_PAQUETE
            FiltroLista.SOLO_SIN_ESQUEMA -> categoria == CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA
        }
    }

    fun presentarFila(
        reconocimiento: RegistroReconocimiento,
        title: String?,
        textoVisible: String?,
    ): PresentacionFila {
        return when (reconocimiento.categoria) {
            CategoriaReconocimiento.RECONOCIDA -> {
                val esquema = reconocimiento.esquemaId ?: "-"
                val remitente = reconocimiento.remitente ?: "-"
                val monto = reconocimiento.monto ?: "-"
                PresentacionFila(
                    etiqueta = "YAPE · RECONOCIDA · $esquema",
                    detalle = "$remitente · S/ $monto",
                    fondoColor = COLOR_FONDO_RECONOCIDA,
                    etiquetaColor = COLOR_ETIQUETA_RECONOCIDA,
                )
            }
            CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA -> {
                val texto = textoVisible?.takeIf { it.isNotBlank() }
                    ?: title?.takeIf { it.isNotBlank() }
                    ?: "(sin texto)"
                PresentacionFila(
                    etiqueta = "YAPE · SIN ESQUEMA",
                    detalle = texto,
                    fondoColor = COLOR_FONDO_SIN_ESQUEMA,
                    etiquetaColor = COLOR_ETIQUETA_SIN_ESQUEMA,
                )
            }
            CategoriaReconocimiento.RESUMEN_DE_GRUPO,
            CategoriaReconocimiento.VACIA -> {
                PresentacionFila(
                    etiqueta = "YAPE · IGNORADA (resumen de grupo o vacía)",
                    detalle = title?.takeIf { it.isNotBlank() } ?: "(sin contenido)",
                    fondoColor = COLOR_FONDO_IGNORADA,
                    etiquetaColor = COLOR_ETIQUETA_IGNORADA,
                )
            }
            CategoriaReconocimiento.OTRO_PAQUETE -> {
                PresentacionFila(
                    etiqueta = null,
                    detalle = title?.takeIf { it.isNotBlank() } ?: "(sin titulo)",
                    fondoColor = COLOR_FONDO_OTRO,
                    etiquetaColor = COLOR_ETIQUETA_OTRO,
                )
            }
        }
    }

    fun optNullableString(obj: JSONObject?, key: String): String? {
        if (obj == null || obj.isNull(key)) return null
        return obj.optString(key, "").takeIf { it.isNotBlank() && it != "null" }
    }
}
