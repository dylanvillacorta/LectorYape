package schema

import (
	"entgo.io/ent"
	"entgo.io/ent/dialect"
	"entgo.io/ent/dialect/entsql"
	"entgo.io/ent/schema"
	"entgo.io/ent/schema/field"
)

// Dispositivo representa el último latido registrado de un dispositivo Android.
type Dispositivo struct {
	ent.Schema
}

// Annotations configura el nombre de tabla en Postgres.
func (Dispositivo) Annotations() []schema.Annotation {
	return []schema.Annotation{
		entsql.Annotation{Table: "dispositivos"},
	}
}

// Fields define las columnas de la tabla dispositivos según docs/ARQUITECTURA.md §4.4.
func (Dispositivo) Fields() []ent.Field {
	return []ent.Field{
		field.Text("id").
			StorageKey("device_id").
			NotEmpty().
			Immutable(),
		field.Time("ultimo_latido_en").
			SchemaType(map[string]string{
				dialect.Postgres: "timestamptz",
			}),
		field.Text("version_app"),
		field.Int32("pendientes").
			NonNegative(),
		field.Bool("permiso_notificaciones"),
	}
}
