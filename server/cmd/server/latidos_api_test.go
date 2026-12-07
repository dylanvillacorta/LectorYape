package main

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"testing"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/database"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/migrate"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

const validLatidoJSON = `{
	"device_id": "550e8400-e29b-41d4-a716-446655440000",
	"version_app": "0.1.0",
	"pendientes": 0,
	"permiso_notificaciones": true
}`

func TestLatidosAPI_ValidacionYAutenticacion(t *testing.T) {
	router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, fakePinger{}, nil)
	require.NoError(t, err)

	cases := []struct {
		name           string
		method         string
		target         string
		token          string
		body           string
		expectedStatus int
	}{
		{
			name:           "POST /v1/latidos sin token responde 401",
			method:         http.MethodPost,
			target:         "/v1/latidos",
			body:           validLatidoJSON,
			expectedStatus: http.StatusUnauthorized,
		},
		{
			name:           "GET /v1/estado sin token responde 401",
			method:         http.MethodGet,
			target:         "/v1/estado",
			expectedStatus: http.StatusUnauthorized,
		},
		{
			name:           "POST /v1/latidos con token inválido responde 401",
			method:         http.MethodPost,
			target:         "/v1/latidos",
			token:          "token-invalido",
			body:           validLatidoJSON,
			expectedStatus: http.StatusUnauthorized,
		},
		{
			name:           "GET /v1/estado con token inválido responde 401",
			method:         http.MethodGet,
			target:         "/v1/estado",
			token:          "token-invalido",
			expectedStatus: http.StatusUnauthorized,
		},
		{
			name:           "POST /v1/latidos con token de lectura responde 403",
			method:         http.MethodPost,
			target:         "/v1/latidos",
			token:          handlerTestTokenLectura,
			body:           validLatidoJSON,
			expectedStatus: http.StatusForbidden,
		},
		{
			name:           "GET /v1/estado con token de app responde 403",
			method:         http.MethodGet,
			target:         "/v1/estado",
			token:          handlerTestTokenApp,
			expectedStatus: http.StatusForbidden,
		},
		{
			name:           "POST /v1/latidos con cuerpo vacío responde 400",
			method:         http.MethodPost,
			target:         "/v1/latidos",
			token:          handlerTestTokenApp,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST /v1/latidos con JSON roto responde 400",
			method:         http.MethodPost,
			target:         "/v1/latidos",
			token:          handlerTestTokenApp,
			body:           `{"device_id":`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST /v1/latidos con campos faltantes responde 400",
			method:         http.MethodPost,
			target:         "/v1/latidos",
			token:          handlerTestTokenApp,
			body:           `{"device_id":"550e8400-e29b-41d4-a716-446655440000"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST /v1/latidos con device_id no UUID responde 400",
			method:         http.MethodPost,
			target:         "/v1/latidos",
			token:          handlerTestTokenApp,
			body:           `{"device_id":"no-es-uuid","version_app":"0.1.0","pendientes":0,"permiso_notificaciones":true}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST /v1/latidos con pendientes negativo responde 400",
			method:         http.MethodPost,
			target:         "/v1/latidos",
			token:          handlerTestTokenApp,
			body:           `{"device_id":"550e8400-e29b-41d4-a716-446655440000","version_app":"0.1.0","pendientes":-1,"permiso_notificaciones":true}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST /v1/latidos con tipo incorrecto responde 400",
			method:         http.MethodPost,
			target:         "/v1/latidos",
			token:          handlerTestTokenApp,
			body:           `{"device_id":"550e8400-e29b-41d4-a716-446655440000","version_app":"0.1.0","pendientes":"cero","permiso_notificaciones":true}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST /v1/latidos con propiedades adicionales responde 400",
			method:         http.MethodPost,
			target:         "/v1/latidos",
			token:          handlerTestTokenApp,
			body:           `{"device_id":"550e8400-e29b-41d4-a716-446655440000","version_app":"0.1.0","pendientes":0,"permiso_notificaciones":true,"extra":"no-permitido"}`,
			expectedStatus: http.StatusBadRequest,
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			var bodyReader *bytes.Buffer
			if tc.body != "" {
				bodyReader = bytes.NewBufferString(tc.body)
			} else {
				bodyReader = &bytes.Buffer{}
			}

			req := httptest.NewRequest(tc.method, tc.target, bodyReader)
			if tc.token != "" {
				req.Header.Set("Authorization", "Bearer "+tc.token)
			}
			if tc.body != "" {
				req.Header.Set("Content-Type", "application/json")
			}

			rec := httptest.NewRecorder()
			router.ServeHTTP(rec, req)

			assertProblem(t, rec, tc.expectedStatus)
		})
	}
}

func TestLatidosAPI_FlujoCompleto_Integration(t *testing.T) {
	dbURL := os.Getenv("DATABASE_URL")
	if dbURL == "" {
		t.Skip("DATABASE_URL no definida; omitiendo prueba de integración")
	}

	ctx := context.Background()
	pool, err := database.NewPool(ctx, dbURL)
	require.NoError(t, err)
	defer pool.Close()

	lockConn, err := pool.Acquire(ctx)
	require.NoError(t, err)
	_, err = lockConn.Exec(ctx, `SELECT pg_advisory_lock(732105)`)
	require.NoError(t, err)
	defer func() {
		_, _ = lockConn.Exec(context.Background(), `SELECT pg_advisory_unlock(732105)`)
		lockConn.Release()
	}()

	require.NoError(t, migrate.Up(ctx, pool))

	db := database.OpenSQLDB(pool)
	defer db.Close()
	_, err = db.ExecContext(ctx, `TRUNCATE TABLE dispositivos, pagos`)
	require.NoError(t, err)
	_, err = db.ExecContext(ctx, `UPDATE pagos_secuencia SET ultimo = 0 WHERE id = 1`)
	require.NoError(t, err)

	entClient := database.NewEntClient(pool)
	defer entClient.Close()

	baseTime := time.Date(2026, 11, 27, 10, 0, 0, 0, time.FixedZone("PET", -5*3600))
	now := baseTime

	router, err := newRouter(
		nil,
		handlerTestTokenApp,
		handlerTestTokenLectura,
		pool,
		entClient,
		withSQLDB(db),
		withUmbralEnLinea(10*time.Minute),
		withClock(func() time.Time { return now }),
	)
	require.NoError(t, err)

	// 1. Estado inicial: cero dispositivos ([] y no null), ultimo_seq 0, umbral 600s.
	reqEstado0 := httptest.NewRequest(http.MethodGet, "/v1/estado", nil)
	reqEstado0.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
	recEstado0 := httptest.NewRecorder()
	router.ServeHTTP(recEstado0, reqEstado0)

	require.Equal(t, http.StatusOK, recEstado0.Code)
	assert.Equal(t, "no-store", recEstado0.Header().Get("Cache-Control"))
	assert.Contains(t, recEstado0.Body.String(), `"dispositivos":[]`)
	var estado0 api.Estado
	require.NoError(t, json.Unmarshal(recEstado0.Body.Bytes(), &estado0))
	assert.Equal(t, int64(0), estado0.UltimoSeq)
	assert.Equal(t, int32(600), estado0.UmbralEnLineaSegundos)
	assert.Empty(t, estado0.Dispositivos)

	// 2. Latido de dispositivo B en t = 0 -> 204 sin cuerpo.
	const devB = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
	const devA = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"

	postLatido := func(body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodPost, "/v1/latidos", bytes.NewBufferString(body))
		req.Header.Set("Authorization", "Bearer "+handlerTestTokenApp)
		req.Header.Set("Content-Type", "application/json")
		rec := httptest.NewRecorder()
		router.ServeHTTP(rec, req)
		return rec
	}

	recB := postLatido(`{"device_id":"` + devB + `","version_app":"0.1.0","pendientes":4,"permiso_notificaciones":false}`)
	assert.Equal(t, http.StatusNoContent, recB.Code)
	assert.Equal(t, "no-store", recB.Header().Get("Cache-Control"))
	assert.Empty(t, recB.Body.Bytes())

	// 3. Justo antes del umbral (9m59s): devB sigue en línea.
	now = baseTime.Add(10*time.Minute - time.Second)
	reqEstadoAntes := httptest.NewRequest(http.MethodGet, "/v1/estado", nil)
	reqEstadoAntes.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
	recEstadoAntes := httptest.NewRecorder()
	router.ServeHTTP(recEstadoAntes, reqEstadoAntes)
	require.Equal(t, http.StatusOK, recEstadoAntes.Code)
	var estadoAntes api.Estado
	require.NoError(t, json.Unmarshal(recEstadoAntes.Body.Bytes(), &estadoAntes))
	require.Len(t, estadoAntes.Dispositivos, 1)
	assert.True(t, estadoAntes.Dispositivos[0].EnLinea)

	// 4. Justo en el límite exacto del umbral (10m00s): devB cuenta como fuera de línea (< umbral).
	now = baseTime.Add(10 * time.Minute)
	reqEstadoLimite := httptest.NewRequest(http.MethodGet, "/v1/estado", nil)
	reqEstadoLimite.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
	recEstadoLimite := httptest.NewRecorder()
	router.ServeHTTP(recEstadoLimite, reqEstadoLimite)
	require.Equal(t, http.StatusOK, recEstadoLimite.Code)
	var estadoLimite api.Estado
	require.NoError(t, json.Unmarshal(recEstadoLimite.Body.Bytes(), &estadoLimite))
	require.Len(t, estadoLimite.Dispositivos, 1)
	assert.False(t, estadoLimite.Dispositivos[0].EnLinea)

	// 5. Avanzar reloj a 12 minutos y registrar devA.
	now = baseTime.Add(12 * time.Minute)
	recA1 := postLatido(`{"device_id":"` + devA + `","version_app":"0.1.0","pendientes":2,"permiso_notificaciones":true}`)
	assert.Equal(t, http.StatusNoContent, recA1.Code)
	assert.Empty(t, recA1.Body.Bytes())

	// 6. Segundo latido de devA (upsert): reemplaza la fila existente.
	now = baseTime.Add(13 * time.Minute)
	recA2 := postLatido(`{"device_id":"` + devA + `","version_app":"0.2.0","pendientes":0,"permiso_notificaciones":true}`)
	assert.Equal(t, http.StatusNoContent, recA2.Code)
	assert.Empty(t, recA2.Body.Bytes())

	var totalDispositivos int
	require.NoError(t, db.QueryRowContext(ctx, `SELECT count(*) FROM dispositivos`).Scan(&totalDispositivos))
	assert.Equal(t, 2, totalDispositivos)

	// 7. Registrar un pago para verificar ultimo_seq en /v1/estado.
	reqPago := httptest.NewRequest(http.MethodPost, "/v1/pagos", bytes.NewBufferString(validPagoJSON))
	reqPago.Header.Set("Authorization", "Bearer "+handlerTestTokenApp)
	reqPago.Header.Set("Content-Type", "application/json")
	recPago := httptest.NewRecorder()
	router.ServeHTTP(recPago, reqPago)
	require.Equal(t, http.StatusCreated, recPago.Code)

	// 8. Consultar /v1/estado: devA en línea, devB fuera de línea, ultimo_seq = 1.
	reqEstado := httptest.NewRequest(http.MethodGet, "/v1/estado", nil)
	reqEstado.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
	recEstado := httptest.NewRecorder()
	router.ServeHTTP(recEstado, reqEstado)

	require.Equal(t, http.StatusOK, recEstado.Code)
	var estado api.Estado
	require.NoError(t, json.Unmarshal(recEstado.Body.Bytes(), &estado))
	assert.Equal(t, int64(1), estado.UltimoSeq)
	assert.Equal(t, int32(600), estado.UmbralEnLineaSegundos)
	require.Len(t, estado.Dispositivos, 2)

	assert.Equal(t, devA, estado.Dispositivos[0].DeviceId.String())
	assert.True(t, estado.Dispositivos[0].EnLinea)
	assert.Equal(t, "0.2.0", estado.Dispositivos[0].VersionApp)
	assert.Equal(t, int32(0), estado.Dispositivos[0].Pendientes)
	assert.True(t, estado.Dispositivos[0].PermisoNotificaciones)
	assert.True(t, estado.Dispositivos[0].UltimoLatidoEn.Equal(baseTime.Add(13*time.Minute)))

	assert.Equal(t, devB, estado.Dispositivos[1].DeviceId.String())
	assert.False(t, estado.Dispositivos[1].EnLinea)
	assert.Equal(t, "0.1.0", estado.Dispositivos[1].VersionApp)
	assert.Equal(t, int32(4), estado.Dispositivos[1].Pendientes)
	assert.False(t, estado.Dispositivos[1].PermisoNotificaciones)
}
