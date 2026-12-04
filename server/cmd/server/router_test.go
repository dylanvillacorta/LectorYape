package main

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"os"
	"testing"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/database"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/middleware"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/migrate"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/response"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

const (
	handlerTestTokenApp     = "handler-test-token-app-32-chars01"
	handlerTestTokenLectura = "handler-test-token-lectura-32ch02"
)

type fakePinger struct {
	err error
}

func (f fakePinger) Ping(_ context.Context) error {
	return f.err
}

func assertProblem(t *testing.T, rec *httptest.ResponseRecorder, expectedStatus int) {
	t.Helper()
	assert.Equal(t, expectedStatus, rec.Code)
	assert.Equal(t, "application/problem+json", rec.Header().Get("Content-Type"))
	assert.Equal(t, []string{"no-store"}, rec.Header().Values("Cache-Control"))

	var prob response.Problem
	require.NoError(t, json.Unmarshal(rec.Body.Bytes(), &prob))
	assert.NotEmpty(t, prob.Type)
	assert.NotEmpty(t, prob.Title)
	assert.Equal(t, expectedStatus, prob.Status)
	assert.NotEmpty(t, prob.Detail)
}

func TestHealthEndpoint(t *testing.T) {
	t.Run("200 cuando Postgres responde", func(t *testing.T) {
		router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, fakePinger{}, nil)
		require.NoError(t, err)

		req := httptest.NewRequest(http.MethodGet, "/health", nil)
		rec := httptest.NewRecorder()
		router.ServeHTTP(rec, req)

		assert.Equal(t, http.StatusOK, rec.Code)
		assert.Equal(t, "no-store", rec.Header().Get("Cache-Control"))
		var body api.Salud
		require.NoError(t, json.Unmarshal(rec.Body.Bytes(), &body))
		assert.Equal(t, api.Ok, body.Status)
	})

	t.Run("503 RFC 7807 cuando Postgres falla", func(t *testing.T) {
		router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, fakePinger{err: errors.New("conexión rechazada")}, nil)
		require.NoError(t, err)

		req := httptest.NewRequest(http.MethodGet, "/health", nil)
		rec := httptest.NewRecorder()
		router.ServeHTTP(rec, req)

		assertProblem(t, rec, http.StatusServiceUnavailable)
	})

	t.Run("503 RFC 7807 cuando db es nil", func(t *testing.T) {
		router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, nil, nil)
		require.NoError(t, err)

		req := httptest.NewRequest(http.MethodGet, "/health", nil)
		rec := httptest.NewRecorder()
		router.ServeHTTP(rec, req)

		assertProblem(t, rec, http.StatusServiceUnavailable)
	})
}

func TestRouter_NotFoundAndMethodNotAllowed(t *testing.T) {
	router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, fakePinger{}, nil)
	require.NoError(t, err)

	t.Run("ruta inexistente responde 404 RFC 7807", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/no-existe", nil)
		rec := httptest.NewRecorder()
		router.ServeHTTP(rec, req)
		assertProblem(t, rec, http.StatusNotFound)
	})

	t.Run("método no permitido responde 405 RFC 7807", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodPost, "/health", nil)
		rec := httptest.NewRecorder()
		router.ServeHTTP(rec, req)
		assertProblem(t, rec, http.StatusMethodNotAllowed)
	})
}

func TestHealthEndpoint_Integration(t *testing.T) {
	dbURL := os.Getenv("DATABASE_URL")
	if dbURL == "" {
		t.Skip("DATABASE_URL no definida; omitiendo prueba de integración")
	}

	ctx := context.Background()
	pool, err := database.NewPool(ctx, dbURL)
	require.NoError(t, err)
	defer pool.Close()

	require.NoError(t, migrate.Up(ctx, pool))

	router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, pool, nil)
	require.NoError(t, err)

	req := httptest.NewRequest(http.MethodGet, "/health", nil)
	rec := httptest.NewRecorder()
	router.ServeHTTP(rec, req)

	assert.Equal(t, http.StatusOK, rec.Code)
	assert.Equal(t, []string{"no-store"}, rec.Header().Values("Cache-Control"))
}

func TestRouter_CacheControlNoStoreEn500(t *testing.T) {
	h := middleware.CacheControlNoStore(middleware.RecoverPanic(nil)(http.HandlerFunc(func(_ http.ResponseWriter, _ *http.Request) {
		panic("fallo simulado")
	})))

	req := httptest.NewRequest(http.MethodGet, "/health", nil)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)

	assertProblem(t, rec, http.StatusInternalServerError)
}
