package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ai.ApiHealthTracker
import com.example.ai.ApiRouterManager
import com.example.brain.MasterBrainSupervisor
import com.example.brain.PlanActObserveAgentLoop
import com.example.brain.SpecializedAgent
import com.example.data.MayaWorkspaceManager
import com.example.data.SecurePreferencesRepository
import com.example.db.MayaMemoryRepository
import com.example.dev.AnsiTerminalBuffer
import com.example.dev.EmbeddedJsRuntimeEngine
import com.example.dev.MayaAutonomousControlEngine
import com.example.dev.MedeExecutionBackend
import com.example.dev.MedePackageManager
import com.example.dev.MedeTerminalSessionManager
import com.example.dev.NodeBackendKind
import com.example.dev.NodeBridgeMessage
import com.example.dev.NodeMobileBridge
import com.example.dev.TermuxBootstrapCatalog
import com.example.engines.CreatorWorkspaceEngine
import com.example.engines.PhoneAutomationCoordinator
import com.example.github.RealGitEngine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Verifies all 10 required integration tests for the Three Repository Technical Integration:
 * 1. Terminal opens & ANSI/VT100 screen buffer works.
 * 2. Shell command executes (`echo`, `mkdir`, `ls`, `cat`, `pwd`).
 * 3. Python executes if installed locally, else honest exit 127 + cloud fallback note.
 * 4. Git executes via embedded real JGit (`--version`, `init`, `add`, `commit`, `status`).
 * 5. Node.js / JS executes via NodeMobileBridge on a dedicated background worker thread + message channel.
 * 6. npm / package.json inspection detects pure-JS vs native C++ addons honestly & local require('./helper.js') works.
 * 7. Agent calls a real tool via PlanActObserveAgentLoop.
 * 8. Agent receives & observes the real tool output.
 * 9. Agent memory persists across turns & thread checkpoint in Room DB.
 * 10. App restart preserves workspace files, nodejs-project package.json, and terminal persistence.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThreeRepoIntegrationUnitTest {

    private lateinit var context: Context
    private lateinit var prefsRepo: SecurePreferencesRepository
    private lateinit var workspace: MayaWorkspaceManager
    private lateinit var pkgManager: MedePackageManager
    private lateinit var gitEngine: RealGitEngine
    private lateinit var jsEngine: EmbeddedJsRuntimeEngine
    private lateinit var nodeBridge: NodeMobileBridge
    private lateinit var terminal: MedeTerminalSessionManager
    private lateinit var controlEngine: MayaAutonomousControlEngine
    private lateinit var memoryRepo: MayaMemoryRepository
    private lateinit var apiRouter: ApiRouterManager
    private lateinit var agentLoop: PlanActObserveAgentLoop
    private lateinit var masterBrain: MasterBrainSupervisor

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val encOverride = context.getSharedPreferences("test_enc_3repo_${System.nanoTime()}", Context.MODE_PRIVATE)
        prefsRepo = SecurePreferencesRepository(context, encryptedPrefsOverride = encOverride)
        workspace = MayaWorkspaceManager(context)
        pkgManager = MedePackageManager(context, workspace)
        gitEngine = RealGitEngine(prefsRepo)
        jsEngine = EmbeddedJsRuntimeEngine(maxInstructions = 200_000L, maxExecutionMs = 3_000L)
        nodeBridge = NodeMobileBridge(context, jsEngine)
        terminal = MedeTerminalSessionManager(
            workspaceManager = workspace,
            packageManager = pkgManager,
            gitEngine = gitEngine,
            jsEngine = jsEngine,
            nodeBridge = nodeBridge
        )
        controlEngine = MayaAutonomousControlEngine(
            terminal = terminal,
            packageManager = pkgManager,
            nodeBridge = nodeBridge
        )
        memoryRepo = MayaMemoryRepository(context)
        apiRouter = ApiRouterManager(
            prefsRepo = prefsRepo,
            healthTracker = ApiHealthTracker(context),
            isOfflineModeEnabled = { false }
        )
        agentLoop = PlanActObserveAgentLoop(
            apiRouter = apiRouter,
            memoryRepo = memoryRepo,
            controlEngine = controlEngine,
            nodeBridge = nodeBridge,
            maxIterations = 4
        )
        masterBrain = MasterBrainSupervisor(
            apiRouter = apiRouter,
            memoryRepo = memoryRepo,
            creatorEngine = CreatorWorkspaceEngine(apiRouter),
            phoneAutomation = PhoneAutomationCoordinator(context),
            controlEngine = controlEngine,
            packageManager = pkgManager,
            gitEngine = gitEngine,
            jsEngine = jsEngine,
            nodeBridge = nodeBridge,
            planActObserveLoop = agentLoop
        )
    }

    @After
    fun tearDown() {
        nodeBridge.shutdown()
    }

    // TEST 1: Terminal opens + clean-room ANSI/VT100 screen buffer
    @Test
    fun test01_terminalOpensWithAnsiVt100Buffer(): Unit = runBlocking {
        val sess = terminal.createSession("RepoTest")
        assertTrue(terminal.switchSession(sess.sessionId))
        val buf = terminal.getTerminalBuffer(sess.sessionId)
        buf.write("\u001b[1;32mMaya Ready\u001b[0m\n")
        assertEquals("Maya Ready", buf.getPlainText())
        assertEquals(-1, buf.currentFgColor)
        assertFalse(buf.isBold)

        // Verify Termux official SHA-256 catalog & W^X honesty
        val compat = TermuxBootstrapCatalog.buildCompatibilityReport(abi = "arm64-v8a", targetSdk = 35)
        assertTrue(compat.wxeRestricted)
        assertFalse(compat.canExecuteDownloadedElfs)
        assertEquals("aarch64", compat.bootstrapSpec?.arch)
        assertEquals(64, compat.bootstrapSpec?.sha256?.length)

        val badZip = File(terminal.rootWorkspace, "fake_bootstrap.zip").apply { writeText("corrupt") }
        val verifyRes = TermuxBootstrapCatalog.verifyBootstrapArchive(badZip, "arm64-v8a")
        assertFalse(verifyRes.valid)
        assertEquals("aarch64", verifyRes.arch)
        assertTrue(terminal.execute("termux status", sess.sessionId).stdout.contains("2026.02.12-r1+apt.android-7"))
    }

    // TEST 2: Shell built-in commands execute safely
    @Test
    fun test02_shellCommandsExecute(): Unit = runBlocking {
        val echo = terminal.execute("echo hello_maya_3repo")
        assertEquals(0, echo.exitCode)
        assertTrue(echo.stdout.contains("hello_maya_3repo"))

        val mk = terminal.execute("mkdir demo_proj")
        assertEquals(0, mk.exitCode)
        val t = terminal.execute("touch demo_proj/readme.txt")
        assertEquals(0, t.exitCode)
        val ls = terminal.execute("ls demo_proj")
        assertEquals(0, ls.exitCode)
        assertTrue(ls.stdout.contains("readme.txt"))

        // Security check: chained shell operator blocked
        val blocked = terminal.execute("echo ok && rm -rf /")
        assertEquals(126, blocked.exitCode)
    }

    // TEST 3: Python executes if installed locally, else honest exit 127 + cloud fallback
    @Test
    fun test03_pythonProbeOrHonestCloudFallback(): Unit = runBlocking {
        val pyPath = pkgManager.probeNativeExecutablePath("python3")
        val rec = terminal.execute("python3 --version")
        if (pyPath != null) {
            assertTrue(rec.exitCode == 0 || rec.backend == MedeExecutionBackend.LOCAL_PROCESS)
        } else {
            assertEquals(127, rec.exitCode)
            assertEquals(MedeExecutionBackend.UNAVAILABLE, rec.backend)
            assertTrue(rec.stderr.contains("GitHub Actions", ignoreCase = true))
        }
    }

    // TEST 4: Git executes via real embedded JGit
    @Test
    fun test04_gitExecutesViaRealJGit(): Unit = runBlocking {
        val ver = terminal.execute("git --version")
        assertEquals(0, ver.exitCode)
        assertTrue(ver.stdout.contains("JGit", ignoreCase = true))

        val repoName = "git_3repo_${System.nanoTime()}"
        terminal.execute("mkdir $repoName")
        val sess = terminal.createSession("GitSess")
        assertEquals(0, terminal.execute("cd $repoName", sess.sessionId).exitCode)
        assertEquals(0, terminal.execute("git init", sess.sessionId).exitCode)
        File(terminal.rootWorkspace, "$repoName/app.js").writeText("console.log('hi');\n")
        assertEquals(0, terminal.execute("git add app.js", sess.sessionId).exitCode)
        val commit = terminal.execute("git commit -m initial_3repo", sess.sessionId)
        assertEquals(0, commit.exitCode)
        val log = terminal.execute("git log", sess.sessionId)
        assertEquals(0, log.exitCode)
        assertTrue(log.stdout.contains("initial_3repo"))
    }

    // TEST 5: Node.js / JS executes on dedicated background thread + bi-directional channel
    @Test
    fun test05_nodeBridgeExecutesOnBackgroundThreadWithChannel(): Unit = runBlocking {
        val testThreadName = Thread.currentThread().name
        val received = CopyOnWriteArrayList<NodeBridgeMessage>()
        nodeBridge.registerChannelListener("telemetry") { msg -> received += msg }
        nodeBridge.sendMessageToRuntime("input", "hello-from-kotlin")

        val res = nodeBridge.runScript(
            """
            var incoming = bridge.poll("input");
            bridge.send("telemetry", "ack:" + incoming);
            console.log("computed=" + (21 * 2));
            """.trimIndent()
        )
        assertTrue("JS failed: ${res.stderr}", res.success)
        assertTrue(res.stdout.contains("computed=42"))
        assertEquals(1, received.size)
        assertEquals("ack:hello-from-kotlin", received.first().payload)
        assertTrue(
            "Expected maya-node-bridge-worker thread, got: ${nodeBridge.getLastWorkerThreadName()}",
            nodeBridge.getLastWorkerThreadName().startsWith("maya-node-bridge-worker")
        )
        assertNotEquals(testThreadName, nodeBridge.getLastWorkerThreadName())

        // Honest native libnode probe (false in JVM/no-NDK build)
        val status = nodeBridge.getStatus()
        assertFalse(status.libNodeNativeAvailable)
        assertEquals(NodeBackendKind.LOCAL_EMBEDDED_RHINO, status.activeBackend)

        val cli = terminal.execute("node -e console.log(10+5)")
        assertEquals(0, cli.exitCode)
        assertTrue(cli.stdout.contains("15"))
    }

    // TEST 6: npm / package.json compatibility check & local pure-JS require('./helper.js')
    @Test
    fun test06_npmCompatibilityGuardAndLocalRequire(): Unit = runBlocking {
        val projDir = nodeBridge.ensureProjectDir()
        File(projDir, "helper.js").writeText("module.exports = { greet: function(n) { return 'hi ' + n; } };")
        val jsRun = nodeBridge.runScript(
            """
            var h = require('./helper.js');
            console.log(h.greet('Maya'));
            """.trimIndent(),
            workingDir = projDir
        )
        assertTrue("Local require failed: ${jsRun.stderr}", jsRun.success)
        assertTrue(jsRun.stdout.contains("hi Maya"))

        // package.json with mixed pure-JS + native addon deps
        File(projDir, "package.json").writeText(
            """
            {
              "name": "maya-mixed-test",
              "version": "1.0.0",
              "dependencies": {
                "lodash": "^4.17.21",
                "sharp": "^0.33.0"
              }
            }
            """.trimIndent()
        )
        val report = nodeBridge.inspectPackageJson(projDir)
        assertTrue(report.packageJsonFound)
        assertTrue(report.pureJsCompatible.contains("lodash"))
        assertTrue(report.nativeAddonBlocked.contains("sharp"))
        assertEquals(NodeBackendKind.CLOUD_WORKER, report.recommendedBackend)

        val npmCmd = terminal.execute("npm status")
        assertEquals(0, npmCmd.exitCode)
        assertTrue(npmCmd.stdout.contains("sharp"))

        val npmInstall = terminal.execute("npm install sharp")
        assertEquals(126, npmInstall.exitCode)
        assertEquals(MedeExecutionBackend.CLOUD_WORKER, npmInstall.backend)
    }

    // TEST 7 & 8: Agent calls a real tool and receives/observes real tool output
    @Test
    fun test07_08_agentCallsRealToolAndObservesResult(): Unit = runBlocking {
        val res = masterBrain.runPlanActObserve(
            goal = "count words: Maya integrates Termux agents and Node bridge",
            threadId = "thread_3repo_tools"
        )
        assertTrue(res.success)
        assertTrue(res.trace.any { it.phase == "PLAN" && it.toolName == "word_count" })
        assertTrue(res.trace.any { it.phase == "OBSERVE" && it.observation.contains("7 words") })
        assertTrue(res.finalAnswer.contains("7 words"))

        // Second real tool: termux_catalog through the same unified loop
        val termuxRes = masterBrain.runPlanActObserve(
            goal = "check termux status",
            threadId = "thread_3repo_termux"
        )
        assertTrue(termuxRes.trace.any { it.phase == "OBSERVE" && it.toolName == "termux_catalog" })
        assertTrue(termuxRes.finalAnswer.contains("W^X=ENFORCED"))

        // Capability matrix reflects new integrations honestly
        val matrix = masterBrain.getAgentCapabilityMatrix()
        val masterEntry = matrix.first { it.agent == SpecializedAgent.MASTER_SUPERVISOR }
        assertTrue(masterEntry.tools.contains("PlanActObserveAgentLoop"))
        val jsEntry = matrix.first { it.agent == SpecializedAgent.JAVASCRIPT_DEVELOPER }
        assertTrue(jsEntry.tools.contains("NodeMobileBridge"))
    }

    // TEST 9: Agent memory persists across turns & in durable Room DB
    @Test
    fun test09_agentMemoryPersistsAcrossTurns(): Unit = runBlocking {
        val threadId = "thread_persist_${System.nanoTime()}"
        val r1 = agentLoop.run(goal = "check node status", threadId = threadId, persistMemory = true)
        assertTrue(r1.persistedToMemory)
        val r2 = agentLoop.run(goal = "inspect environment", threadId = threadId, persistMemory = true)
        assertTrue(r2.persistedToMemory)

        val checkpoint = agentLoop.getThreadCheckpoint(threadId)
        assertEquals(4, checkpoint.size) // 2 user + 2 assistant turns
        val roomMemories = memoryRepo.semanticSearchMemories("node status", limit = 5)
        assertTrue(roomMemories.any { it.category == "agent_thread:$threadId" })
    }

    // TEST 10: Simulated app restart preserves workspace files & nodejs-project state
    @Test
    fun test10_appRestartPreservesWorkspaceAndNodeProject(): Unit = runBlocking {
        val sentinelFile = File(terminal.rootWorkspace, "restart_sentinel.txt").apply {
            writeText("persisted_across_restart_v1", Charsets.UTF_8)
        }
        val nodeDir = nodeBridge.ensureProjectDir()
        val nodeSentinel = File(nodeDir, "index.js").apply {
            writeText("console.log('restarted-ok');", Charsets.UTF_8)
        }

        // Re-create brand-new instances simulating process restart
        val workspace2 = MayaWorkspaceManager(context)
        val pkg2 = MedePackageManager(context, workspace2)
        val bridge2 = NodeMobileBridge(context, EmbeddedJsRuntimeEngine())
        val term2 = MedeTerminalSessionManager(
            workspaceManager = workspace2,
            packageManager = pkg2,
            gitEngine = gitEngine,
            jsEngine = jsEngine,
            nodeBridge = bridge2
        )
        try {
            val cat = term2.execute("cat restart_sentinel.txt")
            assertEquals(0, cat.exitCode)
            assertTrue(cat.stdout.contains("persisted_across_restart_v1"))

            val nodeRun = bridge2.runFile(nodeSentinel)
            assertTrue(nodeRun.success)
            assertTrue(nodeRun.stdout.contains("restarted-ok"))
            assertTrue(File(bridge2.ensureProjectDir(), "package.json").exists())
            assertNotNull(sentinelFile.readText(Charsets.UTF_8))
        } finally {
            bridge2.shutdown()
        }
    }
}
