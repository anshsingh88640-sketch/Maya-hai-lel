package com.example.dev

import android.os.Build
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

data class TermuxBootstrapSpec(
    val arch: String,
    val releaseVersion: String,
    val downloadUrl: String,
    val sha256: String,
    val compatibleAndroidAbis: List<String>
)

data class TermuxCompatibilityReport(
    val primaryAbi: String,
    val targetSdk: Int,
    val wxeRestricted: Boolean,
    val bootstrapSpec: TermuxBootstrapSpec?,
    val canExecuteDownloadedElfs: Boolean,
    val licenseNote: String,
    val recommendedExecutionMode: String,
    val summary: String
)

data class BootstrapVerifyResult(
    val valid: Boolean,
    val arch: String,
    val expectedSha256: String,
    val actualSha256: String,
    val fileSizeBytes: Long,
    val message: String
)

/**
 * Clean-room Kotlin catalog for official Termux bootstrap metadata.
 *
 * License compliance:
 * - Zero GPLv3 source code copied from `termux/termux-app`.
 * - SHA-256 digests and release URL format verified from `termux/termux-app`
 *   commit `e61a5bec9cb0a4b69476c35d08381a3ab94c6c4d` (`app/build.gradle`).
 * - Honors Android 15 `targetSdk 35` W^X policy: never lowers `targetSdk` to 28 and
 *   never attempts illegal `execve()` of writable ELFs inside `filesDir`.
 */
object TermuxBootstrapCatalog {
    const val RELEASE_VARIANT = "apt-android-7"
    const val RELEASE_VERSION = "2026.02.12-r1+apt.android-7"
    private const val RELEASE_VERSION_ENCODED = "2026.02.12-r1%2Bapt.android-7"
    private const val BASE_URL = "https://github.com/termux/termux-packages/releases/download"

    val OFFICIAL_SPECS: List<TermuxBootstrapSpec> = listOf(
        TermuxBootstrapSpec(
            arch = "aarch64",
            releaseVersion = RELEASE_VERSION,
            downloadUrl = "$BASE_URL/bootstrap-$RELEASE_VERSION_ENCODED/bootstrap-aarch64.zip",
            sha256 = "ea2aeba8819e517db711f8c32369e89e7c52cee73e07930ff91185e1ab93f4f3",
            compatibleAndroidAbis = listOf("arm64-v8a")
        ),
        TermuxBootstrapSpec(
            arch = "arm",
            releaseVersion = RELEASE_VERSION,
            downloadUrl = "$BASE_URL/bootstrap-$RELEASE_VERSION_ENCODED/bootstrap-arm.zip",
            sha256 = "a38f4d3b2f735f83be2bf54eff463e86dc32a3e2f9f861c1557c4378d249c018",
            compatibleAndroidAbis = listOf("armeabi-v7a", "armeabi")
        ),
        TermuxBootstrapSpec(
            arch = "i686",
            releaseVersion = RELEASE_VERSION,
            downloadUrl = "$BASE_URL/bootstrap-$RELEASE_VERSION_ENCODED/bootstrap-i686.zip",
            sha256 = "f5bc0b025b9f3b420b5fcaeefc064f888f5f22a0d6fd7090f4aac0c33eb3555b",
            compatibleAndroidAbis = listOf("x86")
        ),
        TermuxBootstrapSpec(
            arch = "x86_64",
            releaseVersion = RELEASE_VERSION,
            downloadUrl = "$BASE_URL/bootstrap-$RELEASE_VERSION_ENCODED/bootstrap-x86_64.zip",
            sha256 = "b7fd0f2e3a4de534be3144f9f91acc768630fc463eaf134ab2e64c545e834f7a",
            compatibleAndroidAbis = listOf("x86_64")
        )
    )

    fun specForAbi(abi: String): TermuxBootstrapSpec? {
        val norm = abi.trim().lowercase()
        return OFFICIAL_SPECS.firstOrNull { spec ->
            spec.arch == norm || spec.compatibleAndroidAbis.any { it.lowercase() == norm }
        }
    }

    fun detectPrimaryAbi(): String =
        runCatching { Build.SUPPORTED_ABIS?.firstOrNull() }.getOrNull()?.ifBlank { null } ?: "arm64-v8a"

    fun buildCompatibilityReport(
        abi: String = detectPrimaryAbi(),
        targetSdk: Int = 35
    ): TermuxCompatibilityReport {
        val spec = specForAbi(abi)
        val wxeRestricted = targetSdk >= 29
        val summary = buildString {
            append("Termux bootstrap catalog $RELEASE_VERSION • ABI=$abi")
            if (spec != null) append(" (arch=${spec.arch}, sha256=${spec.sha256.take(12)}…)")
            append(" • targetSdk=$targetSdk W^X=${if (wxeRestricted) "ENFORCED" else "LEGACY"}. ")
            if (wxeRestricted) {
                append("Downloaded Termux ELF binaries cannot be execve()-d directly inside Maya app-private writable storage on Android 15. ")
                append("Maya runs pure-Kotlin built-ins + JGit + embedded Rhino JS locally and routes Python/FFmpeg/Node-native/Gradle builds to GitHub Actions cloud workers.")
            }
        }
        return TermuxCompatibilityReport(
            primaryAbi = abi,
            targetSdk = targetSdk,
            wxeRestricted = wxeRestricted,
            bootstrapSpec = spec,
            canExecuteDownloadedElfs = !wxeRestricted,
            licenseNote = "termux-app core is GPLv3-only (not copied). Metadata/SHA-256 only; clean-room ANSI buffer used.",
            recommendedExecutionMode = if (wxeRestricted) "EMBEDDED_JVM_AND_CLOUD_WORKER" else "LOCAL_BOOTSTRAP_ALLOWED",
            summary = summary
        )
    }

    fun verifyBootstrapArchive(file: File, abi: String = detectPrimaryAbi()): BootstrapVerifyResult {
        val spec = specForAbi(abi)
            ?: return BootstrapVerifyResult(
                valid = false,
                arch = abi,
                expectedSha256 = "",
                actualSha256 = "",
                fileSizeBytes = if (file.exists()) file.length() else 0L,
                message = "No official Termux bootstrap spec for ABI '$abi'."
            )
        if (!file.exists() || !file.isFile) {
            return BootstrapVerifyResult(
                valid = false,
                arch = spec.arch,
                expectedSha256 = spec.sha256,
                actualSha256 = "",
                fileSizeBytes = 0L,
                message = "Bootstrap archive not found: ${file.name}"
            )
        }
        val actual = sha256File(file)
        val ok = actual.equals(spec.sha256, ignoreCase = true)
        return BootstrapVerifyResult(
            valid = ok,
            arch = spec.arch,
            expectedSha256 = spec.sha256,
            actualSha256 = actual,
            fileSizeBytes = file.length(),
            message = if (ok) {
                "Verified official Termux bootstrap-${spec.arch}.zip ($RELEASE_VERSION)."
            } else {
                "SHA-256 mismatch for bootstrap-${spec.arch}.zip — archive rejected."
            }
        )
    }

    fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(8192)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
