package pagos

import (
	"context"
	"errors"
	"net/http"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
)

// Handler atiende los endpoints de registro y consulta secuencial de pagos (/v1/pagos).
type Handler struct {
	svc *Service
}

// NewHandler construye el handler de pagos.
func NewHandler(svc *Service) *Handler {
	return &Handler{svc: svc}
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
		TextoCrudo: req.Body.TextoCrudo,
	})
	if err != nil {
		if errors.Is(err, ErrMontoInvalido) || errors.Is(err, ErrMontoExcedeMaximo) {
			return badRequestRegistrar(err.Error()), nil
		}
		return nil, err
	}

	if res.Duplicado {
		return api.RegistrarPago200JSONResponse(res), nil
	}
	return api.RegistrarPago201JSONResponse(res), nil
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

	return api.ListarPagos200JSONResponse(pagina), nil
}

func badRequestRegistrar(detail string) api.RegistrarPago400ApplicationProblemPlusJSONResponse {
	return api.RegistrarPago400ApplicationProblemPlusJSONResponse{
		SolicitudInvalidaApplicationProblemPlusJSONResponse: api.SolicitudInvalidaApplicationProblemPlusJSONResponse{
			Type:   "about:blank",
			Title:  "Solicitud inválida",
			Status: http.StatusBadRequest,
			Detail: detail,
		},
	}
}

func badRequestListar(detail string) api.ListarPagos400ApplicationProblemPlusJSONResponse {
	return api.ListarPagos400ApplicationProblemPlusJSONResponse{
		SolicitudInvalidaApplicationProblemPlusJSONResponse: api.SolicitudInvalidaApplicationProblemPlusJSONResponse{
			Type:   "about:blank",
			Title:  "Solicitud inválida",
			Status: http.StatusBadRequest,
			Detail: detail,
		},
	}
}
