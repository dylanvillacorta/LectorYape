package migrate

import (
	"context"
	"fmt"
	"sync"

	"github.com/dylanvillacorta/lectoryape/server/internal/shared/database"
	"github.com/dylanvillacorta/lectoryape/server/migrations"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/pressly/goose/v3"
)

const migrationAdvisoryLockID int64 = 732106

var gooseMu sync.Mutex

// Up aplica todas las migraciones SQL embebidas sobre Postgres usando goose,
// serializando ejecuciones concurrentes mediante un advisory lock de Postgres.
func Up(ctx context.Context, pool *pgxpool.Pool) error {
	gooseMu.Lock()
	defer gooseMu.Unlock()

	lockConn, err := pool.Acquire(ctx)
	if err != nil {
		return fmt.Errorf("error al adquirir conexión para lock de migración: %w", err)
	}
	defer lockConn.Release()

	if _, err := lockConn.Exec(ctx, `SELECT pg_advisory_lock($1)`, migrationAdvisoryLockID); err != nil {
		return fmt.Errorf("error al adquirir advisory lock de migración: %w", err)
	}
	defer func() {
		_, _ = lockConn.Exec(context.Background(), `SELECT pg_advisory_unlock($1)`, migrationAdvisoryLockID)
	}()

	db := database.OpenSQLDB(pool)
	defer db.Close()

	goose.SetBaseFS(migrations.FS)
	if err := goose.SetDialect("postgres"); err != nil {
		return fmt.Errorf("error al configurar dialecto goose: %w", err)
	}

	if err := goose.UpContext(ctx, db, "."); err != nil {
		return fmt.Errorf("error al aplicar migraciones: %w", err)
	}
	return nil
}
