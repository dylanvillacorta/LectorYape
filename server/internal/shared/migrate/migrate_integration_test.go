package migrate_test

import (
	"context"
	"database/sql"
	"fmt"
	"os"
	"testing"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/internal/shared/database"
	"github.com/dylanvillacorta/lectoryape/server/migrations"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/pressly/goose/v3"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

func TestMigracionAgregarCodigoEsquema_UpConFilasPreviasYDownLimpio_Integration(t *testing.T) {
	dbURL := os.Getenv("DATABASE_URL")
	if dbURL == "" {
		t.Skip("DATABASE_URL no definida; omitiendo prueba de integración")
	}

	ctx := context.Background()
	adminPool, err := database.NewPool(ctx, dbURL)
	require.NoError(t, err)
	defer adminPool.Close()

	schemaName := fmt.Sprintf("qa_migrate_%d", time.Now().UnixNano())
	_, err = adminPool.Exec(ctx, fmt.Sprintf(`CREATE SCHEMA "%s"`, schemaName))
	require.NoError(t, err)
	t.Cleanup(func() {
		_, _ = adminPool.Exec(context.Background(), fmt.Sprintf(`DROP SCHEMA IF EXISTS "%s" CASCADE`, schemaName))
	})

	cfg, err := pgxpool.ParseConfig(dbURL)
	require.NoError(t, err)
	if cfg.ConnConfig.RuntimeParams == nil {
		cfg.ConnConfig.RuntimeParams = make(map[string]string)
	}
	cfg.ConnConfig.RuntimeParams["search_path"] = schemaName

	isolatedPool, err := pgxpool.NewWithConfig(ctx, cfg)
	require.NoError(t, err)
	defer isolatedPool.Close()

	db := database.OpenSQLDB(isolatedPool)
	defer db.Close()

	provider, err := goose.NewProvider(goose.DialectPostgres, db, migrations.FS)
	require.NoError(t, err)

	// 1. Aplicar migraciones previas a B21 (hasta 20261127161748).
	_, err = provider.UpTo(ctx, 20261127161748)
	require.NoError(t, err)

	// Verificar que la restricción CHECK (id = 1) de pagos_secuencia está activa desde la migración inicial.
	_, err = db.ExecContext(ctx, `INSERT INTO pagos_secuencia (id, ultimo) VALUES (2, 0)`)
	require.Error(t, err, "pagos_secuencia debe mantener el CHECK (id = 1)")

	// Insertar filas previas sin las columnas codigo ni esquema.
	_, err = db.ExecContext(ctx, `
		INSERT INTO pagos (seq, idempotency_key, device_id, notif_key, post_time, remitente, monto, pagado_en, texto_crudo)
		VALUES
			(1, $1, '550e8400-e29b-41d4-a716-446655440000', 'notif-vieja-1', 1732633500000, 'Juan Perez', 25.00, '2026-11-26T10:05:00-05:00', 'Texto previo 1'),
			(2, $2, '550e8400-e29b-41d4-a716-446655440000', 'notif-vieja-2', 1732633600000, NULL, NULL, '2026-11-26T10:06:00-05:00', 'Texto previo 2')
	`,
		"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
		"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
	)
	require.NoError(t, err)

	// 2. Subir a la migración de B21 (20261204051054_agregar_codigo_esquema_pagos.sql).
	_, err = provider.Up(ctx)
	require.NoError(t, err)

	// Las filas existentes deben quedar con codigo = NULL y esquema = 'PAQUETE_SIN_ESQUEMA'.
	rows, err := db.QueryContext(ctx, `SELECT seq, codigo, esquema FROM pagos ORDER BY seq ASC`)
	require.NoError(t, err)
	defer rows.Close()

	type rowState struct {
		seq     int64
		codigo  sql.NullString
		esquema string
	}
	var got []rowState
	for rows.Next() {
		var r rowState
		require.NoError(t, rows.Scan(&r.seq, &r.codigo, &r.esquema))
		got = append(got, r)
	}
	require.NoError(t, rows.Err())
	require.Len(t, got, 2)
	for _, r := range got {
		assert.False(t, r.codigo.Valid, "fila previa seq=%d debe tener codigo NULL", r.seq)
		assert.Equal(t, "PAQUETE_SIN_ESQUEMA", r.esquema, "fila previa seq=%d debe recibir esquema PAQUETE_SIN_ESQUEMA", r.seq)
	}

	// 3. Down revierte limpio la migración nueva sin perder las filas previas.
	_, err = provider.DownTo(ctx, 20261127161748)
	require.NoError(t, err)

	var colCount int
	err = db.QueryRowContext(ctx, `
		SELECT count(*)
		FROM information_schema.columns
		WHERE table_schema = $1 AND table_name = 'pagos' AND column_name IN ('codigo', 'esquema')
	`, schemaName).Scan(&colCount)
	require.NoError(t, err)
	assert.Equal(t, 0, colCount, "el Down debe eliminar las columnas codigo y esquema")

	var rowCount int
	err = db.QueryRowContext(ctx, `SELECT count(*) FROM pagos`).Scan(&rowCount)
	require.NoError(t, err)
	assert.Equal(t, 2, rowCount, "las filas previas deben conservarse tras el Down")

	// 4. Reaplicar Up vuelve a funcionar limpio sobre las filas existentes.
	_, err = provider.Up(ctx)
	require.NoError(t, err)

	var sinEsquemaCount int
	err = db.QueryRowContext(ctx, `SELECT count(*) FROM pagos WHERE codigo IS NULL AND esquema = 'PAQUETE_SIN_ESQUEMA'`).Scan(&sinEsquemaCount)
	require.NoError(t, err)
	assert.Equal(t, 2, sinEsquemaCount)
}
