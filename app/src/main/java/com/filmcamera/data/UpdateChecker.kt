package com.filmcamera.data

import com.filmcamera.domain.ForkBuild
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A release of this fork newer than the installed build. */
data class UpdateInfo(
    val build: ForkBuild,
    val tagName: String,
    val title: String,
    val htmlUrl: String,
)

/**
 * Manual "Check for updates" against this fork's GitHub Releases. The original project's
 * APKs have another package id, so offering them here would not update this app.
 * Signed releases only see newer signed releases, test builds only newer test builds
 * (see [ForkBuild]). No background polling and no in-app download.
 */
object UpdateChecker {
    private const val RELEASES_API =
        "https://api.github.com/repos/mumblemood/film-camera-oppo-x9-ultra/releases"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 10_000

    /**
     * Returns the newest fork build newer than [currentVersionName], or
     * null when the installed build is already up to date.
     */
    fun checkForUpdate(currentVersionName: String): Result<UpdateInfo?> {
        val current = ForkBuild.installed(currentVersionName)
        // "latest" skips prereleases, so a long run of test builds cannot hide a release.
        val api = if (current.isRelease) "$RELEASES_API/latest" else "$RELEASES_API?per_page=30"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(api).openConnection() as HttpURLConnection).apply {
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
            if (code == 404 && current.isRelease) return Result.success(null) // no release published
            if (code !in 200..299) {
                return Result.failure(IOException("GitHub returned HTTP $code."))
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = if (current.isRelease) JSONArray().put(JSONObject(body)) else JSONArray(body)
            var best: UpdateInfo? = null
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optBoolean("draft", false)) continue
                val tag = o.optString("tag_name").trim()
                val build = ForkBuild.fromTag(tag) ?: continue
                if (!build.isNewerThan(current)) continue
                if (best == null || build.isNewerThan(best.build)) {
                    val title = o.optString("name").trim().ifBlank { tag }
                    val url = o.optString("html_url").trim().ifBlank {
                        "https://github.com/mumblemood/film-camera-oppo-x9-ultra/releases/tag/$tag"
                    }
                    best = UpdateInfo(build, tag, title, url)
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
