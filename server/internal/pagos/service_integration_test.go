package pagos

import (
	"context"
	"crypto/sha512"
	"encoding/hex"
	"errors"
	"fmt"
	"os"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/ent"
	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/database"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/migrate"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

func setupCleanPagosDB(t *testing.T) (*ent.Client, func(context.Context) int) {
	t.Helper()

	dbURL := os.Getenv("DATABASE_URL")
	if dbURL == "" {
		t.Skip("DATABASE_URL no definida; omitiendo prueba de integración")
	}

	ctx := context.Background()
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
	t.Cleanup(func() {
		_ = db.Close()
	})

	_, err = db.ExecContext(ctx, `TRUNCATE TABLE pagos`)
	require.NoError(t, err)
	_, err = db.ExecContext(ctx, `UPDATE pagos_secuencia SET ultimo = 0 WHERE id = 1`)
	require.NoError(t, err)

	client := database.NewEntClient(pool)
	t.Cleanup(func() {
		_ = client.Close()
	})

	countPagos := func(c context.Context) int {
		var count int
		err := db.QueryRowContext(c, `SELECT count(*) FROM pagos`).Scan(&count)
		require.NoError(t, err)
		return count
	}

	return client, countPagos
}

func makePagoInput(seed string) RegistrarPagoInput {
	deviceID := "550e8400-e29b-41d4-a716-446655440000"
	notifKey := "0|com.bcp.innovacxion.yapeapp|" + seed
	postTime := int64(1732633500000)
	remitente := "Juan Perez"
	monto := "25.00"
	codigo := "482"
	return RegistrarPagoInput{
		Clave:      CalcularClave(deviceID, notifKey, postTime),
		DeviceID:   deviceID,
		NotifKey:   notifKey,
		PostTime:   postTime,
		PagadoEn:   time.Date(2026, 11, 26, 10, 5, 0, 0, time.FixedZone("PET", -5*3600)),
		Remitente:  &remitente,
		Monto:      &monto,
		Codigo:     &codigo,
		Esquema:    api.YAPEPAGOCONCODIGOV1,
		TextoCrudo: "Juan Perez te envió un pago por S/ 25.00. El cód. de seguridad es: 482",
	}
}

func TestService_ValidacionClaveSHA512(t *testing.T) {
	svc := NewService(nil)
	ctx := context.Background()

	t.Run("clave calculada coincide exactamente con SHA-512 UTF-8 de device_id|notif_key|post_time", func(t *testing.T) {
		deviceID := "550e8400-e29b-41d4-a716-446655440000"
		notifKey := "0|com.bcp.innovacxion.yapeapp|1001|José|ñandú|💰|10234"
		for _, postTime := range []int64{0, 1732633500000} {
			expectedBytes := sha512.Sum512([]byte(fmt.Sprintf("%s|%s|%d", deviceID, notifKey, postTime)))
			expectedHex := hex.EncodeToString(expectedBytes[:])
			got := CalcularClave(deviceID, notifKey, postTime)
			assert.Equal(t, expectedHex, got)
			assert.Len(t, got, 128)
			assert.Equal(t, strings.ToLower(got), got)
		}
	})

	t.Run("clave de otro notif_key rechazada", func(t *testing.T) {
		in := makePagoInput("clave-mismatch")
		in.Clave = CalcularClave(in.DeviceID, "otro-notif-key", in.PostTime)

		_, err := svc.RegistrarPago(ctx, in)
		require.ErrorIs(t, err, ErrClaveInvalida)
	})

	t.Run("clave en mayúsculas rechazada", func(t *testing.T) {
		in := makePagoInput("clave-uppercase")
		in.Clave = strings.ToUpper(in.Clave)

		_, err := svc.RegistrarPago(ctx, in)
		require.ErrorIs(t, err, ErrClaveInvalida)
	})

	t.Run("post_time=0 formateado sin ceros ni signo", func(t *testing.T) {
		in := makePagoInput("post-time-zero")
		in.PostTime = 0
		sumZero := sha512.Sum512([]byte(in.DeviceID + "|" + in.NotifKey + "|0"))
		assert.Equal(t, hex.EncodeToString(sumZero[:]), CalcularClave(in.DeviceID, in.NotifKey, 0))

		sumPadded := sha512.Sum512([]byte(in.DeviceID + "|" + in.NotifKey + "|00"))
		in.Clave = hex.EncodeToString(sumPadded[:])
		_, err := svc.RegistrarPago(ctx, in)
		require.ErrorIs(t, err, ErrClaveInvalida)
	})
}

func TestService_ValidacionMonto(t *testing.T) {
	svc := NewService(nil)
	ctx := context.Background()

	cases := []struct {
		name        string
		monto       string
		expectedErr error
	}{
		{
			name:        "monto cero rechazado",
			monto:       "0.00",
			expectedErr: ErrMontoInvalido,
		},
		{
			name:        "monto negativo rechazado",
			monto:       "-5.00",
			expectedErr: ErrMontoInvalido,
		},
		{
			name:        "monto con más de 2 decimales rechazado",
			monto:       "25.123",
			expectedErr: ErrMontoInvalido,
		},
		{
			name:        "monto que desborda NUMERIC(12,2) rechazado",
			monto:       "10000000000.00",
			expectedErr: ErrMontoExcedeMaximo,
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			in := makePagoInput("validacion-monto-" + tc.name)
			m := tc.monto
			in.Monto = &m
			_, err := svc.RegistrarPago(ctx, in)
			require.ErrorIs(t, err, tc.expectedErr)
		})
	}
}

func TestIntegracion_100InsercionesConcurrentesSinHuecos(t *testing.T) {
	client, countPagos := setupCleanPagosDB(t)
	svc := NewService(client)
	ctx := context.Background()

	const total = 100
	var writersWg sync.WaitGroup
	writersDone := make(chan struct{})
	writeErrs := make(chan error, total)

	start := make(chan struct{})
	for i := 0; i < total; i++ {
		writersWg.Add(1)
		go func(idx int) {
			defer writersWg.Done()
			<-start
			_, err := svc.RegistrarPago(ctx, makePagoInput(fmt.Sprintf("concurrent-100-%d", idx)))
			if err != nil {
				writeErrs <- err
			}
		}(i)
	}

	observed := make([]int64, 0, total)
	var readerErr error
	var readerWg sync.WaitGroup
	readerWg.Add(1)
	go func() {
		defer readerWg.Done()
		<-start
		var cursor int64
		expectedNextSeq := int64(1)
		for {
			draining := false
			select {
			case <-writersDone:
				draining = true
			default:
			}

			page, err := svc.ListarPagos(ctx, cursor, 10)
			if err != nil {
				readerErr = err
				return
			}
			for _, p := range page.Pagos {
				if p.Seq != expectedNextSeq {
					readerErr = fmt.Errorf("secuencia fuera de orden o con hueco: esperado %d, obtenido %d", expectedNextSeq, p.Seq)
					return
				}
				expectedNextSeq++
				observed = append(observed, p.Seq)
			}
			cursor = page.Siguiente
			if len(observed) >= total {
				return
			}
			if draining && !page.HayMas && len(page.Pagos) == 0 {
				return
			}
			if !draining && len(page.Pagos) == 0 {
				time.Sleep(2 * time.Millisecond)
			}
		}
	}()

	close(start)
	writersWg.Wait()
	close(writersDone)
	readerWg.Wait()
	close(writeErrs)

	for err := range writeErrs {
		require.NoError(t, err)
	}
	require.NoError(t, readerErr)

	require.Len(t, observed, total)
	for i := 0; i < total; i++ {
		assert.Equal(t, int64(i+1), observed[i], "se esperaba seq contiguo sin huecos ni saltos en posición %d", i)
	}
	assert.Equal(t, total, countPagos(ctx))
}

func TestIntegracion_20InsercionesConcurrentesMismaClave(t *testing.T) {
	client, countPagos := setupCleanPagosDB(t)
	svc := NewService(client)
	ctx := context.Background()

	const total = 20
	input := makePagoInput("misma-clave-20")

	var wg sync.WaitGroup
	start := make(chan struct{})
	var createdCount atomic.Int32
	var duplicateCount atomic.Int32
	seqs := make(chan int64, total)
	errs := make(chan error, total)

	for i := 0; i < total; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			<-start
			res, err := svc.RegistrarPago(ctx, input)
			if err != nil {
				errs <- err
				return
			}
			if res.Duplicado {
				duplicateCount.Add(1)
			} else {
				createdCount.Add(1)
			}
			seqs <- res.Seq
		}()
	}

	close(start)
	wg.Wait()
	close(errs)
	close(seqs)

	for err := range errs {
		require.NoError(t, err)
	}

	assert.Equal(t, int32(1), createdCount.Load())
	assert.Equal(t, int32(19), duplicateCount.Load())
	for seq := range seqs {
		assert.Equal(t, int64(1), seq)
	}
	assert.Equal(t, 1, countPagos(ctx))
}

func TestIntegracion_FalloMitadTransaccionSinHuecos(t *testing.T) {
	client, countPagos := setupCleanPagosDB(t)
	ctx := context.Background()

	svc := NewService(client)
	res1, err := svc.RegistrarPago(ctx, makePagoInput("fallo-tx-1"))
	require.NoError(t, err)
	assert.Equal(t, int64(1), res1.Seq)
	assert.False(t, res1.Duplicado)

	svcConFallo := NewService(client)
	svcConFallo.beforeCommitHook = func(context.Context) error {
		return errors.New("fallo forzado antes de commit")
	}

	_, err = svcConFallo.RegistrarPago(ctx, makePagoInput("fallo-tx-abortado"))
	require.Error(t, err)

	svcConPanic := NewService(client)
	svcConPanic.beforeCommitHook = func(context.Context) error {
		panic("panic forzado antes de commit")
	}
	assert.Panics(t, func() {
		_, _ = svcConPanic.RegistrarPago(ctx, makePagoInput("fallo-tx-panic"))
	})

	res2, err := svc.RegistrarPago(ctx, makePagoInput("fallo-tx-2"))
	require.NoError(t, err)
	assert.Equal(t, int64(2), res2.Seq, "el fallo antes de commit no debe dejar huecos en seq")
	assert.False(t, res2.Duplicado)
	assert.Equal(t, 2, countPagos(ctx))
}

func TestIntegracion_ViolacionUniqueIdempotencyKeyEnCarrera(t *testing.T) {
	client, countPagos := setupCleanPagosDB(t)
	ctx := context.Background()

	svc := NewService(client)
	input := makePagoInput("carrera-unique-1")

	res1, err := svc.RegistrarPago(ctx, input)
	require.NoError(t, err)
	assert.Equal(t, int64(1), res1.Seq)
	assert.False(t, res1.Duplicado)

	// Simula que el INSERT choca contra UNIQUE(idempotency_key) con otro codigo/esquema:
	// debe hacer rollback sin consumir seq, resolver como duplicado y no modificar la fila original.
	svcCarrera := NewService(client)
	svcCarrera.skipIdempotencyCheck = true
	dupDistinto := input
	otroCodigo := "999"
	dupDistinto.Codigo = &otroCodigo
	dupDistinto.Esquema = api.PAQUETESINESQUEMA
	dupDistinto.TextoCrudo = "Texto distinto en carrera"

	resDup, err := svcCarrera.RegistrarPago(ctx, dupDistinto)
	require.NoError(t, err)
	assert.Equal(t, int64(1), resDup.Seq)
	assert.True(t, resDup.Duplicado)

	pagina, err := svc.ListarPagos(ctx, 0, 10)
	require.NoError(t, err)
	require.Len(t, pagina.Pagos, 1)
	require.NotNil(t, pagina.Pagos[0].Codigo)
	assert.Equal(t, "482", *pagina.Pagos[0].Codigo)
	assert.Equal(t, api.YAPEPAGOCONCODIGOV1, pagina.Pagos[0].Esquema)
	assert.Equal(t, input.TextoCrudo, pagina.Pagos[0].TextoCrudo)

	res2, err := svc.RegistrarPago(ctx, makePagoInput("carrera-unique-2"))
	require.NoError(t, err)
	assert.Equal(t, int64(2), res2.Seq, "la violación UNIQUE de idempotency_key no debe dejar huecos en seq")
	assert.False(t, res2.Duplicado)
	assert.Equal(t, 2, countPagos(ctx))
}
