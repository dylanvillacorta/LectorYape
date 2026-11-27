package latidos

import (
	"context"
	"os"
	"testing"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/internal/shared/database"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/migrate"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

func TestService_ValidacionYDefaults(t *testing.T) {
	ctx := context.Background()

	svc := NewService(nil, nil, 0)
	assert.Equal(t, defaultUmbralEnLinea, svc.umbralEnLinea)

	err := svc.RegistrarLatido(ctx, RegistrarLatidoInput{
		DeviceID:   "550e8400-e29b-41d4-a716-446655440000",
		VersionApp: "0.1.0",
		Pendientes: -1,
	})
	assert.ErrorIs(t, err, ErrPendientesNegativo)

	err = svc.RegistrarLatido(ctx, RegistrarLatidoInput{
		DeviceID:   "550e8400-e29b-41d4-a716-446655440000",
		VersionApp: "0.1.0",
		Pendientes: 0,
	})
	assert.Error(t, err)

	_, err = svc.ObtenerEstado(ctx)
	assert.Error(t, err)
}

func TestIntegracion_LatidosYEstado(t *testing.T) {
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

	_, err = db.ExecContext(ctx, `TRUNCATE TABLE dispositivos, pagos`)
	require.NoError(t, err)
	_, err = db.ExecContext(ctx, `UPDATE pagos_secuencia SET ultimo = 0 WHERE id = 1`)
	require.NoError(t, err)

	entClient := database.NewEntClient(pool)
	t.Cleanup(func() {
		_ = entClient.Close()
	})

	baseTime := time.Date(2026, 11, 27, 15, 0, 0, 0, time.UTC)
	now := baseTime
	svc := NewService(entClient, db, 15*time.Minute).WithClock(func() time.Time {
		return now
	})

	const (
		devA = "11111111-1111-4111-8111-111111111111"
		devB = "22222222-2222-4222-8222-222222222222"
	)

	// Primer latido de devB en t = 0.
	require.NoError(t, svc.RegistrarLatido(ctx, RegistrarLatidoInput{
		DeviceID:              devB,
		VersionApp:            "0.1.0",
		Pendientes:            3,
		PermisoNotificaciones: false,
	}))

	// Justo antes del umbral (14m59s): devB sigue en línea.
	now = baseTime.Add(15*time.Minute - time.Second)
	estadoAntes, err := svc.ObtenerEstado(ctx)
	require.NoError(t, err)
	require.Len(t, estadoAntes.Dispositivos, 1)
	assert.True(t, estadoAntes.Dispositivos[0].EnLinea)

	// Avanzar 15m exactos: devB queda en el límite (now - ultimo == umbral -> fuera de línea).
	now = baseTime.Add(15 * time.Minute)
	estadoLimite, err := svc.ObtenerEstado(ctx)
	require.NoError(t, err)
	require.Len(t, estadoLimite.Dispositivos, 1)
	assert.False(t, estadoLimite.Dispositivos[0].EnLinea)

	require.NoError(t, svc.RegistrarLatido(ctx, RegistrarLatidoInput{
		DeviceID:              devA,
		VersionApp:            "0.1.0",
		Pendientes:            2,
		PermisoNotificaciones: true,
	}))

	// Upsert sobre devA con nuevos valores en t = 16m.
	now = baseTime.Add(16 * time.Minute)
	require.NoError(t, svc.RegistrarLatido(ctx, RegistrarLatidoInput{
		DeviceID:              devA,
		VersionApp:            "0.1.1",
		Pendientes:            0,
		PermisoNotificaciones: true,
	}))

	var rowCount int
	require.NoError(t, db.QueryRowContext(ctx, `SELECT count(*) FROM dispositivos`).Scan(&rowCount))
	assert.Equal(t, 2, rowCount)

	_, err = db.ExecContext(ctx, `UPDATE pagos_secuencia SET ultimo = 42 WHERE id = 1`)
	require.NoError(t, err)

	estado, err := svc.ObtenerEstado(ctx)
	require.NoError(t, err)

	assert.Equal(t, int64(42), estado.UltimoSeq)
	assert.Equal(t, int32(900), estado.UmbralEnLineaSegundos)
	require.Len(t, estado.Dispositivos, 2)

	// Orden determinista por device_id: devA antes que devB.
	assert.Equal(t, devA, estado.Dispositivos[0].DeviceId.String())
	assert.True(t, estado.Dispositivos[0].EnLinea)
	assert.Equal(t, "0.1.1", estado.Dispositivos[0].VersionApp)
	assert.Equal(t, int32(0), estado.Dispositivos[0].Pendientes)
	assert.True(t, estado.Dispositivos[0].PermisoNotificaciones)
	assert.True(t, estado.Dispositivos[0].UltimoLatidoEn.Equal(baseTime.Add(16*time.Minute)))

	assert.Equal(t, devB, estado.Dispositivos[1].DeviceId.String())
	assert.False(t, estado.Dispositivos[1].EnLinea)
	assert.Equal(t, "0.1.0", estado.Dispositivos[1].VersionApp)
	assert.Equal(t, int32(3), estado.Dispositivos[1].Pendientes)
	assert.False(t, estado.Dispositivos[1].PermisoNotificaciones)
}
