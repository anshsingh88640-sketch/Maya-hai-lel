package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.MayaWorkspaceManager
import com.example.dev.ControlToolRequest
import com.example.dev.MayaAutonomousControlEngine
import com.example.dev.MayaControlTool
import com.example.dev.MedePackageManager
import com.example.dev.MedePackageStatus
import com.example.dev.MedePackageType
import com.example.dev.MedeTerminalSessionManager
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MedeAndControlUnitTest {

    private lateinit var context: Context
    private lateinit var workspace: MayaWorkspaceManager
    private lateinit var pkgManager: MedePackageManager
    private lateinit var terminal: MedeTerminalSessionManager
    private lateinit var control: MayaAutonomousControlEngine
    private lateinit var server: HttpServer
    private var baseUrl = ""

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        workspace = MayaWorkspaceManager(context)
        pkgManager = MedePackageManager(context, workspace)
        terminal = MedeTerminalSessionManager(workspace, pkgManager)
        control = MayaAutonomousControlEngine(terminal, pkgManager)

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/pkg/helper.txt") { ex ->
            val body = "print('maya helper')".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `mede initial setup verifies hardware workspace rw and sha256`() = runBlocking {
        val report = pkgManager.runInitialSetup()
        assertTrue(report.workspaceVerified)
        assertTrue(report.readWriteProbePassed)
        assertTrue(report.sha256ProbePassed)
        assertTrue(File(report.reportPath).exists())
    }

    @Test
    fun `package manager installs verifies recovers and blocks executable binaries`() = runBlocking {
        val payload = "print('hello')".toByteArray(Charsets.UTF_8)
        val okInstall = pkgManager.installLocalBundle(
            packageId = "maya.helper",
            name = "Helper",
            version = "1.0.0",
            type = MedePackageType.SCRIPT_BUNDLE,
            fileName = "helper.py",
            content = payload
        )
        assertTrue(okInstall.success)
        assertEquals(MedePackageStatus.INSTALLED, okInstall.status)
        assertTrue(pkgManager.checkPackageIntegrity("maya.helper").first)

        // Dependent package succeeds after dep installed, fails without dep
        val missingDep = pkgManager.installLocalBundle(
            packageId = "maya.child",
            name = "Child",
            version = "1.0.0",
            type = MedePackageType.SCRIPT_BUNDLE,
            fileName = "child.py",
            content = payload,
            dependencies = listOf("nonexistent.dep")
        )
        assertFalse(missingDep.success)
        assertTrue(missingDep.message.contains("Missing dependencies"))

        // Reject forbidden executable extension
        val blocked = pkgManager.installLocalBundle(
            packageId = "evil.bin",
            name = "Evil",
            version = "1.0.0",
            type = MedePackageType.SCRIPT_BUNDLE,
            fileName = "libevil.so",
            content = payload
        )
        assertFalse(blocked.success)

        // Reject wrong SHA-256 checksum on HTTP download
        val badSha = pkgManager.installPackageFromUrl(
            packageId = "bad.sha",
            name = "BadSha",
            version = "1.0.0",
            type = MedePackageType.SCRIPT_BUNDLE,
            downloadUrl = "$baseUrl/pkg/helper.txt",
            expectedSha256 = "0".repeat(64),
            allowLocalTestHost = true
        )
        assertFalse(badSha.success)
        assertEquals(MedePackageStatus.FAILED, badSha.status)

        // Accept matching SHA-256 checksum on HTTP download
        val goodHash = MedePackageManager.sha256Hex("print('maya helper')".toByteArray(Charsets.UTF_8))
        val goodSha = pkgManager.installPackageFromUrl(
            packageId = "good.sha",
            name = "GoodSha",
            version = "1.0.0",
            type = MedePackageType.SCRIPT_BUNDLE,
            downloadUrl = "$baseUrl/pkg/helper.txt",
            expectedSha256 = goodHash,
            allowLocalTestHost = true
        )
        assertTrue(goodSha.success)

        // Remove package cleanly
        assertTrue(pkgManager.removePackage("maya.helper"))
        assertTrue(pkgManager.removePackage("good.sha"))
    }

    @Test
    fun `terminal supports sessions files zip json and blocks injection traversal secrets`() = runBlocking {
        val s2 = terminal.createSession("Build")
        assertTrue(terminal.switchSession(s2.sessionId))
        assertFalse(terminal.setEnvVar(s2.sessionId, "GITHUB_TOKEN", "ghp_secret123"))
        assertTrue(terminal.setEnvVar(s2.sessionId, "APP_MODE", "dev"))

        assertEquals(0, terminal.execute("mkdir proj").exitCode)
        assertEquals(0, terminal.execute("cd proj").exitCode)
        assertEquals("proj", terminal.execute("pwd").stdout.trim())

        File(terminal.resolveSafeDir("proj"), "data.json").writeText("{\"a\":1}")
        assertTrue(terminal.execute("json data.json").stdout.contains("\"a\": 1"))
        assertEquals(0, terminal.execute("zip out.zip data.json").exitCode)
        assertEquals(0, terminal.execute("unzip out.zip extracted").exitCode)
        assertTrue(terminal.execute("cat extracted/data.json").stdout.contains("\"a\":1"))

        // Security checks: block traversal, chaining, privilege escalation, redact secrets
        assertNotEquals(0, terminal.execute("cd ../../..").exitCode)
        assertEquals(126, terminal.execute("echo hi && echo bye").exitCode)
        assertEquals(126, terminal.execute("sudo ls").exitCode)
        assertEquals(126, terminal.execute("rm -rf /").exitCode)
        val echoed = terminal.execute("echo AIzaSyFakeSecretValue123456789012345").stdout
        assertFalse(echoed.contains("AIzaSyFakeSecretValue"))

        // Honest missing native binary response (never fakes success)
        val unbundled = terminal.execute("totally_missing_binary_xyz")
        assertEquals(127, unbundled.exitCode)

        assertTrue(terminal.closeSession(s2.sessionId))
    }

    @Test
    fun `autonomous control engine exposes 21 tools and enforces approval gates`() = runBlocking {
        assertEquals(21, MayaControlTool.entries.size)

        // Sensitive delete must be blocked without explicit approval
        val blockedDelete = control.invoke(
            ControlToolRequest(MayaControlTool.DELETE_FILE, mapOf("path" to "foo.txt"), approvedByUser = false)
        )
        assertFalse(blockedDelete.success)
        assertTrue(blockedDelete.error.contains("explicit user approval"))

        // Create -> read -> edit -> delete (approved) cycle verifies every step
        assertTrue(control.invoke(ControlToolRequest(MayaControlTool.CREATE_PROJECT, mapOf("name" to "demo_proj"))).verified)
        assertTrue(control.invoke(ControlToolRequest(MayaControlTool.CREATE_FILE, mapOf("path" to "demo_proj/note.txt", "content" to "hello world"))).verified)
        assertTrue(control.invoke(ControlToolRequest(MayaControlTool.EDIT_FILE, mapOf("path" to "demo_proj/note.txt", "target" to "world", "replacement" to "maya"))).verified)
        assertEquals("hello maya", control.invoke(ControlToolRequest(MayaControlTool.READ_FILE, mapOf("path" to "demo_proj/note.txt"))).output)
        assertTrue(control.invoke(ControlToolRequest(MayaControlTool.DELETE_FILE, mapOf("path" to "demo_proj"), approvedByUser = true)).verified)
        assertTrue(control.invoke(ControlToolRequest(MayaControlTool.INSPECT_LOGS)).output.contains("delete_file"))
    }
}
