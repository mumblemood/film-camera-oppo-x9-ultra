package com.filmcamera.data

import com.filmcamera.domain.AppVersion
import org.json.JSONArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A GitHub release newer than the installed build. */
data class UpdateInfo(
    val version: AppVersion,
    val tagName: String,
    val title: String,
    val htmlUrl: String,
)

/**
 * Manual "Check for updates" against the project's public GitHub Releases.
 * Stable installs only consider stable releases; prerelease installs also
 * consider prereleases. No background polling and no in-app download.
 */
object UpdateChecker {
    private const val RELEASES_API =
        "https://api.github.com/repos/ngocthanhgl/film-camera/releases?per_page=30"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 10_000

    /**
     * Returns the highest eligible release newer than [currentVersionName], or
     * null when the installed build is already up to date.
     */
    fun checkForUpdate(currentVersionName: String): Result<UpdateInfo?> {
        val current = AppVersion.parse(currentVersionName)
            ?: return Result.failure(IOException("Unrecognized app version"))
        val allowPrerelease = current.isPrerelease
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("User-Agent", "FilmCamera/$currentVersionName")
            }
            val code = conn.responseCode
            if (code == 403 || code == 429) {
                return Result.failure(IOException("GitHub rate limit reached. Try again later."))
            }
            if (code !in 200..299) {
                return Result.failure(IOException("GitHub returned HTTP $code."))
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONArray(body)
            var best: UpdateInfo? = null
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optBoolean("draft", false)) continue
                val tag = o.optString("tag_name").trim()
                val version = AppVersion.parse(tag) ?: continue
                val isPrerelease = o.optBoolean("prerelease", false) || version.isPrerelease
                if (isPrerelease && !allowPrerelease) continue
                if (version <= current) continue
                if (best == null || version > best.version) {
                    val title = o.optString("name").trim().ifBlank { tag }
                    val url = o.optString("html_url").trim().ifBlank {
                        "https://github.com/ngocthanhgl/film-camera/releases/tag/$tag"
                    }
                    best = UpdateInfo(version, tag, title, url)
                }
            }
            Result.success(best)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(IOException("Couldn't check for updates. Check your connection and try again.", e))
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}
