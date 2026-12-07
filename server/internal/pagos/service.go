package pagos

import (
	"context"
	"crypto/sha512"
	"crypto/subtle"
	"encoding/hex"
	"errors"
	"fmt"
	"strconv"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/ent"
	"github.com/dylanvillacorta/lectoryape/server/ent/pago"
	"github.com/dylanvillacorta/lectoryape/server/ent/pagossecuencia"
	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/database"
	"github.com/jackc/pgx/v5/pgconn"
	openapi_types "github.com/oapi-codegen/runtime/types"
	"github.com/shopspring/decimal"
)

const (
	secuenciaPagosID int16 = 1
	defaultLimite    int32 = 100
	// CanalPagosNuevos es el canal de Postgres LISTEN/NOTIFY para avisos de pagos nuevos.
	CanalPagosNuevos = "pagos_nuevos"
)

var (
	// ErrClaveInvalida indica que la clave de idempotencia no coincide con el SHA-512 esperado.
	ErrClaveInvalida = errors.New("la clave de idempotencia no coincide con el SHA-512 de device_id|notif_key|post_time")
	// ErrMontoInvalido indica que el monto proporcionado no es un decimal positivo válido.
	ErrMontoInvalido = errors.New("el campo monto debe tener formato decimal con 2 decimales y ser mayor que 0")
	// ErrMontoExcedeMaximo indica que el monto supera la capacidad de NUMERIC(12,2) (9999999999.99).
	ErrMontoExcedeMaximo = errors.New("el campo monto excede el máximo permitido (9999999999.99)")

	maxMonto                   = decimal.New(999999999999, -2)
	errClaveDuplicadaEnCarrera = errors.New("clave de idempotencia ya insertada")
)

// CalcularClave calcula SHA-512(device_id + "|" + notif_key + "|" + post_time) en hexadecimal minúsculas.
func CalcularClave(deviceID, notifKey string, postTime int64) string {
	payload := fmt.Sprintf("%s|%s|%d", deviceID, notifKey, postTime)
	sum := sha512.Sum512([]byte(payload))
	return hex.EncodeToString(sum[:])
}

// Service encapsula la lógica de persistencia y consulta secuencial de pagos.
type Service struct {
	client               *ent.Client
	beforeCommitHook     func(ctx context.Context) error
	skipIdempotencyCheck bool
}

// NewService construye un servicio de pagos respaldado por ent.
func NewService(client *ent.Client) *Service {
	return &Service{client: client}
}

// RegistrarPagoInput contiene los datos normalizados para registrar un pago.
type RegistrarPagoInput struct {
	Clave      string
	DeviceID   string
	NotifKey   string
	PostTime   int64
	PagadoEn   time.Time
	Remitente  *string
	Monto      *string
	Codigo     *string
	Esquema    api.EsquemaPago
	TextoCrudo string
}

// RegistrarPago inserta un pago nuevo asignándole el siguiente seq sin saltos,
// o devuelve el seq existente si la clave de idempotencia ya fue registrada.
func (s *Service) RegistrarPago(ctx context.Context, input RegistrarPagoInput) (api.ResultadoPago, error) {
	expectedClave := CalcularClave(input.DeviceID, input.NotifKey, input.PostTime)
	if subtle.ConstantTimeCompare([]byte(input.Clave), []byte(expectedClave)) != 1 {
		return api.ResultadoPago{}, ErrClaveInvalida
	}

	var montoDec *decimal.Decimal
	if input.Monto != nil {
		d, err := decimal.NewFromString(*input.Monto)
		if err != nil || !d.IsPositive() || !d.Round(2).Equal(d) {
			return api.ResultadoPago{}, ErrMontoInvalido
		}
		if d.GreaterThan(maxMonto) {
			return api.ResultadoPago{}, ErrMontoExcedeMaximo
		}
		montoDec = &d
	}

	var resultado api.ResultadoPago
	err := database.WithEntTx(ctx, s.client, func(tx *ent.Tx) error {
		// 1. Bloquear la fila contador para serializar todas las inserciones.
		if _, err := tx.PagosSecuencia.Query().
			Where(pagossecuencia.IDEQ(secuenciaPagosID)).
			ForUpdate().
			Only(ctx); err != nil {
			return fmt.Errorf("error al bloquear secuencia de pagos: %w", err)
		}

		// 2. Verificar idempotencia antes de consumir número de secuencia.
		if !s.skipIdempotencyCheck {
			existing, err := tx.Pago.Query().
				Where(pago.IdempotencyKeyEQ(input.Clave)).
				Only(ctx)
			if err == nil {
				resultado = api.ResultadoPago{
					Seq:       existing.ID,
					Duplicado: true,
				}
				return nil
			}
			if !ent.IsNotFound(err) {
				return fmt.Errorf("error al consultar clave de idempotencia: %w", err)
			}
		}

		// 3. Incrementar el contador y obtener el nuevo seq.
		sec, err := tx.PagosSecuencia.UpdateOneID(secuenciaPagosID).
			AddUltimo(1).
			Save(ctx)
		if err != nil {
			return fmt.Errorf("error al incrementar secuencia de pagos: %w", err)
		}

		// 4. Insertar el pago con el seq asignado.
		esquema := string(input.Esquema)
		if esquema == "" {
			esquema = string(api.PAQUETESINESQUEMA)
		}
		create := tx.Pago.Create().
			SetID(sec.Ultimo).
			SetIdempotencyKey(input.Clave).
			SetDeviceID(input.DeviceID).
			SetNotifKey(input.NotifKey).
			SetPostTime(input.PostTime).
			SetEsquema(esquema).
			SetPagadoEn(input.PagadoEn).
			SetTextoCrudo(input.TextoCrudo)

		if input.Remitente != nil {
			create.SetRemitente(*input.Remitente)
		}
		if montoDec != nil {
			create.SetMonto(*montoDec)
		}
		if input.Codigo != nil {
			create.SetCodigo(*input.Codigo)
		}

		if _, err := create.Save(ctx); err != nil {
			if isUniqueViolation(err) {
				return fmt.Errorf("%w: %w", errClaveDuplicadaEnCarrera, err)
			}
			return fmt.Errorf("error al insertar pago: %w", err)
		}

		if _, err := tx.ExecContext(ctx, "SELECT pg_notify($1, $2)", CanalPagosNuevos, strconv.FormatInt(sec.Ultimo, 10)); err != nil {
			return fmt.Errorf("error al notificar pago nuevo: %w", err)
		}

		if s.beforeCommitHook != nil {
			if err := s.beforeCommitHook(ctx); err != nil {
				return err
			}
		}

		resultado = api.ResultadoPago{
			Seq:       sec.Ultimo,
			Duplicado: false,
		}
		return nil
	})
	if err != nil {
		if errors.Is(err, errClaveDuplicadaEnCarrera) {
			existing, lookupErr := s.client.Pago.Query().
				Where(pago.IdempotencyKeyEQ(input.Clave)).
				Only(ctx)
			if lookupErr == nil {
				return api.ResultadoPago{
					Seq:       existing.ID,
					Duplicado: true,
				}, nil
			}
		}
		return api.ResultadoPago{}, err
	}

	return resultado, nil
}

func isUniqueViolation(err error) bool {
	var pgErr *pgconn.PgError
	if errors.As(err, &pgErr) {
		return pgErr.Code == "23505"
	}
	return ent.IsConstraintError(err)
}

// ListarPagos devuelve hasta limite pagos con seq > desde, ordenados por seq ascendente.
func (s *Service) ListarPagos(ctx context.Context, desde int64, limite int32) (api.PaginaPagos, error) {
	if limite <= 0 {
		limite = defaultLimite
	}

	rows, err := s.client.Pago.Query().
		Where(pago.IDGT(desde)).
		Order(ent.Asc(pago.FieldID)).
		Limit(int(limite) + 1).
		All(ctx)
	if err != nil {
		return api.PaginaPagos{}, fmt.Errorf("error al listar pagos: %w", err)
	}

	hayMas := len(rows) > int(limite)
	if hayMas {
		rows = rows[:limite]
	}

	siguiente := desde
	pagos := make([]api.Pago, 0, len(rows))
	for _, row := range rows {
		var devID openapi_types.UUID
		if err := devID.UnmarshalText([]byte(row.DeviceID)); err != nil {
			return api.PaginaPagos{}, fmt.Errorf("device_id inválido en pago %d: %w", row.ID, err)
		}

		var montoStr *string
		if row.Monto != nil {
			v := row.Monto.StringFixed(2)
			montoStr = &v
		}

		pagos = append(pagos, api.Pago{
			Seq:        row.ID,
			Clave:      row.IdempotencyKey,
			DeviceId:   devID,
			NotifKey:   row.NotifKey,
			PostTime:   row.PostTime,
			Remitente:  row.Remitente,
			Monto:      montoStr,
			Codigo:     row.Codigo,
			Esquema:    api.EsquemaPago(row.Esquema),
			PagadoEn:   row.PagadoEn,
			RecibidoEn: row.RecibidoEn,
			TextoCrudo: row.TextoCrudo,
		})
		siguiente = row.ID
	}

	return api.PaginaPagos{
		Pagos:     pagos,
		Siguiente: siguiente,
		HayMas:    hayMas,
	}, nil
}
