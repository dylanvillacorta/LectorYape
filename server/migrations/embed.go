package migrations

import "embed"

// FS contiene los archivos SQL de migración embebidos en el binario.
//
//go:embed *.sql
var FS embed.FS
