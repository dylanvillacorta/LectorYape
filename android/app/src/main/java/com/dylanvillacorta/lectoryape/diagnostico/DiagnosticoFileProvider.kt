package com.dylanvillacorta.lectoryape.diagnostico

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * ContentProvider minimo de solo lectura para compartir archivos exportados de diagnostico
 * sin agregar dependencias externas como androidx.core.
 */
class DiagnosticoFileProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val file = resolveExportFile(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = Array<Any?>(cols.size) { i ->
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun getType(uri: Uri): String {
        resolveExportFile(uri)
        return "text/plain"
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") {
            throw SecurityException("Solo se permite apertura en modo lectura")
        }
        val file = resolveExportFile(uri)
        if (!file.exists() || !file.isFile) {
            throw FileNotFoundException("No existe el archivo: ${file.name}")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        throw UnsupportedOperationException("Proveedor de solo lectura")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("Proveedor de solo lectura")
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        throw UnsupportedOperationException("Proveedor de solo lectura")
    }

    private fun resolveExportFile(uri: Uri): File {
        val ctx = context ?: throw IllegalStateException("Contexto no disponible")
        val segments = uri.pathSegments
        if (segments.size != 2 || segments[0] != EXPORT_DIR_NAME) {
            throw SecurityException("Ruta no autorizada: $uri")
        }
        val exportDir = exportDirectory(ctx).canonicalFile
        val target = File(exportDir, segments[1]).canonicalFile
        val dirPath = exportDir.path
        if (target.parentFile?.path != dirPath) {
            throw SecurityException("Acceso fuera del directorio permitido")
        }
        return target
    }

    companion object {
        const val EXPORT_DIR_NAME = "diagnostico_export"

        fun authority(context: Context): String = "${context.packageName}.diagnostico.provider"

        fun exportDirectory(context: Context): File = File(context.cacheDir, EXPORT_DIR_NAME)

        fun uriForFile(context: Context, file: File): Uri {
            return Uri.Builder()
                .scheme("content")
                .authority(authority(context))
                .appendPath(EXPORT_DIR_NAME)
                .appendPath(file.name)
                .build()
        }
    }
}
