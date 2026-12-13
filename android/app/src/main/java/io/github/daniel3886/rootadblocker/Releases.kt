package io.github.daniel3886.rootadblocker

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** Finds and downloads the blocker's latest GitHub release. */
object Releases {

    private const val LATEST = "https://api.github.com/repos/Daniel3886/RootAdBlocker/releases/latest"
    private const val JAR = "dns-sinkhole.jar"

    data class Release(val tag: String, val jarUrl: String, val sha256: String)

    suspend fun latest(): Release = withContext(Dispatchers.IO) {
        val body = get(LATEST, "application/vnd.github+json").use { it.bufferedReader().readText() }
        try {
            parse(JSONObject(body))
        } catch (e: JSONException) {
            throw IOException("Unexpected answer from GitHub: ${e.message}")
        }
    }

    private fun parse(release: JSONObject): Release {
        val assets = release.getJSONArray("assets")
        val jar = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name") == JAR }
            ?: throw IOException("The latest release has no $JAR")
        val sha256 = parseDigest(jar.optString("digest"))
            ?: throw IOException("GitHub gave no checksum for $JAR, so it can't be verified")
        return Release(release.getString("tag_name"), jar.getString("browser_download_url"), sha256)
    }

    /** GitHub writes asset digests as "sha256:<64 hex digits>". */
    fun parseDigest(digest: String): String? =
        digest.removePrefix("sha256:").lowercase().takeIf { digest.startsWith("sha256:") && it.matches(Regex("[0-9a-f]{64}")) }

    /** Downloads the jar into [dir] and returns it only if its SHA-256 matches. */
    suspend fun download(release: Release, dir: File): File = withContext(Dispatchers.IO) {
        val target = File(dir, "$JAR.download")
        val digest = MessageDigest.getInstance("SHA-256")
        get(release.jarUrl, "application/octet-stream").use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != release.sha256) {
            target.delete()
            throw IOException("The download didn't match its checksum, so it wasn't installed")
        }
        target.setReadable(true, false)
        target
    }

    private fun get(url: String, accept: String) = (URL(url).openConnection() as HttpURLConnection).run {
        connectTimeout = 10_000
        readTimeout = 30_000
        setRequestProperty("Accept", accept)
        if (responseCode !in 200..299) {
            disconnect()
            throw IOException("GitHub answered HTTP $responseCode")
        }
        inputStream
    }
}
