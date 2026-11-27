package com.dylanvillacorta.lectoryape.ui

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.dylanvillacorta.lectoryape.R
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.LectorYapeDatabase
import com.dylanvillacorta.lectoryape.data.UltimoErrorPublicacion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Visor de pagos capturados desde Room, ordenados del mas reciente al mas antiguo.
 * Observa Room solo mientras esta visible para liberar memoria al cerrarse.
 */
class VisorEventosActivity : Activity() {

    private lateinit var configuracionLocal: ConfiguracionLocal
    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: PagosAdapter
    private lateinit var emptyView: TextView
    private lateinit var countView: TextView
    private lateinit var lastErrorView: TextView

    private var observacionScope: CoroutineScope? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_visor_eventos)

        configuracionLocal = ConfiguracionLocal(this)
        emptyView = findViewById(R.id.tv_events_empty)
        countView = findViewById(R.id.tv_events_count)
        lastErrorView = findViewById(R.id.tv_last_publish_error)

        findViewById<Button>(R.id.btn_events_back).setOnClickListener {
            finish()
        }

        adapter = PagosAdapter()
        recyclerView = findViewById(R.id.rv_events)
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter
    }

    override fun onStart() {
        super.onStart()
        observacionScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        observacionScope = scope
        val pagoDao = LectorYapeDatabase.getInstance(this).pagoDao()

        scope.launch {
            launch {
                pagoDao.observarRecientes(LIMITE_PAGOS_RECIENTES).collectLatest { pagos ->
                    adapter.submitList(pagos)
                    countView.text = resources.getQuantityString(
                        R.plurals.events_count_format,
                        pagos.size,
                        pagos.size
                    )
                    emptyView.visibility = if (pagos.isEmpty()) View.VISIBLE else View.GONE
                }
            }
            launch {
                configuracionLocal.observarUltimoErrorPublicacion().collectLatest { error ->
                    mostrarUltimoError(error)
                }
            }
        }
    }

    override fun onStop() {
        observacionScope?.cancel()
        observacionScope = null
        super.onStop()
    }

    override fun onDestroy() {
        adapter.submitList(null)
        recyclerView.adapter = null
        recyclerView.layoutManager = null
        super.onDestroy()
    }

    private fun mostrarUltimoError(error: UltimoErrorPublicacion?) {
        if (error == null) {
            lastErrorView.visibility = View.GONE
            return
        }
        val horaLima = FormateadorEventoPago.formatearFechaLima(error.ocurridoEnMs)
        lastErrorView.text = getString(
            R.string.last_publish_error_format,
            error.codigoHttp,
            horaLima,
            error.detalle
        )
        lastErrorView.visibility = View.VISIBLE
    }

    companion object {
        const val LIMITE_PAGOS_RECIENTES = 500
    }
}
