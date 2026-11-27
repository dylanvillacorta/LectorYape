package main

import (
	"context"
	"net/http"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/middleware"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/response"
	"github.com/go-chi/chi/v5"
	"log/slog"
)

// Pinger verifica conectividad con la base de datos.
type Pinger interface {
	Ping(ctx context.Context) error
}

type serverHandler struct {
	db Pinger
}

func newServerHandler(db Pinger) *serverHandler {
	return &serverHandler{db: db}
}

func (h *serverHandler) ObtenerSalud(ctx context.Context, _ api.ObtenerSaludRequestObject) (api.ObtenerSaludResponseObject, error) {
	if h.db == nil {
		return unavailableHealthResponse(), nil
	}
	if err := h.db.Ping(ctx); err != nil {
		return unavailableHealthResponse(), nil
	}
	return api.ObtenerSalud200JSONResponse{
		Status: api.Ok,
	}, nil
}

func unavailableHealthResponse() api.ObtenerSalud503ApplicationProblemPlusJSONResponse {
	return api.ObtenerSalud503ApplicationProblemPlusJSONResponse{
		NoDisponibleApplicationProblemPlusJSONResponse: api.NoDisponibleApplicationProblemPlusJSONResponse{
			Type:   "about:blank",
			Title:  "Servicio no disponible",
			Status: http.StatusServiceUnavailable,
			Detail: "No hay conexión con Postgres.",
		},
	}
}

func (h *serverHandler) RegistrarPago(_ context.Context, _ api.RegistrarPagoRequestObject) (api.RegistrarPagoResponseObject, error) {
	return notImplementedResponse{}, nil
}

func (h *serverHandler) ListarPagos(_ context.Context, _ api.ListarPagosRequestObject) (api.ListarPagosResponseObject, error) {
	return notImplementedResponse{}, nil
}

func (h *serverHandler) RegistrarLatido(_ context.Context, _ api.RegistrarLatidoRequestObject) (api.RegistrarLatidoResponseObject, error) {
	return notImplementedResponse{}, nil
}

func (h *serverHandler) ObtenerEstado(_ context.Context, _ api.ObtenerEstadoRequestObject) (api.ObtenerEstadoResponseObject, error) {
	return notImplementedResponse{}, nil
}

type notImplementedResponse struct{}

func (notImplementedResponse) write(w http.ResponseWriter) error {
	response.NotImplemented(w, "Endpoint aún no implementado.")
	return nil
}

func (r notImplementedResponse) VisitRegistrarPagoResponse(w http.ResponseWriter) error {
	return r.write(w)
}

func (r notImplementedResponse) VisitListarPagosResponse(w http.ResponseWriter) error {
	return r.write(w)
}

func (r notImplementedResponse) VisitRegistrarLatidoResponse(w http.ResponseWriter) error {
	return r.write(w)
}

func (r notImplementedResponse) VisitObtenerEstadoResponse(w http.ResponseWriter) error {
	return r.write(w)
}

func newRouter(logger *slog.Logger, tokenApp, tokenLectura string, db Pinger) (http.Handler, error) {
	validator, err := middleware.OpenAPIValidator(tokenApp, tokenLectura)
	if err != nil {
		return nil, err
	}

	r := chi.NewRouter()
	r.Use(middleware.RecoverPanic(logger))
	r.Use(validator)

	strictHandler := api.NewStrictHandlerWithOptions(newServerHandler(db), nil, api.StrictHTTPServerOptions{
		RequestErrorHandlerFunc: func(w http.ResponseWriter, _ *http.Request, err error) {
			response.BadRequest(w, err.Error())
		},
		ResponseErrorHandlerFunc: func(w http.ResponseWriter, _ *http.Request, _ error) {
			response.InternalServerError(w, "Error interno del servidor.")
		},
	})

	api.HandlerFromMux(strictHandler, r)
	return r, nil
}
