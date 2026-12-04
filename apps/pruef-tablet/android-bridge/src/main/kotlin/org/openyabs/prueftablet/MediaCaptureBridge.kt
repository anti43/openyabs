package org.openyabs.prueftablet

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Android Kotlin bridge for camera capture and gallery/thermal camera file import.
 * Reads image bytes directly into memory so the Rust core encrypts them immediately
 * into the AES-256-GCM vault and removes any unencrypted temporary camera file.
 */
class MediaCaptureBridge(private val context: Context) {

    data class CapturedMedia(
        val fileName: String,
        val mimeType: String,
        val bytes: ByteArray,
        val isThermographyImport: Boolean
    )

    fun readAndCleanupTempCameraFile(tempFile: File): CapturedMedia {
        val bytes = tempFile.readBytes()
        val name = tempFile.name
        // Immediately wipe unencrypted capture file after hand-off to Rust vault
        tempFile.delete()
        return CapturedMedia(
            fileName = name,
            mimeType = "image/jpeg",
            bytes = bytes,
            isThermographyImport = false
        )
    }

    fun importFromContentUri(uri: Uri, isThermography: Boolean): CapturedMedia {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: "image/jpeg"
        val out = ByteArrayOutputStream()
        resolver.openInputStream(uri)?.use { input ->
            input.copyTo(out)
        } ?: error("Konnte Datei-URI nicht öffnen: $uri")
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "import.jpg"
        return CapturedMedia(
            fileName = name,
            mimeType = mime,
            bytes = out.toByteArray(),
            isThermographyImport = isThermography
        )
    }
}
