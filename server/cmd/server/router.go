package main

import (
	"context"
	"database/sql"
	"log/slog"
	"net/http"
	"time"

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

func (s *strictServer) StreamPagos(ctx context.Context, req api.StreamPagosRequestObject) (api.StreamPagosResponseObject, error) {
	return s.pagos.StreamPagos(ctx, req)
}

func (s *strictServer) RegistrarLatido(ctx context.Context, req api.RegistrarLatidoRequestObject) (api.RegistrarLatidoResponseObject, error) {
	return s.latidos.RegistrarLatido(ctx, req)
}

func (s *strictServer) ObtenerEstado(ctx context.Context, req api.ObtenerEstadoRequestObject) (api.ObtenerEstadoResponseObject, error) {
	return s.latidos.ObtenerEstado(ctx, req)
}

type routerOptions struct {
	sqlDB           *sql.DB
	umbralEnLinea   time.Duration
	clock           func() time.Time
	pagoSvc         pagos.PagoService
	suscriptor      pagos.SuscriptorPagos
	maxStreams      int
	shutdownCtx     context.Context
	streamFallback  time.Duration
	streamKeepalive time.Duration
}

type routerOption func(*routerOptions)

func withSQLDB(db *sql.DB) routerOption {
	return func(o *routerOptions) {
		o.sqlDB = db
	}
}

func withUmbralEnLinea(d time.Duration) routerOption {
	return func(o *routerOptions) {
		o.umbralEnLinea = d
	}
}

func withClock(now func() time.Time) routerOption {
	return func(o *routerOptions) {
		o.clock = now
	}
}

func withPagoService(svc pagos.PagoService) routerOption {
	return func(o *routerOptions) {
		o.pagoSvc = svc
	}
}

func withSuscriptor(s pagos.SuscriptorPagos) routerOption {
	return func(o *routerOptions) {
		o.suscriptor = s
	}
}

func withMaxStreams(max int) routerOption {
	return func(o *routerOptions) {
		o.maxStreams = max
	}
}

func withShutdownContext(ctx context.Context) routerOption {
	return func(o *routerOptions) {
		o.shutdownCtx = ctx
	}
}

func withStreamIntervals(fallback, keepalive time.Duration) routerOption {
	return func(o *routerOptions) {
		o.streamFallback = fallback
		o.streamKeepalive = keepalive
	}
}

func newRouter(logger *slog.Logger, tokenApp, tokenLectura string, db health.Pinger, entClient *ent.Client, opts ...routerOption) (http.Handler, error) {
	var cfg routerOptions
	for _, opt := range opts {
		if opt != nil {
			opt(&cfg)
		}
	}
	if cfg.sqlDB == nil {
		if pool, ok := db.(*pgxpool.Pool); ok && pool != nil {
			cfg.sqlDB = database.OpenSQLDB(pool)
		}
	}

	latidosSvc := latidos.NewService(entClient, cfg.sqlDB, cfg.umbralEnLinea)
	if cfg.clock != nil {
		latidosSvc = latidosSvc.WithClock(cfg.clock)
	}

	validator, err := middleware.OpenAPIValidator(tokenApp, tokenLectura)
	if err != nil {
		return nil, err
	}

	r := chi.NewRouter()
	r.Use(middleware.CacheControlNoStore)
	r.Use(middleware.RecoverPanic(logger))
	r.Use(validator)
	r.NotFound(func(w http.ResponseWriter, _ *http.Request) {
		response.WriteProblem(w, http.StatusNotFound, "No encontrado", "La ruta solicitada no existe.")
	})
	r.MethodNotAllowed(func(w http.ResponseWriter, _ *http.Request) {
		response.WriteProblem(w, http.StatusMethodNotAllowed, "Método no permitido", "El método HTTP no está permitido para esta ruta.")
	})

	var pagosOpts []pagos.HandlerOption
	if cfg.suscriptor != nil {
		pagosOpts = append(pagosOpts, pagos.WithSuscriptor(cfg.suscriptor))
	}
	if cfg.maxStreams > 0 {
		pagosOpts = append(pagosOpts, pagos.WithMaxStreams(cfg.maxStreams))
	}
	if cfg.shutdownCtx != nil {
		pagosOpts = append(pagosOpts, pagos.WithShutdownContext(cfg.shutdownCtx))
	}
	if cfg.streamFallback > 0 || cfg.streamKeepalive > 0 {
		pagosOpts = append(pagosOpts, pagos.WithStreamIntervals(cfg.streamFallback, cfg.streamKeepalive))
	}

	pagoSvc := cfg.pagoSvc
	if pagoSvc == nil {
		pagoSvc = pagos.NewService(entClient)
	}

	srv := &strictServer{
		health:  health.NewHandler(db),
		pagos:   pagos.NewHandler(pagoSvc, pagosOpts...),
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
