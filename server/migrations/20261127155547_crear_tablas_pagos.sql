-- +goose Up
-- create "pagos" table
CREATE TABLE "pagos" (
  "seq" bigint NOT NULL,
  "idempotency_key" character varying NOT NULL,
  "device_id" character varying NOT NULL,
  "notif_key" character varying NOT NULL,
  "post_time" bigint NOT NULL,
  "remitente" character varying NULL,
  "monto" numeric(12,2) NULL,
  "pagado_en" timestamptz NOT NULL,
  "recibido_en" timestamptz NOT NULL DEFAULT now(),
  "texto_crudo" text NOT NULL,
  PRIMARY KEY ("seq")
);
-- create index "pagos_idempotency_key_key" to table: "pagos"
CREATE UNIQUE INDEX "pagos_idempotency_key_key" ON "pagos" ("idempotency_key");
-- create "pagos_secuencia" table
CREATE TABLE "pagos_secuencia" (
  "id" smallint NOT NULL CHECK ("id" = 1),
  "ultimo" bigint NOT NULL,
  PRIMARY KEY ("id")
);
INSERT INTO "pagos_secuencia" ("id", "ultimo") VALUES (1, 0);

-- +goose Down
-- reverse: create "pagos_secuencia" table
DROP TABLE "pagos_secuencia";
-- reverse: create index "pagos_idempotency_key_key" to table: "pagos"
DROP INDEX "pagos_idempotency_key_key";
-- reverse: create "pagos" table
DROP TABLE "pagos";
