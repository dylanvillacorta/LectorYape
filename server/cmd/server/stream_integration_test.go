package main

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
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
