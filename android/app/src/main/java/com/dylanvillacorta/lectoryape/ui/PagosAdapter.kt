package com.dylanvillacorta.lectoryape.ui

import android.graphics.Color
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

        fun bind(pago: PagoEntity) {
            val context = itemView.context
            remitenteText.text = pago.remitente?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.payment_sender_unknown)
            montoText.text = FormateadorEventoPago.formatearMontoSoles(pago.monto)
            fechaText.text = FormateadorEventoPago.formatearFechaLima(pago.postTime)

            when (pago.estado) {
                EstadoPago.PENDIENTE -> {
                    estadoText.text = context.getString(R.string.payment_status_pending)
                    estadoText.setTextColor(Color.parseColor("#E65100"))
                }
                EstadoPago.PUBLICADO -> {
                    estadoText.text = context.getString(R.string.payment_status_published)
                    estadoText.setTextColor(Color.parseColor("#2E7D32"))
                }
            }

            val seq = pago.seqServidor
            if (seq != null) {
                seqText.text = context.getString(R.string.payment_seq_format, seq)
                seqText.visibility = View.VISIBLE
            } else {
                seqText.visibility = View.GONE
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
