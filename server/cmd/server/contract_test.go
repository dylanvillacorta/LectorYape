package main

import (
	"context"
	"path/filepath"
	"strconv"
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

				has2xx := false
				for statusStr, respRef := range op.Responses.Map() {
					statusCode, convErr := strconv.Atoi(statusStr)
					require.NoError(t, convErr, "código de estado inválido: %s", statusStr)

					if statusCode >= 200 && statusCode < 300 {
						has2xx = true
					}
					if statusCode >= 400 {
						require.NotNil(t, respRef.Value)
						_, ok := respRef.Value.Content["application/problem+json"]
						assert.True(t, ok, "respuesta de error %s debe usar application/problem+json", statusStr)
					}
				}
				assert.True(t, has2xx, "debe tener al menos una respuesta 2xx")
			})
		}
	}
}
