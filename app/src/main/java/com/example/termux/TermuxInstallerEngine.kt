package com.example.termux

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.core.content.FileProvider
import com.example.data.MayaWorkspaceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

data class OfficialApkReleaseAsset(
    val tagName: String,
    val assetName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val expectedSha256: String? = null,
    val variantLabel: String = "github-debug",
    val htmlReleaseUrl: String
)

data class ApkVerificationResult(
    val isValid: Boolean,
    val packageName: String,
    val versionName: String,
    val signingCertSha256: String,
    val fileSha256: String,
    val digestMatched: Boolean?,
    val signingCompatibleWithTermux: Boolean?,
    val reason: String
)

data class ApkDownloadProgress(
    val label: String,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val isDownloading: Boolean = false
) {
    val percent: Int
        get() = if (totalBytes > 0L) ((bytesDownloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
}

/**
 * Official Termux & Termux:API APK Discovery, Verifier, and Android Installer Bridge.
 *
 * Security & Android policy invariants:
 * - Only contacts official GitHub API/release hosts over HTTPS (`api.github.com`, `github.com`,
 *   `objects.githubusercontent.com`, `release-assets.githubusercontent.com`).
 * - Matches device ABI (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) and keeps consistent
 *   GitHub signing variants between `com.termux` and `com.termux.api`.
 * - Verifies downloaded APK package name, archive readability, optional SHA-256 digest from
 *   GitHub metadata, and signing-certificate match against already-installed Termux.
 * - Always launches Android's official system package installer dialog — never bypasses user consent.
 */
class TermuxInstallerEngine(
    private val context: Context,
    private val workspace: MayaWorkspaceManager
) {
    companion object {
        const val TERMUX_RELEASE_API = "https://api.github.com/repos/termux/termux-app/releases/latest"
        const val TERMUX_API_RELEASE_API = "https://api.github.com/repos/termux/termux-api/releases/latest"
        const val MIN_DOWNLOAD_HEADROOM_BYTES = 300L * 1024L * 1024L
        private const val MAX_APK_BYTES = 250L * 1024L * 1024L
        private const val MAX_REDIRECTS = 5

        val ALLOWED_DOWNLOAD_HOSTS = setOf(
            "api.github.com",
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
        )

        fun isAllowedHttpsUrl(rawUrl: String): Boolean = runCatching {
            val url = URL(rawUrl)
            url.protocol.equals("https", ignoreCase = true) &&
                url.host.lowercase(Locale.ROOT) in ALLOWED_DOWNLOAD_HOSTS
        }.getOrDefault(false)

        /**
         * Pure function for selecting the best matching official APK asset for a target ABI.
         * Prefers the official `github-debug` variant consistently across Termux & Termux:API
         * so both share the exact same GitHub release signing key.
         */
        fun selectBestReleaseAsset(
            releaseJson: String,
            supportedAbis: List<String>,
            isApiAddon: Boolean
        ): OfficialApkReleaseAsset? {
            val root = runCatching { JSONObject(releaseJson) }.getOrNull() ?: return null
            val tag = root.optString("tag_name").ifBlank { "latest" }
            val htmlUrl = root.optString("html_url").ifBlank {
                if (isApiAddon) TermuxBridge.OFFICIAL_TERMUX_API_RELEASES_URL
                else TermuxBridge.OFFICIAL_TERMUX_RELEASES_URL
            }
            val assets = root.optJSONArray("assets") ?: JSONArray()
            val candidates = mutableListOf<OfficialApkReleaseAsset>()

            for (i in 0 until assets.length()) {
                val obj = assets.optJSONObject(i) ?: continue
                val name = obj.optString("name")
                val url = obj.optString("browser_download_url")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                if (!isAllowedHttpsUrl(url)) continue
                val rawDigest = obj.optString("digest").trim()
                val sha256 = rawDigest.removePrefix("sha256:")
                    .takeIf { rawDigest.startsWith("sha256:", ignoreCase = true) && it.length == 64 }
                val variant = when {
                    name.contains("github-debug", ignoreCase = true) -> "github-debug"
                    name.contains("apt-android-7", ignoreCase = true) -> "apt-android-7"
                    name.contains("fdroid", ignoreCase = true) -> "fdroid"
                    else -> "official-github"
                }
                candidates += OfficialApkReleaseAsset(
                    tagName = tag,
                    assetName = name,
                    downloadUrl = url,
                    sizeBytes = obj.optLong("size", 0L),
                    expectedSha256 = sha256,
                    variantLabel = variant,
                    htmlReleaseUrl = htmlUrl
                )
            }
            if (candidates.isEmpty()) return null

            // Prefer non-fdroid official GitHub release assets so signing matches across addons.
            val githubPool = candidates.filterNot { it.variantLabel == "fdroid" }.ifEmpty { candidates }
            if (isApiAddon) {
                return githubPool.firstOrNull { it.assetName.contains("github-debug", ignoreCase = true) }
                    ?: githubPool.firstOrNull { it.assetName.contains("universal", ignoreCase = true) }
                    ?: githubPool.firstOrNull()
            }

            for (abi in supportedAbis) {
                val exact = githubPool.firstOrNull {
                    it.assetName.contains("github-debug", ignoreCase = true) &&
                        it.assetName.contains(abi, ignoreCase = true)
                }
                if (exact != null) return exact
            }
            for (abi in supportedAbis) {
                val exactAbi = githubPool.firstOrNull { it.assetName.contains(abi, ignoreCase = true) }
                if (exactAbi != null) return exactAbi
            }
            return githubPool.firstOrNull {
                it.assetName.contains("github-debug", ignoreCase = true) &&
                    it.assetName.contains("universal", ignoreCase = true)
            } ?: githubPool.firstOrNull { it.assetName.contains("universal", ignoreCase = true) }
                ?: githubPool.firstOrNull()
        }
    }

    suspend fun fetchLatestOfficialAsset(
        isApiAddon: Boolean,
        supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList()
    ): Result<OfficialApkReleaseAsset> = withContext(Dispatchers.IO) {
        val apiUrl = if (isApiAddon) TERMUX_API_RELEASE_API else TERMUX_RELEASE_API
        if (!isAllowedHttpsUrl(apiUrl)) {
            return@withContext Result.failure(SecurityException("Blocked non-official release endpoint."))
        }
        runCatching {
            val body = openAllowedConnection(apiUrl) { conn ->
                conn.requestMethod = "GET"
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "MayaAI-Android")
                val code = conn.responseCode
                if (code !in 200..299) {
                    error("GitHub Releases API returned HTTP $code")
                }
                conn.inputStream.bufferedReader().use { it.readText() }
            }
            selectBestReleaseAsset(body, supportedAbis, isApiAddon)
                ?: error("No compatible official APK asset found for ABI ${supportedAbis.firstOrNull() ?: "unknown"}")
        }
    }

    suspend fun downloadOfficialApk(
        asset: OfficialApkReleaseAsset,
        onProgress: (ApkDownloadProgress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!isAllowedHttpsUrl(asset.downloadUrl)) {
            return@withContext Result.failure(SecurityException("Blocked untrusted download host."))
        }
        if (asset.sizeBytes > MAX_APK_BYTES) {
            return@withContext Result.failure(IllegalStateException("Unexpected APK size (${asset.sizeBytes} bytes)."))
        }
        val availableBytes = runCatching { StatFs(Environment.getDataDirectory().path).availableBytes }.getOrDefault(0L)
        if (availableBytes in 1 until MIN_DOWNLOAD_HEADROOM_BYTES) {
            return@withContext Result.failure(IllegalStateException("Low storage (<300 MB free). Free space before installing Termux."))
        }

        val setupDir = workspace.resolveFolder("Termux/Setup")
        val safeName = MayaWorkspaceManager.safeFileName(asset.assetName).let {
            if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk"
        }
        val tempFile = File(setupDir, "$safeName.part")
        val finalFile = File(setupDir, safeName)

        runCatching {
            if (tempFile.exists()) tempFile.delete()
            val conn = openRedirectSafeDownload(asset.downloadUrl)
            try {
                val total = conn.contentLengthLong.takeIf { it > 0L } ?: asset.sizeBytes
                var downloaded = 0L
                val buf = ByteArray(16 * 1024)
                var lastEmit = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            downloaded += read
                            if (downloaded > MAX_APK_BYTES) {
                                error("Downloaded file exceeded safe APK size ceiling.")
                            }
                            output.write(buf, 0, read)
                            val now = System.currentTimeMillis()
                            if (now - lastEmit > 150L || (total > 0 && downloaded >= total)) {
                                lastEmit = now
                                onProgress(ApkDownloadProgress(asset.assetName, downloaded, total, isDownloading = true))
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            if (tempFile.length() < 100_000L) {
                error("Downloaded APK appears incomplete (${tempFile.length()} bytes).")
            }
            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }
            onProgress(ApkDownloadProgress(asset.assetName, finalFile.length(), finalFile.length(), isDownloading = false))
            finalFile
        }.onFailure {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    fun verifyDownloadedApk(
        apkFile: File,
        expectedPackage: String,
        expectedSha256: String?,
        installedTermuxCertSha256: String?
    ): ApkVerificationResult {
        if (!apkFile.exists() || apkFile.length() < 100_000L) {
            return ApkVerificationResult(false, "", "", "", "", null, null, "APK file missing or truncated.")
        }
        val fileHash = computeFileSha256(apkFile)
        val digestMatch = expectedSha256?.takeIf { it.length == 64 }?.let {
            fileHash.equals(it, ignoreCase = true)
        }
        if (digestMatch == false) {
            return ApkVerificationResult(false, "", "", "", fileHash, false, null, "SHA-256 digest did not match official GitHub release metadata.")
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES.toLong()
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES.toLong()
        }
        val archiveInfo: PackageInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags.toInt())
            }
        }.getOrNull() ?: return ApkVerificationResult(false, "", "", "", fileHash, digestMatch, null, "Android could not parse APK archive.")

        if (archiveInfo.packageName != expectedPackage) {
            return ApkVerificationResult(
                false, archiveInfo.packageName.orEmpty(), archiveInfo.versionName.orEmpty(), "", fileHash, digestMatch, null,
                "Unexpected package ID '${archiveInfo.packageName}' (expected '$expectedPackage')."
            )
        }

        val certHash = extractArchiveSigningSha256(archiveInfo)
        val compatible = if (expectedPackage == TermuxBridge.TERMUX_API_PACKAGE && !installedTermuxCertSha256.isNullOrBlank() && certHash.isNotBlank()) {
            certHash.equals(installedTermuxCertSha256, ignoreCase = true)
        } else {
            null
        }
        if (compatible == false) {
            return ApkVerificationResult(
                false, archiveInfo.packageName, archiveInfo.versionName.orEmpty(), certHash, fileHash, digestMatch, false,
                "Downloaded Termux:API signing key differs from installed Termux. Reinstall matching GitHub variant of Termux first."
            )
        }
        return ApkVerificationResult(
            isValid = true,
            packageName = archiveInfo.packageName,
            versionName = archiveInfo.versionName ?: "unknown",
            signingCertSha256 = certHash,
            fileSha256 = fileHash,
            digestMatched = digestMatch,
            signingCompatibleWithTermux = compatible,
            reason = buildString {
                append("Verified ${archiveInfo.packageName} v${archiveInfo.versionName ?: "?"}")
                if (digestMatch == true) append(" • SHA-256 matched")
                if (compatible == true) append(" • Signing key matches Termux")
            }
        )
    }

    fun launchSystemPackageInstaller(apkFile: File): Result<Unit> = runCatching {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun cleanupDownloadedApks() {
        runCatching {
            val dir = workspace.resolveFolder("Termux/Setup")
            dir.listFiles().orEmpty()
                .filter { it.isFile && (it.name.endsWith(".apk", true) || it.name.endsWith(".part", true)) }
                .forEach { it.delete() }
        }
    }

    private fun openRedirectSafeDownload(initialUrl: String): HttpURLConnection {
        var current = initialUrl
        repeat(MAX_REDIRECTS) {
            if (!isAllowedHttpsUrl(current)) {
                throw SecurityException("Blocked redirect to untrusted host.")
            }
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "MayaAI-Android")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location").orEmpty()
                conn.disconnect()
                if (loc.isBlank()) throw IllegalStateException("Redirect missing Location header.")
                current = URL(URL(current), loc).toString()
            } else if (code in 200..299) {
                return conn
            } else {
                conn.disconnect()
                throw IllegalStateException("Download server returned HTTP $code")
            }
        }
        throw IllegalStateException("Too many redirects while downloading APK.")
    }

    private inline fun <T> openAllowedConnection(urlStr: String, block: (HttpURLConnection) -> T): T {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 12_000
            readTimeout = 15_000
        }
        return try {
            block(conn)
        } finally {
            conn.disconnect()
        }
    }

    private fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun extractArchiveSigningSha256(info: PackageInfo): String = runCatching {
        val bytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val sInfo = info.signingInfo ?: return ""
            val arr = if (sInfo.hasMultipleSigners()) sInfo.apkContentsSigners else sInfo.signingCertificateHistory
            arr?.firstOrNull()?.toByteArray() ?: return ""
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.firstOrNull()?.toByteArray() ?: return ""
        }
        sha256Hex(bytes)
    }.getOrDefault("")
}
