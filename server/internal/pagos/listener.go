package pagos

import (
	"context"
	"log/slog"
	"sync"
	"time"

	"github.com/jackc/pgx/v5"
)

const (
	backoffInicial = 500 * time.Millisecond
	backoffMaximo  = 15 * time.Second
)

// SuscriptorPagos permite a los streams SSE recibir avisos cuando se confirma un pago nuevo.
type SuscriptorPagos interface {
	Suscribir() (avisos <-chan struct{}, cancelar func())
}

// NotificadorMemoria implementa SuscriptorPagos en memoria para pruebas unitarias.
type NotificadorMemoria struct {
	hub *suscriptoresHub
}

// NewNotificadorMemoria crea un notificador en memoria sin dependencia de Postgres.
func NewNotificadorMemoria() *NotificadorMemoria {
	return &NotificadorMemoria{hub: newSuscriptoresHub()}
}

// Suscribir registra un canal para recibir avisos.
func (n *NotificadorMemoria) Suscribir() (<-chan struct{}, func()) {
	return n.hub.suscribir()
}

// Notificar despierta a todos los suscriptores activos.
func (n *NotificadorMemoria) Notificar() {
	n.hub.notificarTodos()
}

// NotificadorPostgres mantiene una única conexión dedicada con LISTEN pagos_nuevos
// y reparte las señales de notificación a todos los streams SSE activos del proceso.
type NotificadorPostgres struct {
	databaseURL string
	logger      *slog.Logger
	hub         *suscriptoresHub
	readyOnce   sync.Once
	readyCh     chan struct{}
}

// NewNotificadorPostgres construye un oyente dedicado de Postgres LISTEN/NOTIFY.
func NewNotificadorPostgres(databaseURL string, logger *slog.Logger) *NotificadorPostgres {
	if logger == nil {
		logger = slog.Default()
	}
	return &NotificadorPostgres{
		databaseURL: databaseURL,
		logger:      logger,
		hub:         newSuscriptoresHub(),
		readyCh:     make(chan struct{}),
	}
}

// Suscribir registra un stream SSE para recibir avisos de nuevos pagos.
func (n *NotificadorPostgres) Suscribir() (<-chan struct{}, func()) {
	return n.hub.suscribir()
}

// EsperarListo bloquea hasta que la conexión inicial haya ejecutado LISTEN o el contexto termine.
func (n *NotificadorPostgres) EsperarListo(ctx context.Context) error {
	select {
	case <-n.readyCh:
		return nil
	case <-ctx.Done():
		return ctx.Err()
	}
}

// Run ejecuta el bucle de escucha y reconexión con backoff exponencial hasta que ctx se cancele.
func (n *NotificadorPostgres) Run(ctx context.Context) {
	backoff := backoffInicial
	for {
		if ctx.Err() != nil {
			return
		}

		conectado := n.escucharUnaSesion(ctx)
		if ctx.Err() != nil {
			return
		}
		if conectado {
			backoff = backoffInicial
		}

		timer := time.NewTimer(backoff)
		select {
		case <-ctx.Done():
			timer.Stop()
			return
		case <-timer.C:
		}

		backoff *= 2
		if backoff > backoffMaximo {
			backoff = backoffMaximo
		}
	}
}

func (n *NotificadorPostgres) escucharUnaSesion(ctx context.Context) bool {
	conn, err := pgx.Connect(ctx, n.databaseURL)
	if err != nil {
		if ctx.Err() == nil {
			n.logger.Warn("error al conectar oyente LISTEN/NOTIFY a Postgres", "error", err)
		}
		return false
	}
	defer func() {
		closeCtx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
		defer cancel()
		_ = conn.Close(closeCtx)
	}()

	if _, err := conn.Exec(ctx, "LISTEN "+CanalPagosNuevos); err != nil {
		if ctx.Err() == nil {
			n.logger.Warn("error al ejecutar LISTEN en Postgres", "canal", CanalPagosNuevos, "error", err)
		}
		return false
	}

	n.readyOnce.Do(func() {
		close(n.readyCh)
	})
	// Despertar streams abiertos tras una reconexión para recuperar pagos ocurridos en el corte.
	n.hub.notificarTodos()

	for {
		if _, err := conn.WaitForNotification(ctx); err != nil {
			if ctx.Err() == nil {
				n.logger.Warn("conexión LISTEN/NOTIFY interrumpida; reconectando", "error", err)
			}
			return true
		}
		n.hub.notificarTodos()
	}
}

type suscriptoresHub struct {
	mu     sync.Mutex
	nextID uint64
	subs   map[uint64]chan struct{}
}

func newSuscriptoresHub() *suscriptoresHub {
	return &suscriptoresHub{
		subs: make(map[uint64]chan struct{}),
	}
}

func (h *suscriptoresHub) suscribir() (<-chan struct{}, func()) {
	ch := make(chan struct{}, 1)
	h.mu.Lock()
	h.nextID++
	id := h.nextID
	h.subs[id] = ch
	h.mu.Unlock()

	cancelar := func() {
		h.mu.Lock()
		delete(h.subs, id)
		h.mu.Unlock()
	}
	return ch, cancelar
}

func (h *suscriptoresHub) notificarTodos() {
	h.mu.Lock()
	for _, ch := range h.subs {
		select {
		case ch <- struct{}{}:
		default:
		}
	}
	h.mu.Unlock()
}
