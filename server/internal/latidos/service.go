package latidos

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/ent"
	"github.com/dylanvillacorta/lectoryape/server/ent/dispositivo"
	"github.com/dylanvillacorta/lectoryape/server/ent/pagossecuencia"
	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	openapi_types "github.com/oapi-codegen/runtime/types"
)

const (
	defaultUmbralEnLinea = 15 * time.Minute
	secuenciaPagosID     = int16(1)
)

// ErrPendientesNegativo indica que la cantidad de pendientes es menor que 0.
var ErrPendientesNegativo = errors.New("el campo pendientes debe ser mayor o igual a 0")

// Service encapsula la lógica de latidos de dispositivos y consulta de estado del servidor.
type Service struct {
	client        *ent.Client
	db            *sql.DB
	umbralEnLinea time.Duration
	now           func() time.Time
}

// NewService construye un servicio de latidos respaldado por ent y sql.DB.
func NewService(client *ent.Client, db *sql.DB, umbralEnLinea time.Duration) *Service {
	if umbralEnLinea < time.Second {
		umbralEnLinea = defaultUmbralEnLinea
	}
	return &Service{
		client:        client,
		db:            db,
		umbralEnLinea: umbralEnLinea,
		now:           time.Now,
	}
}

// WithClock devuelve una copia del servicio usando la función de reloj indicada.
func (s *Service) WithClock(now func() time.Time) *Service {
	if now == nil {
		now = time.Now
	}
	clone := *s
	clone.now = now
	return &clone
}

// RegistrarLatidoInput contiene los datos del latido enviado por la app Android.
type RegistrarLatidoInput struct {
	DeviceID              string
	VersionApp            string
	Pendientes            int32
	PermisoNotificaciones bool
}

// RegistrarLatido guarda o actualiza (upsert) el último latido del dispositivo usando el reloj del servidor.
func (s *Service) RegistrarLatido(ctx context.Context, input RegistrarLatidoInput) error {
	if input.Pendientes < 0 {
		return ErrPendientesNegativo
	}
	if s.db == nil {
		return errors.New("conexión a base de datos no inicializada")
	}

	ahora := s.now().UTC()
	const query = `
INSERT INTO dispositivos (device_id, ultimo_latido_en, version_app, pendientes, permiso_notificaciones)
VALUES ($1, $2, $3, $4, $5)
ON CONFLICT (device_id) DO UPDATE SET
	ultimo_latido_en = EXCLUDED.ultimo_latido_en,
	version_app = EXCLUDED.version_app,
	pendientes = EXCLUDED.pendientes,
	permiso_notificaciones = EXCLUDED.permiso_notificaciones`

	if _, err := s.db.ExecContext(
		ctx,
		query,
		input.DeviceID,
		ahora,
		input.VersionApp,
		input.Pendientes,
		input.PermisoNotificaciones,
	); err != nil {
		return fmt.Errorf("error al registrar latido: %w", err)
	}

	return nil
}

// ObtenerEstado devuelve el último seq confirmado, el umbral de línea y los dispositivos ordenados por device_id.
func (s *Service) ObtenerEstado(ctx context.Context) (api.Estado, error) {
	if s.client == nil {
		return api.Estado{}, errors.New("cliente ent no inicializado")
	}

	var ultimoSeq int64
	sec, err := s.client.PagosSecuencia.Query().
		Where(pagossecuencia.IDEQ(secuenciaPagosID)).
		Only(ctx)
	if err != nil {
		if !ent.IsNotFound(err) {
			return api.Estado{}, fmt.Errorf("error al consultar secuencia de pagos: %w", err)
		}
	} else {
		ultimoSeq = sec.Ultimo
	}

	rows, err := s.client.Dispositivo.Query().
		Order(ent.Asc(dispositivo.FieldID)).
		All(ctx)
	if err != nil {
		return api.Estado{}, fmt.Errorf("error al consultar dispositivos: %w", err)
	}

	ahora := s.now()
	dispositivos := make([]api.Dispositivo, 0, len(rows))
	for _, row := range rows {
		var devID openapi_types.UUID
		if err := devID.UnmarshalText([]byte(row.ID)); err != nil {
			return api.Estado{}, fmt.Errorf("device_id inválido en dispositivo %q: %w", row.ID, err)
		}

		enLinea := ahora.Sub(row.UltimoLatidoEn) < s.umbralEnLinea
		dispositivos = append(dispositivos, api.Dispositivo{
			DeviceId:              devID,
			EnLinea:               enLinea,
			UltimoLatidoEn:        row.UltimoLatidoEn,
			VersionApp:            row.VersionApp,
			Pendientes:            row.Pendientes,
			PermisoNotificaciones: row.PermisoNotificaciones,
		})
	}

	return api.Estado{
		UltimoSeq:             ultimoSeq,
		UmbralEnLineaSegundos: int32(s.umbralEnLinea / time.Second),
		Dispositivos:          dispositivos,
	}, nil
}
