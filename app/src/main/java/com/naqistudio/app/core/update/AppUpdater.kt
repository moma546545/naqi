package com.naqistudio.app.core.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppReleaseInfo(
    val tagName: String,
    val title: String,
    val notes: String,
    val apkDownloadUrl: String,
    val sizeBytes: Long
)

/**
 * Free in-app GitHub Releases auto-updater:
 * checks `/repos/{owner}/{repo}/releases/latest`, downloads the release APK with live `%`,
 * and launches Android's native installer over `FileProvider` (keeps all data & Keystore config).
 */
object AppUpdater {

    data class VersionKey(val major: Int, val minor: Int, val patch: Int, val build: Int) : Comparable<VersionKey> {
        override fun compareTo(other: VersionKey): Int {
            val c1 = major.compareTo(other.major)
            if (c1 != 0) return c1
            val c2 = minor.compareTo(other.minor)
            if (c2 != 0) return c2
            val c3 = patch.compareTo(other.patch)
            if (c3 != 0) return c3
            return build.compareTo(other.build)
        }
    }

    private val VERSION_RE = Regex("""v?(\d+)\.(\d+)(?:\.(\d+))?(?:[-_.]?b(\d+))?""", RegexOption.IGNORE_CASE)

    fun parseVersion(tag: String, fallbackBuild: Int = 0): VersionKey? {
        val m = VERSION_RE.find(tag.trim()) ?: return null
        val major = m.groupValues[1].toIntOrNull() ?: return null
        val minor = m.groupValues[2].toIntOrNull() ?: 0
        val patch = m.groupValues[3].toIntOrNull() ?: 0
        val build = m.groupValues[4].toIntOrNull() ?: fallbackBuild
        return VersionKey(major, minor, patch, build)
    }

    fun isNewerRelease(remoteTag: String, currentVersionName: String, currentBuildNumber: Int): Boolean {
        val remote = parseVersion(remoteTag, fallbackBuild = 0) ?: return false
        val current = parseVersion(currentVersionName, fallbackBuild = currentBuildNumber) ?: return false
        return remote > current
    }

    suspend fun checkLatestRelease(
        repo: String,
        currentVersionName: String,
        currentBuildNumber: Int,
        isEn: Boolean = false
    ): AppReleaseInfo? = withContext(Dispatchers.IO) {
        val apiUrl = "https://api.github.com/repos/$repo/releases/latest"
        val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "NaqiStudio-Android/$currentVersionName")
            setRequestProperty("Connection", "close")
        }
        try {
            val code = conn.responseCode
            if (code == 404) {
                error(if (isEn) "No published release yet (or repo is private)" else "لا يوجد إصدار منشور بعد (أو الريبو Private)")
            }
            if (code == 403) {
                error(if (isEn) "GitHub rate limit reached — try again shortly" else "تجاوز حد طلبات GitHub — جرّب بعد شوية")
            }
            if (code !in 200..299) {
                error(if (isEn) "GitHub error ($code)" else "خطأ من GitHub ($code)")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name")
            if (!isNewerRelease(tag, currentVersionName, currentBuildNumber)) return@withContext null

            val assets = json.optJSONArray("assets") ?: return@withContext null
            var chosenUrl: String? = null
            var chosenSize = 0L
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name").lowercase()
                if (!name.endsWith(".apk")) continue
                val dl = a.optString("browser_download_url")
                if (dl.isBlank()) continue
                if (name.contains("release") || chosenUrl == null) {
                    chosenUrl = dl
                    chosenSize = a.optLong("size", 0L)
                }
            }
            val url = chosenUrl ?: return@withContext null
            AppReleaseInfo(
                tagName = tag,
                title = json.optString("name").ifBlank { tag },
                notes = json.optString("body").trim().take(240),
                apkDownloadUrl = url,
                sizeBytes = chosenSize
            )
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadApk(
        context: Context,
        release: AppReleaseInfo,
        isEn: Boolean = false,
        onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val dest = File(dir, "naqi-update.apk")
        if (dest.exists()) dest.delete()

        val conn = (URL(release.apkDownloadUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 120_000
            setRequestProperty("User-Agent", "NaqiStudio-Android")
        }
        try {
            if (conn.responseCode !in 200..299) {
                error(if (isEn) "Update download failed (${conn.responseCode})" else "فشل تنزيل التحديث (${conn.responseCode})")
            }
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: release.sizeBytes
            var done = 0L
            var lastMs = 0L
            BufferedInputStream(conn.inputStream, 128 * 1024).use { inp ->
                BufferedOutputStream(FileOutputStream(dest), 128 * 1024).use { out ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val r = inp.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        done += r
                        val now = System.currentTimeMillis()
                        if (total > 0L && (now - lastMs >= 150L || done >= total)) {
                            lastMs = now
                            onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            onProgress(1f)
            dest
        } finally {
            conn.disconnect()
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
