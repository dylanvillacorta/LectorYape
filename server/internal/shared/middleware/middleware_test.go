package middleware_test

import (
	"bytes"
	"encoding/json"
	"log/slog"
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

func TestOpenAPIValidator_EmptyTokensRejected(t *testing.T) {
	_, err := middleware.OpenAPIValidator("", testTokenLectura)
	require.Error(t, err)

	_, err = middleware.OpenAPIValidator(testTokenApp, "   ")
	require.Error(t, err)
}

func TestOpenAPIValidator_Auth(t *testing.T) {
	h := setupValidatorHandler(t)

	validLatido := `{"device_id":"550e8400-e29b-41d4-a716-446655440000","version_app":"0.1.0","pendientes":0,"permiso_notificaciones":true}`
	validPago := `{"clave":"eb102de417b82e6857be3878cffbd71fa9cae314f63d0027b498835af9395c6a7a6626d0ea7eab65dddf92916684968c17eca74b72c783aef929d2080b5bd145","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"YAPE_PAGO_CON_CODIGO_V1","texto_crudo":"Yape! Juan te envió S/ 10.00"}`

	t.Run("sin token responde 401", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodPost, "/v1/latidos", bytes.NewBufferString(validLatido))
		req.Header.Set("Content-Type", "application/json")
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusUnauthorized)
	})

	t.Run("encabezado sin prefijo Bearer responde 401", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/v1/estado", nil)
		req.Header.Set("Authorization", "Basic "+testTokenLectura)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusUnauthorized)
	})

	t.Run("prefijo Bearer vacío o sin token responde 401", func(t *testing.T) {
		for _, authHeader := range []string{
			"",
			"Bearer",
			"Bearer ",
			"Bearer   ",
			"Bearer \t\n",
		} {
			req := httptest.NewRequest(http.MethodGet, "/v1/estado", nil)
			req.Header.Set("Authorization", authHeader)
			rec := httptest.NewRecorder()
			h.ServeHTTP(rec, req)
			assertProblemResponse(t, rec, http.StatusUnauthorized)
		}
	})

	t.Run("token inválido responde 401", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/v1/estado", nil)
		req.Header.Set("Authorization", "Bearer token-invalido")
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusUnauthorized)
	})

	t.Run("token de distinta longitud, prefijo o misma longitud con 1 byte distinto responde 401", func(t *testing.T) {
		sameLenDiff := testTokenLectura[:len(testTokenLectura)-1] + "X"
		for _, badToken := range []string{
			testTokenLectura + "extra",
			testTokenLectura[:len(testTokenLectura)-1],
			sameLenDiff,
			"x",
		} {
			req := httptest.NewRequest(http.MethodGet, "/v1/pagos", nil)
			req.Header.Set("Authorization", "Bearer "+badToken)
			rec := httptest.NewRecorder()
			h.ServeHTTP(rec, req)
			assertProblemResponse(t, rec, http.StatusUnauthorized)
		}
	})

	t.Run("token de lectura en POST /v1/pagos responde 403", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodPost, "/v1/pagos", bytes.NewBufferString(validPago))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Authorization", "Bearer "+testTokenLectura)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusForbidden)
	})

	t.Run("token de lectura en POST /v1/latidos responde 403", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodPost, "/v1/latidos", bytes.NewBufferString(validLatido))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Authorization", "Bearer "+testTokenLectura)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusForbidden)
	})

	t.Run("token de app en GET /v1/pagos responde 403", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/v1/pagos", nil)
		req.Header.Set("Authorization", "Bearer "+testTokenApp)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusForbidden)
	})

	t.Run("token de app en GET /v1/estado responde 403", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/v1/estado", nil)
		req.Header.Set("Authorization", "Bearer "+testTokenApp)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusForbidden)
	})

	t.Run("auth se evalúa antes que cuerpo inválido (403 con token cruzado y JSON roto)", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodPost, "/v1/pagos", bytes.NewBufferString(`{`))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Authorization", "Bearer "+testTokenLectura)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusForbidden)
	})

	t.Run("token correcto pasa validación en endpoints protegidos", func(t *testing.T) {
		for _, tc := range []struct {
			method string
			target string
			token  string
			body   string
		}{
			{http.MethodGet, "/v1/estado", testTokenLectura, ""},
			{http.MethodGet, "/v1/pagos?desde=0&limite=10", testTokenLectura, ""},
			{http.MethodPost, "/v1/latidos", testTokenApp, validLatido},
			{http.MethodPost, "/v1/pagos", testTokenApp, validPago},
		} {
			req := httptest.NewRequest(tc.method, tc.target, bytes.NewBufferString(tc.body))
			req.Header.Set("Authorization", "Bearer "+tc.token)
			if tc.body != "" {
				req.Header.Set("Content-Type", "application/json")
			}
			rec := httptest.NewRecorder()
			h.ServeHTTP(rec, req)
			assert.Equal(t, http.StatusOK, rec.Code, tc.method+" "+tc.target)
		}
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

	badPost := func(t *testing.T, target, body, contentType string) {
		t.Helper()
		req := httptest.NewRequest(http.MethodPost, target, bytes.NewBufferString(body))
		if contentType != "" {
			req.Header.Set("Content-Type", contentType)
		}
		req.Header.Set("Authorization", "Bearer "+testTokenApp)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusBadRequest)
	}

	t.Run("JSON roto responde 400 RFC 7807", func(t *testing.T) {
		badPost(t, "/v1/latidos", `{"device_id":`, "application/json")
		badPost(t, "/v1/pagos", `{"clave":`, "application/json")
	})

	t.Run("campos faltantes responden 400 RFC 7807", func(t *testing.T) {
		badPost(t, "/v1/latidos", `{"device_id":"550e8400-e29b-41d4-a716-446655440000"}`, "application/json")
		badPost(t, "/v1/pagos", `{"clave":"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"}`, "application/json")
	})

	t.Run("campos con tipo incorrecto responden 400 RFC 7807", func(t *testing.T) {
		badPost(t, "/v1/latidos", `{"device_id":"550e8400-e29b-41d4-a716-446655440000","version_app":"0.1.0","pendientes":"no-es-entero","permiso_notificaciones":true}`, "application/json")
		badPost(t, "/v1/pagos", `{"clave":"eb102de417b82e6857be3878cffbd71fa9cae314f63d0027b498835af9395c6a7a6626d0ea7eab65dddf92916684968c17eca74b72c783aef929d2080b5bd145","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"k1","post_time":"mal","pagado_en":"2026-11-26T10:05:00-05:00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`, "application/json")
	})

	t.Run("propiedades adicionales responden 400 RFC 7807", func(t *testing.T) {
		badPost(t, "/v1/latidos", `{"device_id":"550e8400-e29b-41d4-a716-446655440000","version_app":"0.1.0","pendientes":0,"permiso_notificaciones":true,"extra":"no-permitido"}`, "application/json")
		badPost(t, "/v1/pagos", `{"clave":"eb102de417b82e6857be3878cffbd71fa9cae314f63d0027b498835af9395c6a7a6626d0ea7eab65dddf92916684968c17eca74b72c783aef929d2080b5bd145","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"k1","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt","extra":123}`, "application/json")
	})

	t.Run("formato UUID, clave y monto inválidos responden 400 RFC 7807", func(t *testing.T) {
		badPost(t, "/v1/latidos", `{"device_id":"no-uuid","version_app":"0.1.0","pendientes":0,"permiso_notificaciones":true}`, "application/json")
		badPost(t, "/v1/pagos", `{"clave":"corta","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"k1","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`, "application/json")
		badPost(t, "/v1/pagos", `{"clave":"eb102de417b82e6857be3878cffbd71fa9cae314f63d0027b498835af9395c6a7a6626d0ea7eab65dddf92916684968c17eca74b72c783aef929d2080b5bd145","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"k1","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","monto":"25.5","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`, "application/json")
	})

	t.Run("parámetros desde y limite fuera de rango o inválidos responden 400 RFC 7807", func(t *testing.T) {
		for _, target := range []string{
			"/v1/pagos?desde=-1",
			"/v1/pagos?desde=abc",
			"/v1/pagos?limite=0",
			"/v1/pagos?limite=101",
			"/v1/pagos?limite=abc",
		} {
			req := httptest.NewRequest(http.MethodGet, target, nil)
			req.Header.Set("Authorization", "Bearer "+testTokenLectura)
			rec := httptest.NewRecorder()
			h.ServeHTTP(rec, req)
			assertProblemResponse(t, rec, http.StatusBadRequest)
		}
	})

	t.Run("rutas inexistentes responden 404 RFC 7807", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/v1/no-existe", nil)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		assertProblemResponse(t, rec, http.StatusNotFound)
	})

	t.Run("métodos no permitidos responden 405 RFC 7807", func(t *testing.T) {
		for _, tc := range []struct {
			method string
			target string
		}{
			{http.MethodPost, "/health"},
			{http.MethodDelete, "/v1/pagos"},
			{http.MethodPut, "/v1/latidos"},
		} {
			req := httptest.NewRequest(tc.method, tc.target, nil)
			rec := httptest.NewRecorder()
			h.ServeHTTP(rec, req)
			assertProblemResponse(t, rec, http.StatusMethodNotAllowed)
		}
	})
}

func TestRecoverPanic_NoTokenInLogs(t *testing.T) {
	var logBuf bytes.Buffer
	logger := slog.New(slog.NewJSONHandler(&logBuf, nil))

	h := middleware.RecoverPanic(logger)(http.HandlerFunc(func(_ http.ResponseWriter, _ *http.Request) {
		panic("boom")
	}))

	req := httptest.NewRequest(http.MethodGet, "/v1/estado", nil)
	req.Header.Set("Authorization", "Bearer "+testTokenLectura)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)

	assertProblemResponse(t, rec, http.StatusInternalServerError)
	assert.NotContains(t, logBuf.String(), testTokenLectura)
	assert.NotContains(t, logBuf.String(), "Authorization")
}

func TestCacheControlNoStore(t *testing.T) {
	h := middleware.CacheControlNoStore(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusNoContent)
	}))
	req := httptest.NewRequest(http.MethodPost, "/v1/latidos", nil)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)

	assert.Equal(t, http.StatusNoContent, rec.Code)
	assert.Equal(t, "no-store", rec.Header().Get("Cache-Control"))
}
