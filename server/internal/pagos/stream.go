package pagos

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
)

const (
	defaultMaxStreamsSSE         = 50
	defaultStreamFallbackPeriod  = 15 * time.Second
	defaultStreamKeepalivePeriod = 20 * time.Second
	streamWriteDeadline          = 45 * time.Second
	streamRetryMillis            = 3000
	streamBatchSize              = int32(100)
)

// StreamPagos abre un flujo Server-Sent Events con pagos nuevos desde el cursor indicado.
func (h *Handler) StreamPagos(ctx context.Context, req api.StreamPagosRequestObject) (api.StreamPagosResponseObject, error) {
	desde := int64(0)
	if req.Params.Desde != nil {
		desde = *req.Params.Desde
	}
	if req.Params.LastEventID != nil {
		desde = *req.Params.LastEventID
	}
	if desde < 0 {
		return badRequestStream("El cursor debe ser mayor o igual a 0."), nil
	}

	return &sseStreamResponse{
		handler: h,
		reqCtx:  ctx,
		cursor:  desde,
	}, nil
}

type sseStreamResponse struct {
	handler *Handler
	reqCtx  context.Context
	cursor  int64
}

func (s *sseStreamResponse) VisitStreamPagosResponse(w http.ResponseWriter) error {
	// Adquirir el cupo al iniciar la respuesta SSE evita fugas si un middleware o fallo
	// previo aborta antes de invocar VisitStreamPagosResponse.
	if !s.handler.tryAcquireStream() {
		return serviceUnavailableStream("Se alcanzó el límite máximo de streams simultáneos.").VisitStreamPagosResponse(w)
	}
	defer s.handler.releaseStream()

	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("X-Accel-Buffering", "no")

	rc := http.NewResponseController(w)
	// Anula ReadTimeout de http.Server en esta conexión para que la lectura en segundo plano
	// (detección de cierre del cliente) no cancele el contexto de la petición a los 15 s.
	_ = rc.SetReadDeadline(time.Time{})
	extendDeadline := func() {
		// Extiende el plazo de escritura por evento/keepalive para que http.Server.WriteTimeout no corte el stream.
		_ = rc.SetWriteDeadline(time.Now().Add(streamWriteDeadline))
	}

	extendDeadline()
	w.WriteHeader(http.StatusOK)

	if _, err := fmt.Fprintf(w, "retry: %d\n\n", streamRetryMillis); err != nil {
		return nil
	}
	if err := flushStream(rc); err != nil {
		return nil
	}

	streamCtx, cancel := context.WithCancel(s.reqCtx)
	defer cancel()
	if s.handler.shutdownCtx != nil {
		stop := context.AfterFunc(s.handler.shutdownCtx, cancel)
		defer stop()
	}

	var notifyCh <-chan struct{}
	if s.handler.suscriptor != nil {
		var unsubscribe func()
		notifyCh, unsubscribe = s.handler.suscriptor.Suscribir()
		defer unsubscribe()
	}

	fallbackTicker := time.NewTicker(s.handler.fallbackInterval)
	defer fallbackTicker.Stop()

	keepaliveTicker := time.NewTicker(s.handler.keepaliveInterval)
	defer keepaliveTicker.Stop()

	cursor := s.cursor
	enviarPendientes := func() bool {
		for {
			if streamCtx.Err() != nil {
				return false
			}
			pagina, err := s.handler.svc.ListarPagos(streamCtx, cursor, streamBatchSize)
			if err != nil {
				return false
			}
			for _, p := range pagina.Pagos {
				payload, err := json.Marshal(p)
				if err != nil {
					return false
				}
				extendDeadline()
				if _, err := fmt.Fprintf(w, "id: %d\nevent: pago\ndata: %s\n\n", p.Seq, payload); err != nil {
					return false
				}
				if err := flushStream(rc); err != nil {
					return false
				}
				cursor = p.Seq
			}
			if !pagina.HayMas {
				return true
			}
		}
	}

	if !enviarPendientes() {
		return nil
	}

	for {
		select {
		case <-streamCtx.Done():
			return nil
		case <-notifyCh:
			if !enviarPendientes() {
				return nil
			}
		case <-fallbackTicker.C:
			if !enviarPendientes() {
				return nil
			}
		case <-keepaliveTicker.C:
			if streamCtx.Err() != nil {
				return nil
			}
			extendDeadline()
			if _, err := io.WriteString(w, ": ping\n\n"); err != nil {
				return nil
			}
			if err := flushStream(rc); err != nil {
				return nil
			}
		}
	}
}

func flushStream(rc *http.ResponseController) error {
	if err := rc.Flush(); err != nil && !errors.Is(err, http.ErrNotSupported) {
		return err
	}
	return nil
}

func badRequestStream(detail string) api.StreamPagos400ApplicationProblemPlusJSONResponse {
	return api.StreamPagos400ApplicationProblemPlusJSONResponse{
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

func serviceUnavailableStream(detail string) api.StreamPagos503ApplicationProblemPlusJSONResponse {
	return api.StreamPagos503ApplicationProblemPlusJSONResponse{
		NoDisponibleApplicationProblemPlusJSONResponse: api.NoDisponibleApplicationProblemPlusJSONResponse{
			Body: api.Problema{
				Type:   "about:blank",
				Title:  "Servicio no disponible",
				Status: http.StatusServiceUnavailable,
				Detail: detail,
			},
			Headers: api.NoDisponibleResponseHeaders{
				CacheControl: "no-store",
			},
		},
	}
}
