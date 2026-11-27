package main

import (
	"bytes"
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

func assertProblem(t *testing.T, rec *httptest.ResponseRecorder, expectedStatus int) {
	t.Helper()
	assert.Equal(t, expectedStatus, rec.Code)
	assert.Equal(t, "application/problem+json", rec.Header().Get("Content-Type"))

	var prob response.Problem
	require.NoError(t, json.Unmarshal(rec.Body.Bytes(), &prob))
	assert.NotEmpty(t, prob.Type)
	assert.NotEmpty(t, prob.Title)
	assert.Equal(t, expectedStatus, prob.Status)
	assert.NotEmpty(t, prob.Detail)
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

		assertProblem(t, rec, http.StatusServiceUnavailable)
	})

	t.Run("503 RFC 7807 cuando db es nil", func(t *testing.T) {
		router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, nil)
		require.NoError(t, err)

		req := httptest.NewRequest(http.MethodGet, "/health", nil)
		rec := httptest.NewRecorder()
		router.ServeHTTP(rec, req)

		assertProblem(t, rec, http.StatusServiceUnavailable)
	})
}

func TestUnimplementedV1Endpoints(t *testing.T) {
	router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, fakePinger{})
	require.NoError(t, err)

	validPago := `{"clave":"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"k1","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","texto_crudo":"Yape! Juan te envió S/ 10.00"}`
	validLatido := `{"device_id":"550e8400-e29b-41d4-a716-446655440000","version_app":"0.1.0","pendientes":0,"permiso_notificaciones":true}`

	tests := []struct {
		name   string
		method string
		target string
		token  string
		body   string
	}{
		{
			name:   "POST /v1/pagos devuelve 501 RFC 7807",
			method: http.MethodPost,
			target: "/v1/pagos",
			token:  handlerTestTokenApp,
			body:   validPago,
		},
		{
			name:   "GET /v1/pagos devuelve 501 RFC 7807",
			method: http.MethodGet,
			target: "/v1/pagos",
			token:  handlerTestTokenLectura,
		},
		{
			name:   "POST /v1/latidos devuelve 501 RFC 7807",
			method: http.MethodPost,
			target: "/v1/latidos",
			token:  handlerTestTokenApp,
			body:   validLatido,
		},
		{
			name:   "GET /v1/estado devuelve 501 RFC 7807",
			method: http.MethodGet,
			target: "/v1/estado",
			token:  handlerTestTokenLectura,
		},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			var bodyReader *bytes.Buffer
			if tc.body != "" {
				bodyReader = bytes.NewBufferString(tc.body)
			} else {
				bodyReader = &bytes.Buffer{}
			}

			req := httptest.NewRequest(tc.method, tc.target, bodyReader)
			req.Header.Set("Authorization", "Bearer "+tc.token)
			if tc.body != "" {
				req.Header.Set("Content-Type", "application/json")
			}

			rec := httptest.NewRecorder()
			router.ServeHTTP(rec, req)

			assertProblem(t, rec, http.StatusNotImplemented)
		})
	}
}

func TestRouter_NotFoundAndMethodNotAllowed(t *testing.T) {
	router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, fakePinger{})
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

	router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, pool)
	require.NoError(t, err)

	req := httptest.NewRequest(http.MethodGet, "/health", nil)
	rec := httptest.NewRecorder()
	router.ServeHTTP(rec, req)

	assert.Equal(t, http.StatusOK, rec.Code)
}
