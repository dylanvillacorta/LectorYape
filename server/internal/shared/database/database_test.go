package database_test

import (
	"context"
	"database/sql"
	"errors"
	"os"
	"testing"

	"github.com/dylanvillacorta/lectoryape/server/internal/shared/database"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/migrate"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

func TestWithTx_Integration(t *testing.T) {
	dbURL := os.Getenv("DATABASE_URL")
	if dbURL == "" {
		t.Skip("DATABASE_URL no definida; omitiendo prueba de integración")
	}

	ctx := context.Background()
	pool, err := database.NewPool(ctx, dbURL)
	require.NoError(t, err)
	defer pool.Close()

	require.NoError(t, migrate.Up(ctx, pool))

	db := database.OpenSQLDB(pool)
	defer db.Close()

	_, err = db.ExecContext(ctx, `CREATE TABLE IF NOT EXISTS test_withtx_tmp (id INTEGER PRIMARY KEY)`)
	require.NoError(t, err)
	t.Cleanup(func() {
		_, _ = db.ExecContext(context.Background(), `DROP TABLE IF EXISTS test_withtx_tmp`)
	})

	_, err = db.ExecContext(ctx, `TRUNCATE TABLE test_withtx_tmp`)
	require.NoError(t, err)

	countRows := func(id int) int {
		var count int
		err := db.QueryRowContext(ctx, `SELECT count(*) FROM test_withtx_tmp WHERE id = $1`, id).Scan(&count)
		require.NoError(t, err)
		return count
	}

	t.Run("commit exitoso", func(t *testing.T) {
		err := database.WithTx(ctx, db, func(tx *sql.Tx) error {
			_, execErr := tx.ExecContext(ctx, `INSERT INTO test_withtx_tmp (id) VALUES (1)`)
			return execErr
		})
		require.NoError(t, err)
		assert.Equal(t, 1, countRows(1))
	})

	t.Run("rollback ante error", func(t *testing.T) {
		sentinel := errors.New("fallo controlado")
		err := database.WithTx(ctx, db, func(tx *sql.Tx) error {
			if _, execErr := tx.ExecContext(ctx, `INSERT INTO test_withtx_tmp (id) VALUES (2)`); execErr != nil {
				return execErr
			}
			return sentinel
		})
		require.ErrorIs(t, err, sentinel)
		assert.Equal(t, 0, countRows(2))
	})

	t.Run("rollback ante panic y repropagación", func(t *testing.T) {
		assert.Panics(t, func() {
			_ = database.WithTx(ctx, db, func(tx *sql.Tx) error {
				_, _ = tx.ExecContext(ctx, `INSERT INTO test_withtx_tmp (id) VALUES (3)`)
				panic("panic en transacción")
			})
		})
		assert.Equal(t, 0, countRows(3))
	})
}
