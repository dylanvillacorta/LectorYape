package database_test

import (
	"context"
	"errors"
	"os"
	"testing"

	"github.com/dylanvillacorta/lectoryape/server/ent"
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

	client := database.NewEntClient(pool)
	defer client.Close()

	t.Run("commit exitoso", func(t *testing.T) {
		err := database.WithTx(ctx, client, func(_ *ent.Tx) error {
			return nil
		})
		require.NoError(t, err)
	})

	t.Run("rollback ante error", func(t *testing.T) {
		sentinel := errors.New("fallo controlado")
		err := database.WithTx(ctx, client, func(_ *ent.Tx) error {
			return sentinel
		})
		require.ErrorIs(t, err, sentinel)
	})

	t.Run("rollback ante panic y repropagación", func(t *testing.T) {
		assert.Panics(t, func() {
			_ = database.WithTx(ctx, client, func(_ *ent.Tx) error {
				panic("panic en transacción")
			})
		})
	})
}
