package main

import (
	"context"
	"database/sql"
	"log/slog"
	"net/http"

	"github.com/dylanvillacorta/lectoryape/server/ent"
	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	"github.com/dylanvillacorta/lectoryape/server/internal/latidos"
	"github.com/dylanvillacorta/lectoryape/server/internal/pagos"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/database"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/health"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/middleware"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/response"
	"github.com/go-chi/chi/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

type strictServer struct {
	health  *health.Handler
	pagos   *pagos.Handler
	latidos *latidos.Handler
}

func (s *strictServer) ObtenerSalud(ctx context.Context, req api.ObtenerSaludRequestObject) (api.ObtenerSaludResponseObject, error) {
	return s.health.ObtenerSalud(ctx, req)
}

func (s *strictServer) RegistrarPago(ctx context.Context, req api.RegistrarPagoRequestObject) (api.RegistrarPagoResponseObject, error) {
	return s.pagos.RegistrarPago(ctx, req)
}

func (s *strictServer) ListarPagos(ctx context.Context, req api.ListarPagosRequestObject) (api.ListarPagosResponseObject, error) {
	return s.pagos.ListarPagos(ctx, req)
}

func (s *strictServer) RegistrarLatido(ctx context.Context, req api.RegistrarLatidoRequestObject) (api.RegistrarLatidoResponseObject, error) {
	return s.latidos.RegistrarLatido(ctx, req)
}

func (s *strictServer) ObtenerEstado(ctx context.Context, req api.ObtenerEstadoRequestObject) (api.ObtenerEstadoResponseObject, error) {
	return s.latidos.ObtenerEstado(ctx, req)
}

func newRouter(logger *slog.Logger, tokenApp, tokenLectura string, db health.Pinger, entClient *ent.Client) (http.Handler, error) {
	var sqlDB *sql.DB
	if pool, ok := db.(*pgxpool.Pool); ok && pool != nil {
		sqlDB = database.OpenSQLDB(pool)
	}
	return newRouterWithLatidos(logger, tokenApp, tokenLectura, db, entClient, latidos.NewService(entClient, sqlDB, 0))
}

func newRouterWithLatidos(logger *slog.Logger, tokenApp, tokenLectura string, db health.Pinger, entClient *ent.Client, latidosSvc *latidos.Service) (http.Handler, error) {
	validator, err := middleware.OpenAPIValidator(tokenApp, tokenLectura)
	if err != nil {
		return nil, err
	}

	r := chi.NewRouter()
	r.Use(middleware.RecoverPanic(logger))
	r.Use(validator)
	r.NotFound(func(w http.ResponseWriter, _ *http.Request) {
		response.WriteProblem(w, http.StatusNotFound, "No encontrado", "La ruta solicitada no existe.")
	})
	r.MethodNotAllowed(func(w http.ResponseWriter, _ *http.Request) {
		response.WriteProblem(w, http.StatusMethodNotAllowed, "Método no permitido", "El método HTTP no está permitido para esta ruta.")
	})

	srv := &strictServer{
		health:  health.NewHandler(db),
		pagos:   pagos.NewHandler(pagos.NewService(entClient)),
		latidos: latidos.NewHandler(latidosSvc),
	}

	strictHandler := api.NewStrictHandlerWithOptions(srv, nil, api.StrictHTTPServerOptions{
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
