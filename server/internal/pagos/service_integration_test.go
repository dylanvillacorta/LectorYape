package pagos

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"os"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/ent"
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

func makeClave(seed string) string {
	sum := sha256.Sum256([]byte(seed))
	return hex.EncodeToString(sum[:])
}

func makePagoInput(seed string) RegistrarPagoInput {
	remitente := "Juan Perez"
	monto := "25.00"
	return RegistrarPagoInput{
		Clave:      makeClave(seed),
		DeviceID:   "550e8400-e29b-41d4-a716-446655440000",
		NotifKey:   "0|com.bcp.innovacxion.yapeapp|" + seed,
		PostTime:   1732633500000,
		PagadoEn:   time.Date(2026, 11, 26, 10, 5, 0, 0, time.FixedZone("PET", -5*3600)),
		Remitente:  &remitente,
		Monto:      &monto,
		TextoCrudo: "Yape! Juan Perez te envió un pago por S/ 25.00",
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
		for {
			page, err := svc.ListarPagos(ctx, cursor, 10)
			if err != nil {
				readerErr = err
				return
			}
			for _, p := range page.Pagos {
				observed = append(observed, p.Seq)
			}
			cursor = page.Siguiente
			if len(observed) >= total {
				return
			}
			select {
			case <-writersDone:
				if !page.HayMas && len(page.Pagos) == 0 {
					return
				}
			default:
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

	res2, err := svc.RegistrarPago(ctx, makePagoInput("fallo-tx-2"))
	require.NoError(t, err)
	assert.Equal(t, int64(2), res2.Seq, "el fallo antes de commit no debe dejar huecos en seq")
	assert.False(t, res2.Duplicado)
	assert.Equal(t, 2, countPagos(ctx))
}
