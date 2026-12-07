package main

import (
	"context"
	"path/filepath"
	"strconv"
	"strings"
	"testing"

	"github.com/getkin/kin-openapi/openapi3"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

func TestOpenAPIContract(t *testing.T) {
	contractPath := filepath.Join("..", "..", "..", "contracts", "openapi", "openapi.yaml")

	loader := openapi3.NewLoader()
	doc, err := loader.LoadFromFile(contractPath)
	require.NoError(t, err)
	require.NoError(t, doc.Validate(context.Background()))

	require.NotNil(t, doc.Paths)
	for path, pathItem := range doc.Paths.Map() {
		for method, op := range pathItem.Operations() {
			t.Run(method+" "+path, func(t *testing.T) {
				assert.NotEmpty(t, op.OperationID, "operationId obligatorio")
				assert.NotEmpty(t, op.Tags, "tags obligatorios")

				if strings.HasPrefix(path, "/v1/") {
					require.NotNil(t, op.Security, "operación %s %s debe definir security", method, path)
					assert.NotEmpty(t, *op.Security, "operación %s %s debe requerir autenticación", method, path)
					assert.Contains(t, op.Responses.Map(), "401", "operación %s %s debe declarar 401", method, path)
					assert.Contains(t, op.Responses.Map(), "403", "operación %s %s debe declarar 403", method, path)
				}

				has2xx := false
				for statusStr, respRef := range op.Responses.Map() {
					statusCode, convErr := strconv.Atoi(statusStr)
					require.NoError(t, convErr, "código de estado inválido: %s", statusStr)

					require.NotNil(t, respRef.Value)
					assert.Contains(t, respRef.Value.Headers, "Cache-Control", "respuesta %s debe documentar cabecera Cache-Control", statusStr)
					if statusCode >= 200 && statusCode < 300 {
						has2xx = true
					}
					if statusCode >= 400 {
						mediaType, ok := respRef.Value.Content["application/problem+json"]
						assert.True(t, ok, "respuesta de error %s debe usar application/problem+json", statusStr)
						if ok && mediaType.Schema != nil && mediaType.Schema.Value != nil {
							props := mediaType.Schema.Value.Properties
							for _, field := range []string{"type", "title", "status", "detail"} {
								assert.Contains(t, props, field, "esquema de error %s debe incluir campo RFC 7807 %s", statusStr, field)
							}
						}
					}
				}
				assert.True(t, has2xx, "debe tener al menos una respuesta 2xx")
			})
		}
	}
}
