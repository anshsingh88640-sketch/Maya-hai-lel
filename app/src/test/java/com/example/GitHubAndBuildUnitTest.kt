package com.example

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.data.MayaWorkspaceManager
import com.example.data.SecurePreferencesRepository
import com.example.dev.AutonomousBuildSystem
import com.example.dev.MedePackageManager
import com.example.github.GitHubAutonomousEngine
import com.example.github.GitHubSkillManager
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GitHubAndBuildUnitTest {

    private lateinit var context: Context
    private lateinit var vaultPrefs: SharedPreferences
    private lateinit var prefsRepo: SecurePreferencesRepository
    private lateinit var workspace: MayaWorkspaceManager
    private lateinit var github: GitHubAutonomousEngine
    private lateinit var server: HttpServer
    private var baseUrl = ""
    private var force401 = false
    private var force403RateLimit = false

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        vaultPrefs = context.getSharedPreferences("test_gh_vault", Context.MODE_PRIVATE).apply { edit().clear().commit() }
        prefsRepo = SecurePreferencesRepository(context, encryptedPrefsOverride = vaultPrefs)
        prefsRepo.saveGitHubPat("ghp_test_token_1234567890")
        workspace = MayaWorkspaceManager(context)
        force401 = false
        force403RateLimit = false

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/repos/acme/maya/zipball/") { ex ->
            if (checkForcedError(ex)) return@createContext
            val zip = buildZipBytes(mapOf("acme-maya-abc/README.md" to "# Maya Snapshot", "acme-maya-abc/src/App.kt" to "fun main(){}"))
            ex.sendResponseHeaders(200, zip.size.toLong())
            ex.responseBody.use { it.write(zip) }
        }
        server.createContext("/repos/acme/maya/git/ref/heads/main") { ex ->
            if (checkForcedError(ex)) return@createContext
            sendJson(ex, 200, """{"ref":"refs/heads/main","object":{"sha":"1111111111111111111111111111111111111111"}}""")
        }
        server.createContext("/repos/acme/maya/git/refs") { ex ->
            if (checkForcedError(ex)) return@createContext
            if (ex.requestURI.path.endsWith("/heads/feat")) {
                sendJson(ex, 200, """{"object":{"sha":"2222222222222222222222222222222222222222"}}""")
            } else {
                sendJson(ex, 201, """{"ref":"refs/heads/feat","object":{"sha":"1111111111111111111111111111111111111111"}}""")
            }
        }
        server.createContext("/repos/acme/maya/contents/docs/test.md") { ex ->
            if (checkForcedError(ex)) return@createContext
            if (ex.requestMethod == "GET") {
                sendJson(ex, 200, """{"sha":"abc123"}""")
            } else {
                sendJson(ex, 200, """{"commit":{"sha":"9999999999999999999999999999999999999999","html_url":"https://github.com/acme/maya/commit/9999"}}""")
            }
        }
        server.createContext("/repos/acme/maya/pulls") { ex ->
            if (checkForcedError(ex)) return@createContext
            sendJson(ex, 201, """{"number":42,"title":"Add feature","state":"open","html_url":"https://github.com/acme/maya/pull/42"}""")
        }
        server.createContext("/repos/acme/maya/compare/") { ex ->
            if (checkForcedError(ex)) return@createContext
            sendJson(ex, 200, """{"status":"ahead","ahead_by":2,"behind_by":0,"total_commits":2,"files":[{"filename":"docs/test.md"}]}""")
        }
        server.createContext("/repos/acme/maya/actions/artifacts/777/zip") { ex ->
            if (checkForcedError(ex)) return@createContext
            val zip = buildZipBytes(mapOf("app-debug.apk" to "FAKE_APK_BYTES_FOR_HASH_CHECK"))
            ex.sendResponseHeaders(200, zip.size.toLong())
            ex.responseBody.use { it.write(zip) }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
        github = GitHubAutonomousEngine(prefsRepo, workspace, baseApiUrl = baseUrl)
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `github full lifecycle zipball branch commit pr compare rollback artifact`() = runBlocking {
        val snap = github.downloadRepositoryZipball("acme/maya", "main").getOrThrow()
        assertEquals("ZIP_SNAPSHOT", snap.mode)
        assertEquals(2, snap.extractedFileCount)
        assertEquals(64, snap.sha256.length)

        val br = github.createBranch("acme/maya", "feat", "main").getOrThrow()
        assertEquals("feat", br.branch)

        val commit = github.commitFileChange("acme/maya", "feat", "docs/test.md", "# Hi", "Update doc").getOrThrow()
        assertTrue(commit.commitSha.startsWith("9999"))

        val pr = github.createPullRequest("acme/maya", "Add feature", "feat", "main", "Body").getOrThrow()
        assertEquals(42, pr.number)

        val cmp = github.compareBranches("acme/maya", "main", "feat").getOrThrow()
        assertEquals("ahead", cmp.status)
        assertEquals(listOf("docs/test.md"), cmp.changedFiles)

        val rb = github.rollbackBranchToCommit("acme/maya", "feat", "2222222222222222222222222222222222222222").getOrThrow()
        assertTrue(rb.sha.startsWith("2222"))

        val art = github.downloadArtifactZipAndExtract("acme/maya", 777L).getOrThrow()
        assertTrue(art.apkPath?.endsWith("app-debug.apk") == true)
        assertEquals(64, art.apkSha256.length)
    }

    @Test
    fun `github surfaces auth 401 and rate limit 403 cleanly`() = runBlocking {
        force401 = true
        val authFail = github.createBranch("acme/maya", "feat2", "main")
        assertTrue(authFail.isFailure)
        assertTrue(authFail.exceptionOrNull()?.message.orEmpty().contains("401"))

        force401 = false
        force403RateLimit = true
        val rlFail = github.createBranch("acme/maya", "feat2", "main")
        assertTrue(rlFail.isFailure)
        assertTrue(rlFail.exceptionOrNull()?.message.orEmpty().contains("rate limit"))
    }

    @Test
    fun `autonomous build system reports real local build capabilities honestly`() {
        val pkgMgr = MedePackageManager(context, workspace)
        val memory = com.example.db.MayaMemoryRepository(context)
        val skillMgr = GitHubSkillManager(prefsRepo, memory, workspace, baseApiUrl = baseUrl)
        val bs = AutonomousBuildSystem(context, pkgMgr, github, skillMgr)
        val caps = bs.detectLocalBuildCapabilities()
        val envHasSdk = !System.getenv("ANDROID_SDK_ROOT").isNullOrBlank() ||
            !System.getenv("ANDROID_HOME").isNullOrBlank()
        assertEquals(envHasSdk, caps.androidSdkAvailable)
        val expectedBackend = if (caps.isLocalBuildSupported) "LOCAL_GRADLE" else "CLOUD_GITHUB_ACTIONS"
        assertEquals(expectedBackend, caps.recommendedBackend)
    }

    private fun checkForcedError(ex: HttpExchange): Boolean {
        if (force401) {
            sendJson(ex, 401, """{"message":"Bad credentials"}""")
            return true
        }
        if (force403RateLimit) {
            ex.responseHeaders.add("X-RateLimit-Remaining", "0")
            sendJson(ex, 403, """{"message":"API rate limit exceeded"}""")
            return true
        }
        return false
    }

    private fun sendJson(ex: HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun buildZipBytes(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            entries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
