package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	"github.com/dylanvillacorta/lectoryape/server/internal/pagos"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/database"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/migrate"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

const validPagoClave = "eb102de417b82e6857be3878cffbd71fa9cae314f63d0027b498835af9395c6a7a6626d0ea7eab65dddf92916684968c17eca74b72c783aef929d2080b5bd145"

const validPagoJSON = `{
	"clave": "eb102de417b82e6857be3878cffbd71fa9cae314f63d0027b498835af9395c6a7a6626d0ea7eab65dddf92916684968c17eca74b72c783aef929d2080b5bd145",
	"device_id": "550e8400-e29b-41d4-a716-446655440000",
	"notif_key": "0|com.bcp.innovacxion.yapeapp|1001|null|10234",
	"post_time": 1732633500000,
	"pagado_en": "2026-11-26T10:05:00-05:00",
	"remitente": "Juan Perez",
	"monto": "25.00",
	"codigo": "482",
	"esquema": "YAPE_PAGO_CON_CODIGO_V1",
	"texto_crudo": "Juan Perez te envió un pago por S/ 25.00. El cód. de seguridad es: 482"
}`

func TestPagosAPI_ValidacionYAutenticacion(t *testing.T) {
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
			name:           "POST sin token responde 401",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			body:           validPagoJSON,
			expectedStatus: http.StatusUnauthorized,
		},
		{
			name:           "GET sin token responde 401",
			method:         http.MethodGet,
			target:         "/v1/pagos",
			expectedStatus: http.StatusUnauthorized,
		},
		{
			name:           "POST con token inválido responde 401",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          "token-invalido",
			body:           validPagoJSON,
			expectedStatus: http.StatusUnauthorized,
		},
		{
			name:           "GET con token inválido responde 401",
			method:         http.MethodGet,
			target:         "/v1/pagos",
			token:          "token-invalido",
			expectedStatus: http.StatusUnauthorized,
		},
		{
			name:           "POST con token de lectura responde 403",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenLectura,
			body:           validPagoJSON,
			expectedStatus: http.StatusForbidden,
		},
		{
			name:           "GET con token de app responde 403",
			method:         http.MethodGet,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			expectedStatus: http.StatusForbidden,
		},
		{
			name:           "POST con JSON roto responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con campos faltantes responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con tipo incorrecto en post_time responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"k1","post_time":"no-es-numero","pagado_en":"2026-11-26T10:05:00-05:00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con clave corta responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"abc123","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"k1","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con clave de 64 hex (SHA-256) responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"k1","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con clave SHA-512 en mayúsculas responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + strings.ToUpper(validPagoClave) + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con device_id en mayúsculas y clave sobre mayúsculas responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           fmt.Sprintf(`{"clave":%q,"device_id":"550E8400-E29B-41D4-A716-446655440000","notif_key":"k1","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`, pagos.CalcularClave("550E8400-E29B-41D4-A716-446655440000", "k1", 1732633500000)),
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con clave SHA-512 que no coincide responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"otra-notif-key","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con codigo vacío responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","codigo":"","esquema":"YAPE_PAGO_CON_CODIGO_V1","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con codigo de 2 dígitos responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","codigo":"12","esquema":"YAPE_PAGO_CON_CODIGO_V1","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con codigo de 4 dígitos responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","codigo":"1234","esquema":"YAPE_PAGO_CON_CODIGO_V1","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con codigo con letras responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","codigo":"12a","esquema":"YAPE_PAGO_CON_CODIGO_V1","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST sin esquema responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con esquema fuera del enum responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"ESQUEMA_DESCONOCIDO","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con esquema en minúsculas responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"yape_pago_con_codigo_v1","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con esquema nulo responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":null,"texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con esquema vacío responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con notif_key vacío responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           fmt.Sprintf(`{"clave":%q,"device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`, pagos.CalcularClave("550e8400-e29b-41d4-a716-446655440000", "", 1732633500000)),
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con post_time negativo responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           fmt.Sprintf(`{"clave":%q,"device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"k1","post_time":-1,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`, pagos.CalcularClave("550e8400-e29b-41d4-a716-446655440000", "k1", -1)),
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con monto formato inválido responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","monto":"25.5","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con monto cero responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","monto":"0.00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con monto negativo responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","monto":"-10.00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con monto que desborda NUMERIC(12,2) responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","monto":"10000000000.00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con monto de muchos dígitos responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","monto":"99999999999999999999.99","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "POST con propiedades adicionales responde 400",
			method:         http.MethodPost,
			target:         "/v1/pagos",
			token:          handlerTestTokenApp,
			body:           `{"clave":"` + validPagoClave + `","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"pagado_en":"2026-11-26T10:05:00-05:00","esquema":"PAQUETE_SIN_ESQUEMA","texto_crudo":"txt","extra":"no-permitido"}`,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "GET con desde negativo responde 400",
			method:         http.MethodGet,
			target:         "/v1/pagos?desde=-1",
			token:          handlerTestTokenLectura,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "GET con limite 0 responde 400",
			method:         http.MethodGet,
			target:         "/v1/pagos?limite=0",
			token:          handlerTestTokenLectura,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "GET con limite 101 responde 400",
			method:         http.MethodGet,
			target:         "/v1/pagos?limite=101",
			token:          handlerTestTokenLectura,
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

func TestPagosAPI_FlujoCompleto_Integration(t *testing.T) {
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
	_, err = db.ExecContext(ctx, `TRUNCATE TABLE pagos`)
	require.NoError(t, err)
	_, err = db.ExecContext(ctx, `UPDATE pagos_secuencia SET ultimo = 0 WHERE id = 1`)
	require.NoError(t, err)

	entClient := database.NewEntClient(pool)
	defer entClient.Close()

	router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, pool, entClient)
	require.NoError(t, err)

	// 1. Pago nuevo -> 201 {seq: 1, duplicado: false}
	req1 := httptest.NewRequest(http.MethodPost, "/v1/pagos", bytes.NewBufferString(validPagoJSON))
	req1.Header.Set("Authorization", "Bearer "+handlerTestTokenApp)
	req1.Header.Set("Content-Type", "application/json")
	rec1 := httptest.NewRecorder()
	router.ServeHTTP(rec1, req1)

	require.Equal(t, http.StatusCreated, rec1.Code)
	assert.Equal(t, "no-store", rec1.Header().Get("Cache-Control"))
	var res1 api.ResultadoPago
	require.NoError(t, json.Unmarshal(rec1.Body.Bytes(), &res1))
	assert.Equal(t, int64(1), res1.Seq)
	assert.False(t, res1.Duplicado)

	// 2. Reenvío duplicado con la misma clave pero codigo, esquema, remitente, monto y texto distintos -> 200 {seq: 1, duplicado: true} sin modificar la fila
	for _, dupBody := range []string{
		validPagoJSON,
		`{
			"clave": "` + validPagoClave + `",
			"device_id": "550e8400-e29b-41d4-a716-446655440000",
			"notif_key": "0|com.bcp.innovacxion.yapeapp|1001|null|10234",
			"post_time": 1732633500000,
			"pagado_en": "2026-11-26T11:00:00-05:00",
			"remitente": "Otro Remitente",
			"monto": "99.99",
			"codigo": "999",
			"esquema": "YAPE_PAGO_OTRA_BILLETERA_V1",
			"texto_crudo": "Otro texto distinto"
		}`,
		`{
			"clave": "` + validPagoClave + `",
			"device_id": "550e8400-e29b-41d4-a716-446655440000",
			"notif_key": "0|com.bcp.innovacxion.yapeapp|1001|null|10234",
			"post_time": 1732633500000,
			"pagado_en": "2026-11-26T11:05:00-05:00",
			"codigo": null,
			"esquema": "PAQUETE_SIN_ESQUEMA",
			"texto_crudo": "Sin codigo"
		}`,
	} {
		reqDup := httptest.NewRequest(http.MethodPost, "/v1/pagos", bytes.NewBufferString(dupBody))
		reqDup.Header.Set("Authorization", "Bearer "+handlerTestTokenApp)
		reqDup.Header.Set("Content-Type", "application/json")
		recDup := httptest.NewRecorder()
		router.ServeHTTP(recDup, reqDup)

		require.Equal(t, http.StatusOK, recDup.Code)
		assert.Equal(t, "no-store", recDup.Header().Get("Cache-Control"))
		var resDup api.ResultadoPago
		require.NoError(t, json.Unmarshal(recDup.Body.Bytes(), &resDup))
		assert.Equal(t, int64(1), resDup.Seq)
		assert.True(t, resDup.Duplicado)
	}

	var countAfterDup int
	require.NoError(t, db.QueryRowContext(ctx, `SELECT count(*) FROM pagos`).Scan(&countAfterDup))
	assert.Equal(t, 1, countAfterDup)

	// 3. Segundo pago sin monto, remitente ni codigo -> 201 {seq: 2, duplicado: false}
	clave2 := pagos.CalcularClave("550e8400-e29b-41d4-a716-446655440000", "k2", 1732633600000)
	pagoSinOpcionales := fmt.Sprintf(`{
		"clave": %q,
		"device_id": "550e8400-e29b-41d4-a716-446655440000",
		"notif_key": "k2",
		"post_time": 1732633600000,
		"pagado_en": "2026-11-26T10:06:00-05:00",
		"esquema": "PAQUETE_SIN_ESQUEMA",
		"texto_crudo": "Notificacion sin monto"
	}`, clave2)
	req2 := httptest.NewRequest(http.MethodPost, "/v1/pagos", bytes.NewBufferString(pagoSinOpcionales))
	req2.Header.Set("Authorization", "Bearer "+handlerTestTokenApp)
	req2.Header.Set("Content-Type", "application/json")
	rec2 := httptest.NewRecorder()
	router.ServeHTTP(rec2, req2)

	require.Equal(t, http.StatusCreated, rec2.Code)
	var res2 api.ResultadoPago
	require.NoError(t, json.Unmarshal(rec2.Body.Bytes(), &res2))
	assert.Equal(t, int64(2), res2.Seq)
	assert.False(t, res2.Duplicado)

	// 4. GET /v1/pagos?desde=0&limite=1 -> 1 pago, siguiente=1, hay_mas=true
	reqGet1 := httptest.NewRequest(http.MethodGet, "/v1/pagos?desde=0&limite=1", nil)
	reqGet1.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
	recGet1 := httptest.NewRecorder()
	router.ServeHTTP(recGet1, reqGet1)

	require.Equal(t, http.StatusOK, recGet1.Code)
	assert.Equal(t, "no-store", recGet1.Header().Get("Cache-Control"))
	var page1 api.PaginaPagos
	require.NoError(t, json.Unmarshal(recGet1.Body.Bytes(), &page1))
	require.Len(t, page1.Pagos, 1)
	assert.Equal(t, int64(1), page1.Pagos[0].Seq)
	assert.Equal(t, validPagoClave, page1.Pagos[0].Clave)
	assert.Equal(t, "0|com.bcp.innovacxion.yapeapp|1001|null|10234", page1.Pagos[0].NotifKey)
	assert.Equal(t, int64(1732633500000), page1.Pagos[0].PostTime)
	assert.Equal(t, "Juan Perez te envió un pago por S/ 25.00. El cód. de seguridad es: 482", page1.Pagos[0].TextoCrudo)
	require.NotNil(t, page1.Pagos[0].Remitente)
	assert.Equal(t, "Juan Perez", *page1.Pagos[0].Remitente)
	require.NotNil(t, page1.Pagos[0].Monto)
	assert.Equal(t, "25.00", *page1.Pagos[0].Monto)
	require.NotNil(t, page1.Pagos[0].Codigo)
	assert.Equal(t, "482", *page1.Pagos[0].Codigo)
	assert.Equal(t, api.YAPEPAGOCONCODIGOV1, page1.Pagos[0].Esquema)
	assert.False(t, page1.Pagos[0].PagadoEn.IsZero())
	assert.False(t, page1.Pagos[0].RecibidoEn.IsZero())
	assert.Equal(t, int64(1), page1.Siguiente)
	assert.True(t, page1.HayMas)

	// Verificar en JSON crudo que monto tiene 2 decimales y las fechas incluyen zona RFC 3339.
	var rawPage1 struct {
		Pagos []struct {
			Monto      string `json:"monto"`
			PagadoEn   string `json:"pagado_en"`
			RecibidoEn string `json:"recibido_en"`
		} `json:"pagos"`
	}
	require.NoError(t, json.Unmarshal(recGet1.Body.Bytes(), &rawPage1))
	require.Len(t, rawPage1.Pagos, 1)
	assert.Equal(t, "25.00", rawPage1.Pagos[0].Monto)
	_, err = time.Parse(time.RFC3339, rawPage1.Pagos[0].PagadoEn)
	assert.NoError(t, err, "pagado_en debe incluir zona horaria RFC 3339: %s", rawPage1.Pagos[0].PagadoEn)
	_, err = time.Parse(time.RFC3339, rawPage1.Pagos[0].RecibidoEn)
	assert.NoError(t, err, "recibido_en debe incluir zona horaria RFC 3339: %s", rawPage1.Pagos[0].RecibidoEn)

	// 5. GET /v1/pagos?desde=1 -> 1 pago (seq 2), siguiente=2, hay_mas=false
	reqGet2 := httptest.NewRequest(http.MethodGet, "/v1/pagos?desde=1", nil)
	reqGet2.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
	recGet2 := httptest.NewRecorder()
	router.ServeHTTP(recGet2, reqGet2)

	require.Equal(t, http.StatusOK, recGet2.Code)
	var page2 api.PaginaPagos
	require.NoError(t, json.Unmarshal(recGet2.Body.Bytes(), &page2))
	require.Len(t, page2.Pagos, 1)
	assert.Equal(t, int64(2), page2.Pagos[0].Seq)
	assert.Nil(t, page2.Pagos[0].Monto)
	assert.Nil(t, page2.Pagos[0].Remitente)
	assert.Nil(t, page2.Pagos[0].Codigo)
	assert.Equal(t, api.PAQUETESINESQUEMA, page2.Pagos[0].Esquema)
	assert.Equal(t, int64(2), page2.Siguiente)
	assert.False(t, page2.HayMas)

	// 6. GET /v1/pagos?desde=2 -> vacío, siguiente=2, hay_mas=false
	reqGet3 := httptest.NewRequest(http.MethodGet, "/v1/pagos?desde=2", nil)
	reqGet3.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
	recGet3 := httptest.NewRecorder()
	router.ServeHTTP(recGet3, reqGet3)

	require.Equal(t, http.StatusOK, recGet3.Code)
	var page3 api.PaginaPagos
	require.NoError(t, json.Unmarshal(recGet3.Body.Bytes(), &page3))
	assert.Empty(t, page3.Pagos)
	assert.Equal(t, int64(2), page3.Siguiente)
	assert.False(t, page3.HayMas)

	// 7. Monto máximo permitido por NUMERIC(12,2) ("9999999999.99") -> 201 {seq: 3}
	claveMax := pagos.CalcularClave("550e8400-e29b-41d4-a716-446655440000", "k3", 1732633700000)
	pagoMontoMax := fmt.Sprintf(`{
		"clave": %q,
		"device_id": "550e8400-e29b-41d4-a716-446655440000",
		"notif_key": "k3",
		"post_time": 1732633700000,
		"pagado_en": "2026-11-26T10:07:00-05:00",
		"monto": "9999999999.99",
		"esquema": "YAPE_PAGO_OTRA_BILLETERA_V1",
		"texto_crudo": "Pago monto maximo"
	}`, claveMax)
	reqMax := httptest.NewRequest(http.MethodPost, "/v1/pagos", bytes.NewBufferString(pagoMontoMax))
	reqMax.Header.Set("Authorization", "Bearer "+handlerTestTokenApp)
	reqMax.Header.Set("Content-Type", "application/json")
	recMax := httptest.NewRecorder()
	router.ServeHTTP(recMax, reqMax)

	require.Equal(t, http.StatusCreated, recMax.Code)
	var resMax api.ResultadoPago
	require.NoError(t, json.Unmarshal(recMax.Body.Bytes(), &resMax))
	assert.Equal(t, int64(3), resMax.Seq)

	// 8. Pago con codigo explícitamente null, post_time=0 y notif_key con Unicode y separador | dentro -> 201 {seq: 4}
	unicodeNotifKey := "0|com.bcp.innovacxion.yapeapp|1001|José|ñandú|💰|10234"
	claveUnicode := pagos.CalcularClave("550e8400-e29b-41d4-a716-446655440000", unicodeNotifKey, 0)
	pagoUnicode := fmt.Sprintf(`{
		"clave": %q,
		"device_id": "550e8400-e29b-41d4-a716-446655440000",
		"notif_key": %q,
		"post_time": 0,
		"pagado_en": "2026-11-26T10:08:00-05:00",
		"remitente": "José Ñandú",
		"monto": "19.50",
		"codigo": null,
		"esquema": "YAPE_PAGO_OTRA_BILLETERA_V1",
		"texto_crudo": "Yape! JOSÉ ÑANDÚ te envió un pago por S/ 19.5"
	}`, claveUnicode, unicodeNotifKey)
	reqUnicode := httptest.NewRequest(http.MethodPost, "/v1/pagos", bytes.NewBufferString(pagoUnicode))
	reqUnicode.Header.Set("Authorization", "Bearer "+handlerTestTokenApp)
	reqUnicode.Header.Set("Content-Type", "application/json")
	recUnicode := httptest.NewRecorder()
	router.ServeHTTP(recUnicode, reqUnicode)

	require.Equal(t, http.StatusCreated, recUnicode.Code)
	assert.Equal(t, "no-store", recUnicode.Header().Get("Cache-Control"))
	var resUnicode api.ResultadoPago
	require.NoError(t, json.Unmarshal(recUnicode.Body.Bytes(), &resUnicode))
	assert.Equal(t, int64(4), resUnicode.Seq)
	assert.False(t, resUnicode.Duplicado)

	reqGetUnicode := httptest.NewRequest(http.MethodGet, "/v1/pagos?desde=3", nil)
	reqGetUnicode.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
	recGetUnicode := httptest.NewRecorder()
	router.ServeHTTP(recGetUnicode, reqGetUnicode)

	require.Equal(t, http.StatusOK, recGetUnicode.Code)
	assert.Contains(t, recGetUnicode.Body.String(), `"codigo":null`)
	var pageUnicode api.PaginaPagos
	require.NoError(t, json.Unmarshal(recGetUnicode.Body.Bytes(), &pageUnicode))
	require.Len(t, pageUnicode.Pagos, 1)
	assert.Equal(t, int64(4), pageUnicode.Pagos[0].Seq)
	assert.Equal(t, claveUnicode, pageUnicode.Pagos[0].Clave)
	assert.Equal(t, unicodeNotifKey, pageUnicode.Pagos[0].NotifKey)
	assert.Equal(t, int64(0), pageUnicode.Pagos[0].PostTime)
	assert.Nil(t, pageUnicode.Pagos[0].Codigo)
	assert.Equal(t, api.YAPEPAGOOTRABILLETERAV1, pageUnicode.Pagos[0].Esquema)
}

func TestPagosAPI_PaginacionLimiteExacto_Integration(t *testing.T) {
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
	_, err = db.ExecContext(ctx, `TRUNCATE TABLE pagos`)
	require.NoError(t, err)
	_, err = db.ExecContext(ctx, `UPDATE pagos_secuencia SET ultimo = 0 WHERE id = 1`)
	require.NoError(t, err)

	entClient := database.NewEntClient(pool)
	defer entClient.Close()

	svc := pagos.NewService(entClient)
	for i := 1; i <= 100; i++ {
		monto := "10.50"
		notifKey := fmt.Sprintf("notif-%d", i)
		postTime := 1732633500000 + int64(i)
		_, err := svc.RegistrarPago(ctx, pagos.RegistrarPagoInput{
			Clave:      pagos.CalcularClave("550e8400-e29b-41d4-a716-446655440000", notifKey, postTime),
			DeviceID:   "550e8400-e29b-41d4-a716-446655440000",
			NotifKey:   notifKey,
			PostTime:   postTime,
			PagadoEn:   time.Date(2026, 11, 26, 10, 5, 0, 0, time.FixedZone("PET", -5*3600)),
			Monto:      &monto,
			Esquema:    api.YAPEPAGOOTRABILLETERAV1,
			TextoCrudo: fmt.Sprintf("Pago %d", i),
		})
		require.NoError(t, err)
	}

	router, err := newRouter(nil, handlerTestTokenApp, handlerTestTokenLectura, pool, entClient)
	require.NoError(t, err)

	// Con 100 pagos y limite=100 -> hay_mas debe ser false y siguiente=100.
	req100 := httptest.NewRequest(http.MethodGet, "/v1/pagos?desde=0&limite=100", nil)
	req100.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
	rec100 := httptest.NewRecorder()
	router.ServeHTTP(rec100, req100)

	require.Equal(t, http.StatusOK, rec100.Code)
	var page100 api.PaginaPagos
	require.NoError(t, json.Unmarshal(rec100.Body.Bytes(), &page100))
	require.Len(t, page100.Pagos, 100)
	assert.Equal(t, int64(100), page100.Siguiente)
	assert.False(t, page100.HayMas)
	require.NotNil(t, page100.Pagos[0].Monto)
	assert.Equal(t, "10.50", *page100.Pagos[0].Monto)

	// Insertar pago 101 -> GET con limite=100 debe devolver hay_mas=true y siguiente=100.
	_, err = svc.RegistrarPago(ctx, pagos.RegistrarPagoInput{
		Clave:      pagos.CalcularClave("550e8400-e29b-41d4-a716-446655440000", "notif-101", 1732633500101),
		DeviceID:   "550e8400-e29b-41d4-a716-446655440000",
		NotifKey:   "notif-101",
		PostTime:   1732633500101,
		PagadoEn:   time.Date(2026, 11, 26, 10, 5, 0, 0, time.FixedZone("PET", -5*3600)),
		Esquema:    api.PAQUETESINESQUEMA,
		TextoCrudo: "Pago 101",
	})
	require.NoError(t, err)

	req101 := httptest.NewRequest(http.MethodGet, "/v1/pagos?desde=0&limite=100", nil)
	req101.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
	rec101 := httptest.NewRecorder()
	router.ServeHTTP(rec101, req101)

	require.Equal(t, http.StatusOK, rec101.Code)
	var page101 api.PaginaPagos
	require.NoError(t, json.Unmarshal(rec101.Body.Bytes(), &page101))
	require.Len(t, page101.Pagos, 100)
	assert.Equal(t, int64(100), page101.Siguiente)
	assert.True(t, page101.HayMas)

	// Página siguiente desde=100 -> 1 pago (seq 101), siguiente=101, hay_mas=false.
	reqRest := httptest.NewRequest(http.MethodGet, "/v1/pagos?desde=100&limite=100", nil)
	reqRest.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
	recRest := httptest.NewRecorder()
	router.ServeHTTP(recRest, reqRest)

	require.Equal(t, http.StatusOK, recRest.Code)
	var pageRest api.PaginaPagos
	require.NoError(t, json.Unmarshal(recRest.Body.Bytes(), &pageRest))
	require.Len(t, pageRest.Pagos, 1)
	assert.Equal(t, int64(101), pageRest.Pagos[0].Seq)
	assert.Equal(t, int64(101), pageRest.Siguiente)
	assert.False(t, pageRest.HayMas)
}
