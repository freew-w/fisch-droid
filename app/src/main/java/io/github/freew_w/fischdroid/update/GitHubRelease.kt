package io.github.freew_w.fischdroid.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class LatestRelease(
    val versionName: String,
    val apkUrl: String,
    val apkSize: Long?,
    val apkSha256: String?,
)

object GitHubRelease {
    private const val LATEST_URL =
        "https://api.github.com/repos/freew-w/fisch-droid/releases/latest"

    /** Fetches the newest published release; throws [IOException] on transport or HTTP errors. */
    suspend fun fetchLatest(): LatestRelease? = withContext(Dispatchers.IO) {
        val connection = (URL(LATEST_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "FischDroid")
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("GitHub returned HTTP ${connection.responseCode}")
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parseRelease(body)
        } finally {
            connection.disconnect()
        }
    }

    /** Null when the release carries no APK asset. */
    internal fun parseRelease(json: String): LatestRelease? {
        val root = JSONObject(json)
        val version = root.optString("tag_name").takeIf { it.isNotBlank() } ?: return null
        val assets = root.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            if (!asset.optString("name").endsWith(".apk", ignoreCase = true)) continue
            val url = asset.optString("browser_download_url")
                .takeIf { it.isNotBlank() } ?: continue
            return LatestRelease(
                versionName = version,
                apkUrl = url,
                apkSize = asset.optLong("size").takeIf { it > 0 },
                apkSha256 = asset.optString("digest")
                    .takeIf { it.startsWith("sha256:") }
                    ?.removePrefix("sha256:"),
            )
        }
        return null
    }
}
