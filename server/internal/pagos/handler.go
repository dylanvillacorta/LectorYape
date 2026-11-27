package pagos

import (
	"context"
	"net/http"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/response"
)

// Handler atiende los endpoints de registro y consulta secuencial de pagos (/v1/pagos).
type Handler struct{}

// NewHandler construye el handler de pagos.
func NewHandler() *Handler {
	return &Handler{}
}

// RegistrarPago registra un pago de Yape de forma idempotente (pendiente de implementación en B05).
func (h *Handler) RegistrarPago(_ context.Context, _ api.RegistrarPagoRequestObject) (api.RegistrarPagoResponseObject, error) {
	return notImplementedResponse{}, nil
}

// ListarPagos lista pagos posteriores a un cursor de secuencia (pendiente de implementación en B05).
func (h *Handler) ListarPagos(_ context.Context, _ api.ListarPagosRequestObject) (api.ListarPagosResponseObject, error) {
	return notImplementedResponse{}, nil
}

type notImplementedResponse struct{}

func (notImplementedResponse) VisitRegistrarPagoResponse(w http.ResponseWriter) error {
	response.NotImplemented(w, "Endpoint aún no implementado.")
	return nil
}

func (notImplementedResponse) VisitListarPagosResponse(w http.ResponseWriter) error {
	response.NotImplemented(w, "Endpoint aún no implementado.")
	return nil
}
