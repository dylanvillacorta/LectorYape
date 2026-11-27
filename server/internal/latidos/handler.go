package latidos

import (
	"context"
	"net/http"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/response"
)

// Handler atiende los endpoints de latidos y estado (/v1/latidos y /v1/estado).
type Handler struct{}

// NewHandler construye el handler de latidos y estado.
func NewHandler() *Handler {
	return &Handler{}
}

// RegistrarLatido registra el último latido de un dispositivo (pendiente de implementación en B06).
func (h *Handler) RegistrarLatido(_ context.Context, _ api.RegistrarLatidoRequestObject) (api.RegistrarLatidoResponseObject, error) {
	return notImplementedResponse{}, nil
}

// ObtenerEstado devuelve el último número de secuencia y el estado de los dispositivos (pendiente de implementación en B06).
func (h *Handler) ObtenerEstado(_ context.Context, _ api.ObtenerEstadoRequestObject) (api.ObtenerEstadoResponseObject, error) {
	return notImplementedResponse{}, nil
}

type notImplementedResponse struct{}

func (notImplementedResponse) VisitRegistrarLatidoResponse(w http.ResponseWriter) error {
	response.NotImplemented(w, "Endpoint aún no implementado.")
	return nil
}

func (notImplementedResponse) VisitObtenerEstadoResponse(w http.ResponseWriter) error {
	response.NotImplemented(w, "Endpoint aún no implementado.")
	return nil
}
