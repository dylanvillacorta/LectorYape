package health

import (
	"context"
	"net/http"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
)

const pingTimeout = 2 * time.Second

// Pinger verifica conectividad con la base de datos.
type Pinger interface {
	Ping(ctx context.Context) error
}

// Handler atiende el endpoint público GET /health.
type Handler struct {
	db Pinger
}

// NewHandler construye el handler de salud.
func NewHandler(db Pinger) *Handler {
	return &Handler{db: db}
}

// ObtenerSalud verifica que el proceso y Postgres respondan.
func (h *Handler) ObtenerSalud(ctx context.Context, _ api.ObtenerSaludRequestObject) (api.ObtenerSaludResponseObject, error) {
	if h.db == nil {
		return unavailableHealthResponse(), nil
	}

	pingCtx, cancel := context.WithTimeout(ctx, pingTimeout)
	defer cancel()

	if err := h.db.Ping(pingCtx); err != nil {
		return unavailableHealthResponse(), nil
	}

	return api.ObtenerSalud200JSONResponse{
		Body: api.Salud{
			Status: api.Ok,
		},
		Headers: api.ObtenerSalud200ResponseHeaders{
			CacheControl: "no-store",
		},
	}, nil
}

func unavailableHealthResponse() api.ObtenerSalud503ApplicationProblemPlusJSONResponse {
	return api.ObtenerSalud503ApplicationProblemPlusJSONResponse{
		NoDisponibleApplicationProblemPlusJSONResponse: api.NoDisponibleApplicationProblemPlusJSONResponse{
			Body: api.Problema{
				Type:   "about:blank",
				Title:  "Servicio no disponible",
				Status: http.StatusServiceUnavailable,
				Detail: "No hay conexión con Postgres.",
			},
			Headers: api.NoDisponibleResponseHeaders{
				CacheControl: "no-store",
			},
		},
	}
}
