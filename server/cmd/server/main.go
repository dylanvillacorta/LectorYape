package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"log/slog"
	"net"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/internal/pagos"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/config"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/database"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/migrate"
)

const (
	serverReadHeaderTimeout = 10 * time.Second
	serverReadTimeout       = 15 * time.Second
	serverWriteTimeout      = 15 * time.Second
	serverIdleTimeout       = 60 * time.Second
	serverShutdownTimeout   = 10 * time.Second
)

var version = "dev"

func newHTTPServer(addr string, handler http.Handler) *http.Server {
	return &http.Server{
		Addr:              addr,
		Handler:           handler,
		ReadHeaderTimeout: serverReadHeaderTimeout,
		ReadTimeout:       serverReadTimeout,
		WriteTimeout:      serverWriteTimeout,
		IdleTimeout:       serverIdleTimeout,
	}
}

func main() {
	healthcheck := flag.Bool("healthcheck", false, "ejecuta una comprobación HTTP contra /health y termina")
	flag.Parse()

	if *healthcheck {
		if err := runHealthcheck(os.Getenv("HTTP_ADDR")); err != nil {
			fmt.Fprintln(os.Stderr, err)
			os.Exit(1)
		}
		return
	}

	logger := slog.New(slog.NewJSONHandler(os.Stdout, nil))
	if err := run(logger); err != nil {
		logger.Error("servidor terminado con error", "error", err)
		os.Exit(1)
	}
}

func run(logger *slog.Logger) error {
	cfg, err := config.Load()
	if err != nil {
		return fmt.Errorf("error al cargar configuración: %w", err)
	}

	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()

	pool, err := database.NewPool(ctx, cfg.DatabaseURL)
	if err != nil {
		return fmt.Errorf("error al inicializar Postgres: %w", err)
	}
	defer pool.Close()

	if err := migrate.Up(ctx, pool); err != nil {
		return fmt.Errorf("error al aplicar migraciones: %w", err)
	}

	entClient := database.NewEntClient(pool)
	defer entClient.Close()

	sqlDB := database.OpenSQLDB(pool)
	defer sqlDB.Close()

	notificador := pagos.NewNotificadorPostgres(cfg.DatabaseURL, logger)
	notificadorDone := make(chan struct{})
	go func() {
		defer close(notificadorDone)
		notificador.Run(ctx)
	}()

	router, err := newRouter(
		logger,
		cfg.TokenApp,
		cfg.TokenLectura,
		pool,
		entClient,
		withSQLDB(sqlDB),
		withUmbralEnLinea(cfg.UmbralEnLinea),
		withSuscriptor(notificador),
		withMaxStreams(cfg.MaxStreamsSSE),
		withShutdownContext(ctx),
	)
	if err != nil {
		return fmt.Errorf("error al construir router: %w", err)
	}

	srv := newHTTPServer(cfg.HTTPAddr, router)

	errCh := make(chan error, 1)
	go func() {
		logger.Info("servidor iniciado", "version", version, "addr", cfg.HTTPAddr)
		if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			errCh <- err
		}
		close(errCh)
	}()

	select {
	case err := <-errCh:
		if err != nil {
			return fmt.Errorf("error en servidor HTTP: %w", err)
		}
		return nil
	case <-ctx.Done():
		logger.Info("apagado ordenado iniciado")
		shutdownCtx, cancel := context.WithTimeout(context.Background(), serverShutdownTimeout)
		defer cancel()
		if err := srv.Shutdown(shutdownCtx); err != nil {
			return fmt.Errorf("error al apagar servidor HTTP: %w", err)
		}
		select {
		case <-notificadorDone:
		case <-shutdownCtx.Done():
			return fmt.Errorf("tiempo de espera agotado cerrando oyente LISTEN/NOTIFY: %w", shutdownCtx.Err())
		}
		logger.Info("servidor detenido correctamente")
		return nil
	}
}

func runHealthcheck(httpAddr string) error {
	addr := strings.TrimSpace(httpAddr)
	if addr == "" {
		addr = ":8080"
	}
	host, port, err := net.SplitHostPort(addr)
	if err != nil {
		return fmt.Errorf("HTTP_ADDR inválido %q: %w", addr, err)
	}
	if host == "" || host == "0.0.0.0" || host == "::" {
		host = "127.0.0.1"
	}

	client := &http.Client{Timeout: 3 * time.Second}
	resp, err := client.Get("http://" + net.JoinHostPort(host, port) + "/health")
	if err != nil {
		return fmt.Errorf("healthcheck falló: %w", err)
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("healthcheck respondió estado %d", resp.StatusCode)
	}
	return nil
}
