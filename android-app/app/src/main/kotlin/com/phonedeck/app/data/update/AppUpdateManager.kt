package com.phonedeck.app.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        return patch.compareTo(other.patch)
    }

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        fun parse(raw: String): SemVer? {
            val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore("-")
            val parts = cleaned.split(".")
            if (parts.size !in 2..3) return null
            val maj = parts[0].toIntOrNull() ?: return null
            val min = parts[1].toIntOrNull() ?: return null
            val pat = if (parts.size == 3) (parts[2].toIntOrNull() ?: return null) else 0
            if (maj < 0 || min < 0 || pat < 0) return null
            return SemVer(maj, min, pat)
        }
    }
}

data class AndroidReleaseUpdate(
    val version: SemVer,
    val tagName: String,
    val releaseUrl: String,
    val apkName: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val checksumsUrl: String?
)

sealed interface AppUpdateUiState {
    data object Idle : AppUpdateUiState
    data class Available(val update: AndroidReleaseUpdate) : AppUpdateUiState
    data class Downloading(val version: String, val progress: Float) : AppUpdateUiState
    data class ReadyToInstall(val version: String, val apkFile: File) : AppUpdateUiState
    data class Error(val message: String, val retryUpdate: AndroidReleaseUpdate? = null) : AppUpdateUiState
}

@Serializable
private data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String,
    @SerialName("html_url") val htmlUrl: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<AssetDto> = emptyList()
) {
    @Serializable
    data class AssetDto(
        val name: String,
        val size: Long = 0L,
        @SerialName("browser_download_url") val downloadUrl: String
    )
}

object ReleaseUpdateParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseLatest(jsonText: String, currentVersion: SemVer): AndroidReleaseUpdate? {
        val dto = json.decodeFromString(GitHubReleaseDto.serializer(), jsonText)
        if (dto.draft || dto.prerelease) return null
        val latest = SemVer.parse(dto.tagName) ?: return null
        if (latest <= currentVersion) return null

        val apk = dto.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) } ?: return null
        val sums = dto.assets.firstOrNull { it.name.equals("SHA256SUMS.txt", ignoreCase = true) }

        return AndroidReleaseUpdate(
            version = latest,
            tagName = dto.tagName,
            releaseUrl = dto.htmlUrl,
            apkName = apk.name,
            apkUrl = apk.downloadUrl,
            apkSizeBytes = apk.size,
            checksumsUrl = sums?.downloadUrl
        )
    }

    fun parseChecksums(text: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val spaceIdx = trimmed.indexOfFirst { it == ' ' || it == '\t' }
            if (spaceIdx <= 0) continue
            val digest = trimmed.substring(0, spaceIdx).lowercase()
            val name = trimmed.substring(spaceIdx).trim().removePrefix("*")
            if (digest.length == 64 && name.isNotEmpty()) {
                map[name] = digest
            }
        }
        return map
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyDigest(file: File, fileName: String, checksumsText: String): Boolean {
        val expected = parseChecksums(checksumsText)[fileName] ?: return false
        return sha256Hex(file) == expected
    }
}

class AppUpdateManager(
    private val context: Context,
    private val repo: String = "akshat2474/PhoneDeck"
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _state = MutableStateFlow<AppUpdateUiState>(AppUpdateUiState.Idle)
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    fun currentVersion(): SemVer {
        val raw = runCatching {
            val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
            pkg.versionName ?: "1.0.0"
        }.getOrDefault("1.0.0")
        return SemVer.parse(raw) ?: SemVer(1, 0, 0)
    }

    fun checkForUpdateSilently() {
        if (_state.value is AppUpdateUiState.Downloading) return
        scope.launch {
            runCatching {
                val current = currentVersion()
                val req = Request.Builder()
                    .url("https://api.github.com/repos/$repo/releases/latest")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "PhoneDeck-Android/$current")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string() ?: return@use
                    val update = ReleaseUpdateParser.parseLatest(body, current)
                    if (update != null) {
                        _state.value = AppUpdateUiState.Available(update)
                    }
                }
            }
        }
    }

    fun downloadAndInstall(update: AndroidReleaseUpdate) {
        if (_state.value is AppUpdateUiState.Downloading) return
        val versionLabel = update.version.toString()
        _state.value = AppUpdateUiState.Downloading(versionLabel, 0f)

        scope.launch {
            try {
                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                val targetFile = File(updatesDir, update.apkName)
                if (targetFile.exists()) targetFile.delete()

                val req = Request.Builder()
                    .url(update.apkUrl)
                    .header("User-Agent", "PhoneDeck-Android")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Download failed (HTTP ${resp.code})")
                    val body = resp.body ?: error("Empty APK response")
                    val total = body.contentLength().takeIf { it > 0 } ?: update.apkSizeBytes.coerceAtLeast(1L)
                    var downloaded = 0L
                    var lastEmit = -1f
                    body.byteStream().use { input ->
                        targetFile.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                output.write(buf, 0, n)
                                downloaded += n
                                val pct = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 0.99f)
                                if (pct - lastEmit >= 0.02f) {
                                    lastEmit = pct
                                    _state.value = AppUpdateUiState.Downloading(versionLabel, pct)
                                }
                            }
                        }
                    }
                }

                val sumsUrl = update.checksumsUrl
                if (!sumsUrl.isNullOrBlank()) {
                    val sumsReq = Request.Builder()
                        .url(sumsUrl)
                        .header("User-Agent", "PhoneDeck-Android")
                        .build()
                    val sumsText = client.newCall(sumsReq).execute().use { resp ->
                        if (!resp.isSuccessful) error("Could not fetch SHA256SUMS.txt")
                        resp.body?.string() ?: error("Empty SHA256SUMS.txt")
                    }
                    if (!ReleaseUpdateParser.verifyDigest(targetFile, update.apkName, sumsText)) {
                        targetFile.delete()
                        error("SHA-256 verification failed")
                    }
                }

                _state.value = AppUpdateUiState.ReadyToInstall(versionLabel, targetFile)
                launchPackageInstaller(targetFile)
            } catch (t: Throwable) {
                _state.value = AppUpdateUiState.Error(t.message ?: "Update failed", update)
            }
        }
    }

    fun launchPackageInstaller(apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settingsIntent)
            return
        }

        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(installIntent)
    }

    fun dismiss() {
        _state.value = AppUpdateUiState.Idle
    }

    fun shutdown() {
        scope.cancel()
    }
}
