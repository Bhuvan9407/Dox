package com.bhuvan.dox.ui.reader

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Low-level Storage Access Framework (SAF) helpers for reading and writing `content://` URIs
 * cleanly without leaking streams or leaving partial writes.
 */
object DocumentIo {

    suspend fun readText(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bytes = input.readBytes()
                if (bytes.isEmpty()) return@use ""
                val text = bytes.toString(Charsets.UTF_8)
                text.removePrefix("\uFEFF")
            } ?: error("Unable to open file for reading.")
        }
    }

    suspend fun writeText(context: Context, uri: Uri, text: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            openTruncatingOutputStream(context, uri).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
            }
        }
    }

    suspend fun copyUriToFile(
        context: Context,
        uri: Uri,
        dest: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { out -> input.copyTo(out) }
            } ?: error("Unable to open file for reading.")
            dest
        }
    }

    suspend fun copyFileToUri(
        context: Context,
        source: File,
        uri: Uri,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            source.inputStream().use { input ->
                openTruncatingOutputStream(context, uri).use { out ->
                    input.copyTo(out)
                    out.flush()
                }
            }
        }
    }

    fun openInputStream(context: Context, uri: Uri): InputStream? =
        context.contentResolver.openInputStream(uri)

    /**
     * Opens an [OutputStream] in truncating mode ("wt") so shrinking a file never leaves
     * trailing bytes from the previous contents. Falls back to "w" if a provider rejects "wt".
     */
    private fun openTruncatingOutputStream(context: Context, uri: Uri): OutputStream {
        val resolver = context.contentResolver
        return try {
            resolver.openOutputStream(uri, "wt")
                ?: resolver.openOutputStream(uri, "w")
                ?: error("Storage provider refused write access.")
        } catch (_: IllegalArgumentException) {
            resolver.openOutputStream(uri, "w")
                ?: error("Storage provider refused write access.")
        }
    }

    fun shareDocument(context: Context, uri: Uri, mimeType: String, title: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Share $title"))
        }
    }

    fun openWithExternalApp(context: Context, uri: Uri, mimeType: String) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Open with"))
        }
    }
}
