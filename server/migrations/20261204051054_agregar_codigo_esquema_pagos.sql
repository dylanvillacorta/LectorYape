-- +goose Up
-- modify "pagos" table
ALTER TABLE "pagos" ADD COLUMN "codigo" text NULL, ADD COLUMN "esquema" text NOT NULL DEFAULT 'PAQUETE_SIN_ESQUEMA';

-- +goose Down
-- reverse: modify "pagos" table
ALTER TABLE "pagos" DROP COLUMN "esquema", DROP COLUMN "codigo";
