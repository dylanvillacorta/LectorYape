package latidos

import (
	"context"
	"errors"
	"net/http"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
)

// Handler atiende los endpoints de latidos y estado (/v1/latidos y /v1/estado).
type Handler struct {
	svc *Service
}

// NewHandler construye el handler de latidos y estado.
func NewHandler(svc *Service) *Handler {
	return &Handler{svc: svc}
}

// RegistrarLatido registra el último latido de un dispositivo.
func (h *Handler) RegistrarLatido(ctx context.Context, req api.RegistrarLatidoRequestObject) (api.RegistrarLatidoResponseObject, error) {
	if req.Body == nil {
		return badRequestRegistrar("El cuerpo de la petición es obligatorio."), nil
	}

	err := h.svc.RegistrarLatido(ctx, RegistrarLatidoInput{
		DeviceID:              req.Body.DeviceId.String(),
		VersionApp:            req.Body.VersionApp,
		Pendientes:            req.Body.Pendientes,
		PermisoNotificaciones: req.Body.PermisoNotificaciones,
	})
	if err != nil {
		if errors.Is(err, ErrPendientesNegativo) {
			return badRequestRegistrar(err.Error()), nil
		}
		return nil, err
	}

	return api.RegistrarLatido204Response{
		Headers: api.RegistrarLatido204ResponseHeaders{
			CacheControl: "no-store",
		},
	}, nil
}

// ObtenerEstado devuelve el último número de secuencia y el estado de los dispositivos.
func (h *Handler) ObtenerEstado(ctx context.Context, _ api.ObtenerEstadoRequestObject) (api.ObtenerEstadoResponseObject, error) {
	estado, err := h.svc.ObtenerEstado(ctx)
	if err != nil {
		return nil, err
	}

	return api.ObtenerEstado200JSONResponse{
		Body: estado,
		Headers: api.ObtenerEstado200ResponseHeaders{
			CacheControl: "no-store",
		},
	}, nil
}

func badRequestRegistrar(detail string) api.RegistrarLatido400ApplicationProblemPlusJSONResponse {
	return api.RegistrarLatido400ApplicationProblemPlusJSONResponse{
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
