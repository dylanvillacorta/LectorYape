package config

import (
	"errors"
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

const (
	defaultHTTPAddr      = ":8080"
	defaultUmbralEnLinea = 15 * time.Minute
	defaultMaxStreamsSSE = 50
	minTokenLength       = 32
)

// Config contiene la configuración del servidor cargada desde variables de entorno.
type Config struct {
	HTTPAddr      string
	DatabaseURL   string
	TokenApp      string
	TokenLectura  string
	UmbralEnLinea time.Duration
	MaxStreamsSSE int
}

// String oculta los secretos al formatear la configuración.
func (c Config) String() string {
	return fmt.Sprintf("Config{HTTPAddr:%q, UmbralEnLinea:%s, MaxStreamsSSE:%d, TokenApp:[REDACTED], TokenLectura:[REDACTED]}", c.HTTPAddr, c.UmbralEnLinea, c.MaxStreamsSSE)
}

// Load lee y valida la configuración desde variables de entorno.
func Load() (Config, error) {
	return LoadFromLookup(os.LookupEnv)
}

// LoadFromLookup permite cargar y validar configuración usando una función de búsqueda personalizada.
func LoadFromLookup(lookup func(string) (string, bool)) (Config, error) {
	httpAddr := defaultHTTPAddr
	if v, ok := lookup("HTTP_ADDR"); ok && strings.TrimSpace(v) != "" {
		httpAddr = strings.TrimSpace(v)
	}

	databaseURL, _ := lookup("DATABASE_URL")
	databaseURL = strings.TrimSpace(databaseURL)
	if databaseURL == "" {
		return Config{}, errors.New("falta la variable obligatoria DATABASE_URL")
	}

	tokenApp, _ := lookup("TOKEN_APP")
	if strings.TrimSpace(tokenApp) == "" {
		return Config{}, errors.New("falta la variable obligatoria TOKEN_APP")
	}
	if len(tokenApp) < minTokenLength {
		return Config{}, fmt.Errorf("TOKEN_APP debe tener al menos %d caracteres", minTokenLength)
	}

	tokenLectura, _ := lookup("TOKEN_LECTURA")
	if strings.TrimSpace(tokenLectura) == "" {
		return Config{}, errors.New("falta la variable obligatoria TOKEN_LECTURA")
	}
	if len(tokenLectura) < minTokenLength {
		return Config{}, fmt.Errorf("TOKEN_LECTURA debe tener al menos %d caracteres", minTokenLength)
	}

	if tokenApp == tokenLectura {
		return Config{}, errors.New("TOKEN_APP y TOKEN_LECTURA deben ser distintos")
	}

	umbral := defaultUmbralEnLinea
	if v, ok := lookup("UMBRAL_EN_LINEA"); ok && strings.TrimSpace(v) != "" {
		parsed, err := time.ParseDuration(strings.TrimSpace(v))
		if err != nil {
			return Config{}, fmt.Errorf("UMBRAL_EN_LINEA inválido: %w", err)
		}
		if parsed < time.Second {
			return Config{}, errors.New("UMBRAL_EN_LINEA debe ser al menos 1s")
		}
		umbral = parsed
	}

	maxStreams := defaultMaxStreamsSSE
	if v, ok := lookup("MAX_STREAMS_SSE"); ok && strings.TrimSpace(v) != "" {
		parsed, err := strconv.Atoi(strings.TrimSpace(v))
		if err != nil {
			return Config{}, fmt.Errorf("MAX_STREAMS_SSE inválido: %w", err)
		}
		if parsed < 1 {
			return Config{}, errors.New("MAX_STREAMS_SSE debe ser al menos 1")
		}
		maxStreams = parsed
	}

	return Config{
		HTTPAddr:      httpAddr,
		DatabaseURL:   databaseURL,
		TokenApp:      tokenApp,
		TokenLectura:  tokenLectura,
		UmbralEnLinea: umbral,
		MaxStreamsSSE: maxStreams,
	}, nil
}
