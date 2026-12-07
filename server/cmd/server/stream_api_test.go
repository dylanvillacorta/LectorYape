package main

import (
	"bufio"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	"github.com/dylanvillacorta/lectoryape/server/internal/pagos"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/response"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

type fakePagoService struct{}

func (fakePagoService) RegistrarPago(_ context.Context, _ pagos.RegistrarPagoInput) (api.ResultadoPago, error) {
	return api.ResultadoPago{}, nil
}

func (fakePagoService) ListarPagos(_ context.Context, desde int64, _ int32) (api.PaginaPagos, error) {
	return api.PaginaPagos{
		Pagos:     []api.Pago{},
		Siguiente: desde,
		HayMas:    false,
	}, nil
}

func TestStreamPagosAPI_ValidacionYAutenticacion(t *testing.T) {
	shutdownCtx, cancel := context.WithCancel(context.Background())
	defer cancel()

	router, err := newRouter(
		nil,
		handlerTestTokenApp,
		handlerTestTokenLectura,
		fakePinger{},
		nil,
		withPagoService(fakePagoService{}),
		withShutdownContext(shutdownCtx),
	)
	require.NoError(t, err)

	cases := []struct {
		name           string
		target         string
		token          string
		lastEventID    string
		expectedStatus int
	}{
		{
			name:           "sin token responde 401",
			target:         "/v1/pagos/stream",
			expectedStatus: http.StatusUnauthorized,
		},
		{
			name:           "token inválido responde 401",
			target:         "/v1/pagos/stream",
			token:          "token-invalido",
			expectedStatus: http.StatusUnauthorized,
		},
		{
			name:           "token de app en lugar de lectura responde 403",
			target:         "/v1/pagos/stream",
			token:          handlerTestTokenApp,
			expectedStatus: http.StatusForbidden,
		},
		{
			name:           "desde negativo responde 400",
			target:         "/v1/pagos/stream?desde=-1",
			token:          handlerTestTokenLectura,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "desde no numérico responde 400",
			target:         "/v1/pagos/stream?desde=abc",
			token:          handlerTestTokenLectura,
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "Last-Event-ID negativo responde 400",
			target:         "/v1/pagos/stream",
			token:          handlerTestTokenLectura,
			lastEventID:    "-1",
			expectedStatus: http.StatusBadRequest,
		},
		{
			name:           "Last-Event-ID no numérico responde 400",
			target:         "/v1/pagos/stream",
			token:          handlerTestTokenLectura,
			lastEventID:    "abc",
			expectedStatus: http.StatusBadRequest,
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			req := httptest.NewRequest(http.MethodGet, tc.target, nil)
			if tc.token != "" {
				req.Header.Set("Authorization", "Bearer "+tc.token)
			}
			if tc.lastEventID != "" {
				req.Header.Set("Last-Event-ID", tc.lastEventID)
			}
			rec := httptest.NewRecorder()
			router.ServeHTTP(rec, req)
			assertProblem(t, rec, tc.expectedStatus)
		})
	}
}

func TestStreamPagosAPI_CabecerasYLimiteSimultaneo(t *testing.T) {
	shutdownCtx, cancelShutdown := context.WithCancel(context.Background())
	defer cancelShutdown()

	notificador := pagos.NewNotificadorMemoria()
	router, err := newRouter(
		nil,
		handlerTestTokenApp,
		handlerTestTokenLectura,
		fakePinger{},
		nil,
		withPagoService(fakePagoService{}),
		withSuscriptor(notificador),
		withMaxStreams(2),
		withShutdownContext(shutdownCtx),
	)
	require.NoError(t, err)

	srv := httptest.NewServer(router)
	defer srv.Close()

	abrirStream := func() *http.Response {
		req, reqErr := http.NewRequest(http.MethodGet, srv.URL+"/v1/pagos/stream", nil)
		require.NoError(t, reqErr)
		req.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
		resp, doErr := http.DefaultClient.Do(req)
		require.NoError(t, doErr)
		return resp
	}

	// Abrir 2 streams simultáneos (el máximo configurado) y verificar cabeceras + retry.
	resp1 := abrirStream()
	defer resp1.Body.Close()
	assert.Equal(t, http.StatusOK, resp1.StatusCode)
	assert.Equal(t, "text/event-stream", resp1.Header.Get("Content-Type"))
	assert.Equal(t, "no-store", resp1.Header.Get("Cache-Control"))
	assert.Equal(t, "no", resp1.Header.Get("X-Accel-Buffering"))

	line1, err := bufio.NewReader(resp1.Body).ReadString('\n')
	require.NoError(t, err)
	assert.Equal(t, "retry: 3000\n", strings.ReplaceAll(line1, "\r\n", "\n"))

	resp2 := abrirStream()
	defer resp2.Body.Close()
	assert.Equal(t, http.StatusOK, resp2.StatusCode)
	line2, err := bufio.NewReader(resp2.Body).ReadString('\n')
	require.NoError(t, err)
	assert.Equal(t, "retry: 3000\n", strings.ReplaceAll(line2, "\r\n", "\n"))

	// El 3er stream debe recibir 503 RFC 7807.
	resp3 := abrirStream()
	defer resp3.Body.Close()
	assert.Equal(t, http.StatusServiceUnavailable, resp3.StatusCode)
	assert.Equal(t, "application/problem+json", resp3.Header.Get("Content-Type"))
	assert.Equal(t, "no-store", resp3.Header.Get("Cache-Control"))
	var prob response.Problem
	require.NoError(t, json.NewDecoder(resp3.Body).Decode(&prob))
	assert.Equal(t, http.StatusServiceUnavailable, prob.Status)
	assert.NotEmpty(t, prob.Detail)

	// Cerrar todos los streams vía shutdownCtx para que srv.Close() termine de inmediato.
	cancelShutdown()
}
