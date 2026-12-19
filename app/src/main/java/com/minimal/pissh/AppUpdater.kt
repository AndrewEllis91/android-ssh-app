package com.minimal.pissh

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

const val DEFAULT_GITHUB_REPO = "AndrewEllis91/android-ssh-app"

private val GITHUB_REPO_REGEX = Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$")
private val SAFE_FILENAME_REGEX = Regex("[^A-Za-z0-9._-]")

enum class UpdatePhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    DOWNLOADING,
    READY_TO_INSTALL,
    ERROR
}

data class AppReleaseInfo(
    val tagName: String,
    val releaseName: String,
    val releaseNotes: String,
    val publishedAt: String,
    val assetName: String,
    val assetApiUrl: String,
    val assetSizeBytes: Long,
    val htmlUrl: String
)

data class AppUpdateUiState(
    val isDialogOpen: Boolean = false,
    val currentVersion: String = "",
    val githubRepo: String = DEFAULT_GITHUB_REPO,
    val hasToken: Boolean = false,
    val autoCheckEnabled: Boolean = true,
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val availableRelease: AppReleaseInfo? = null,
    val downloadedApkPath: String? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val errorMessage: String? = null,
    val statusMessage: String? = null
)

fun isValidGithubRepo(repo: String): Boolean {
    val trimmed = repo.trim()
    if (!GITHUB_REPO_REGEX.matches(trimmed)) return false
    val parts = trimmed.split('/')
    return parts.size == 2 &&
        parts[0] != "." && parts[0] != ".." && !parts[0].contains("..") &&
        parts[1] != "." && parts[1] != ".." && !parts[1].contains("..")
}

fun compareVersionNames(remoteTag: String, currentVersion: String): Int {
    val remote = parseVersionComponents(remoteTag)
    val current = parseVersionComponents(currentVersion)

    val maxCoreLen = maxOf(remote.core.size, current.core.size)
    for (i in 0 until maxCoreLen) {
        val rPart = remote.core.getOrElse(i) { 0L }
        val cPart = current.core.getOrElse(i) { 0L }
        if (rPart != cPart) {
            return rPart.compareTo(cPart)
        }
    }

    val rPre = remote.prerelease
    val cPre = current.prerelease
    if (rPre.isEmpty() && cPre.isEmpty()) return 0
    if (rPre.isEmpty()) return 1
    if (cPre.isEmpty()) return -1

    val maxPreLen = maxOf(rPre.size, cPre.size)
    for (i in 0 until maxPreLen) {
        val rId = rPre.getOrNull(i) ?: return -1
        val cId = cPre.getOrNull(i) ?: return 1
        val rNum = rId.toLongOrNull()
        val cNum = cId.toLongOrNull()
        val cmp = when {
            rNum != null && cNum != null -> rNum.compareTo(cNum)
            rNum != null -> -1
            cNum != null -> 1
            else -> rId.compareTo(cId)
        }
        if (cmp != 0) return cmp
    }
    return 0
}

fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean =
    compareVersionNames(remoteTag, currentVersion) > 0

private data class VersionComponents(
    val core: List<Long>,
    val prerelease: List<String>
)

private fun parseVersionComponents(raw: String): VersionComponents {
    val withoutPrefix = raw.trim().removePrefix("v").removePrefix("V")
    val withoutBuild = withoutPrefix.substringBefore('+')
    val corePart = withoutBuild.substringBefore('-')
    val prePart = if (withoutBuild.contains('-')) withoutBuild.substringAfter('-') else ""
    val coreNumbers = corePart.split('.').map { it.trim().toLongOrNull() ?: 0L }
    val preIds = if (prePart.isBlank()) emptyList() else prePart.split('.').filter { it.isNotEmpty() }
    return VersionComponents(core = coreNumbers, prerelease = preIds)
}

fun parseLatestReleaseJson(jsonText: String): Result<AppReleaseInfo> = runCatching {
    val root = JSONObject(jsonText)
    val tagName = root.optString("tag_name", "").trim()
    require(tagName.isNotEmpty()) { "Release is missing tag_name." }

    val releaseName = root.optString("name", "").trim().ifEmpty { tagName }
    val releaseNotes = root.optString("body", "").trim()
    val publishedAt = root.optString("published_at", "").trim()
    val htmlUrl = root.optString("html_url", "").trim()

    val assets = root.optJSONArray("assets")
        ?: error("Release $tagName does not contain any assets.")

    data class CandidateAsset(
        val name: String,
        val apiUrl: String,
        val sizeBytes: Long
    )

    val candidates = mutableListOf<CandidateAsset>()
    for (i in 0 until assets.length()) {
        val asset = assets.optJSONObject(i) ?: continue
        val name = asset.optString("name", "").trim()
        if (!name.endsWith(".apk", ignoreCase = true)) continue
        if (name.contains("-debug", ignoreCase = true) || name.contains("_debug", ignoreCase = true)) continue
        val apiUrl = asset.optString("url", "").trim()
        val size = asset.optLong("size", 0L)
        candidates.add(CandidateAsset(name = name, apiUrl = apiUrl, sizeBytes = size))
    }

    val chosen = candidates.firstOrNull { it.name.startsWith("PiSSH", ignoreCase = true) }
        ?: candidates.firstOrNull()
        ?: error("Release $tagName does not contain a release APK asset.")

    require(chosen.apiUrl.startsWith("https://")) {
        "Release asset URL must use HTTPS."
    }

    AppReleaseInfo(
        tagName = tagName,
        releaseName = releaseName,
        releaseNotes = releaseNotes,
        publishedAt = publishedAt,
        assetName = chosen.name,
        assetApiUrl = chosen.apiUrl,
        assetSizeBytes = chosen.sizeBytes.coerceAtLeast(0L),
        htmlUrl = htmlUrl
    )
}

fun formatByteSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
        safe >= 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
        else -> "$safe B"
    }
}

object AppUpdater {
    private const val UPDATES_DIR_NAME = "updates"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val GITHUB_API_VERSION = "2022-11-28"
    private const val PROGRESS_EMIT_STEP_BYTES = 64L * 1024L
    private const val BUFFER_SIZE_BYTES = 16 * 1024

    suspend fun fetchLatestRelease(
        repo: String,
        token: String,
        currentVersion: String
    ): Result<AppReleaseInfo> = withContext(Dispatchers.IO) {
        val trimmedRepo = repo.trim()
        val trimmedToken = token.trim()
        if (!isValidGithubRepo(trimmedRepo)) {
            return@withContext Result.failure(
                IllegalArgumentException("Invalid GitHub repository. Use owner/repo format.")
            )
        }
        if (trimmedToken.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Add a GitHub Personal Access Token to check for updates.")
            )
        }

        var connection: HttpURLConnection? = null
        try {
            val url = URL("https://api.github.com/repos/$trimmedRepo/releases/latest")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Authorization", "Bearer $trimmedToken")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", GITHUB_API_VERSION)
                setRequestProperty("User-Agent", userAgent(currentVersion))
            }

            val code = connection.responseCode
            when (code) {
                HttpURLConnection.HTTP_OK -> {
                    val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    parseLatestReleaseJson(body)
                }
                HttpURLConnection.HTTP_UNAUTHORIZED -> Result.failure(
                    IllegalStateException("GitHub token is invalid or expired.")
                )
                HttpURLConnection.HTTP_FORBIDDEN -> {
                    val remaining = connection.getHeaderField("X-RateLimit-Remaining")
                    val message = if (remaining == "0") {
                        "GitHub API rate limit reached. Try again later."
                    } else {
                        "GitHub access denied (HTTP 403). Verify your token has read-only Contents access."
                    }
                    Result.failure(IllegalStateException(message))
                }
                HttpURLConnection.HTTP_NOT_FOUND -> Result.failure(
                    IllegalStateException(
                        "Repository or published release not found (HTTP 404). Verify the repo name, ensure a release is published, and check token Contents (read-only) access."
                    )
                )
                else -> Result.failure(
                    IllegalStateException("GitHub API error (HTTP $code).")
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    suspend fun downloadReleaseApk(
        release: AppReleaseInfo,
        token: String,
        cacheDir: File,
        currentVersion: String,
        onProgress: (Long, Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val trimmedToken = token.trim()
        if (!release.assetApiUrl.startsWith("https://")) {
            return@withContext Result.failure(
                IllegalArgumentException("Release asset URL must use HTTPS.")
            )
        }
        if (trimmedToken.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Add a GitHub Personal Access Token to download updates.")
            )
        }

        val updatesDir = File(cacheDir, UPDATES_DIR_NAME)
        if (!updatesDir.exists() && !updatesDir.mkdirs()) {
            return@withContext Result.failure(
                IllegalStateException("Unable to create update cache directory.")
            )
        }
        cleanupOldUpdateApks(cacheDir)

        val safeName = sanitizeApkFileName(release.assetName)
        val finalFile = File(updatesDir, safeName)
        val partFile = File(updatesDir, "$safeName.part")

        var apiConnection: HttpURLConnection? = null
        var downloadConnection: HttpURLConnection? = null
        try {
            // Do not auto-follow redirects on the authenticated API call: GitHub responds with
            // a 302 to a pre-signed object storage URL that rejects forwarded Authorization headers.
            apiConnection = (URL(release.assetApiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Authorization", "Bearer $trimmedToken")
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("X-GitHub-Api-Version", GITHUB_API_VERSION)
                setRequestProperty("User-Agent", userAgent(currentVersion))
            }

            val firstCode = apiConnection.responseCode
            val activeConnection: HttpURLConnection = when (firstCode) {
                HttpURLConnection.HTTP_OK -> apiConnection
                301, 302, 303, 307, 308 -> {
                    val location = apiConnection.getHeaderField("Location")?.trim().orEmpty()
                    if (!location.startsWith("https://")) {
                        return@withContext Result.failure(
                            IllegalStateException("Invalid redirect URL received from GitHub.")
                        )
                    }
                    apiConnection.disconnect()
                    apiConnection = null

                    val redirected = (URL(location).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = CONNECT_TIMEOUT_MS
                        readTimeout = READ_TIMEOUT_MS
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", userAgent(currentVersion))
                    }
                    downloadConnection = redirected

                    val redirectedCode = redirected.responseCode
                    if (redirectedCode != HttpURLConnection.HTTP_OK) {
                        return@withContext Result.failure(
                            IllegalStateException("Failed to download APK (HTTP $redirectedCode).")
                        )
                    }
                    redirected
                }
                HttpURLConnection.HTTP_UNAUTHORIZED -> {
                    return@withContext Result.failure(
                        IllegalStateException("GitHub token is invalid or expired.")
                    )
                }
                else -> {
                    return@withContext Result.failure(
                        IllegalStateException("Failed to download APK (HTTP $firstCode).")
                    )
                }
            }

            val contentLength = activeConnection.contentLengthLong
            val totalBytes = if (contentLength > 0L) contentLength else release.assetSizeBytes

            var downloaded = 0L
            var lastReportedBytes = -1L
            onProgress(0L, totalBytes)

            activeConnection.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE_BYTES)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (lastReportedBytes < 0L || downloaded - lastReportedBytes >= PROGRESS_EMIT_STEP_BYTES) {
                            lastReportedBytes = downloaded
                            onProgress(downloaded, totalBytes)
                        }
                    }
                    output.flush()
                }
            }

            if (downloaded <= 0L) {
                partFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("Downloaded APK file was empty.")
                )
            }

            onProgress(downloaded, maxOf(totalBytes, downloaded))

            if (finalFile.exists() && !finalFile.delete()) {
                partFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("Unable to replace previous downloaded APK.")
                )
            }
            if (!partFile.renameTo(finalFile)) {
                partFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("Unable to finalize downloaded APK file.")
                )
            }

            Result.success(finalFile)
        } catch (e: CancellationException) {
            runCatching { partFile.delete() }
            throw e
        } catch (e: Exception) {
            runCatching { partFile.delete() }
            Result.failure(e)
        } finally {
            apiConnection?.disconnect()
            downloadConnection?.disconnect()
        }
    }

    fun cleanupOldUpdateApks(cacheDir: File) {
        runCatching {
            val updatesDir = File(cacheDir, UPDATES_DIR_NAME)
            if (!updatesDir.exists()) return
            updatesDir.listFiles()?.forEach { file ->
                if (file.isFile && (file.name.endsWith(".apk", ignoreCase = true) || file.name.endsWith(".part", ignoreCase = true))) {
                    file.delete()
                }
            }
        }
    }

    fun getInstalledVersionName(context: Context): String = runCatching {
        val pm = context.packageManager
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        packageInfo.versionName?.takeIf { it.isNotBlank() } ?: "0.0.0"
    }.getOrDefault("0.0.0")

    fun createInstallApkIntent(context: Context, apkFile: File): Intent {
        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun userAgent(currentVersion: String): String =
        "PiSSH-Android/${currentVersion.ifBlank { "1.0" }}"

    private fun sanitizeApkFileName(rawName: String): String {
        val cleaned = rawName.trim().replace(SAFE_FILENAME_REGEX, "_").trim('_')
        val base = cleaned.ifBlank { "PiSSH-update.apk" }
        return if (base.endsWith(".apk", ignoreCase = true)) base else "$base.apk"
    }
}
