package com.bhuvan.dox.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val Context.filesDataStore by preferencesDataStore(name = "files")

/** Remembers recent + favourite files (as a small JSON list in DataStore). */
class FileRepository(context: Context) {

    private val appContext = context.applicationContext
    private val store = appContext.filesDataStore

    val files: Flow<List<DoxFile>> = store.data.map { decode(it[KEY]) }

    private suspend fun edit(transform: (List<DoxFile>) -> List<DoxFile>) {
        store.edit { prefs ->
            val next = transform(decode(prefs[KEY]))
                .filter { it.isRecent || it.isFavourite } // forget files that are neither
            prefs[KEY] = encode(trimRecents(next))
        }
    }

    /** Called after the user picks/creates a file. Returns null if it can't be read or isn't supported. */
    suspend fun markOpened(uri: Uri): DoxFile? = withContext(Dispatchers.IO) {
        val fresh = readFile(uri) ?: return@withContext null
        keepAccess(uri)
        val now = System.currentTimeMillis()
        edit { list ->
            val old = list.firstOrNull { it.uri == fresh.uri }
            val merged = fresh.copy(lastOpened = now, favouritedAt = old?.favouritedAt)
            listOf(merged) + list.filterNot { it.uri == fresh.uri }
        }
        fresh
    }

    suspend fun setFavourite(file: DoxFile, favourite: Boolean) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        edit { list ->
            val exists = list.any { it.uri == file.uri }
            val base = if (exists) list else list + file
            base.map {
                if (it.uri == file.uri) it.copy(favouritedAt = if (favourite) now else null) else it
            }
        }
    }

    suspend fun removeFromRecents(uri: String) = withContext(Dispatchers.IO) {
        edit { list -> list.map { if (it.uri == uri) it.copy(lastOpened = null) else it } }
    }

    /** Refreshes size & lastModified in DataStore after saving edits to [uri]. */
    suspend fun refreshMetadata(uri: Uri) = withContext(Dispatchers.IO) {
        val fresh = readFile(uri) ?: return@withContext
        val now = System.currentTimeMillis()
        edit { list ->
            list.map {
                if (it.uri != fresh.uri) it
                else it.copy(
                    name = fresh.name,
                    size = fresh.size,
                    lastModified = if (fresh.lastModified > 0L) fresh.lastModified else now,
                )
            }
        }
    }

    /** Queries current metadata for [uri] without altering recents/favourites. */
    suspend fun resolve(uri: Uri, fallbackMime: String? = null): DoxFile? = withContext(Dispatchers.IO) {
        readFile(uri, fallbackMime)
    }

    /** Renames the real file. Returns false if the storage provider refuses. */
    suspend fun rename(uri: String, newFullName: String): Boolean = withContext(Dispatchers.IO) {
        val renamed = try {
            DocumentsContract.renameDocument(appContext.contentResolver, Uri.parse(uri), newFullName)
        } catch (e: Exception) {
            null
        } ?: return@withContext false
        val fresh = readFile(renamed)
        edit { list ->
            list.map {
                if (it.uri != uri) it
                else it.copy(
                    uri = renamed.toString(),
                    name = fresh?.name ?: newFullName,
                    lastModified = fresh?.lastModified ?: it.lastModified,
                )
            }
        }
        true
    }

    /* ---------------------------------------------------------------- */

    private fun readFile(uri: Uri, fallbackMime: String? = null): DoxFile? {
        val resolverMime = runCatching { appContext.contentResolver.getType(uri) }.getOrNull()
        val effectiveMime = resolverMime?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
            ?: fallbackMime?.takeIf { it.isNotBlank() }
            ?: resolverMime

        if (uri.scheme == "file") {
            val path = uri.path ?: return null
            val f = java.io.File(path)
            val name = f.name.takeIf { it.isNotBlank() } ?: return null
            val type = DocType.detect(name, effectiveMime) ?: return null
            val size = if (f.exists()) f.length() else 0L
            val modified = if (f.exists()) f.lastModified() else 0L
            return DoxFile(uri.toString(), name, type, size, modified)
        }

        val queried = try {
            appContext.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                val name = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }
                    ?.let { if (c.isNull(it)) null else c.getString(it) }
                val size = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }
                    ?.let { if (c.isNull(it)) 0L else c.getLong(it) } ?: 0L
                val modified = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    .takeIf { it >= 0 }?.let { if (c.isNull(it)) 0L else c.getLong(it) } ?: 0L
                Triple(name, size, modified)
            }
        } catch (_: Exception) {
            null
        }

        val name = queried?.first?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: return null
        val type = DocType.detect(name, effectiveMime) ?: return null
        return DoxFile(
            uri = uri.toString(),
            name = name,
            type = type,
            size = queried?.second ?: 0L,
            lastModified = queried?.third ?: 0L,
        )
    }

    /** Keeps permission to the file after the app restarts (write first, read as fallback). */
    private fun keepAccess(uri: Uri) {
        val resolver = appContext.contentResolver
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            resolver.takePersistableUriPermission(uri, rw)
        } catch (e: Exception) {
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
        }
    }

    private fun trimRecents(list: List<DoxFile>): List<DoxFile> {
        val keep = list.filter { it.isRecent }.sortedByDescending { it.lastOpened }
            .take(MAX_RECENTS).map { it.uri }.toSet()
        return list.map { if (it.isRecent && it.uri !in keep) it.copy(lastOpened = null) else it }
            .filter { it.isRecent || it.isFavourite }
    }

    private fun encode(list: List<DoxFile>): String = JSONArray().also { arr ->
        list.forEach {
            arr.put(JSONObject().apply {
                put("uri", it.uri); put("name", it.name); put("type", it.type.name)
                put("size", it.size); put("modified", it.lastModified)
                it.lastOpened?.let { v -> put("opened", v) }
                it.favouritedAt?.let { v -> put("fav", v) }
            })
        }
    }.toString()

    private fun decode(raw: String?): List<DoxFile> {
        if (raw.isNullOrEmpty()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val type = DocType.entries.firstOrNull { it.name == o.optString("type") }
                    ?: return@mapNotNull null
                DoxFile(
                    uri = o.getString("uri"),
                    name = o.getString("name"),
                    type = type,
                    size = o.optLong("size"),
                    lastModified = o.optLong("modified"),
                    lastOpened = if (o.has("opened")) o.getLong("opened") else null,
                    favouritedAt = if (o.has("fav")) o.getLong("fav") else null,
                )
            }
        }.getOrDefault(emptyList())
    }

    private companion object {
        val KEY = stringPreferencesKey("files_json")
        const val MAX_RECENTS = 50
    }
}
