package response

import (
	"encoding/json"
	"net/http"
)

// Problem representa un error según RFC 7807 (application/problem+json).
type Problem struct {
	Type   string `json:"type"`
	Title  string `json:"title"`
	Status int    `json:"status"`
	Detail string `json:"detail"`
}

// WriteJSON escribe una respuesta JSON con el código de estado indicado.
func WriteJSON(w http.ResponseWriter, status int, data any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	if data != nil {
		_ = json.NewEncoder(w).Encode(data)
	}
}

// WriteProblem escribe una respuesta de error RFC 7807 (application/problem+json).
func WriteProblem(w http.ResponseWriter, status int, title, detail string) {
	WriteProblemWithType(w, status, "about:blank", title, detail)
}

// WriteProblemWithType escribe una respuesta RFC 7807 con un tipo específico.
func WriteProblemWithType(w http.ResponseWriter, status int, problemType, title, detail string) {
	if problemType == "" {
		problemType = "about:blank"
	}
	w.Header().Set("Content-Type", "application/problem+json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(Problem{
		Type:   problemType,
		Title:  title,
		Status: status,
		Detail: detail,
	})
}

// BadRequest responde 400 Solicitud inválida.
func BadRequest(w http.ResponseWriter, detail string) {
	WriteProblem(w, http.StatusBadRequest, "Solicitud inválida", detail)
}

// Unauthorized responde 401 No autorizado.
func Unauthorized(w http.ResponseWriter, detail string) {
	WriteProblem(w, http.StatusUnauthorized, "No autorizado", detail)
}

// Forbidden responde 403 Prohibido.
func Forbidden(w http.ResponseWriter, detail string) {
	WriteProblem(w, http.StatusForbidden, "Prohibido", detail)
}

// NotImplemented responde 501 No implementado.
func NotImplemented(w http.ResponseWriter, detail string) {
	WriteProblem(w, http.StatusNotImplemented, "No implementado", detail)
}

// InternalServerError responde 500 Error interno del servidor.
func InternalServerError(w http.ResponseWriter, detail string) {
	WriteProblem(w, http.StatusInternalServerError, "Error interno del servidor", detail)
}

// ServiceUnavailable responde 503 Servicio no disponible.
func ServiceUnavailable(w http.ResponseWriter, detail string) {
	WriteProblem(w, http.StatusServiceUnavailable, "Servicio no disponible", detail)
}
