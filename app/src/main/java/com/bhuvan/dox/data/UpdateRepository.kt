package com.bhuvan.dox.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val tag: String,
    val name: String,
    val body: String,
    val url: String,
    val date: String,
    val prerelease: Boolean,
)

/** Reads the GitHub Releases of the Dox repo. Publish a release there to ship an update. */
object UpdateRepository {

    private const val RELEASES_URL = "https://api.github.com/repos/Bhuvan9407/Dox/releases"

    suspend fun fetchReleases(): Result<List<ReleaseInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val connection = (URL(RELEASES_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Dox-Android")
            }
            try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    error("GitHub returned ${connection.responseCode}")
                }
                val text = connection.inputStream.bufferedReader().use { it.readText() }
                val array = JSONArray(text)
                (0 until array.length())
                    .map { array.getJSONObject(it) }
                    .filter { !it.optBoolean("draft") }
                    .map { it.toReleaseInfo() }
            } finally {
                connection.disconnect()
            }
        }
    }

    /** True when [remoteTag] (like "v1.2") is a higher version than [currentVersion] (like "1.0"). */
    fun isNewer(remoteTag: String, currentVersion: String): Boolean {
        val remote = versionParts(remoteTag)
        val current = versionParts(currentVersion)
        for (i in 0 until maxOf(remote.size, current.size)) {
            val r = remote.getOrElse(i) { 0 }
            val c = current.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    private fun versionParts(version: String): List<Int> =
        version.trim().removePrefix("v").removePrefix("V")
            .split('.', '-', '+')
            .mapNotNull { it.toIntOrNull() }

    private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)

    private fun JSONObject.toReleaseInfo() = ReleaseInfo(
        tag = text("tag_name"),
        name = text("name"),
        body = text("body"),
        url = text("html_url"),
        date = text("published_at").take(10),
        prerelease = optBoolean("prerelease"),
    )
}

fun Throwable.toUserMessage(): String = when (this) {
    is IOException -> "Couldn't reach GitHub. Check your internet connection."
    else -> message ?: "Something went wrong"
}
