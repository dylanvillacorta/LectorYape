package schema

import (
	"entgo.io/ent"
	"entgo.io/ent/dialect"
	"entgo.io/ent/dialect/entsql"
	"entgo.io/ent/schema"
	"entgo.io/ent/schema/field"
)

// PagosSecuencia mantiene el contador único bloqueado con FOR UPDATE para asignar seq sin saltos.
type PagosSecuencia struct {
	ent.Schema
}

// Annotations configura el nombre de tabla en Postgres.
func (PagosSecuencia) Annotations() []schema.Annotation {
	return []schema.Annotation{
		entsql.Annotation{
			Table:  "pagos_secuencia",
			Checks: map[string]string{"pagos_secuencia_id_check": "id = 1"},
		},
	}
}

// Fields define las columnas de la tabla pagos_secuencia según docs/ARQUITECTURA.md §4.4.
func (PagosSecuencia) Fields() []ent.Field {
	incremental := false
	return []ent.Field{
		field.Int16("id").
			Immutable().
			SchemaType(map[string]string{
				dialect.Postgres: "smallint",
			}).
			Annotations(entsql.Annotation{Incremental: &incremental}),
		field.Int64("ultimo"),
	}
}
