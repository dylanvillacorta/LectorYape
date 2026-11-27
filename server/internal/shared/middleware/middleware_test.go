package middleware_test

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/dylanvillacorta/lectoryape/server/internal/shared/middleware"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/response"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

const (
	testTokenApp     = "test-token-app-32-chars-minimum01"
	testTokenLectura = "test-token-lectura-32-chars-min02"
)

func setupValidatorHandler(t *testing.T) http.Handler {
	t.Helper()
	validator, err := middleware.OpenAPIValidator(testTokenApp, testTokenLectura)
	require.NoError(t, err)

	okHandler := http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusOK)
	})
	return validator(okHandler)
}

func assertProblemResponse(t *testing.T, rec *httptest.ResponseRecorder, expectedStatus int) {
	t.Helper()
	assert.Equal(t, expectedStatus, rec.Code)
	assert.Equal(t, "application/problem+json", rec.Header().Get("Content-Type"))

	var prob response.Problem
	err := json.Unmarshal(rec.Body.Bytes(), &prob)
	require.NoError(t, err)
	assert.NotEmpty(t, prob.Type)
	assert.NotEmpty(t, prob.Title)
	assert.Equal(t, expectedStatus, prob.Status)
	assert.NotEmpty(t, prob.Detail)
}

func TestOpenAPIValidator_Auth(t *testing.T) {
	h := setupValidatorHandler(t)

	validLatido := `{"device_id":"550e8400-e29b-41d4-a716-446655440000","version_app":"0.1.0","pendientes":0,"permiso_notificaciones":true}`

	t.Run("sin token responde 401", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodPost, "/v1/latidos", bytes.NewBufferString(validLatido))
		req.Header.Set("Content-Type", "application/json")
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusUnauthorized)
	})

	t.Run("token inválido responde 401", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/v1/estado", nil)
		req.Header.Set("Authorization", "Bearer token-invalido")
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusUnauthorized)
	})

	t.Run("token de lectura en endpoint de app responde 403", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodPost, "/v1/latidos", bytes.NewBufferString(validLatido))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Authorization", "Bearer "+testTokenLectura)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusForbidden)
	})

	t.Run("token de app en endpoint de lectura responde 403", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/v1/estado", nil)
		req.Header.Set("Authorization", "Bearer "+testTokenApp)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusForbidden)
	})

	t.Run("token correcto pasa validación", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/v1/estado", nil)
		req.Header.Set("Authorization", "Bearer "+testTokenLectura)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assert.Equal(t, http.StatusOK, rec.Code)
	})

	t.Run("endpoint público /health pasa sin token", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/health", nil)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assert.Equal(t, http.StatusOK, rec.Code)
	})
}

func TestOpenAPIValidator_RequestValidation(t *testing.T) {
	h := setupValidatorHandler(t)

	t.Run("JSON roto responde 400 RFC 7807", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodPost, "/v1/latidos", bytes.NewBufferString(`{"device_id":`))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Authorization", "Bearer "+testTokenApp)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusBadRequest)
	})

	t.Run("campo con tipo incorrecto responde 400 RFC 7807", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodPost, "/v1/latidos", bytes.NewBufferString(`{"device_id":"550e8400-e29b-41d4-a716-446655440000","version_app":"0.1.0","pendientes":"no-es-entero","permiso_notificaciones":true}`))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Authorization", "Bearer "+testTokenApp)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusBadRequest)
	})
}

func TestRecoverPanic(t *testing.T) {
	h := middleware.RecoverPanic(nil)(http.HandlerFunc(func(_ http.ResponseWriter, _ *http.Request) {
		panic("boom")
	}))

	req := httptest.NewRequest(http.MethodGet, "/health", nil)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	assertProblemResponse(t, rec, http.StatusInternalServerError)
}
