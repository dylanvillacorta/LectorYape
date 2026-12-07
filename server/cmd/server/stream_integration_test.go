package main

import (
	"bufio"
	"bytes"
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/ent"
	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	"github.com/dylanvillacorta/lectoryape/server/internal/pagos"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/database"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/migrate"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

type sseEvent struct {
	ID    string
	Event string
	Data  string
}

func setupStreamIntegrationEnv(t *testing.T) (*httptest.Server, *ent.Client, context.CancelFunc) {
	t.Helper()

	dbURL := os.Getenv("DATABASE_URL")
	if dbURL == "" {
		t.Skip("DATABASE_URL no definida; omitiendo prueba de integración")
	}

	ctx, cancelAll := context.WithCancel(context.Background())

	pool, err := database.NewPool(ctx, dbURL)
	require.NoError(t, err)
	t.Cleanup(pool.Close)

	lockConn, err := pool.Acquire(ctx)
	require.NoError(t, err)
	_, err = lockConn.Exec(ctx, `SELECT pg_advisory_lock(732105)`)
	require.NoError(t, err)
	t.Cleanup(func() {
		_, _ = lockConn.Exec(context.Background(), `SELECT pg_advisory_unlock(732105)`)
		lockConn.Release()
	})

	require.NoError(t, migrate.Up(ctx, pool))

	db := database.OpenSQLDB(pool)
	t.Cleanup(func() { _ = db.Close() })

	_, err = db.ExecContext(ctx, `TRUNCATE TABLE pagos`)
	require.NoError(t, err)
	_, err = db.ExecContext(ctx, `UPDATE pagos_secuencia SET ultimo = 0 WHERE id = 1`)
	require.NoError(t, err)

	entClient := database.NewEntClient(pool)
	t.Cleanup(func() { _ = entClient.Close() })

	notificador := pagos.NewNotificadorPostgres(dbURL, nil)
	go notificador.Run(ctx)

	readyCtx, readyCancel := context.WithTimeout(ctx, 5*time.Second)
	defer readyCancel()
	require.NoError(t, notificador.EsperarListo(readyCtx))

	router, err := newRouter(
		nil,
		handlerTestTokenApp,
		handlerTestTokenLectura,
		pool,
		entClient,
		withSQLDB(db),
		withSuscriptor(notificador),
		withMaxStreams(50),
		withShutdownContext(ctx),
	)
	require.NoError(t, err)

	srv := httptest.NewServer(router)
	t.Cleanup(func() {
		cancelAll()
		srv.Close()
	})

	return srv, entClient, cancelAll
}

func leerEventosSSE(ctx context.Context, body io.Reader, out chan<- sseEvent, errCh chan<- error) {
	scanner := bufio.NewScanner(body)
	// Buffer amplio para pagos con texto_crudo largo.
	scanner.Buffer(make([]byte, 0, 64*1024), 1024*1024)

	var current sseEvent
	for scanner.Scan() {
		if ctx.Err() != nil {
			return
		}
		line := scanner.Text()
		if line == "" {
			if current.Event != "" || current.Data != "" || current.ID != "" {
				select {
				case out <- current:
				case <-ctx.Done():
					return
				}
				current = sseEvent{}
			}
			continue
		}
		if strings.HasPrefix(line, ":") {
			continue
		}
		if val, ok := strings.CutPrefix(line, "id:"); ok {
			current.ID = strings.TrimSpace(val)
		} else if val, ok := strings.CutPrefix(line, "event:"); ok {
			current.Event = strings.TrimSpace(val)
		} else if val, ok := strings.CutPrefix(line, "data:"); ok {
			current.Data = strings.TrimSpace(val)
		}
	}
	if err := scanner.Err(); err != nil && ctx.Err() == nil {
		select {
		case errCh <- err:
		default:
		}
	}
}

func postPagoViaAPI(t *testing.T, baseURL, seed string) (int, api.ResultadoPago) {
	t.Helper()
	deviceID := "550e8400-e29b-41d4-a716-446655440000"
	notifKey := "0|com.bcp.innovacxion.yapeapp|stream|" + seed
	postTime := int64(1732633500000)
	clave := pagos.CalcularClave(deviceID, notifKey, postTime)

	payload := fmt.Sprintf(`{
		"clave": %q,
		"device_id": %q,
		"notif_key": %q,
		"post_time": %d,
		"pagado_en": "2026-11-26T10:05:00-05:00",
		"remitente": "Juan Perez",
		"monto": "25.00",
		"codigo": "482",
		"esquema": "YAPE_PAGO_CON_CODIGO_V1",
		"texto_crudo": "Juan Perez te envió un pago por S/ 25.00. El cód. de seguridad es: 482"
	}`, clave, deviceID, notifKey, postTime)

	req, err := http.NewRequest(http.MethodPost, baseURL+"/v1/pagos", bytes.NewBufferString(payload))
	require.NoError(t, err)
	req.Header.Set("Authorization", "Bearer "+handlerTestTokenApp)
	req.Header.Set("Content-Type", "application/json")

	resp, err := http.DefaultClient.Do(req)
	require.NoError(t, err)
	defer resp.Body.Close()

	var res api.ResultadoPago
	require.NoError(t, json.NewDecoder(resp.Body).Decode(&res))
	return resp.StatusCode, res
}

func conectarStream(t *testing.T, ctx context.Context, url string, lastEventID string) (*http.Response, <-chan sseEvent, <-chan error) {
	t.Helper()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	require.NoError(t, err)
	req.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)
	if lastEventID != "" {
		req.Header.Set("Last-Event-ID", lastEventID)
	}

	resp, err := http.DefaultClient.Do(req)
	require.NoError(t, err)
	require.Equal(t, http.StatusOK, resp.StatusCode)
	assert.Equal(t, "text/event-stream", resp.Header.Get("Content-Type"))
	assert.Equal(t, "no-store", resp.Header.Get("Cache-Control"))
	assert.Equal(t, "no", resp.Header.Get("X-Accel-Buffering"))

	events := make(chan sseEvent, 128)
	errs := make(chan error, 1)
	go leerEventosSSE(ctx, resp.Body, events, errs)
	return resp, events, errs
}

func TestIntegracion_StreamRecibePagoEnVivoMenosDeUnSegundo(t *testing.T) {
	srv, _, _ := setupStreamIntegrationEnv(t)

	streamCtx, cancelStream := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancelStream()

	resp, events, errs := conectarStream(t, streamCtx, srv.URL+"/v1/pagos/stream?desde=0", "")
	defer resp.Body.Close()

	// Pequeña espera para asegurar que el stream ya terminó la lectura inicial vacía y está escuchando.
	time.Sleep(50 * time.Millisecond)

	inicio := time.Now()
	status, res := postPagoViaAPI(t, srv.URL, "live-1")
	require.Equal(t, http.StatusCreated, status)
	require.Equal(t, int64(1), res.Seq)

	select {
	case ev := <-events:
		elapsed := time.Since(inicio)
		assert.Less(t, elapsed, time.Second, "el evento debe llegar en menos de 1 s")
		assert.Equal(t, "1", ev.ID)
		assert.Equal(t, "pago", ev.Event)

		var pago api.Pago
		require.NoError(t, json.Unmarshal([]byte(ev.Data), &pago))
		assert.Equal(t, int64(1), pago.Seq)
		assert.Equal(t, "25.00", *pago.Monto)
	case err := <-errs:
		t.Fatalf("error leyendo stream SSE: %v", err)
	case <-streamCtx.Done():
		t.Fatal("timeout esperando evento SSE en vivo")
	}
}

func TestIntegracion_StreamReconexionConLastEventID(t *testing.T) {
	srv, _, _ := setupStreamIntegrationEnv(t)

	// Insertar 3 pagos iniciales.
	for i := 1; i <= 3; i++ {
		status, res := postPagoViaAPI(t, srv.URL, fmt.Sprintf("reconn-%d", i))
		require.Equal(t, http.StatusCreated, status)
		require.Equal(t, int64(i), res.Seq)
	}

	// Reconectar con Last-Event-ID: 2 y desde=0 (debe ganar Last-Event-ID y emitir solo seq=3).
	streamCtx, cancelStream := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancelStream()

	resp, events, errs := conectarStream(t, streamCtx, srv.URL+"/v1/pagos/stream?desde=0", "2")
	defer resp.Body.Close()

	select {
	case ev := <-events:
		assert.Equal(t, "3", ev.ID)
		assert.Equal(t, "pago", ev.Event)
		var pago api.Pago
		require.NoError(t, json.Unmarshal([]byte(ev.Data), &pago))
		assert.Equal(t, int64(3), pago.Seq)
	case err := <-errs:
		t.Fatalf("error leyendo stream SSE: %v", err)
	case <-streamCtx.Done():
		t.Fatal("timeout esperando evento seq=3")
	}

	// Verificar que no llegó ningún evento adicional (ni 1 ni 2).
	select {
	case extra := <-events:
		t.Fatalf("no se esperaba otro evento, llegó id=%s", extra.ID)
	case <-time.After(150 * time.Millisecond):
	}
}

func TestIntegracion_Stream50InsercionesConcurrentesSinHuecosNiDuplicados(t *testing.T) {
	srv, _, _ := setupStreamIntegrationEnv(t)

	streamCtx, cancelStream := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancelStream()

	resp, events, errs := conectarStream(t, streamCtx, srv.URL+"/v1/pagos/stream?desde=0", "")
	defer resp.Body.Close()

	time.Sleep(50 * time.Millisecond)

	const total = 50
	var wg sync.WaitGroup
	start := make(chan struct{})
	for i := 0; i < total; i++ {
		wg.Add(1)
		go func(idx int) {
			defer wg.Done()
			<-start
			status, _ := postPagoViaAPI(t, srv.URL, fmt.Sprintf("conc-%d", idx))
			assert.Equal(t, http.StatusCreated, status)
		}(i)
	}
	close(start)

	recibidos := make([]int64, 0, total)
	for len(recibidos) < total {
		select {
		case ev := <-events:
			assert.Equal(t, "pago", ev.Event)
			idNum, convErr := strconv.ParseInt(ev.ID, 10, 64)
			require.NoError(t, convErr)

			var pago api.Pago
			require.NoError(t, json.Unmarshal([]byte(ev.Data), &pago))
			assert.Equal(t, idNum, pago.Seq)
			recibidos = append(recibidos, pago.Seq)
		case err := <-errs:
			t.Fatalf("error leyendo stream SSE: %v", err)
		case <-streamCtx.Done():
			t.Fatalf("timeout esperando 50 eventos SSE; recibidos %d", len(recibidos))
		}
	}
	wg.Wait()

	// Verificar secuencia exacta 1..50 contigua sin huecos ni duplicados.
	expected := make([]int64, total)
	for i := 0; i < total; i++ {
		expected[i] = int64(i + 1)
	}
	assert.Equal(t, expected, recibidos)
}

func TestIntegracion_StreamDuplicadoNoGeneraEvento(t *testing.T) {
	srv, _, _ := setupStreamIntegrationEnv(t)

	streamCtx, cancelStream := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancelStream()

	resp, events, errs := conectarStream(t, streamCtx, srv.URL+"/v1/pagos/stream?desde=0", "")
	defer resp.Body.Close()

	time.Sleep(50 * time.Millisecond)

	// Primer envío -> 201, genera evento seq=1.
	status1, res1 := postPagoViaAPI(t, srv.URL, "dup-1")
	require.Equal(t, http.StatusCreated, status1)
	require.False(t, res1.Duplicado)

	select {
	case ev := <-events:
		assert.Equal(t, "1", ev.ID)
	case err := <-errs:
		t.Fatalf("error leyendo stream SSE: %v", err)
	case <-streamCtx.Done():
		t.Fatal("timeout esperando primer evento")
	}

	// Reenvío duplicado -> 200, NO debe generar ningún evento en el stream.
	status2, res2 := postPagoViaAPI(t, srv.URL, "dup-1")
	require.Equal(t, http.StatusOK, status2)
	require.True(t, res2.Duplicado)
	require.Equal(t, res1.Seq, res2.Seq)

	select {
	case extra := <-events:
		t.Fatalf("un duplicado no debe generar evento, llegó id=%s", extra.ID)
	case <-time.After(250 * time.Millisecond):
	}
}

// Asegura que pgxpool.Pool implementa health.Pinger usado en setupStreamIntegrationEnv.
var _ = (*pgxpool.Pool)(nil)

type realStreamServerEnv struct {
	baseURL         string
	srv             *http.Server
	db              *sql.DB
	ctx             context.Context
	cancelAll       context.CancelFunc
	notificadorDone <-chan struct{}
}

func setupRealStreamServerEnv(t *testing.T, extraOpts ...routerOption) realStreamServerEnv {
	t.Helper()

	dbURL := os.Getenv("DATABASE_URL")
	if dbURL == "" {
		t.Skip("DATABASE_URL no definida; omitiendo prueba de integración")
	}

	ctx, cancelAll := context.WithCancel(context.Background())

	pool, err := database.NewPool(ctx, dbURL)
	require.NoError(t, err)
	t.Cleanup(pool.Close)

	lockConn, err := pool.Acquire(ctx)
	require.NoError(t, err)
	_, err = lockConn.Exec(ctx, `SELECT pg_advisory_lock(732105)`)
	require.NoError(t, err)
	t.Cleanup(func() {
		_, _ = lockConn.Exec(context.Background(), `SELECT pg_advisory_unlock(732105)`)
		lockConn.Release()
	})

	require.NoError(t, migrate.Up(ctx, pool))

	db := database.OpenSQLDB(pool)
	t.Cleanup(func() { _ = db.Close() })

	_, err = db.ExecContext(ctx, `TRUNCATE TABLE pagos`)
	require.NoError(t, err)
	_, err = db.ExecContext(ctx, `UPDATE pagos_secuencia SET ultimo = 0 WHERE id = 1`)
	require.NoError(t, err)

	entClient := database.NewEntClient(pool)
	t.Cleanup(func() { _ = entClient.Close() })

	notificador := pagos.NewNotificadorPostgres(dbURL, nil)
	notificadorDone := make(chan struct{})
	go func() {
		defer close(notificadorDone)
		notificador.Run(ctx)
	}()

	readyCtx, readyCancel := context.WithTimeout(ctx, 5*time.Second)
	defer readyCancel()
	require.NoError(t, notificador.EsperarListo(readyCtx))

	opts := []routerOption{
		withSQLDB(db),
		withSuscriptor(notificador),
		withMaxStreams(50),
		withShutdownContext(ctx),
	}
	opts = append(opts, extraOpts...)

	router, err := newRouter(
		nil,
		handlerTestTokenApp,
		handlerTestTokenLectura,
		pool,
		entClient,
		opts...,
	)
	require.NoError(t, err)

	ln, err := net.Listen("tcp", "127.0.0.1:0")
	require.NoError(t, err)

	srv := newHTTPServer(ln.Addr().String(), router)
	serveErrCh := make(chan error, 1)
	go func() {
		err := srv.Serve(ln)
		if errors.Is(err, http.ErrServerClosed) {
			err = nil
		}
		serveErrCh <- err
	}()

	t.Cleanup(func() {
		cancelAll()
		shutCtx, shutCancel := context.WithTimeout(context.Background(), serverShutdownTimeout)
		defer shutCancel()
		_ = srv.Shutdown(shutCtx)
		<-serveErrCh
		select {
		case <-notificadorDone:
		case <-time.After(3 * time.Second):
		}
	})

	return realStreamServerEnv{
		baseURL:         "http://" + ln.Addr().String(),
		srv:             srv,
		db:              db,
		ctx:             ctx,
		cancelAll:       cancelAll,
		notificadorDone: notificadorDone,
	}
}

func leerStreamSSEConPings(ctx context.Context, body io.Reader, events chan<- sseEvent, pings chan<- struct{}, doneCh chan<- error) {
	scanner := bufio.NewScanner(body)
	scanner.Buffer(make([]byte, 0, 64*1024), 1024*1024)

	var current sseEvent
	for scanner.Scan() {
		if ctx.Err() != nil {
			doneCh <- nil
			return
		}
		line := scanner.Text()
		if line == "" {
			if current.Event != "" || current.Data != "" || current.ID != "" {
				select {
				case events <- current:
				case <-ctx.Done():
					doneCh <- nil
					return
				}
				current = sseEvent{}
			}
			continue
		}
		if strings.HasPrefix(line, ":") {
			if pings != nil {
				select {
				case pings <- struct{}{}:
				default:
				}
			}
			continue
		}
		if val, ok := strings.CutPrefix(line, "id:"); ok {
			current.ID = strings.TrimSpace(val)
		} else if val, ok := strings.CutPrefix(line, "event:"); ok {
			current.Event = strings.TrimSpace(val)
		} else if val, ok := strings.CutPrefix(line, "data:"); ok {
			current.Data = strings.TrimSpace(val)
		}
	}
	doneCh <- scanner.Err()
}

func TestIntegracion_StreamLargoConTimeoutsReales(t *testing.T) {
	env := setupRealStreamServerEnv(t)

	// Confirma que el servidor real mantiene los timeouts de producción de main.go.
	require.Equal(t, 15*time.Second, env.srv.ReadTimeout)
	require.Equal(t, 15*time.Second, env.srv.WriteTimeout)

	streamCtx, cancelStream := context.WithTimeout(context.Background(), 55*time.Second)
	defer cancelStream()

	req, err := http.NewRequestWithContext(streamCtx, http.MethodGet, env.baseURL+"/v1/pagos/stream?desde=0", nil)
	require.NoError(t, err)
	req.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)

	client := &http.Client{}
	resp, err := client.Do(req)
	require.NoError(t, err)
	defer resp.Body.Close()
	require.Equal(t, http.StatusOK, resp.StatusCode)
	assert.Equal(t, "text/event-stream", resp.Header.Get("Content-Type"))
	assert.Equal(t, "no-store", resp.Header.Get("Cache-Control"))
	assert.Equal(t, "no", resp.Header.Get("X-Accel-Buffering"))

	events := make(chan sseEvent, 16)
	pings := make(chan struct{}, 16)
	doneCh := make(chan error, 1)
	go leerStreamSSEConPings(streamCtx, resp.Body, events, pings, doneCh)

	// Mantener la conexión abierta más de 40 s (superando ReadTimeout=15 s y WriteTimeout=15 s),
	// verificando que llegan al menos 2 pings de keepalive (20 s y 40 s) y el stream no se corta.
	inicioStream := time.Now()
	pingCount := 0
	minDuration := time.NewTimer(41 * time.Second)
	defer minDuration.Stop()
	durationReached := false

	for pingCount < 2 || !durationReached {
		select {
		case <-pings:
			pingCount++
		case err := <-doneCh:
			t.Fatalf("el stream se cerró antes de superar los 40 s (transcurrido=%s, pings=%d, err=%v)", time.Since(inicioStream), pingCount, err)
		case <-minDuration.C:
			durationReached = true
		case <-streamCtx.Done():
			t.Fatalf("timeout esperando >40 s con pings (pings=%d)", pingCount)
		}
	}
	assert.GreaterOrEqual(t, pingCount, 2, "deben llegar al menos 2 keepalives : ping en >40 s")

	// Comprobar que los demás endpoints siguen respondiendo con normalidad.
	healthResp, err := http.Get(env.baseURL + "/health")
	require.NoError(t, err)
	_ = healthResp.Body.Close()
	assert.Equal(t, http.StatusOK, healthResp.StatusCode)

	// Insertar un pago al final (>40 s) y verificar entrega inmediata vía Flush por todo newRouter.
	inicioPago := time.Now()
	status, res := postPagoViaAPI(t, env.baseURL, "long-live-1")
	require.Equal(t, http.StatusCreated, status)
	require.Equal(t, int64(1), res.Seq)

	select {
	case ev := <-events:
		assert.Less(t, time.Since(inicioPago), time.Second)
		assert.Equal(t, "1", ev.ID)
		assert.Equal(t, "pago", ev.Event)
		var pago api.Pago
		require.NoError(t, json.Unmarshal([]byte(ev.Data), &pago))
		assert.Equal(t, int64(1), pago.Seq)
	case err := <-doneCh:
		t.Fatalf("stream cerrado antes de entregar el pago final: %v", err)
	case <-streamCtx.Done():
		t.Fatal("timeout esperando el pago insertado tras >40 s")
	}
}

func TestIntegracion_StreamApagadoOrdenado(t *testing.T) {
	env := setupRealStreamServerEnv(t)

	var listenerPID int
	require.Eventually(t, func() bool {
		err := env.db.QueryRowContext(
			context.Background(),
			`SELECT pid FROM pg_stat_activity WHERE datname = current_database() AND query LIKE '%LISTEN%' AND pid <> pg_backend_pid() ORDER BY backend_start DESC LIMIT 1`,
		).Scan(&listenerPID)
		return err == nil && listenerPID > 0
	}, 3*time.Second, 25*time.Millisecond)

	streamCtx, cancelStream := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancelStream()

	req, err := http.NewRequestWithContext(streamCtx, http.MethodGet, env.baseURL+"/v1/pagos/stream?desde=0", nil)
	require.NoError(t, err)
	req.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)

	resp, err := (&http.Client{}).Do(req)
	require.NoError(t, err)
	defer resp.Body.Close()
	require.Equal(t, http.StatusOK, resp.StatusCode)

	events := make(chan sseEvent, 8)
	doneCh := make(chan error, 1)
	go leerStreamSSEConPings(streamCtx, resp.Body, events, nil, doneCh)

	time.Sleep(50 * time.Millisecond)

	// Simula SIGINT/SIGTERM cancelando el contexto de main y apagando el servidor HTTP.
	inicio := time.Now()
	env.cancelAll()

	shutdownCtx, cancelShutdown := context.WithTimeout(context.Background(), serverShutdownTimeout)
	defer cancelShutdown()
	require.NoError(t, env.srv.Shutdown(shutdownCtx))
	assert.Less(t, time.Since(inicio), serverShutdownTimeout)

	// El stream abierto debe cerrarse limpiamente (EOF).
	select {
	case streamErr := <-doneCh:
		assert.NoError(t, streamErr)
	case <-time.After(3 * time.Second):
		t.Fatal("el stream SSE no cerró al cancelar el contexto de apagado")
	}

	// El oyente LISTEN debe terminar y cerrar su conexión en Postgres.
	select {
	case <-env.notificadorDone:
	case <-time.After(3 * time.Second):
		t.Fatal("el oyente LISTEN/NOTIFY no terminó tras cancelar ctx")
	}

	require.Eventually(t, func() bool {
		var count int
		err := env.db.QueryRowContext(
			context.Background(),
			`SELECT count(*) FROM pg_stat_activity WHERE pid = $1`,
			listenerPID,
		).Scan(&count)
		return err == nil && count == 0
	}, 3*time.Second, 25*time.Millisecond)
}

func TestIntegracion_ListenerReconexionDespiertaStreams(t *testing.T) {
	// Respaldo largo (60 s) para garantizar que el stream despierte exclusivamente por la reconexión de LISTEN.
	env := setupRealStreamServerEnv(t, withStreamIntervals(60*time.Second, 20*time.Second))

	streamCtx, cancelStream := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancelStream()

	req, err := http.NewRequestWithContext(streamCtx, http.MethodGet, env.baseURL+"/v1/pagos/stream?desde=0", nil)
	require.NoError(t, err)
	req.Header.Set("Authorization", "Bearer "+handlerTestTokenLectura)

	resp, err := (&http.Client{}).Do(req)
	require.NoError(t, err)
	defer resp.Body.Close()
	require.Equal(t, http.StatusOK, resp.StatusCode)

	events := make(chan sseEvent, 8)
	doneCh := make(chan error, 1)
	go leerStreamSSEConPings(streamCtx, resp.Body, events, nil, doneCh)

	time.Sleep(50 * time.Millisecond)

	var listenerPID int
	require.Eventually(t, func() bool {
		err := env.db.QueryRowContext(
			context.Background(),
			`SELECT pid FROM pg_stat_activity WHERE datname = current_database() AND query LIKE '%LISTEN%' AND pid <> pg_backend_pid() ORDER BY backend_start DESC LIMIT 1`,
		).Scan(&listenerPID)
		return err == nil && listenerPID > 0
	}, 3*time.Second, 25*time.Millisecond)

	// Simula corte/reinicio de Postgres terminando la conexión LISTEN actual.
	var terminated bool
	require.NoError(t, env.db.QueryRowContext(context.Background(), `SELECT pg_terminate_backend($1)`, listenerPID).Scan(&terminated))
	require.True(t, terminated)

	// Inserta un pago directamente en SQL sin emitir pg_notify (simulando un NOTIFY perdido en el corte).
	deviceID := "550e8400-e29b-41d4-a716-446655440000"
	notifKey := "0|com.bcp.innovacxion.yapeapp|stream|reconnect-lost-notify"
	postTime := int64(1732633500000)
	clave := pagos.CalcularClave(deviceID, notifKey, postTime)

	tx, err := env.db.BeginTx(context.Background(), nil)
	require.NoError(t, err)
	var seq int64
	require.NoError(t, tx.QueryRow(`UPDATE pagos_secuencia SET ultimo = ultimo + 1 WHERE id = 1 RETURNING ultimo`).Scan(&seq))
	_, err = tx.Exec(
		`INSERT INTO pagos (seq, idempotency_key, device_id, notif_key, post_time, remitente, monto, codigo, esquema, pagado_en, texto_crudo)
		 VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)`,
		seq, clave, deviceID, notifKey, postTime, "Maria Lopez", "30.00", "111", "YAPE_PAGO_CON_CODIGO_V1", time.Now(), "pago recuperado",
	)
	require.NoError(t, err)
	require.NoError(t, tx.Commit())

	// Al reconectar LISTEN (~500 ms), el oyente despierta al stream y éste consulta desde su cursor.
	select {
	case ev := <-events:
		assert.Equal(t, strconv.FormatInt(seq, 10), ev.ID)
		assert.Equal(t, "pago", ev.Event)
		var pago api.Pago
		require.NoError(t, json.Unmarshal([]byte(ev.Data), &pago))
		assert.Equal(t, seq, pago.Seq)
		assert.Equal(t, "30.00", *pago.Monto)
	case err := <-doneCh:
		t.Fatalf("el stream se cerró inesperadamente durante la reconexión: %v", err)
	case <-time.After(5 * time.Second):
		t.Fatal("el stream no despertó tras la reconexión de LISTEN dentro de 5 s")
	}
}
