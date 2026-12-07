package pagos

import (
	"bufio"
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	openapi_types "github.com/oapi-codegen/runtime/types"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

type stubPagoService struct {
	mu      sync.Mutex
	err     error
	errOnce bool
	pagos   []api.Pago
}

func (s *stubPagoService) RegistrarPago(_ context.Context, _ RegistrarPagoInput) (api.ResultadoPago, error) {
	return api.ResultadoPago{}, nil
}

func (s *stubPagoService) ListarPagos(_ context.Context, desde int64, limite int32) (api.PaginaPagos, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.err != nil {
		err := s.err
		if s.errOnce {
			s.err = nil
		}
		return api.PaginaPagos{}, err
	}

	var out []api.Pago
	for _, p := range s.pagos {
		if p.Seq > desde {
			out = append(out, p)
			if int32(len(out)) == limite {
				break
			}
		}
	}
	sig := desde
	if len(out) > 0 {
		sig = out[len(out)-1].Seq
	}
	return api.PaginaPagos{
		Pagos:     out,
		Siguiente: sig,
		HayMas:    false,
	}, nil
}

type failingFlushWriter struct {
	header      http.Header
	failOnWrite bool
	failOnFlush bool
	writes      int
}

func newFailingFlushWriter(failOnWrite, failOnFlush bool) *failingFlushWriter {
	return &failingFlushWriter{
		header:      make(http.Header),
		failOnWrite: failOnWrite,
		failOnFlush: failOnFlush,
	}
}

func (w *failingFlushWriter) Header() http.Header {
	return w.header
}

func (w *failingFlushWriter) Write(p []byte) (int, error) {
	w.writes++
	if w.failOnWrite {
		return 0, errors.New("broken pipe")
	}
	return len(p), nil
}

func (w *failingFlushWriter) WriteHeader(int) {}

func (w *failingFlushWriter) FlushError() error {
	if w.failOnFlush {
		return errors.New("flush failed")
	}
	return nil
}

type strictPagosStub struct {
	api.StrictServerInterface
	pagos *Handler
}

func (s strictPagosStub) StreamPagos(ctx context.Context, req api.StreamPagosRequestObject) (api.StreamPagosResponseObject, error) {
	return s.pagos.StreamPagos(ctx, req)
}

func TestStreamPagos_LiberacionCupoEnTodosLosCaminos(t *testing.T) {
	const maxStreams = 2

	t.Run("desconexion de N clientes permite abrir N nuevos", func(t *testing.T) {
		shutdownCtx, cancelShutdown := context.WithCancel(context.Background())
		defer cancelShutdown()

		notificador := NewNotificadorMemoria()
		h := NewHandler(
			&stubPagoService{},
			WithSuscriptor(notificador),
			WithMaxStreams(maxStreams),
			WithShutdownContext(shutdownCtx),
		)

		strict := api.NewStrictHandler(strictPagosStub{pagos: h}, nil)
		srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			strict.StreamPagos(w, r, api.StreamPagosParams{})
		}))
		defer srv.Close()

		abrirYLeerRetry := func() (*http.Response, context.CancelFunc) {
			reqCtx, cancelReq := context.WithCancel(context.Background())
			req, err := http.NewRequestWithContext(reqCtx, http.MethodGet, srv.URL, nil)
			require.NoError(t, err)
			resp, err := http.DefaultClient.Do(req)
			require.NoError(t, err)
			require.Equal(t, http.StatusOK, resp.StatusCode)
			line, err := bufio.NewReader(resp.Body).ReadString('\n')
			require.NoError(t, err)
			assert.Equal(t, "retry: 3000\n", strings.ReplaceAll(line, "\r\n", "\n"))
			return resp, cancelReq
		}

		// Abrir N clientes hasta agotar el cupo.
		resp1, cancel1 := abrirYLeerRetry()
		resp2, cancel2 := abrirYLeerRetry()

		// N+1 debe responder 503.
		respFull, err := http.Get(srv.URL)
		require.NoError(t, err)
		assert.Equal(t, http.StatusServiceUnavailable, respFull.StatusCode)
		_ = respFull.Body.Close()

		// Desconectar los N clientes.
		cancel1()
		_ = resp1.Body.Close()
		cancel2()
		_ = resp2.Body.Close()

		require.Eventually(t, func() bool {
			h.streamMu.Lock()
			defer h.streamMu.Unlock()
			return h.activeStreams == 0
		}, 2*time.Second, 10*time.Millisecond)

		// Se deben poder abrir N clientes nuevos tras cerrar los N anteriores.
		resp3, cancel3 := abrirYLeerRetry()
		defer func() {
			cancel3()
			_ = resp3.Body.Close()
		}()
		resp4, cancel4 := abrirYLeerRetry()
		defer func() {
			cancel4()
			_ = resp4.Body.Close()
		}()
	})

	t.Run("error de base de datos libera el cupo", func(t *testing.T) {
		svc := &stubPagoService{err: errors.New("fallo transitorio de postgres")}
		h := NewHandler(
			svc,
			WithMaxStreams(maxStreams),
			WithStreamIntervals(10*time.Millisecond, time.Second),
		)

		for i := 0; i < maxStreams+1; i++ {
			respObj, err := h.StreamPagos(context.Background(), api.StreamPagosRequestObject{})
			require.NoError(t, err)
			rec := httptest.NewRecorder()
			require.NoError(t, respObj.VisitStreamPagosResponse(rec))
			assert.Equal(t, http.StatusOK, rec.Code)
		}

		h.streamMu.Lock()
		active := h.activeStreams
		h.streamMu.Unlock()
		assert.Equal(t, 0, active)
	})

	t.Run("apagado del servidor libera todos los cupos", func(t *testing.T) {
		shutdownCtx, cancelShutdown := context.WithCancel(context.Background())
		h := NewHandler(
			&stubPagoService{},
			WithMaxStreams(maxStreams),
			WithShutdownContext(shutdownCtx),
		)

		var wg sync.WaitGroup
		started := make(chan struct{}, maxStreams)
		for i := 0; i < maxStreams; i++ {
			respObj, err := h.StreamPagos(context.Background(), api.StreamPagosRequestObject{})
			require.NoError(t, err)
			wg.Add(1)
			go func(r api.StreamPagosResponseObject) {
				defer wg.Done()
				started <- struct{}{}
				_ = r.VisitStreamPagosResponse(httptest.NewRecorder())
			}(respObj)
		}

		for i := 0; i < maxStreams; i++ {
			<-started
		}
		require.Eventually(t, func() bool {
			h.streamMu.Lock()
			defer h.streamMu.Unlock()
			return h.activeStreams == maxStreams
		}, time.Second, 5*time.Millisecond)

		cancelShutdown()
		wg.Wait()

		h.streamMu.Lock()
		active := h.activeStreams
		h.streamMu.Unlock()
		assert.Equal(t, 0, active)
	})

	t.Run("error en middleware antes de VisitStreamPagosResponse no fuga cupo", func(t *testing.T) {
		h := NewHandler(&stubPagoService{}, WithMaxStreams(1))

		var rejectMiddleware atomic.Bool
		rejectMiddleware.Store(true)

		strict := api.NewStrictHandlerWithOptions(
			strictPagosStub{pagos: h},
			[]api.StrictMiddlewareFunc{
				func(f api.StrictHandlerFunc, _ string) api.StrictHandlerFunc {
					return func(ctx context.Context, w http.ResponseWriter, r *http.Request, request interface{}) (interface{}, error) {
						res, err := f(ctx, w, r, request)
						if err != nil {
							return res, err
						}
						// Simula un middleware que aborta después de ejecutar el handler pero
						// antes de que strictHandler llame a VisitStreamPagosResponse.
						if rejectMiddleware.Load() {
							return nil, errors.New("fallo en middleware post-handler")
						}
						return res, nil
					}
				},
			},
			api.StrictHTTPServerOptions{
				ResponseErrorHandlerFunc: func(w http.ResponseWriter, _ *http.Request, err error) {
					http.Error(w, err.Error(), http.StatusInternalServerError)
				},
			},
		)

		// Varios fallos consecutivos antes de VisitStreamPagosResponse no deben agotar el cupo (maxStreams=1).
		for i := 0; i < 3; i++ {
			rec := httptest.NewRecorder()
			req := httptest.NewRequest(http.MethodGet, "/v1/pagos/stream", nil)
			strict.StreamPagos(rec, req, api.StreamPagosParams{})
			assert.Equal(t, http.StatusInternalServerError, rec.Code)
		}

		h.streamMu.Lock()
		active := h.activeStreams
		h.streamMu.Unlock()
		assert.Equal(t, 0, active)

		// Al desactivar el fallo del middleware, el stream real debe abrir con 200.
		rejectMiddleware.Store(false)
		ctx, cancel := context.WithCancel(context.Background())
		cancel()
		rec := httptest.NewRecorder()
		req := httptest.NewRequest(http.MethodGet, "/v1/pagos/stream", nil).WithContext(ctx)
		strict.StreamPagos(rec, req, api.StreamPagosParams{})
		assert.Equal(t, http.StatusOK, rec.Code)
	})

	t.Run("error de escritura o flush libera el cupo", func(t *testing.T) {
		var devID openapi_types.UUID
		require.NoError(t, devID.UnmarshalText([]byte("550e8400-e29b-41d4-a716-446655440000")))

		svc := &stubPagoService{
			pagos: []api.Pago{{
				Seq:        1,
				Clave:      strings.Repeat("a", 128),
				DeviceId:   devID,
				NotifKey:   "k1",
				PostTime:   1,
				Esquema:    api.PAQUETESINESQUEMA,
				PagadoEn:   time.Now(),
				RecibidoEn: time.Now(),
				TextoCrudo: "pago",
			}},
		}
		h := NewHandler(svc, WithMaxStreams(1))

		for _, tc := range []struct {
			name        string
			failOnWrite bool
			failOnFlush bool
		}{
			{name: "fallo al escribir", failOnWrite: true},
			{name: "fallo al hacer flush", failOnFlush: true},
		} {
			t.Run(tc.name, func(t *testing.T) {
				respObj, err := h.StreamPagos(context.Background(), api.StreamPagosRequestObject{})
				require.NoError(t, err)
				w := newFailingFlushWriter(tc.failOnWrite, tc.failOnFlush)
				require.NoError(t, respObj.VisitStreamPagosResponse(w))

				h.streamMu.Lock()
				active := h.activeStreams
				h.streamMu.Unlock()
				assert.Equal(t, 0, active)
			})
		}
	})
}
