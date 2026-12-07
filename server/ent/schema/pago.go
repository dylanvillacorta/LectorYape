package schema

import (
	"time"

	"entgo.io/ent"
	"entgo.io/ent/dialect"
	"entgo.io/ent/dialect/entsql"
	"entgo.io/ent/schema"
	"entgo.io/ent/schema/field"
	"github.com/shopspring/decimal"
)

// Pago representa un pago de Yape persistido con secuencia sin saltos.
type Pago struct {
	ent.Schema
}

// Annotations configura el nombre de tabla en Postgres.
func (Pago) Annotations() []schema.Annotation {
	return []schema.Annotation{
		entsql.Annotation{Table: "pagos"},
	}
}

// Fields define las columnas de la tabla pagos según docs/ARQUITECTURA.md §4.4.
func (Pago) Fields() []ent.Field {
	incremental := false
	return []ent.Field{
		field.Int64("id").
			StorageKey("seq").
			Immutable().
			Annotations(entsql.Annotation{Incremental: &incremental}),
		field.Text("idempotency_key").
			NotEmpty().
			Unique().
			Immutable(),
		field.Text("device_id").
			NotEmpty(),
		field.Text("notif_key").
			NotEmpty(),
		field.Int64("post_time").
			NonNegative(),
		field.Text("remitente").
			Optional().
			Nillable(),
		field.Other("monto", decimal.Decimal{}).
			SchemaType(map[string]string{
				dialect.Postgres: "numeric(12,2)",
			}).
			Optional().
			Nillable(),
		field.Text("codigo").
			Optional().
			Nillable(),
		field.Text("esquema").
			NotEmpty().
			Default("PAQUETE_SIN_ESQUEMA"),
		field.Time("pagado_en").
			SchemaType(map[string]string{
				dialect.Postgres: "timestamptz",
			}),
		field.Time("recibido_en").
			Default(time.Now).
			Immutable().
			SchemaType(map[string]string{
				dialect.Postgres: "timestamptz",
			}).
			Annotations(entsql.Default("now()")),
		field.Text("texto_crudo"),
	}
}
