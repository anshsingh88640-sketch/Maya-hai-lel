package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ai.ApiHealthTracker
import com.example.ai.ApiRouterManager
import com.example.brain.MasterBrainSupervisor
import com.example.brain.SpecializedAgent
import com.example.data.MayaWorkspaceManager
import com.example.data.SecurePreferencesRepository
import com.example.db.MayaMemoryRepository
import com.example.dev.AutonomousCodingOrchestrator
import com.example.dev.EmbeddedJsRuntimeEngine
import com.example.dev.InternalRuntimeBootstrapManager
import com.example.dev.MayaAutonomousControlEngine
import com.example.dev.MedePackageManager
import com.example.dev.MedeTerminalSessionManager
import com.example.dev.RuntimeInstallState
import com.example.engines.CreatorWorkspaceEngine
import com.example.engines.PhoneAutomationCoordinator
import com.example.github.GitHubAutonomousEngine
import com.example.github.RealGitEngine
import com.example.youtube.YouTubeApiClient
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.eclipse.jgit.api.Git
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FinalAutonomousRuntimeVerificationTest {

    private lateinit var context: Context
    private lateinit var prefsRepo: SecurePreferencesRepository
    private lateinit var workspace: MayaWorkspaceManager
    private lateinit var pkgManager: MedePackageManager
    private lateinit var gitEngine: RealGitEngine
    private lateinit var jsEngine: EmbeddedJsRuntimeEngine
    private lateinit var terminal: MedeTerminalSessionManager
    private lateinit var controlEngine: MayaAutonomousControlEngine
    private lateinit var bootstrap: InternalRuntimeBootstrapManager
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val encOverride = context.getSharedPreferences("test_enc_final_${System.nanoTime()}", Context.MODE_PRIVATE)
        prefsRepo = SecurePreferencesRepository(context, encryptedPrefsOverride = encOverride)
        workspace = MayaWorkspaceManager(context)
        pkgManager = MedePackageManager(context, workspace)
        gitEngine = RealGitEngine(prefsRepo)
        jsEngine = EmbeddedJsRuntimeEngine(maxInstructions = 150_000L, maxExecutionMs = 3_000L)
        terminal = MedeTerminalSessionManager(workspace, pkgManager, gitEngine = gitEngine, jsEngine = jsEngine)
        controlEngine = MayaAutonomousControlEngine(terminal, pkgManager)
        bootstrap = InternalRuntimeBootstrapManager(context, pkgManager, gitEngine, jsEngine)

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        baseUrl = "http://127.0.0.1:${server.address.port}"
        registerMockEndpoints()
        server.start()
    }

    @After
    fun tearDown() {
        server.stop(0)
        File(context.filesDir, "MayaRuntime").deleteRecursively()
    }

    private fun registerMockEndpoints() {
        // Resumable bundle endpoint supporting HTTP Range
        val bundleData = "MAYA_RUNTIME_BUNDLE_DATA_0123456789ABCDEF".toByteArray(Charsets.UTF_8)
        server.createContext("/bundle.dat") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            if (range != null && range.startsWith("bytes=")) {
                val start = range.removePrefix("bytes=").substringBefore("-").toIntOrNull() ?: 0
                val slice = bundleData.copyOfRange(start.coerceIn(0, bundleData.size), bundleData.size)
                ex.responseHeaders.add("Content-Range", "bytes $start-${bundleData.size - 1}/${bundleData.size}")
                ex.sendResponseHeaders(206, slice.size.toLong())
                ex.responseBody.use { it.write(slice) }
            } else {
                ex.sendResponseHeaders(200, bundleData.size.toLong())
                ex.responseBody.use { it.write(bundleData) }
            }
        }
        // GitHub commits
        server.createContext("/repos/acme/maya/commits") { ex ->
            sendJson(ex, 200, """[{"sha":"abcdef1234567890","commit":{"message":"Fix bug\nbody","author":{"name":"Ansh","date":"2026-12-25T10:00:00Z"}}}]""")
        }
        // GitHub issues list / create / patch
        server.createContext("/repos/acme/maya/issues") { ex ->
            when {
                ex.requestMethod == "GET" -> sendJson(
                    ex, 200,
                    """[{"number":12,"title":"Add JGit","state":"open","html_url":"https://github.com/acme/maya/issues/12","body":"desc"},{"number":13,"title":"PR item","state":"open","pull_request":{"url":"x"}}]"""
                )
                ex.requestMethod == "POST" -> sendJson(
                    ex, 201,
                    """{"number":14,"title":"New Bug","state":"open","html_url":"https://github.com/acme/maya/issues/14","body":"details"}"""
                )
                ex.requestMethod == "PATCH" -> sendJson(
                    ex, 200,
                    """{"number":14,"title":"New Bug","state":"closed","html_url":"https://github.com/acme/maya/issues/14","body":"details"}"""
                )
                else -> sendJson(ex, 405, "{}")
            }
        }
        // GitHub delete file (GET sha then DELETE)
        server.createContext("/repos/acme/maya/contents/old.txt") { ex ->
            if (ex.requestMethod == "GET") {
                sendJson(ex, 200, """{"sha":"file_sha_123"}""")
            } else if (ex.requestMethod == "DELETE") {
                sendJson(ex, 200, """{"commit":{"sha":"del_commit_999"}}""")
            } else sendJson(ex, 405, "{}")
        }
        // YouTube upload & thumbnail
        server.createContext("/upload/videos") { ex ->
            ex.requestBody.readBytes()
            sendJson(ex, 200, """{"id":"yt_vid_777"}""")
        }
        server.createContext("/upload/thumbnails/set") { ex ->
            ex.requestBody.readBytes()
            sendJson(ex, 200, """{"items":[{"default":{"url":"https://img.youtube.com/vi/yt_vid_777/default.jpg"}}]}""")
        }
    }

    @Test
    fun `internal runtime bootstrap requires consent installs verifies persists and recovers`() = runBlocking {
        // Without consent, stays NOT_INSTALLED
        val denied = bootstrap.installInternalRuntime(userConsentGranted = false)
        assertEquals(RuntimeInstallState.NOT_INSTALLED, denied.state)

        // With consent, installs into filesDir/MayaRuntime and runs real verification
        val installed = bootstrap.installInternalRuntime(userConsentGranted = true)
        assertEquals(RuntimeInstallState.INSTALLED, installed.state)
        assertTrue(File(context.filesDir, "MayaRuntime/config/runtime_manifest.json").exists())
        assertTrue(File(context.filesDir, "MayaRuntime/config/maya_runtime.conf").exists())
        assertTrue(installed.verifications.any { it.name == "JavaScript (Node-compat)" && it.passed })
        assertTrue(installed.verifications.any { it.name == "Git (Real VCS)" && it.passed })
        assertTrue(installed.verifications.any { it.name == "ZIP Archive" && it.passed })
        assertTrue(installed.verifications.any { it.name == "MEDE Package Manager" && it.passed })
        assertTrue(installed.verifications.any { it.name == "Runtime Persistence" && it.passed })

        // Simulated restart: fresh manager instance reads persisted state
        val restarted = InternalRuntimeBootstrapManager(context, pkgManager, gitEngine, jsEngine)
        assertTrue(restarted.isInstalled())
        assertEquals(RuntimeInstallState.INSTALLED, restarted.snapshot.value.state)

        // Interrupted marker triggers INTERRUPTED_RECOVERABLE and recovery cleans up
        File(context.filesDir, "MayaRuntime/config/.install_in_progress").writeText("partial")
        val interrupted = InternalRuntimeBootstrapManager(context, pkgManager, gitEngine, jsEngine)
        assertEquals(RuntimeInstallState.INTERRUPTED_RECOVERABLE, interrupted.snapshot.value.state)
        val recovered = interrupted.recoverOrRollback()
        assertEquals(RuntimeInstallState.INSTALLED, recovered.state)
    }

    @Test
    fun `resumable download verifies sha256 blocks forbidden binaries and untrusted hosts`() {
        val fullBytes = "MAYA_RUNTIME_BUNDLE_DATA_0123456789ABCDEF".toByteArray(Charsets.UTF_8)
        val expectedSha = MedePackageManager.sha256Hex(fullBytes)
        val partFile = File(context.cacheDir, "resume_test_${System.nanoTime()}.part")
        // Seed first 10 bytes to prove HTTP Range resume works
        partFile.writeBytes(fullBytes.copyOfRange(0, 10))

        val ok = bootstrap.downloadWithResumeAndVerify(
            url = "$baseUrl/bundle.dat",
            partFile = partFile,
            expectedSha256 = expectedSha,
            allowLocalhostForTest = true
        )
        assertTrue("Expected resume download ok, got: ${ok.exceptionOrNull()}", ok.isSuccess)
        assertEquals(String(fullBytes, Charsets.UTF_8), partFile.readText(Charsets.UTF_8))

        // SHA-256 mismatch deletes file
        val badShaFile = File(context.cacheDir, "bad_sha_${System.nanoTime()}.part")
        val bad = bootstrap.downloadWithResumeAndVerify(
            url = "$baseUrl/bundle.dat",
            partFile = badShaFile,
            expectedSha256 = "0000000000000000000000000000000000000000000000000000000000000000",
            allowLocalhostForTest = true
        )
        assertTrue(bad.isFailure)
        assertFalse(badShaFile.exists())

        // Blocks executable binary download
        val blockedBin = bootstrap.downloadWithResumeAndVerify(
            url = "https://github.com/acme/repo/releases/download/v1/libevil.so",
            partFile = File(context.cacheDir, "evil.so")
        )
        assertTrue(blockedBin.isFailure)

        // Blocks untrusted host
        val blockedHost = bootstrap.downloadWithResumeAndVerify(
            url = "https://untrusted.example.com/bundle.dat",
            partFile = File(context.cacheDir, "untrusted.dat")
        )
        assertTrue(blockedHost.isFailure)
        partFile.delete()
    }

    @Test
    fun `real embedded git clone init branch commit diff log push pull works locally`(): Unit = runBlocking {
        val root = File(context.cacheDir, "jgit_test_${System.nanoTime()}").apply { mkdirs() }
        val bareDir = File(root, "remote.git").apply { mkdirs() }
        Git.init().setBare(true).setDirectory(bareDir).setInitialBranch("master").call().close()

        val cloneA = File(root, "cloneA")
        val c1 = gitEngine.cloneRepository(
            remoteUrl = bareDir.toURI().toString(),
            targetDir = cloneA,
            allowLocalFileUrl = true
        )
        assertTrue(c1.output + c1.error, c1.success)

        val readme = File(cloneA, "README.md")
        readme.writeText("# Hello Maya JGit\n")
        assertTrue(gitEngine.status(cloneA).output.contains("Untracked"))
        assertTrue(gitEngine.add(cloneA, "README.md").success)
        val commit1 = gitEngine.commit(cloneA, "Initial README commit")
        assertTrue(commit1.success)

        readme.writeText("# Hello Maya JGit v2\n")
        val diffRes = gitEngine.diff(cloneA)
        assertTrue("diff ok=${diffRes.success} err='${diffRes.error}' out='${diffRes.output}'", diffRes.output.contains("v2"))
        gitEngine.add(cloneA, "README.md")
        gitEngine.commit(cloneA, "Update README v2")

        // Push to remote
        val pushRes = gitEngine.push(cloneA, "origin")
        assertTrue(pushRes.error, pushRes.success)

        // Clone into second dir and verify full history
        val cloneB = File(root, "cloneB")
        val cloneBRes = gitEngine.cloneRepository(bareDir.toURI().toString(), cloneB, allowLocalFileUrl = true)
        assertTrue("cloneB failed: ${cloneBRes.error} | pushOut=${pushRes.output}", cloneBRes.success)
        val logs = gitEngine.log(cloneB, 10).getOrThrow()
        assertEquals(2, logs.size)
        assertEquals("Update README v2", logs[0].message)

        // Create and switch branch
        assertTrue(gitEngine.checkoutBranch(cloneB, "feat/auto", create = true).success)
        assertTrue(gitEngine.listBranches(cloneB).output.contains("* feat/auto"))

        // Update cloneA, push, and pull in cloneB
        File(cloneA, "note.txt").writeText("pulled-ok\n")
        gitEngine.add(cloneA, "note.txt")
        gitEngine.commit(cloneA, "Add note")
        assertTrue(gitEngine.push(cloneA, "origin").success)
        assertTrue(gitEngine.checkoutBranch(cloneB, "master").success)
        assertTrue(gitEngine.pull(cloneB, "origin").success)
        assertTrue(File(cloneB, "note.txt").exists())

        root.deleteRecursively()
    }

    @Test
    fun `real embedded rhino js executes scripts blocks infinite loops and host escape`() = runBlocking {
        val ok = jsEngine.executeScript("const nums = [1, 2, 3, 4]; console.log('SUM=' + nums.reduce((a,b) => a+b, 0));")
        assertTrue(ok.stderr, ok.success)
        assertEquals("SUM=10", ok.stdout)

        val loop = jsEngine.executeScript("while(true) {}")
        assertFalse(loop.success)
        assertTrue(loop.stderr.contains("budget") || loop.stderr.contains("timeout"))

        val escape = jsEngine.executeScript("Packages.java.lang.Runtime.getRuntime().exec('id');")
        assertFalse("Host Runtime escape must fail", escape.success)
    }

    @Test
    fun `mede terminal executes real git and node commands locally without termux`() = runBlocking {
        val gitVer = terminal.execute("git --version")
        assertEquals(0, gitVer.exitCode)
        assertTrue(gitVer.stdout.contains("JGit"))

        val nodeRun = terminal.execute("node -e console.log(21*2)")
        assertEquals(0, nodeRun.exitCode)
        assertEquals("42", nodeRun.stdout.trim())

        val pyProbe = terminal.execute("python3 --version")
        // Either real native python3 exists on Linux host (0) or honest unavailable (127)
        assertTrue("Unexpected exit code: ${pyProbe.exitCode}", pyProbe.exitCode == 0 || pyProbe.exitCode == 127)
    }

    @Test
    fun `autonomous coding orchestrator runs error diagnose fix verify git commit loop`() = runBlocking {
        val orch = AutonomousCodingOrchestrator(controlEngine, jsEngine, gitEngine)
        val result = orch.runAutonomousTask(
            taskPrompt = "Print verified sum",
            projectName = "autocode_demo",
            language = "javascript",
            initialCode = "console.log('broken' + ;", // intentional syntax error
            maxFixAttempts = 2,
            commitToLocalGit = true,
            autoFixProvider = { _, _ -> "console.log('FIXED_OK:' + (20 + 22));" }
        )
        assertTrue(result.verificationOutput, result.success)
        assertEquals(2, result.iterationsUsed)
        assertTrue(result.verificationOutput.contains("FIXED_OK:42"))
        assertTrue(result.gitCommitSha.isNotBlank())

        // High-risk prompt pauses in Permission Center
        val gated = orch.runAutonomousTask(
            taskPrompt = "force push and delete repo",
            projectName = "gated_demo",
            language = "javascript"
        )
        assertFalse(gated.success)
        assertTrue(gated.requiresApproval)
    }

    @Test
    fun `github rest commits issues create close and delete file work`() = runBlocking {
        prefsRepo.saveGitHubActionsConfig("ghp_test_999", "acme", "maya", "ci.yml")
        val gh = GitHubAutonomousEngine(prefsRepo, workspace, baseApiUrl = baseUrl)

        val commits = gh.listCommits("acme/maya", "main").getOrThrow()
        assertEquals(1, commits.size)
        assertEquals("Fix bug", commits[0].message)

        val issues = gh.listIssues("acme/maya").getOrThrow()
        assertEquals(1, issues.size) // excludes PR #13
        assertEquals(12, issues[0].number)

        val created = gh.createIssue("acme/maya", "New Bug", "details").getOrThrow()
        assertEquals(14, created.number)

        val closed = gh.updateIssueState("acme/maya", 14, "closed").getOrThrow()
        assertEquals("closed", closed.state)

        val delSha = gh.deleteRepositoryFile("acme/maya", "main", "old.txt", "cleanup").getOrThrow()
        assertEquals("del_commit_999", delSha)
    }

    @Test
    fun `youtube upload progress callbacks and thumbnail upload work`(): Unit = runBlocking {
        val yt = YouTubeApiClient(prefsRepo, baseApiUrl = "$baseUrl/yt", uploadBaseUrl = "$baseUrl/upload")
        yt.saveCredentials("k", "cid", "oauth_tok_123")

        val videoFile = File(context.cacheDir, "fake_vid_${System.nanoTime()}.mp4").apply {
            writeBytes(ByteArray(32_000) { 1 })
        }
        val progressSeen = mutableListOf<Int>()
        val up = yt.uploadVideoMultipart(
            videoFile = videoFile,
            title = "Test Video",
            description = "Desc",
            tags = listOf("ai"),
            onProgress = { progressSeen.add(it) }
        )
        assertTrue(up.message, up.success)
        assertEquals("yt_vid_777", up.videoId)
        assertTrue(progressSeen.contains(5))
        assertTrue(progressSeen.contains(100))

        val thumbFile = File(context.cacheDir, "thumb_${System.nanoTime()}.png").apply {
            writeBytes(ByteArray(256) { 2 })
        }
        val thumbRes = yt.uploadThumbnail("yt_vid_777", thumbFile)
        assertTrue(thumbRes.isSuccess)

        videoFile.delete()
        thumbFile.delete()
    }

    @Test
    fun `master brain capability matrix exposes honest status of all 20 agents`() {
        val health = ApiHealthTracker(context)
        val router = ApiRouterManager(
            prefsRepo = prefsRepo,
            healthTracker = health,
            isOfflineModeEnabled = { false }
        )
        val mem = MayaMemoryRepository(context)
        val brain = MasterBrainSupervisor(
            apiRouter = router,
            memoryRepo = mem,
            creatorEngine = CreatorWorkspaceEngine(router),
            phoneAutomation = PhoneAutomationCoordinator(context),
            controlEngine = controlEngine,
            gitEngine = gitEngine,
            jsEngine = jsEngine,
            runtimeBootstrap = bootstrap,
            packageManager = pkgManager
        )
        val matrix = brain.getAgentCapabilityMatrix()
        assertEquals(20, matrix.size)
        assertEquals(SpecializedAgent.entries.toSet(), matrix.map { it.agent }.toSet())
        assertTrue(matrix.first { it.agent == SpecializedAgent.GITHUB_INTEGRATION }.mode == "TOOL_INTEGRATED")
        assertTrue(matrix.first { it.agent == SpecializedAgent.JAVASCRIPT_DEVELOPER }.mode == "HYBRID_TOOL_AND_LLM")
    }

    private fun sendJson(ex: HttpExchange, code: Int, body: String) {
        val b = body.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(code, b.size.toLong())
        ex.responseBody.use { it.write(b) }
    }
}
