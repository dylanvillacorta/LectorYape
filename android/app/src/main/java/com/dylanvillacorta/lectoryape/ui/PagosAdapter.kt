package com.dylanvillacorta.lectoryape.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.dylanvillacorta.lectoryape.R
import com.dylanvillacorta.lectoryape.data.EstadoPago
import com.dylanvillacorta.lectoryape.data.PagoEntity

/**
 * Adaptador del RecyclerView del visor de eventos de pagos.
 */
class PagosAdapter : ListAdapter<PagoEntity, PagosAdapter.PagoViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PagoViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_pago_evento, parent, false)
        return PagoViewHolder(view)
    }

    override fun onBindViewHolder(holder: PagoViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class PagoViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val remitenteText: TextView = itemView.findViewById(R.id.tv_item_remitente)
        private val montoText: TextView = itemView.findViewById(R.id.tv_item_monto)
        private val fechaText: TextView = itemView.findViewById(R.id.tv_item_fecha)
        private val estadoText: TextView = itemView.findViewById(R.id.tv_item_estado)
        private val seqText: TextView = itemView.findViewById(R.id.tv_item_seq)
        private val warningText: TextView = itemView.findViewById(R.id.tv_item_warning)
        private val textoCrudoText: TextView = itemView.findViewById(R.id.tv_item_texto_crudo)

        private val colorFondoNormal = itemView.context.getColor(R.color.pago_item_fondo_normal)
        private val colorFondoWarning = itemView.context.getColor(R.color.pago_warning_fondo)
        private val colorEstadoPendiente = itemView.context.getColor(R.color.pago_estado_pendiente)
        private val colorEstadoPublicado = itemView.context.getColor(R.color.pago_estado_publicado)

        fun bind(pago: PagoEntity) {
            val context = itemView.context
            val sinEsquema = pago.esquema == PagoEntity.ESQUEMA_PAQUETE_SIN_ESQUEMA
            if (sinEsquema) {
                itemView.setBackgroundColor(colorFondoWarning)
                warningText.visibility = View.VISIBLE
                textoCrudoText.text = pago.textoCrudo
                textoCrudoText.visibility = View.VISIBLE
            } else {
                itemView.setBackgroundColor(colorFondoNormal)
                warningText.visibility = View.GONE
                textoCrudoText.text = null
                textoCrudoText.visibility = View.GONE
            }

            val remitenteMostrar = pago.remitente?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.payment_sender_unknown)
            val montoMostrar = FormateadorEventoPago.formatearMontoSoles(pago.monto)
            val fechaMostrar = FormateadorEventoPago.formatearFechaLima(pago.postTime)

            remitenteText.text = remitenteMostrar
            montoText.text = montoMostrar
            fechaText.text = fechaMostrar

            val estadoMostrar = when (pago.estado) {
                EstadoPago.PENDIENTE -> {
                    estadoText.setTextColor(colorEstadoPendiente)
                    context.getString(R.string.payment_status_pending)
                }
                EstadoPago.PUBLICADO -> {
                    estadoText.setTextColor(colorEstadoPublicado)
                    context.getString(R.string.payment_status_published)
                }
            }
            estadoText.text = estadoMostrar

            val seq = pago.seqServidor
            val seqMostrar = if (seq != null) {
                val textoSeq = context.getString(R.string.payment_seq_format, seq)
                seqText.text = textoSeq
                seqText.visibility = View.VISIBLE
                textoSeq
            } else {
                seqText.text = null
                seqText.visibility = View.GONE
                null
            }

            itemView.contentDescription = buildString {
                if (sinEsquema) {
                    append(context.getString(R.string.payment_warning_unhandled))
                    append(", ")
                }
                append(remitenteMostrar)
                append(", ")
                append(montoMostrar)
                append(", ")
                append(fechaMostrar)
                append(", ")
                append(estadoMostrar)
                if (seqMostrar != null) {
                    append(", ")
                    append(seqMostrar)
                }
                if (sinEsquema) {
                    append(", ")
                    append(pago.textoCrudo)
                }
            }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<PagoEntity>() {
        override fun areItemsTheSame(oldItem: PagoEntity, newItem: PagoEntity): Boolean {
            return oldItem.clave == newItem.clave
        }

        override fun areContentsTheSame(oldItem: PagoEntity, newItem: PagoEntity): Boolean {
            return oldItem == newItem
        }
    }
}
