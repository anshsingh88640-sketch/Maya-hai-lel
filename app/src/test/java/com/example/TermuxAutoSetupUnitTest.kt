package com.example

import com.example.termux.SigningVariantStatus
import com.example.termux.TermuxAutoSetupManager
import com.example.termux.TermuxDependencyManager
import com.example.termux.TermuxInstallerEngine
import com.example.termux.computeSigningCompatibility
import com.example.termux.sha256Hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TermuxAutoSetupUnitTest {

    @Test
    fun installerHostAllowlist_allowsOnlyOfficialGitHubHttps() {
        assertTrue(TermuxInstallerEngine.isAllowedHttpsUrl("https://api.github.com/repos/termux/termux-app/releases/latest"))
        assertTrue(TermuxInstallerEngine.isAllowedHttpsUrl("https://github.com/termux/termux-app/releases/download/v0.118/app.apk"))
        assertTrue(TermuxInstallerEngine.isAllowedHttpsUrl("https://objects.githubusercontent.com/some/asset.apk"))
        assertFalse(TermuxInstallerEngine.isAllowedHttpsUrl("http://github.com/termux/termux-app/releases"))
        assertFalse(TermuxInstallerEngine.isAllowedHttpsUrl("https://evil.example.com/termux.apk"))
        assertFalse(TermuxInstallerEngine.isAllowedHttpsUrl("https://127.0.0.1/termux.apk"))
    }

    @Test
    fun selectBestReleaseAsset_prefersMatchingAbiAndGitHubVariantOverFdroid() {
        val sampleDigest = "a".repeat(64)
        val json = """
            {
              "tag_name": "v0.118.1",
              "html_url": "https://github.com/termux/termux-app/releases/tag/v0.118.1",
              "assets": [
                {
                  "name": "termux-app_v0.118.1+apt-android-7-fdroid_arm64-v8a.apk",
                  "browser_download_url": "https://github.com/termux/termux-app/releases/download/v0.118.1/fdroid.apk",
                  "size": 30000000
                },
                {
                  "name": "termux-app_v0.118.1+github-debug_arm64-v8a.apk",
                  "browser_download_url": "https://github.com/termux/termux-app/releases/download/v0.118.1/github-arm64.apk",
                  "size": 32000000,
                  "digest": "sha256:$sampleDigest"
                },
                {
                  "name": "termux-app_v0.118.1+github-debug_armeabi-v7a.apk",
                  "browser_download_url": "https://github.com/termux/termux-app/releases/download/v0.118.1/github-arm32.apk",
                  "size": 31000000
                }
              ]
            }
        """.trimIndent()

        val selected = TermuxInstallerEngine.selectBestReleaseAsset(
            releaseJson = json,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            isApiAddon = false
        )
        assertNotNull(selected)
        assertEquals("termux-app_v0.118.1+github-debug_arm64-v8a.apk", selected!!.assetName)
        assertEquals("github-debug", selected.variantLabel)
        assertEquals(sampleDigest, selected.expectedSha256)
    }

    @Test
    fun selectBestReleaseAsset_rejectsUntrustedAssetHost() {
        val json = """
            {
              "tag_name": "v1.0",
              "assets": [
                {
                  "name": "termux-api_github-debug.apk",
                  "browser_download_url": "https://untrusted-mirror.invalid/termux-api.apk",
                  "size": 5000000
                }
              ]
            }
        """.trimIndent()
        assertNull(TermuxInstallerEngine.selectBestReleaseAsset(json, listOf("arm64-v8a"), isApiAddon = true))
    }

    @Test
    fun signingCompatibility_detectsMatchAndMismatchAccurately() {
        assertEquals(SigningVariantStatus.TERMUX_MISSING, computeSigningCompatibility(false, "", false, ""))
        assertEquals(SigningVariantStatus.API_NOT_INSTALLED, computeSigningCompatibility(true, "abc", false, ""))
        assertEquals(SigningVariantStatus.COMPATIBLE, computeSigningCompatibility(true, "ABCDEF", true, "abcdef"))
        assertEquals(SigningVariantStatus.MISMATCH, computeSigningCompatibility(true, "AAA111", true, "BBB222"))
    }

    @Test
    fun dependencyPreflight_blocksLowStorageOrRamOrUnsupportedAbi() {
        val clang = TermuxDependencyManager.DEFAULT_CATALOG.first { it.pkgName == "clang" }
        assertTrue(TermuxDependencyManager.evaluatePreflight(clang, listOf("arm64-v8a"), 2000, 3000).canProceed)
        assertFalse(TermuxDependencyManager.evaluatePreflight(clang, listOf("mips64"), 2000, 3000).canProceed)
        assertFalse(TermuxDependencyManager.evaluatePreflight(clang, listOf("arm64-v8a"), 200, 3000).canProceed)
        assertFalse(TermuxDependencyManager.evaluatePreflight(clang, listOf("arm64-v8a"), 2000, 512).canProceed)
    }

    @Test
    fun gitSanitizerAndBootstrapScript_preventShellInjectionAndIncludeSelfHealingChecks() {
        val cleaned = TermuxAutoSetupManager.sanitizeGitField("Ansh'; rm -rf / #$(whoami)")
        assertFalse(cleaned.contains("'"))
        assertFalse(cleaned.contains(";"))
        assertFalse(cleaned.contains("$"))

        val script = TermuxAutoSetupManager.buildAutoBootstrapScript(
            packages = listOf("python", "python-pip", "git", "curl", "bogus;id"),
            gitUserName = "Ansh'; whoami",
            gitUserEmail = "ansh@example.com"
        )
        assertTrue(script.contains("dpkg --configure -a"))
        assertTrue(script.contains("allow-external-apps = true"))
        assertTrue(script.contains("pkg install -y python git curl"))
        assertFalse(script.contains("bogus"))
        assertTrue(script.contains("MAYA_CHECK|python="))
        assertTrue(script.contains("MAYA_CHECK|git="))
        assertTrue(script.contains("git config --global user.email 'ansh@example.com'"))
    }

    @Test
    fun sha256Hex_producesExpectedKnownDigest() {
        assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            sha256Hex("hello".toByteArray(Charsets.UTF_8))
        )
    }
}
