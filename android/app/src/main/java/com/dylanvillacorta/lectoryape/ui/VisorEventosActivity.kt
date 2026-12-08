package com.dylanvillacorta.lectoryape.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.dylanvillacorta.lectoryape.R
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.LectorYapeDatabase
import com.dylanvillacorta.lectoryape.data.PagoEntity
import com.dylanvillacorta.lectoryape.data.UltimoErrorPublicacion
import com.dylanvillacorta.lectoryape.keepalive.KeepaliveService
import com.dylanvillacorta.lectoryape.keepalive.RequisitoFaltante
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Visor de pagos capturados desde Room, filtrados por periodo en zona America/Lima
 * y ordenados del mas reciente al mas antiguo.
 * Observa Room solo mientras esta visible para liberar memoria al cerrarse.
 */
class VisorEventosActivity : Activity() {

    private lateinit var configuracionLocal: ConfiguracionLocal
    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: PagosAdapter
    private lateinit var emptyView: TextView
    private lateinit var periodView: TextView
    private lateinit var countView: TextView
    private lateinit var retentionHelpView: TextView
    private lateinit var lastErrorView: TextView
    private lateinit var configWarningView: TextView
    private lateinit var btnHoy: Button
    private lateinit var btnAyer: Button
    private lateinit var btnRango: Button

    private val filtroFlow = MutableStateFlow<PeriodoFiltro>(PeriodoFiltro.Hoy)
    private val diaActualFlow = MutableStateFlow(LocalDate.now(CalculadoraFiltroPagos.ZONA_LIMA))
    private var observacionScope: CoroutineScope? = null

    internal var relojMs: () -> Long = { System.currentTimeMillis() }
    internal var proveedorFaltantes: () -> List<RequisitoFaltante> = {
        KeepaliveService.evaluarFaltantes(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_visor_eventos)

        configuracionLocal = ConfiguracionLocal(this)
        emptyView = findViewById(R.id.tv_events_empty)
        periodView = findViewById(R.id.tv_events_period)
        countView = findViewById(R.id.tv_events_count)
        retentionHelpView = findViewById(R.id.tv_events_retention_help)
        lastErrorView = findViewById(R.id.tv_last_publish_error)
        configWarningView = findViewById(R.id.tv_events_config_warning)
        btnHoy = findViewById(R.id.btn_filter_today)
        btnAyer = findViewById(R.id.btn_filter_yesterday)
        btnRango = findViewById(R.id.btn_filter_range)

        retentionHelpView.text = getString(
            R.string.events_retention_help,
            PagoEntity.DIAS_RETENCION_PUBLICADOS
        )

        findViewById<Button>(R.id.btn_events_config).setOnClickListener {
            abrirConfiguracion()
        }
        configWarningView.setOnClickListener {
            abrirConfiguracion()
        }

        btnHoy.setOnClickListener { aplicarFiltro(PeriodoFiltro.Hoy) }
        btnAyer.setOnClickListener { aplicarFiltro(PeriodoFiltro.Ayer) }
        btnRango.setOnClickListener { iniciarSelectorRango() }

        restaurarFiltro(savedInstanceState)
        actualizarEstadoBotonesFiltro(filtroFlow.value)

        adapter = PagosAdapter()
        recyclerView = findViewById(R.id.rv_events)
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter
    }

    private fun actualizarAvisoConfiguracion() {
        val faltantes = proveedorFaltantes()
        configWarningView.visibility = if (faltantes.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun abrirConfiguracion() {
        startActivity(
            Intent(this, ConfigActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        when (val filtro = filtroFlow.value) {
            PeriodoFiltro.Hoy -> outState.putString(STATE_FILTRO_TIPO, TIPO_HOY)
            PeriodoFiltro.Ayer -> outState.putString(STATE_FILTRO_TIPO, TIPO_AYER)
            is PeriodoFiltro.Rango -> {
                outState.putString(STATE_FILTRO_TIPO, TIPO_RANGO)
                outState.putString(STATE_RANGO_INICIO, filtro.inicio.toString())
                outState.putString(STATE_RANGO_FIN, filtro.fin.toString())
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onStart() {
        super.onStart()
        observacionScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        observacionScope = scope
        diaActualFlow.value = fechaLimaActual()
        val pagoDao = LectorYapeDatabase.getInstance(this).pagoDao()

        scope.launch {
            launch {
                combine(filtroFlow, diaActualFlow) { periodo, _ ->
                    CalculadoraFiltroPagos.calcularRango(periodo, relojMs())
                }
                    .distinctUntilChanged()
                    .flatMapLatest { rango ->
                        pagoDao.observarPorRango(rango.desdeMs, rango.hastaMs)
                            .map { pagos ->
                                val resumen = CalculadoraFiltroPagos.calcularResumen(pagos)
                                Triple(rango, pagos, resumen)
                            }
                    }
                    .flowOn(Dispatchers.Default)
                    .collectLatest { (rango, pagos, resumen) ->
                        adapter.submitList(pagos)
                        periodView.text = getString(R.string.events_period_format, rango.etiqueta)
                        val cantidadTexto = resources.getQuantityString(
                            R.plurals.events_count_format,
                            resumen.cantidad,
                            resumen.cantidad
                        )
                        countView.text = if (resumen.sinMonto > 0) {
                            getString(
                                R.string.events_summary_with_unpriced_format,
                                cantidadTexto,
                                resumen.sumaSoles.toPlainString(),
                                resumen.sinMonto
                            )
                        } else {
                            getString(
                                R.string.events_summary_format,
                                cantidadTexto,
                                resumen.sumaSoles.toPlainString()
                            )
                        }
                        emptyView.visibility = if (pagos.isEmpty()) View.VISIBLE else View.GONE
                    }
            }
            launch {
                while (isActive) {
                    val ahora = relojMs()
                    val hoy = Instant.ofEpochMilli(ahora)
                        .atZone(CalculadoraFiltroPagos.ZONA_LIMA)
                        .toLocalDate()
                    val proximaMedianocheMs = hoy.plusDays(1)
                        .atStartOfDay(CalculadoraFiltroPagos.ZONA_LIMA)
                        .toInstant()
                        .toEpochMilli()
                    val esperaMs = (proximaMedianocheMs - ahora + 50L).coerceAtLeast(1_000L)
                    delay(esperaMs)
                    actualizarDiaSiCambio()
                }
            }
            launch {
                configuracionLocal.observarUltimoErrorPublicacion().collectLatest { error ->
                    mostrarUltimoError(error)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        actualizarDiaSiCambio()
        actualizarAvisoConfiguracion()
    }

    private fun fechaLimaActual(): LocalDate {
        return Instant.ofEpochMilli(relojMs())
            .atZone(CalculadoraFiltroPagos.ZONA_LIMA)
            .toLocalDate()
    }

    internal fun actualizarDiaSiCambio() {
        val hoy = fechaLimaActual()
        if (diaActualFlow.value != hoy) {
            diaActualFlow.value = hoy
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

    internal fun aplicarFiltro(periodo: PeriodoFiltro) {
        filtroFlow.value = periodo
        actualizarEstadoBotonesFiltro(periodo)
    }

    internal fun confirmarRangoSeleccionado(inicio: LocalDateTime, fin: LocalDateTime): Boolean {
        if (!CalculadoraFiltroPagos.esRangoValido(inicio, fin)) {
            AlertDialog.Builder(this)
                .setTitle(R.string.events_range_invalid_title)
                .setMessage(R.string.events_range_invalid_message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return false
        }
        aplicarFiltro(PeriodoFiltro.Rango(inicio, fin))
        return true
    }

    private fun actualizarEstadoBotonesFiltro(periodo: PeriodoFiltro) {
        val botones = listOf(
            btnHoy to (periodo is PeriodoFiltro.Hoy),
            btnAyer to (periodo is PeriodoFiltro.Ayer),
            btnRango to (periodo is PeriodoFiltro.Rango)
        )
        for ((boton, activo) in botones) {
            boton.isSelected = activo
            boton.setTypeface(null, if (activo) Typeface.BOLD else Typeface.NORMAL)
            boton.alpha = if (activo) 1.0f else 0.7f
        }
    }

    private fun restaurarFiltro(savedInstanceState: Bundle?) {
        val tipo = savedInstanceState?.getString(STATE_FILTRO_TIPO) ?: return
        when (tipo) {
            TIPO_HOY -> filtroFlow.value = PeriodoFiltro.Hoy
            TIPO_AYER -> filtroFlow.value = PeriodoFiltro.Ayer
            TIPO_RANGO -> {
                val inicioStr = savedInstanceState.getString(STATE_RANGO_INICIO)
                val finStr = savedInstanceState.getString(STATE_RANGO_FIN)
                val inicio = inicioStr?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
                val fin = finStr?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
                if (inicio != null && fin != null && CalculadoraFiltroPagos.esRangoValido(inicio, fin)) {
                    filtroFlow.value = PeriodoFiltro.Rango(inicio, fin)
                }
            }
        }
    }

    private fun iniciarSelectorRango() {
        val hoyLima = Instant.ofEpochMilli(relojMs())
            .atZone(CalculadoraFiltroPagos.ZONA_LIMA)
            .toLocalDate()
        val rangoActual = filtroFlow.value as? PeriodoFiltro.Rango
        val inicioBase = rangoActual?.inicio ?: LocalDateTime.of(hoyLima, LocalTime.of(0, 0))
        val finBase = rangoActual?.fin ?: LocalDateTime.of(hoyLima, LocalTime.of(23, 59))

        mostrarDatePicker(
            titulo = getString(R.string.events_range_start_date_title),
            fechaInicial = inicioBase.toLocalDate()
        ) { fechaInicio ->
            mostrarTimePicker(
                titulo = getString(R.string.events_range_start_time_title),
                horaInicial = inicioBase.hour,
                minutoInicial = inicioBase.minute
            ) { horaInicio, minutoInicio ->
                val inicio = LocalDateTime.of(fechaInicio, LocalTime.of(horaInicio, minutoInicio))
                val fechaFinInicial = if (finBase.toLocalDate().isBefore(fechaInicio)) {
                    fechaInicio
                } else {
                    finBase.toLocalDate()
                }
                mostrarDatePicker(
                    titulo = getString(R.string.events_range_end_date_title),
                    fechaInicial = fechaFinInicial
                ) { fechaFin ->
                    mostrarTimePicker(
                        titulo = getString(R.string.events_range_end_time_title),
                        horaInicial = finBase.hour,
                        minutoInicial = finBase.minute
                    ) { horaFin, minutoFin ->
                        val fin = LocalDateTime.of(fechaFin, LocalTime.of(horaFin, minutoFin))
                        confirmarRangoSeleccionado(inicio, fin)
                    }
                }
            }
        }
    }

    private fun mostrarDatePicker(
        titulo: String,
        fechaInicial: LocalDate,
        alSeleccionar: (LocalDate) -> Unit
    ) {
        DatePickerDialog(
            this,
            { _, year, month, dayOfMonth ->
                alSeleccionar(LocalDate.of(year, month + 1, dayOfMonth))
            },
            fechaInicial.year,
            fechaInicial.monthValue - 1,
            fechaInicial.dayOfMonth
        ).apply {
            setTitle(titulo)
        }.show()
    }

    private fun mostrarTimePicker(
        titulo: String,
        horaInicial: Int,
        minutoInicial: Int,
        alSeleccionar: (Int, Int) -> Unit
    ) {
        TimePickerDialog(
            this,
            { _, hourOfDay, minute ->
                alSeleccionar(hourOfDay, minute)
            },
            horaInicial,
            minutoInicial,
            true
        ).apply {
            setTitle(titulo)
        }.show()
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
        private const val STATE_FILTRO_TIPO = "state_filtro_tipo"
        private const val STATE_RANGO_INICIO = "state_rango_inicio"
        private const val STATE_RANGO_FIN = "state_rango_fin"
        private const val TIPO_HOY = "hoy"
        private const val TIPO_AYER = "ayer"
        private const val TIPO_RANGO = "rango"
    }
}
