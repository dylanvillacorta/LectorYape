package com.dylanvillacorta.lectoryape.esquemas

/**
 * Definicion versionada de un formato validado de notificacion de pago.
 */
data class EsquemaNotificacion(
    val id: String,
    val descripcion: String,
    val paquete: String,
    val patronTitulo: Regex? = null,
    val patronTexto: Regex,
    val validadoEl: String
) {
    init {
        require(id.isNotBlank() && id == id.uppercase()) {
            "El id del esquema debe ser no vacio y en MAYUSCULAS: $id"
        }
        require(paquete.isNotBlank()) {
            "El paquete del esquema no puede estar vacio"
        }
        require(validadoEl.isNotBlank()) {
            "La fecha de validacion no puede estar vacia"
        }
    }
}
