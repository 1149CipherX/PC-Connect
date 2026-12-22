package com.pcconnect.android.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class RemoteReleaseInfo(
    val tagName: String,
    val version: String,
    val downloadUrl: String?,
    val assetName: String?,
    val releaseNotes: String,
    val htmlUrl: String,
    val isNewer: Boolean,
)

enum class InstallLaunchResult {
    INSTALLER_LAUNCHED,
    NEEDS_UNKNOWN_SOURCES_PERMISSION,
    FAILED,
}

object RemoteUpdater {
    const val APP_VERSION = "1.2.0"
    const val DEFAULT_REPO_SLUG = "1149CipherX/PC-Connect"

    // User-verified links (Sami / 1149CipherX)
    const val URL_GITHUB_PROFILE = "https://github.com/1149CipherX"
    const val URL_SUPPORT = "https://github.com/1149CipherX"
    const val URL_PROJECT_NOVA = "https://github.com/1149CipherX/NOVA"
    const val URL_PROJECT_MINI = "https://github.com/1149CipherX/mini-projects"

    fun normalizeRepoSlug(raw: String): String {
        var text = raw.trim()
        if (text.isBlank()) return DEFAULT_REPO_SLUG
        text = text.removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removePrefix("github.com/")
            .trim('/')
            .removeSuffix(".git")
        val segments = text.split('/').filter { it.isNotBlank() }
        if (segments.size < 2) return DEFAULT_REPO_SLUG
        val owner = segments[0]
        val repo = segments[1]
        val validPart = Regex("^[A-Za-z0-9._-]+$")
        return if (validPart.matches(owner) && validPart.matches(repo)) {
            "$owner/$repo"
        } else {
            DEFAULT_REPO_SLUG
        }
    }

    fun parseVersionTuple(raw: String): List<Int> {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
            .trim()
        if (cleaned.isBlank()) return emptyList()
        return cleaned.split('.').mapNotNull { part ->
            part.filter { it.isDigit() }.toIntOrNull()
        }
    }

    fun isRemoteNewer(remote: String, current: String = APP_VERSION): Boolean {
        val r = parseVersionTuple(remote)
        val c = parseVersionTuple(current)
        if (r.isEmpty()) return false
        val len = maxOf(r.size, c.size)
        for (i in 0 until len) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    suspend fun checkLatestRelease(
        repoInput: String,
        currentVersion: String = APP_VERSION,
    ): Result<RemoteReleaseInfo> = withContext(Dispatchers.IO) {
        val slug = normalizeRepoSlug(repoInput)
        val endpoint = "https://api.github.com/repos/$slug/releases/latest"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "PC-Connect-Android/$currentVersion")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code == 404) {
                return@withContext Result.failure(
                    IllegalStateException("No published GitHub release found for $slug yet."),
                )
            }
            if (code !in 200..299) {
                return@withContext Result.failure(
                    IllegalStateException("GitHub API returned HTTP $code for $slug."),
                )
            }
            val json = JSONObject(body)
            val tag = json.optString("tag_name").trim().ifBlank { currentVersion }
            val version = tag.removePrefix("v").removePrefix("V").ifBlank { currentVersion }
            val htmlUrl = json.optString("html_url").trim()
                .ifBlank { "https://github.com/$slug/releases" }
            val notes = json.optString("body").trim()
            val assets = json.optJSONArray("assets")
            var apkUrl: String? = null
            var apkName: String? = null
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name").trim()
                    val url = asset.optString("browser_download_url").trim()
                    if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                        apkName = name
                        apkUrl = url
                        break
                    }
                }
            }
            Result.success(
                RemoteReleaseInfo(
                    tagName = tag,
                    version = version,
                    downloadUrl = apkUrl,
                    assetName = apkName,
                    releaseNotes = notes,
                    htmlUrl = htmlUrl,
                    isNewer = isRemoteNewer(version, currentVersion),
                ),
            )
        } catch (ex: Exception) {
            Result.failure(ex)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun downloadApk(
        context: Context,
        downloadUrl: String,
        assetName: String?,
        onProgress: (Int) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            updatesDir.listFiles()?.forEach { existing ->
                if (existing.name.endsWith(".apk", ignoreCase = true)) {
                    existing.delete()
                }
            }
            val safeName = (assetName ?: "PC-Connect-update.apk")
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }
            val target = File(updatesDir, safeName)

            conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 12_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "PC-Connect-Android/$APP_VERSION")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(
                    IllegalStateException("APK download failed with HTTP $code."),
                )
            }
            val totalBytes = conn.contentLengthLong
            var downloaded = 0L
            var lastReported = -1
            conn.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (totalBytes > 0L) {
                            val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            if (pct != lastReported) {
                                lastReported = pct
                                onProgress(pct)
                            }
                        }
                    }
                    output.flush()
                }
            }
            onProgress(100)

            // Verify PK ZIP magic bytes so corrupted HTML error pages aren't handed to PackageInstaller.
            val magic = ByteArray(2)
            val magicLen = target.inputStream().use { it.read(magic) }
            if (magicLen < 2 || magic[0] != 'P'.code.toByte() || magic[1] != 'K'.code.toByte()) {
                target.delete()
                return@withContext Result.failure(
                    IllegalStateException("Downloaded file is not a valid Android APK package."),
                )
            }
            Result.success(target)
        } catch (ex: Exception) {
            Result.failure(ex)
        } finally {
            conn?.disconnect()
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): InstallLaunchResult {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(permIntent)
                return InstallLaunchResult.NEEDS_UNKNOWN_SOURCES_PERMISSION
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            InstallLaunchResult.INSTALLER_LAUNCHED
        } catch (_: Exception) {
            InstallLaunchResult.FAILED
        }
    }
}
