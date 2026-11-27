package migrate

import (
	"context"
	"fmt"

	"github.com/dylanvillacorta/lectoryape/server/internal/shared/database"
	"github.com/dylanvillacorta/lectoryape/server/migrations"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/pressly/goose/v3"
)

// Up aplica todas las migraciones SQL embebidas sobre Postgres usando goose.
func Up(ctx context.Context, pool *pgxpool.Pool) error {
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
