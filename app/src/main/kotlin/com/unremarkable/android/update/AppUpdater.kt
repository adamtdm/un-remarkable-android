package com.unremarkable.android.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@Serializable
data class RemoteReleaseManifest(
    val versionCode: Int = 1,
    val versionName: String = "1.0.0",
    val date: String = "",
    val commit: String = "",
    val size: Long = 0L,
    val sha256: String = "",
    val notes: String = "",
    val apk: String = "un-remarkable-debug.apk"
)

data class RemoteReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val date: String,
    val commit: String,
    val size: Long,
    val sha256: String,
    val notes: String,
    val apkUrl: String
)

sealed class UpdateCheckResult {
    data class UpToDate(val currentVersionName: String, val currentVersionCode: Int) : UpdateCheckResult()
    data class UpdateAvailable(
        val release: RemoteReleaseInfo,
        val isNewBuildOfSameVersion: Boolean
    ) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

sealed class InstallLaunchResult {
    data object LaunchedInstaller : InstallLaunchResult()
    data object NeedsUnknownSourcesPermission : InstallLaunchResult()
    data class Error(val message: String) : InstallLaunchResult()
}

object AppUpdater {

    const val DEFAULT_BASE_URL = "https://pop-os-1.tailafd5c7.ts.net/pages/unremarkable/"
    const val MANIFEST_FILENAME = "android-version.json"

    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private const val PROGRESS_THROTTLE_MS = 100L

    private val json = Json { ignoreUnknownKeys = true }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .build()
    }

    internal fun requireHttpsUrl(url: String, label: String): String {
        val parsed = url.trim().toHttpUrlOrNull()
        require(parsed?.isHttps == true) { "$label must use HTTPS" }
        return parsed.toString()
    }

    internal fun appendCacheBuster(url: String, timestampMs: Long = System.currentTimeMillis()): String =
        url.toHttpUrl().newBuilder().addQueryParameter("t", timestampMs.toString()).build().toString()

    private fun requireSha256(value: String): String {
        val checksum = value.trim()
        require(SHA256_REGEX.matches(checksum)) {
            "Update manifest is missing a valid 64-character SHA-256 checksum."
        }
        return checksum.lowercase()
    }

    private fun releaseDirectory(baseUrl: String): okhttp3.HttpUrl {
        val url = requireHttpsUrl(baseUrl, "Update manifest URL").toHttpUrl()
        return if (url.encodedPath.endsWith("/")) url else url.newBuilder().addPathSegment("").build()
    }

    fun getInstalledVersion(context: Context): Pair<Int, String> {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                info.versionCode
            }
            code to (info.versionName ?: "1.0.0")
        } catch (_: Exception) {
            1 to "1.0.0"
        }
    }

    internal fun parseReleaseManifest(rawJson: String, baseUrl: String = DEFAULT_BASE_URL): RemoteReleaseInfo {
        val directory = releaseDirectory(baseUrl)
        val manifest = json.decodeFromString<RemoteReleaseManifest>(rawJson)
        val apkUrl = directory.resolve(manifest.apk.trim())
        require(apkUrl?.isHttps == true) { "Update APK URL must use HTTPS" }
        return RemoteReleaseInfo(
            versionCode = manifest.versionCode,
            versionName = manifest.versionName,
            date = manifest.date,
            commit = manifest.commit,
            size = manifest.size,
            sha256 = requireSha256(manifest.sha256),
            notes = manifest.notes,
            apkUrl = apkUrl.toString()
        )
    }

    internal fun evaluateUpdateAvailability(
        currentVersionCode: Int,
        currentVersionName: String,
        installedApkSha256: String?,
        remote: RemoteReleaseInfo
    ): UpdateCheckResult {
        if (remote.versionCode > currentVersionCode) {
            return UpdateCheckResult.UpdateAvailable(remote, isNewBuildOfSameVersion = false)
        }
        if (remote.versionCode == currentVersionCode &&
            remote.sha256.isNotBlank() &&
            !installedApkSha256.isNullOrBlank() &&
            !remote.sha256.equals(installedApkSha256, ignoreCase = true)
        ) {
            return UpdateCheckResult.UpdateAvailable(remote, isNewBuildOfSameVersion = true)
        }
        return UpdateCheckResult.UpToDate(currentVersionName, currentVersionCode)
    }

    suspend fun checkForUpdate(
        context: Context,
        baseUrl: String = DEFAULT_BASE_URL
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val directory = releaseDirectory(baseUrl)
            val manifestUrl = appendCacheBuster(directory.newBuilder().addPathSegment(MANIFEST_FILENAME).build().toString())
            val req = Request.Builder()
                .url(manifestUrl)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .build()

            val bodyText = httpClient.newCall(req).execute().use { resp ->
                if (!resp.request.url.isHttps) {
                    return@withContext UpdateCheckResult.Error("Update manifest redirected to insecure HTTP URL")
                }
                if (!resp.isSuccessful) {
                    return@withContext UpdateCheckResult.Error("Update server returned HTTP ${resp.code}")
                }
                resp.body?.string().orEmpty()
            }
            if (bodyText.isBlank()) {
                return@withContext UpdateCheckResult.Error("Empty update manifest")
            }

            val remote = parseReleaseManifest(bodyText, directory.toString())
            val (currentCode, currentName) = getInstalledVersion(context)
            val installedSha = computeInstalledApkSha256(context)
            evaluateUpdateAvailability(currentCode, currentName, installedSha, remote)
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: "Unable to reach update server")
        }
    }

    suspend fun downloadUpdateApk(
        context: Context,
        release: RemoteReleaseInfo,
        onProgress: (progress: Float, statusText: String) -> Unit = { _, _ -> }
    ): File = downloadUpdateApk(context.cacheDir, release, httpClient, onProgress)

    internal suspend fun downloadUpdateApk(
        cacheDir: File,
        release: RemoteReleaseInfo,
        client: Call.Factory,
        onProgress: (progress: Float, statusText: String) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        val safeApkUrl = requireHttpsUrl(release.apkUrl, "Update APK URL")
        val expectedSha = requireSha256(release.sha256)

        val updatesDir = File(cacheDir, "updates").apply { mkdirs() }
        val targetFile = File(updatesDir, "un-remarkable-update.apk")
        val tmpFile = File.createTempFile("un-remarkable-update.", ".tmp", updatesDir)

        try {
            val req = Request.Builder()
                .url(appendCacheBuster(safeApkUrl))
                .cacheControl(CacheControl.FORCE_NETWORK)
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.request.url.isHttps) {
                    throw IllegalStateException("Update download redirected to insecure HTTP URL — aborted for safety.")
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Download failed (HTTP ${resp.code})")
                }
                val body = resp.body ?: throw IllegalStateException("Empty download response")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.size
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                val buffer = ByteArray(32 * 1024)
                var lastProgressEmitMs = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastProgressEmitMs >= PROGRESS_THROTTLE_MS) {
                                lastProgressEmitMs = nowMs
                                val fraction = if (totalBytes > 0L) {
                                    (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                } else 0f
                                val dlMb = downloaded / (1024f * 1024f)
                                val totMb = if (totalBytes > 0L) totalBytes / (1024f * 1024f) else 0f
                                val label = if (totMb > 0f) {
                                    String.format(java.util.Locale.US, "Downloading %.1f / %.1f MB...", dlMb, totMb)
                                } else {
                                    String.format(java.util.Locale.US, "Downloading %.1f MB...", dlMb)
                                }
                                onProgress(fraction, label)
                            }
                        }
                    }
                }

                // Always emit final 100% progress
                val finalDlMb = downloaded / (1024f * 1024f)
                val finalTotMb = if (totalBytes > 0L) totalBytes / (1024f * 1024f) else finalDlMb
                val finalLabel = if (finalTotMb > 0f) {
                    String.format(java.util.Locale.US, "Downloading %.1f / %.1f MB...", finalDlMb, finalTotMb)
                } else {
                    String.format(java.util.Locale.US, "Downloading %.1f MB...", finalDlMb)
                }
                onProgress(1f, finalLabel)

                val computedSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!computedSha.equals(expectedSha, ignoreCase = true)) {
                    throw IllegalStateException("Downloaded APK checksum mismatch — aborted for safety.")
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
            targetFile
        } catch (e: Exception) {
            if (tmpFile.exists()) tmpFile.delete()
            throw e
        } finally {
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    fun launchInstaller(context: Context, apkFile: File): InstallLaunchResult {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(permIntent)
                return InstallLaunchResult.NeedsUnknownSourcesPermission
            }

            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            InstallLaunchResult.LaunchedInstaller
        } catch (e: Exception) {
            InstallLaunchResult.Error(e.message ?: "Unable to start Android package installer")
        }
    }

    private fun computeInstalledApkSha256(context: Context): String? {
        return try {
            val sourceApk = File(context.applicationInfo.sourceDir)
            if (!sourceApk.exists() || !sourceApk.canRead()) return null
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            FileInputStream(sourceApk).use { fis ->
                while (true) {
                    val read = fis.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }
    }
}
