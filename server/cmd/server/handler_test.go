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

func TestHealthEndpoint(t *testing.T) {
	t.Run("200 cuando Postgres responde", func(t *testing.T) {
		router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, fakePinger{})
		require.NoError(t, err)

		req := httptest.NewRequest(http.MethodGet, "/health", nil)
		rec := httptest.NewRecorder()
		router.ServeHTTP(rec, req)

		assert.Equal(t, http.StatusOK, rec.Code)
		var body api.Salud
		require.NoError(t, json.Unmarshal(rec.Body.Bytes(), &body))
		assert.Equal(t, api.Ok, body.Status)
	})

	t.Run("503 RFC 7807 cuando Postgres falla", func(t *testing.T) {
		router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, fakePinger{err: errors.New("conexión rechazada")})
		require.NoError(t, err)

		req := httptest.NewRequest(http.MethodGet, "/health", nil)
		rec := httptest.NewRecorder()
		router.ServeHTTP(rec, req)

		assert.Equal(t, http.StatusServiceUnavailable, rec.Code)
		assert.Equal(t, "application/problem+json", rec.Header().Get("Content-Type"))

		var prob response.Problem
		require.NoError(t, json.Unmarshal(rec.Body.Bytes(), &prob))
		assert.Equal(t, http.StatusServiceUnavailable, prob.Status)
		assert.NotEmpty(t, prob.Title)
		assert.NotEmpty(t, prob.Detail)
	})
}

func TestUnimplementedV1Endpoints(t *testing.T) {
	router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, fakePinger{})
	require.NoError(t, err)

	req := httptest.NewRequest(http.MethodGet, "/v1/estado", nil)
	req.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
	rec := httptest.NewRecorder()
	router.ServeHTTP(rec, req)

	assert.Equal(t, http.StatusNotImplemented, rec.Code)
	assert.Equal(t, "application/problem+json", rec.Header().Get("Content-Type"))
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

	router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, pool)
	require.NoError(t, err)

	req := httptest.NewRequest(http.MethodGet, "/health", nil)
	rec := httptest.NewRecorder()
	router.ServeHTTP(rec, req)

	assert.Equal(t, http.StatusOK, rec.Code)
}
