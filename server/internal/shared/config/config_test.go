package config_test

import (
	"testing"
	"time"

	"github.com/dylanvillacorta/lectoryape/server/internal/shared/config"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

const (
	validTokenApp     = "dev-token-app-32-chars-minimum-01"
	validTokenLectura = "dev-token-lectura-32-chars-min-02"
)

func mapLookup(env map[string]string) func(string) (string, bool) {
	return func(k string) (string, bool) {
		v, ok := env[k]
		return v, ok
	}
}

func TestLoadFromLookup_ValidDefaults(t *testing.T) {
	cfg, err := config.LoadFromLookup(mapLookup(map[string]string{
		"DATABASE_URL":  "postgres://user:pass@localhost:30621/lectoryape?sslmode=disable",
		"TOKEN_APP":     validTokenApp,
		"TOKEN_LECTURA": validTokenLectura,
	}))
	require.NoError(t, err)
	assert.Equal(t, ":8080", cfg.HTTPAddr)
	assert.Equal(t, 15*time.Minute, cfg.UmbralEnLinea)
	assert.Equal(t, 50, cfg.MaxStreamsSSE)
	assert.Equal(t, validTokenApp, cfg.TokenApp)
	assert.Equal(t, validTokenLectura, cfg.TokenLectura)
	assert.NotContains(t, cfg.String(), validTokenApp)
	assert.NotContains(t, cfg.String(), validTokenLectura)
}

func TestLoadFromLookup_CustomValues(t *testing.T) {
	cfg, err := config.LoadFromLookup(mapLookup(map[string]string{
		"HTTP_ADDR":       ":9090",
		"DATABASE_URL":    "postgres://user:pass@localhost:30621/lectoryape?sslmode=disable",
		"TOKEN_APP":       validTokenApp,
		"TOKEN_LECTURA":   validTokenLectura,
		"UMBRAL_EN_LINEA": "5m",
		"MAX_STREAMS_SSE": "25",
	}))
	require.NoError(t, err)
	assert.Equal(t, ":9090", cfg.HTTPAddr)
	assert.Equal(t, 5*time.Minute, cfg.UmbralEnLinea)
	assert.Equal(t, 25, cfg.MaxStreamsSSE)
}

func TestLoadFromLookup_Errors(t *testing.T) {
	tests := []struct {
		name string
		env  map[string]string
	}{
		{
			name: "falta DATABASE_URL",
			env: map[string]string{
				"TOKEN_APP":     validTokenApp,
				"TOKEN_LECTURA": validTokenLectura,
			},
		},
		{
			name: "DATABASE_URL solo espacios",
			env: map[string]string{
				"DATABASE_URL":  "   ",
				"TOKEN_APP":     validTokenApp,
				"TOKEN_LECTURA": validTokenLectura,
			},
		},
		{
			name: "falta TOKEN_APP",
			env: map[string]string{
				"DATABASE_URL":  "postgres://localhost/db",
				"TOKEN_LECTURA": validTokenLectura,
			},
		},
		{
			name: "TOKEN_APP solo espacios",
			env: map[string]string{
				"DATABASE_URL":  "postgres://localhost/db",
				"TOKEN_APP":     "                                ",
				"TOKEN_LECTURA": validTokenLectura,
			},
		},
		{
			name: "falta TOKEN_LECTURA",
			env: map[string]string{
				"DATABASE_URL": "postgres://localhost/db",
				"TOKEN_APP":    validTokenApp,
			},
		},
		{
			name: "TOKEN_LECTURA solo espacios",
			env: map[string]string{
				"DATABASE_URL":  "postgres://localhost/db",
				"TOKEN_APP":     validTokenApp,
				"TOKEN_LECTURA": "                                ",
			},
		},
		{
			name: "TOKEN_APP menor de 32 caracteres",
			env: map[string]string{
				"DATABASE_URL":  "postgres://localhost/db",
				"TOKEN_APP":     "corto",
				"TOKEN_LECTURA": validTokenLectura,
			},
		},
		{
			name: "TOKEN_LECTURA menor de 32 caracteres",
			env: map[string]string{
				"DATABASE_URL":  "postgres://localhost/db",
				"TOKEN_APP":     validTokenApp,
				"TOKEN_LECTURA": "corto",
			},
		},
		{
			name: "tokens iguales",
			env: map[string]string{
				"DATABASE_URL":  "postgres://localhost/db",
				"TOKEN_APP":     validTokenApp,
				"TOKEN_LECTURA": validTokenApp,
			},
		},
		{
			name: "UMBRAL_EN_LINEA inválido",
			env: map[string]string{
				"DATABASE_URL":    "postgres://localhost/db",
				"TOKEN_APP":       validTokenApp,
				"TOKEN_LECTURA":   validTokenLectura,
				"UMBRAL_EN_LINEA": "no-es-duracion",
			},
		},
		{
			name: "UMBRAL_EN_LINEA cero",
			env: map[string]string{
				"DATABASE_URL":    "postgres://localhost/db",
				"TOKEN_APP":       validTokenApp,
				"TOKEN_LECTURA":   validTokenLectura,
				"UMBRAL_EN_LINEA": "0s",
			},
		},
		{
			name: "UMBRAL_EN_LINEA negativo",
			env: map[string]string{
				"DATABASE_URL":    "postgres://localhost/db",
				"TOKEN_APP":       validTokenApp,
				"TOKEN_LECTURA":   validTokenLectura,
				"UMBRAL_EN_LINEA": "-5m",
			},
		},
		{
			name: "UMBRAL_EN_LINEA menor a 1s",
			env: map[string]string{
				"DATABASE_URL":    "postgres://localhost/db",
				"TOKEN_APP":       validTokenApp,
				"TOKEN_LECTURA":   validTokenLectura,
				"UMBRAL_EN_LINEA": "500ms",
			},
		},
		{
			name: "MAX_STREAMS_SSE no numérico",
			env: map[string]string{
				"DATABASE_URL":    "postgres://localhost/db",
				"TOKEN_APP":       validTokenApp,
				"TOKEN_LECTURA":   validTokenLectura,
				"MAX_STREAMS_SSE": "abc",
			},
		},
		{
			name: "MAX_STREAMS_SSE cero",
			env: map[string]string{
				"DATABASE_URL":    "postgres://localhost/db",
				"TOKEN_APP":       validTokenApp,
				"TOKEN_LECTURA":   validTokenLectura,
				"MAX_STREAMS_SSE": "0",
			},
		},
		{
			name: "MAX_STREAMS_SSE negativo",
			env: map[string]string{
				"DATABASE_URL":    "postgres://localhost/db",
				"TOKEN_APP":       validTokenApp,
				"TOKEN_LECTURA":   validTokenLectura,
				"MAX_STREAMS_SSE": "-5",
			},
		},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			_, err := config.LoadFromLookup(mapLookup(tc.env))
			require.Error(t, err)
		})
	}
}
