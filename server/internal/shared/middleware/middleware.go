package middleware

import (
	"context"
	"crypto/sha512"
	"crypto/subtle"
	"errors"
	"log/slog"
	"net/http"
	"strings"
	"sync"

	"github.com/dylanvillacorta/lectoryape/server/internal/generated/api"
	"github.com/dylanvillacorta/lectoryape/server/internal/shared/response"
	"github.com/getkin/kin-openapi/openapi3"
	"github.com/getkin/kin-openapi/openapi3filter"
	"github.com/getkin/kin-openapi/routers"
	"github.com/getkin/kin-openapi/routers/gorillamux"
)

var (
	errUnauthorized     = errors.New("no autorizado")
	errForbidden        = errors.New("prohibido")
	registerFormatsOnce sync.Once
)

// CacheControlNoStore establece la cabecera Cache-Control: no-store en todas las respuestas HTTP.
func CacheControlNoStore(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		next.ServeHTTP(w, r)
	})
}

// RecoverPanic recupera panics en handlers HTTP y responde 500 RFC 7807 sin exponer detalles internos.
func RecoverPanic(logger *slog.Logger) func(http.Handler) http.Handler {
	return func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			defer func() {
				if rec := recover(); rec != nil {
					if logger != nil {
						logger.Error("panic recuperado en petición HTTP", "method", r.Method, "path", r.URL.Path, "panic", rec)
					}
					response.InternalServerError(w, "Ocurrió un error interno inesperado.")
				}
			}()
			next.ServeHTTP(w, r)
		})
	}
}

// OpenAPIValidator valida autenticación Bearer y esquema de cada petición contra el contrato embebido.
func OpenAPIValidator(tokenApp, tokenLectura string) (func(http.Handler) http.Handler, error) {
	if strings.TrimSpace(tokenApp) == "" || strings.TrimSpace(tokenLectura) == "" {
		return nil, errors.New("los tokens de autenticación no pueden estar vacíos")
	}

	registerFormatsOnce.Do(func() {
		openapi3.DefineStringFormatValidator("uuid", openapi3.NewRegexpFormatValidator(openapi3.FormatOfStringForUUIDOfRFC9562))
	})

	doc, err := api.GetSwagger()
	if err != nil {
		return nil, err
	}
	// Vaciar Servers para validar peticiones sin importar el Host (httptest, nginx, localhost).
	doc.Servers = nil

	router, err := gorillamux.NewRouter(doc)
	if err != nil {
		return nil, err
	}

	authFunc := func(_ context.Context, input *openapi3filter.AuthenticationInput) error {
		token, ok := parseBearerToken(input.RequestValidationInput.Request.Header.Get("Authorization"))
		if !ok {
			return errUnauthorized
		}

		isApp := constantTimeEqual(token, tokenApp)
		isLectura := constantTimeEqual(token, tokenLectura)
		if !isApp && !isLectura {
			return errUnauthorized
		}

		switch input.SecuritySchemeName {
		case "tokenApp":
			if isApp {
				return nil
			}
			return errForbidden
		case "tokenLectura":
			if isLectura {
				return nil
			}
			return errForbidden
		default:
			return errUnauthorized
		}
	}

	return func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			route, pathParams, err := router.FindRoute(r)
			if err != nil {
				switch {
				case errors.Is(err, routers.ErrMethodNotAllowed):
					response.WriteProblem(w, http.StatusMethodNotAllowed, "Método no permitido", "El método HTTP no está permitido para esta ruta.")
				default:
					response.WriteProblem(w, http.StatusNotFound, "No encontrado", "La ruta solicitada no existe.")
				}
				return
			}

			input := &openapi3filter.RequestValidationInput{
				Request:    r,
				PathParams: pathParams,
				Route:      route,
				Options: &openapi3filter.Options{
					AuthenticationFunc: authFunc,
				},
			}

			if err := openapi3filter.ValidateRequest(r.Context(), input); err != nil {
				handleValidationError(w, err)
				return
			}

			next.ServeHTTP(w, r)
		})
	}, nil
}

func handleValidationError(w http.ResponseWriter, err error) {
	var secErr *openapi3filter.SecurityRequirementsError
	if errors.As(err, &secErr) {
		for _, subErr := range secErr.Errors {
			if errors.Is(subErr, errForbidden) {
				response.Forbidden(w, "El token proporcionado no tiene permisos para esta operación.")
				return
			}
		}
		response.Unauthorized(w, "Falta el token Bearer o es inválido.")
		return
	}

	if errors.Is(err, errForbidden) {
		response.Forbidden(w, "El token proporcionado no tiene permisos para esta operación.")
		return
	}
	if errors.Is(err, errUnauthorized) {
		response.Unauthorized(w, "Falta el token Bearer o es inválido.")
		return
	}

	response.BadRequest(w, err.Error())
}

func parseBearerToken(header string) (string, bool) {
	parts := strings.SplitN(strings.TrimSpace(header), " ", 2)
	if len(parts) != 2 || !strings.EqualFold(parts[0], "Bearer") {
		return "", false
	}
	token := strings.TrimSpace(parts[1])
	if token == "" {
		return "", false
	}
	return token, true
}

func constantTimeEqual(a, b string) bool {
	if a == "" || b == "" {
		return false
	}
	// Hash SHA-512 para comparar siempre 64 bytes sin filtrar diferencias de longitud por tiempo.
	sumA := sha512.Sum512([]byte(a))
	sumB := sha512.Sum512([]byte(b))
	hashMatch := subtle.ConstantTimeCompare(sumA[:], sumB[:])
	lenMatch := subtle.ConstantTimeEq(int32(len(a)), int32(len(b)))
	return (hashMatch & lenMatch) == 1
}
