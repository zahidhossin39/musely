package com.musely.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val UPDATES_CACHE_DIR = "updates"
private const val UPDATER_USER_AGENT = "Musely-Android-Updater"
private const val UPDATE_CONNECT_TIMEOUT_MS = 15_000
private const val UPDATE_READ_TIMEOUT_MS = 30_000
private const val PROGRESS_EMIT_INTERVAL_MS = 150L
private const val DOWNLOAD_BUFFER_BYTES = 64 * 1024
private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
private val SAFE_VERSION_REGEX = Regex("[^A-Za-z0-9._-]")
private val APK_VERSION_REGEX = Regex("^musely-(.+)\\.apk$", RegexOption.IGNORE_CASE)

/** Live state for downloading, verifying, and installing a GitHub release APK inside Musely. */
sealed interface UpdateInstallState {
    data object Idle : UpdateInstallState

    data class Downloading(
        val info: UpdateInfo,
        val gotBytes: Long,
        val totalBytes: Long,
    ) : UpdateInstallState

    data class Verifying(val info: UpdateInfo) : UpdateInstallState

    data class NeedsPermission(
        val info: UpdateInfo,
        val apkFileName: String,
    ) : UpdateInstallState

    data class ReadyToInstall(
        val info: UpdateInfo,
        val apkFileName: String,
    ) : UpdateInstallState

    data class Error(
        val info: UpdateInfo,
        val message: String,
    ) : UpdateInstallState
}

/** Validates that an update download URL uses HTTPS. */
internal fun isValidApkDownloadUrl(url: String): Boolean {
    val trimmed = url.trim()
    return trimmed.startsWith("https://", ignoreCase = true) && trimmed.length > "https://".length
}

/** Produces a safe single-segment cache filename like `"musely-4.2.0.apk"`. */
internal fun sanitizeApkFileName(version: String): String {
    val cleaned = version.trim()
        .removePrefix("v")
        .removePrefix("V")
        .replace(SAFE_VERSION_REGEX, "_")
        .trim('.', '_')
        .ifEmpty { "latest" }
    return "musely-$cleaned.apk"
}

/** Parses the first token of a `sha256sum` file or bare digest string into lowercase hex. */
internal fun parseExpectedSha256(text: String): String? {
    val token = text.trim().lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
        ?.split(Regex("\\s+"))
        ?.firstOrNull()
        ?: return null
    return token.lowercase(Locale.ROOT).takeIf { SHA256_REGEX.matches(it) }
}

/** Constant-time normalized comparison between an expected and computed SHA-256 hex digest. */
internal fun sha256Matches(expectedHex: String?, actualHex: String): Boolean {
    val expected = expectedHex?.trim()?.lowercase(Locale.ROOT) ?: return false
    val actual = actualHex.trim().lowercase(Locale.ROOT)
    if (!SHA256_REGEX.matches(expected) || !SHA256_REGEX.matches(actual)) return false
    return MessageDigest.isEqual(
        expected.toByteArray(Charsets.US_ASCII),
        actual.toByteArray(Charsets.US_ASCII),
    )
}

/** Computes the lowercase SHA-256 hex digest of [file] using a streaming buffer. */
internal fun computeSha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
    file.inputStream().use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString(separator = "") { "%02x".format(Locale.ROOT, it) }
}

/** Formats download progress such as `"4.2 / 12.4 MB · 34%"` or `"4.2 MB"`. */
internal fun formatUpdateByteProgress(gotBytes: Long, totalBytes: Long): String {
    val safeGot = gotBytes.coerceAtLeast(0L)
    if (totalBytes <= 0L) {
        return if (safeGot <= 0L) "Starting…" else formatMb(safeGot)
    }
    val pct = ((safeGot.toDouble() / totalBytes.toDouble()) * 100.0).toInt().coerceIn(0, 100)
    return "${formatMb(safeGot)} / ${formatMb(totalBytes)} · $pct%"
}

private fun formatMb(bytes: Long): String {
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return "%.1f MB".format(Locale.US, mb)
}

/** True when returning from Android's install-permission screen should auto-open the installer. */
internal fun shouldAutoResumeInstall(
    state: UpdateInstallState,
    awaitingPermissionReturn: Boolean,
    canInstallPackages: Boolean,
): Boolean = awaitingPermissionReturn && canInstallPackages && state is UpdateInstallState.NeedsPermission

/** Deletes partial files and cached APKs whose version is already installed or older. */
internal fun cleanupStaleUpdateFiles(
    updatesDir: File,
    installedVersion: String,
    preserveFileName: String? = null,
) {
    if (!updatesDir.isDirectory) return
    val files = updatesDir.listFiles() ?: return
    for (file in files) {
        if (!file.isFile) continue
        if (preserveFileName != null && file.name == preserveFileName) continue
        if (file.name.endsWith(".part", ignoreCase = true)) {
            file.delete()
            continue
        }
        val match = APK_VERSION_REGEX.matchEntire(file.name)
        val cachedVersion = match?.groupValues?.getOrNull(1)
        if (cachedVersion == null || !isNewerVersion(installedVersion, cachedVersion)) {
            file.delete()
        }
    }
}

/**
 * In-app APK updater modeled after Cadence's Android updater with SHA-256 verification,
 * immediate stream cancellation, scoped `FileProvider` handoff, and auto-resume after
 * granting Android's one-time install permission.
 */
object InAppUpdater {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "musely-updater").apply { isDaemon = true }
    }
    private val cancelExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "musely-updater-cancel").apply { isDaemon = true }
    }
    private val runCounter = AtomicLong(0L)

    @Volatile
    private var activeConnection: HttpURLConnection? = null

    @Volatile
    private var awaitingPermissionReturn: Boolean = false

    private val _state = MutableStateFlow<UpdateInstallState>(UpdateInstallState.Idle)
    val state: StateFlow<UpdateInstallState> = _state.asStateFlow()

    private val _dismissedVersion = MutableStateFlow<String?>(null)
    val dismissedVersion: StateFlow<String?> = _dismissedVersion.asStateFlow()

    private fun isLive(runId: Long): Boolean = runCounter.get() == runId

    private fun updatesDir(context: Context): File =
        File(context.applicationContext.cacheDir, UPDATES_CACHE_DIR).apply { mkdirs() }

    /** Removes leftover `.part` files and APKs already installed on this device. */
    fun cleanupStaleApks(context: Context, installedVersion: String) {
        val currentState = _state.value
        if (currentState is UpdateInstallState.Downloading || currentState is UpdateInstallState.Verifying) {
            return
        }
        val appContext = context.applicationContext
        val preserved = when (currentState) {
            is UpdateInstallState.NeedsPermission -> currentState.apkFileName
            is UpdateInstallState.ReadyToInstall -> currentState.apkFileName
            else -> null
        }
        executor.execute {
            cleanupStaleUpdateFiles(updatesDir(appContext), installedVersion, preserveFileName = preserved)
        }
    }

    /** Hides the floating update banner for [version] during this app session. */
    fun dismissBanner(version: String) {
        _dismissedVersion.value = version
    }

    /** Resets a non-active error back to idle when dismissed. */
    fun clearError() {
        if (_state.value is UpdateInstallState.Error) {
            _state.value = UpdateInstallState.Idle
        }
    }

    /** Checks whether Android allows Musely to launch the package installer. */
    fun canRequestPackageInstalls(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.applicationContext.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    /** Opens Android's per-app "Install unknown apps" toggle screen. */
    fun openInstallPermissionSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        awaitingPermissionReturn = true
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            awaitingPermissionReturn = false
            false
        }
    }

    /** Automatically launches the installer once when returning from the permission screen. */
    fun onAppResumed(context: Context) {
        val current = _state.value
        if (!shouldAutoResumeInstall(current, awaitingPermissionReturn, canRequestPackageInstalls(context))) {
            return
        }
        awaitingPermissionReturn = false
        val pending = current as UpdateInstallState.NeedsPermission
        launchInstaller(context, pending.info, pending.apkFileName)
    }

    /** Cancels an active download immediately and removes partial files. */
    fun cancel() {
        runCounter.incrementAndGet()
        awaitingPermissionReturn = false
        val conn = activeConnection
        activeConnection = null
        if (conn != null) {
            // Disconnect off the main thread to avoid NetworkOnMainThreadException.
            cancelExecutor.execute { runCatching { conn.disconnect() } }
        }
        _state.value = UpdateInstallState.Idle
    }

    /** Downloads [info], verifies its SHA-256 checksum if published, and starts installation. */
    fun startUpdate(context: Context, info: UpdateInfo) {
        if (!isValidApkDownloadUrl(info.apkUrl)) {
            _state.value = UpdateInstallState.Error(info, "Invalid update download URL.")
            return
        }
        val appContext = context.applicationContext
        val runId = runCounter.incrementAndGet()
        awaitingPermissionReturn = false
        _dismissedVersion.value = null
        val fileName = sanitizeApkFileName(info.version)
        _state.value = UpdateInstallState.Downloading(info, gotBytes = 0L, totalBytes = -1L)

        executor.execute {
            val dir = updatesDir(appContext)
            val target = File(dir, fileName)
            val part = File(dir, "$fileName.part")
            try {
                // Reuse an already-downloaded APK if it passes integrity checks.
                if (target.isFile && target.length() > 0L) {
                    when (val check = verifyOrSkipSha256(runId, info, target)) {
                        Sha256CheckResult.Verified,
                        Sha256CheckResult.Skipped,
                        -> {
                            if (!isLive(runId)) return@execute
                            launchInstaller(appContext, info, fileName)
                            return@execute
                        }
                        Sha256CheckResult.Mismatch -> target.delete()
                        Sha256CheckResult.Unavailable -> {
                            // Fall through to re-check or let user retry when network is back.
                            if (!isLive(runId)) return@execute
                            _state.value = UpdateInstallState.Error(
                                info,
                                "Couldn't verify the update checksum. Check your connection and try again.",
                            )
                            return@execute
                        }
                    }
                }
                if (!isLive(runId)) return@execute

                // Clean out older cached APKs before downloading the new version.
                dir.listFiles()?.forEach { existing ->
                    if (existing.isFile && existing.name != target.name) existing.delete()
                }

                downloadToPartFile(runId, info, part)
                if (!isLive(runId)) {
                    part.delete()
                    return@execute
                }

                when (verifyOrSkipSha256(runId, info, part)) {
                    Sha256CheckResult.Verified,
                    Sha256CheckResult.Skipped,
                    -> Unit
                    Sha256CheckResult.Mismatch -> {
                        part.delete()
                        if (isLive(runId)) {
                            _state.value = UpdateInstallState.Error(
                                info,
                                "Downloaded update failed its SHA-256 integrity check.",
                            )
                        }
                        return@execute
                    }
                    Sha256CheckResult.Unavailable -> {
                        part.delete()
                        if (isLive(runId)) {
                            _state.value = UpdateInstallState.Error(
                                info,
                                "Couldn't verify the update checksum. Check your connection and try again.",
                            )
                        }
                        return@execute
                    }
                }
                if (!isLive(runId)) {
                    part.delete()
                    return@execute
                }

                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.delete()
                    throw IllegalStateException("Couldn't save the downloaded update.")
                }

                launchInstaller(appContext, info, fileName)
            } catch (e: Exception) {
                part.delete()
                if (!isLive(runId)) return@execute
                _state.value = UpdateInstallState.Error(
                    info,
                    e.message?.takeIf { it.isNotBlank() } ?: "Download failed. Check your connection and try again.",
                )
            } finally {
                activeConnection = null
            }
        }
    }

    /** Re-opens the system installer (or permission screen) for an already-downloaded APK. */
    fun retryInstall(context: Context, info: UpdateInfo, fileName: String) {
        val target = File(updatesDir(context), fileName)
        if (!target.isFile || target.length() <= 0L) {
            startUpdate(context, info)
            return
        }
        launchInstaller(context, info, fileName)
    }

    private fun downloadToPartFile(runId: Long, info: UpdateInfo, part: File) {
        val conn = openDownloadConnection(info.apkUrl)
        activeConnection = conn
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Download failed (HTTP $code)")
            }
            val total = conn.contentLengthLong
            var got = 0L
            var lastEmitMs = 0L
            _state.value = UpdateInstallState.Downloading(info, gotBytes = 0L, totalBytes = total)
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                    while (true) {
                        if (!isLive(runId)) return
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        got += read
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastEmitMs >= PROGRESS_EMIT_INTERVAL_MS || (total > 0L && got >= total)) {
                            lastEmitMs = now
                            _state.value = UpdateInstallState.Downloading(info, gotBytes = got, totalBytes = total)
                        }
                    }
                }
            }
        } finally {
            if (activeConnection === conn) activeConnection = null
            conn.disconnect()
        }
    }

    private enum class Sha256CheckResult {
        Verified,
        Skipped,
        Mismatch,
        Unavailable,
    }

    /**
     * Fetches and verifies the published `.sha256` file when the release includes one.
     * Skips only when no `.sha256` asset exists on the release.
     */
    private fun verifyOrSkipSha256(runId: Long, info: UpdateInfo, file: File): Sha256CheckResult {
        val shaUrl = info.sha256Url ?: return Sha256CheckResult.Skipped
        if (!isValidApkDownloadUrl(shaUrl)) return Sha256CheckResult.Skipped
        if (!isLive(runId)) return Sha256CheckResult.Unavailable
        _state.value = UpdateInstallState.Verifying(info)
        val expectedText = fetchExpectedSha256Text(shaUrl) ?: return Sha256CheckResult.Unavailable
        val expectedHex = parseExpectedSha256(expectedText) ?: return Sha256CheckResult.Mismatch
        val actualHex = computeSha256Hex(file)
        return if (sha256Matches(expectedHex, actualHex)) {
            Sha256CheckResult.Verified
        } else {
            Sha256CheckResult.Mismatch
        }
    }

    private fun fetchExpectedSha256Text(url: String): String? {
        val conn = openDownloadConnection(url)
        activeConnection = conn
        return try {
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            if (activeConnection === conn) activeConnection = null
            conn.disconnect()
        }
    }

    private fun launchInstaller(context: Context, info: UpdateInfo, fileName: String) {
        if (!canRequestPackageInstalls(context)) {
            _state.value = UpdateInstallState.NeedsPermission(info, fileName)
            openInstallPermissionSettings(context)
            return
        }
        val file = File(updatesDir(context), fileName)
        if (!file.isFile || file.length() <= 0L) {
            _state.value = UpdateInstallState.Error(info, "Update file is missing. Tap Try again to re-download.")
            return
        }
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            _state.value = UpdateInstallState.ReadyToInstall(info, fileName)
        } catch (e: Exception) {
            _state.value = UpdateInstallState.Error(
                info,
                e.message?.takeIf { it.isNotBlank() } ?: "Couldn't open Android's installer.",
            )
        }
    }

    private fun openDownloadConnection(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = UPDATE_CONNECT_TIMEOUT_MS
            readTimeout = UPDATE_READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UPDATER_USER_AGENT)
        }
}
