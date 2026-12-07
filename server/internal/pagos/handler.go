package pagos

import (
	"context"
	"errors"
	"net/http"
	"sync"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
)

// HandlerOption configura opciones adicionales del handler de pagos.
type HandlerOption func(*Handler)

// WithSuscriptor configura el suscriptor de notificaciones en vivo para SSE.
func WithSuscriptor(s SuscriptorPagos) HandlerOption {
	return func(h *Handler) {
		h.suscriptor = s
	}
}

// WithMaxStreams configura el límite máximo de streams SSE simultáneos.
func WithMaxStreams(max int) HandlerOption {
	return func(h *Handler) {
		if max > 0 {
			h.maxStreams = max
		}
	}
}

// WithShutdownContext configura el contexto de apagado del servidor para cerrar streams activos.
func WithShutdownContext(ctx context.Context) HandlerOption {
	return func(h *Handler) {
		h.shutdownCtx = ctx
	}
}

// WithStreamIntervals configura los intervalos de respaldo y keepalive para SSE (útil en pruebas).
func WithStreamIntervals(fallback, keepalive time.Duration) HandlerOption {
	return func(h *Handler) {
		if fallback > 0 {
			h.fallbackInterval = fallback
		}
		if keepalive > 0 {
			h.keepaliveInterval = keepalive
		}
	}
}

// PagoService define las operaciones de negocio de pagos requeridas por el handler HTTP.
type PagoService interface {
	RegistrarPago(ctx context.Context, input RegistrarPagoInput) (api.ResultadoPago, error)
	ListarPagos(ctx context.Context, desde int64, limite int32) (api.PaginaPagos, error)
}

// Handler atiende los endpoints de registro y consulta secuencial de pagos (/v1/pagos).
type Handler struct {
	svc               PagoService
	suscriptor        SuscriptorPagos
	shutdownCtx       context.Context
	maxStreams        int
	activeStreams     int
	streamMu          sync.Mutex
	fallbackInterval  time.Duration
	keepaliveInterval time.Duration
}

// NewHandler construye el handler de pagos.
func NewHandler(svc PagoService, opts ...HandlerOption) *Handler {
	h := &Handler{
		svc:               svc,
		maxStreams:        defaultMaxStreamsSSE,
		fallbackInterval:  defaultStreamFallbackPeriod,
		keepaliveInterval: defaultStreamKeepalivePeriod,
	}
	for _, opt := range opts {
		if opt != nil {
			opt(h)
		}
	}
	return h
}

func (h *Handler) tryAcquireStream() bool {
	h.streamMu.Lock()
	defer h.streamMu.Unlock()
	if h.activeStreams >= h.maxStreams {
		return false
	}
	h.activeStreams++
	return true
}

func (h *Handler) releaseStream() {
	h.streamMu.Lock()
	if h.activeStreams > 0 {
		h.activeStreams--
	}
	h.streamMu.Unlock()
}

// RegistrarPago registra un pago de Yape de forma idempotente.
func (h *Handler) RegistrarPago(ctx context.Context, req api.RegistrarPagoRequestObject) (api.RegistrarPagoResponseObject, error) {
	if req.Body == nil {
		return badRequestRegistrar("El cuerpo de la petición es obligatorio."), nil
	}

	res, err := h.svc.RegistrarPago(ctx, RegistrarPagoInput{
		Clave:      req.Body.Clave,
		DeviceID:   req.Body.DeviceId.String(),
		NotifKey:   req.Body.NotifKey,
		PostTime:   req.Body.PostTime,
		PagadoEn:   req.Body.PagadoEn,
		Remitente:  req.Body.Remitente,
		Monto:      req.Body.Monto,
		Codigo:     req.Body.Codigo,
		Esquema:    req.Body.Esquema,
		TextoCrudo: req.Body.TextoCrudo,
	})
	if err != nil {
		if errors.Is(err, ErrClaveInvalida) || errors.Is(err, ErrMontoInvalido) || errors.Is(err, ErrMontoExcedeMaximo) {
			return badRequestRegistrar(err.Error()), nil
		}
		return nil, err
	}

	if res.Duplicado {
		return api.RegistrarPago200JSONResponse{
			Body: res,
			Headers: api.RegistrarPago200ResponseHeaders{
				CacheControl: "no-store",
			},
		}, nil
	}
	return api.RegistrarPago201JSONResponse{
		Body: res,
		Headers: api.RegistrarPago201ResponseHeaders{
			CacheControl: "no-store",
		},
	}, nil
}

// ListarPagos lista pagos posteriores a un cursor de secuencia.
func (h *Handler) ListarPagos(ctx context.Context, req api.ListarPagosRequestObject) (api.ListarPagosResponseObject, error) {
	desde := int64(0)
	if req.Params.Desde != nil {
		desde = *req.Params.Desde
	}

	limite := defaultLimite
	if req.Params.Limite != nil {
		limite = *req.Params.Limite
	}

	if desde < 0 {
		return badRequestListar("El parámetro desde debe ser mayor o igual a 0."), nil
	}
	if limite < 1 || limite > 100 {
		return badRequestListar("El parámetro limite debe estar entre 1 y 100."), nil
	}

	pagina, err := h.svc.ListarPagos(ctx, desde, limite)
	if err != nil {
		return nil, err
	}

	return api.ListarPagos200JSONResponse{
		Body: pagina,
		Headers: api.ListarPagos200ResponseHeaders{
			CacheControl: "no-store",
		},
	}, nil
}

func badRequestRegistrar(detail string) api.RegistrarPago400ApplicationProblemPlusJSONResponse {
	return api.RegistrarPago400ApplicationProblemPlusJSONResponse{
		SolicitudInvalidaApplicationProblemPlusJSONResponse: api.SolicitudInvalidaApplicationProblemPlusJSONResponse{
			Body: api.Problema{
				Type:   "about:blank",
				Title:  "Solicitud inválida",
				Status: http.StatusBadRequest,
				Detail: detail,
			},
			Headers: api.SolicitudInvalidaResponseHeaders{
				CacheControl: "no-store",
			},
		},
	}
}

func badRequestListar(detail string) api.ListarPagos400ApplicationProblemPlusJSONResponse {
	return api.ListarPagos400ApplicationProblemPlusJSONResponse{
		SolicitudInvalidaApplicationProblemPlusJSONResponse: api.SolicitudInvalidaApplicationProblemPlusJSONResponse{
			Body: api.Problema{
				Type:   "about:blank",
				Title:  "Solicitud inválida",
				Status: http.StatusBadRequest,
				Detail: detail,
			},
			Headers: api.SolicitudInvalidaResponseHeaders{
				CacheControl: "no-store",
			},
		},
	}
}
