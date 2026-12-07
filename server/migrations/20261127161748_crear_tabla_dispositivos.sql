-- +goose Up
-- create "dispositivos" table
CREATE TABLE "dispositivos" (
  "device_id" text NOT NULL,
  "ultimo_latido_en" timestamptz NOT NULL,
  "version_app" text NOT NULL,
  "pendientes" integer NOT NULL,
  "permiso_notificaciones" boolean NOT NULL,
  PRIMARY KEY ("device_id")
);

-- +goose Down
-- reverse: create "dispositivos" table
DROP TABLE "dispositivos";
