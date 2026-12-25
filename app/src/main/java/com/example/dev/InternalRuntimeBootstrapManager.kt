package com.example.dev

import android.content.Context
import android.os.Build
import com.example.github.RealGitEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class RuntimeInstallState(val label: String) {
    NOT_INSTALLED("Not Installed"),
    DOWNLOADING("Downloading"),
    VERIFYING("Verifying Integrity"),
    INSTALLING("Configuring Workspace"),
    INSTALLED("Installed & Verified"),
    INTERRUPTED_RECOVERABLE("Interrupted — Resume Available"),
    FAILED("Install Failed")
}

data class RuntimeCheckResult(
    val name: String,
    val command: String,
    val passed: Boolean,
    val exitCode: Int,
    val output: String,
    val backend: String,
    val note: String = ""
)

data class RuntimeBootstrapSnapshot(
    val state: RuntimeInstallState,
    val installRootPath: String,
    val version: String = InternalRuntimeBootstrapManager.RUNTIME_VERSION,
    val estimatedSizeMb: Int = 20,
    val diskUsageBytes: Long = 0L,
    val progressPercent: Int = 0,
    val statusMessage: String = "",
    val installedAtIso: String = "",
    val envVars: Map<String, String> = emptyMap(),
    val verifications: List<RuntimeCheckResult> = emptyList(),
    val requiresSeparateTermux: Boolean = false,
    val platformNote: String = InternalRuntimeBootstrapManager.ANDROID_15_NOTE
)

/**
 * First-Launch Internal Linux / Termux-Compatible Runtime Bootstrap Installer.
 *
 * Manages Maya's own self-contained development environment strictly inside
 * `context.filesDir/MayaRuntime/` — NO external Termux app installation required.
 *
 * Honest Android 15 (targetSdk 35) platform architecture:
 * - Android 10–15 allows native executables packaged read-only in `applicationInfo.nativeLibraryDir`
 *   (APK `lib/<abi>/lib*.so`), and pure-JVM engines running inside the app process.
 * - Android 10–15 enforces SELinux/W^X preventing `execve()` of arbitrary downloaded ELF binaries
 *   written into app-writable `filesDir/`.
 * - Therefore Maya delivers:
 *   1. Real private runtime filesystem (`rootfs/{bin,etc,home/maya,opt,tmp,var/log}`, `workspace/`).
 *   2. Real embedded **Git** (`RealGitEngine` via Eclipse JGit — clone, commit, branch, diff, push, pull).
 *   3. Real embedded **JavaScript** (`EmbeddedJsRuntimeEngine` via Mozilla Rhino ES6-partial).
 *   4. Real POSIX shell/coreutils probing (`/system/bin/sh`, `toybox`, `nativeLibraryDir`).
 *   5. Real resumable HTTPS downloader (HTTP `Range`, SHA-256 verification, atomic move, rollback).
 *   6. Honest cloud-worker routing for unbundled native binaries (`python3`, `pip`, `npm`, `ffmpeg`, `gradle`).
 */
class InternalRuntimeBootstrapManager(
    private val context: Context,
    private val packageManager: MedePackageManager,
    private val gitEngine: RealGitEngine,
    private val jsEngine: EmbeddedJsRuntimeEngine,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()
) {
    companion object {
        const val RUNTIME_VERSION = "1.0.0-mede-bootstrap"
        const val ANDROID_15_NOTE =
            "Android 15 allows embedded pure-JVM engines (JGit, Rhino JS) and APK nativeLibraryDir .so libraries, " +
                "but blocks execve() of arbitrary downloaded ELF binaries in writable filesDir/. " +
                "Heavy native tools (CPython, npm, FFmpeg transcoding, Gradle) use optional cloud workers."

        private val TRUSTED_DOWNLOAD_HOSTS = setOf(
            "github.com",
            "raw.githubusercontent.com",
            "objects.githubusercontent.com",
            "codeload.github.com",
            "127.0.0.1", // unit-test mock server only when explicitly permitted
            "localhost"
        )
        private val FORBIDDEN_EXEC_EXTENSIONS = listOf(".dex", ".jar", ".so", ".apk", ".aab", ".exe", ".elf")
    }

    val runtimeRoot: File = File(context.filesDir, "MayaRuntime")
    private val configDir = File(runtimeRoot, "config")
    private val rootfsDir = File(runtimeRoot, "rootfs")
    private val stagingDir = File(runtimeRoot, "staging")
    private val workspaceDir = File(runtimeRoot, "workspace")
    private val manifestFile = File(configDir, "runtime_manifest.json")
    private val envConfFile = File(configDir, "maya_runtime.conf")
    private val partialFlagFile = File(configDir, ".install_in_progress")

    private val _snapshot = MutableStateFlow(loadInitialSnapshot())
    val snapshot: StateFlow<RuntimeBootstrapSnapshot> = _snapshot.asStateFlow()

    fun isInstalled(): Boolean = _snapshot.value.state == RuntimeInstallState.INSTALLED

    fun defaultEnvironmentVariables(): Map<String, String> = mapOf(
        "MAYA_RUNTIME_HOME" to runtimeRoot.absolutePath,
        "HOME" to File(rootfsDir, "home/maya").absolutePath,
        "TMPDIR" to File(rootfsDir, "tmp").absolutePath,
        "WORKSPACE" to workspaceDir.absolutePath,
        "LANG" to "en_US.UTF-8",
        "TERM" to "xterm-256color",
        "MAYA_GIT_BACKEND" to "EMBEDDED_JGIT",
        "MAYA_JS_BACKEND" to "EMBEDDED_RHINO",
        "MAYA_PYTHON_BACKEND" to if (packageManager.probeNativeExecutablePath("python3") != null) "LOCAL_NATIVE" else "CLOUD_WORKER",
        "MAYA_FFMPEG_BACKEND" to if (packageManager.probeNativeExecutablePath("ffmpeg") != null) "LOCAL_NATIVE" else "ANDROID_MEDIA_API_AND_CLOUD",
        "ANDROID_ABI" to (Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown")
    )

    private fun loadInitialSnapshot(): RuntimeBootstrapSnapshot {
        if (partialFlagFile.exists()) {
            return RuntimeBootstrapSnapshot(
                state = RuntimeInstallState.INTERRUPTED_RECOVERABLE,
                installRootPath = runtimeRoot.absolutePath,
                diskUsageBytes = folderSize(runtimeRoot),
                statusMessage = "Previous runtime setup was interrupted. Resume or roll back safely."
            )
        }
        if (!manifestFile.exists()) {
            return RuntimeBootstrapSnapshot(
                state = RuntimeInstallState.NOT_INSTALLED,
                installRootPath = runtimeRoot.absolutePath,
                statusMessage = "Internal Maya runtime not yet initialized. Tap Install to set up (zero external Termux needed)."
            )
        }
        return runCatching {
            val j = JSONObject(manifestFile.readText(Charsets.UTF_8))
            val envObj = j.optJSONObject("envVars") ?: JSONObject()
            val envMap = buildMap<String, String> {
                envObj.keys().forEach { k -> put(k, envObj.optString(k)) }
            }
            val checksArr = j.optJSONArray("verifications") ?: JSONArray()
            val checks = (0 until checksArr.length()).map { i ->
                val c = checksArr.getJSONObject(i)
                RuntimeCheckResult(
                    name = c.getString("name"),
                    command = c.optString("command"),
                    passed = c.optBoolean("passed"),
                    exitCode = c.optInt("exitCode", -1),
                    output = c.optString("output"),
                    backend = c.optString("backend"),
                    note = c.optString("note")
                )
            }
            val stateStr = j.optString("state", RuntimeInstallState.INSTALLED.name)
            val parsedState = runCatching { RuntimeInstallState.valueOf(stateStr) }
                .getOrDefault(RuntimeInstallState.INSTALLED)
            RuntimeBootstrapSnapshot(
                state = parsedState,
                installRootPath = runtimeRoot.absolutePath,
                version = j.optString("version", RUNTIME_VERSION),
                diskUsageBytes = folderSize(runtimeRoot),
                progressPercent = if (parsedState == RuntimeInstallState.INSTALLED) 100 else 0,
                statusMessage = j.optString("statusMessage", "Internal runtime ready."),
                installedAtIso = j.optString("installedAtIso"),
                envVars = envMap,
                verifications = checks
            )
        }.getOrElse {
            RuntimeBootstrapSnapshot(
                state = RuntimeInstallState.INTERRUPTED_RECOVERABLE,
                installRootPath = runtimeRoot.absolutePath,
                statusMessage = "Runtime manifest corrupted (${it.message}). Re-run install to repair."
            )
        }
    }

    /**
     * Installs and configures Maya's private internal runtime filesystem, persistent config,
     * starter scripts, and verifies real execution. Requires explicit `userConsentGranted = true`.
     */
    suspend fun installInternalRuntime(
        userConsentGranted: Boolean,
        optionalBundleUrl: String? = null,
        expectedBundleSha256: String? = null,
        allowLocalhostForTest: Boolean = false
    ): RuntimeBootstrapSnapshot = withContext(Dispatchers.IO) {
        if (!userConsentGranted) {
            return@withContext _snapshot.value.copy(
                statusMessage = "User consent required before installing internal runtime."
            ).also { _snapshot.value = it }
        }
        try {
            configDir.mkdirs()
            stagingDir.mkdirs()
            partialFlagFile.writeText("started=${System.currentTimeMillis()}", Charsets.UTF_8)
            _snapshot.value = _snapshot.value.copy(
                state = RuntimeInstallState.INSTALLING,
                progressPercent = 15,
                statusMessage = "Creating private MayaRuntime filesystem…"
            )

            // 1. Build clean private Linux-like directory hierarchy
            val dirs = listOf(
                File(rootfsDir, "bin"),
                File(rootfsDir, "etc"),
                File(rootfsDir, "home/maya"),
                File(rootfsDir, "opt"),
                File(rootfsDir, "tmp"),
                File(rootfsDir, "var/log"),
                workspaceDir
            )
            dirs.forEach { it.mkdirs() }

            // 2. Optional resumable SHA-256-verified pure-data/script bundle download
            if (!optionalBundleUrl.isNullOrBlank()) {
                _snapshot.value = _snapshot.value.copy(
                    state = RuntimeInstallState.DOWNLOADING,
                    progressPercent = 35,
                    statusMessage = "Downloading verified runtime bundle…"
                )
                val destPart = File(stagingDir, "bundle.part")
                val dlRes = downloadWithResumeAndVerify(
                    url = optionalBundleUrl,
                    partFile = destPart,
                    expectedSha256 = expectedBundleSha256,
                    allowLocalhostForTest = allowLocalhostForTest
                )
                if (dlRes.isFailure) {
                    val err = dlRes.exceptionOrNull()?.message ?: "Download failed"
                    return@withContext _snapshot.value.copy(
                        state = RuntimeInstallState.INTERRUPTED_RECOVERABLE,
                        statusMessage = "Interrupted: $err (partial file preserved for resume)."
                    ).also { _snapshot.value = it }
                }
                _snapshot.value = _snapshot.value.copy(
                    state = RuntimeInstallState.VERIFYING,
                    progressPercent = 60,
                    statusMessage = "Verified SHA-256; staging bundle files…"
                )
                val finalBundle = File(File(rootfsDir, "opt"), "runtime_bundle.dat")
                if (!destPart.renameTo(finalBundle)) {
                    destPart.copyTo(finalBundle, overwrite = true)
                    destPart.delete()
                }
            }

            // 3. Install real starter scripts & persistent runtime configuration
            val envMap = defaultEnvironmentVariables()
            val confText = buildString {
                appendLine("# Maya Internal Runtime Configuration (v$RUNTIME_VERSION)")
                envMap.forEach { (k, v) -> appendLine("$k=$v") }
            }
            envConfFile.writeText(confText, Charsets.UTF_8)

            File(File(rootfsDir, "etc"), "maya-release").writeText(
                "NAME=\"Maya Internal Runtime\"\nVERSION=\"$RUNTIME_VERSION\"\nMODE=\"APP_PRIVATE_NON_ROOT\"\n",
                Charsets.UTF_8
            )
            File(File(rootfsDir, "bin"), "maya_env.sh").writeText(
                "#!/system/bin/sh\n" + envMap.entries.joinToString("\n") { "export ${it.key}=\"${it.value}\"" } + "\n",
                Charsets.UTF_8
            )
            File(workspaceDir, "hello_maya.js").writeText(
                "console.log('Maya JS runtime OK: ' + (2 + 2));\n",
                Charsets.UTF_8
            )
            File(workspaceDir, "hello_maya.py").writeText(
                "print('Maya Python script ready for local CPython or cloud worker')\n",
                Charsets.UTF_8
            )

            // 4. Execute real verification suite
            _snapshot.value = _snapshot.value.copy(
                state = RuntimeInstallState.VERIFYING,
                progressPercent = 80,
                statusMessage = "Running real runtime verification commands…"
            )
            val checks = runVerificationSuiteInternal()
            val installedAt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

            val finalSnap = RuntimeBootstrapSnapshot(
                state = RuntimeInstallState.INSTALLED,
                installRootPath = runtimeRoot.absolutePath,
                version = RUNTIME_VERSION,
                diskUsageBytes = folderSize(runtimeRoot),
                progressPercent = 100,
                statusMessage = "Installed (${checks.count { it.passed }}/${checks.size} checks passed). Zero external Termux required for Git & JS.",
                installedAtIso = installedAt,
                envVars = envMap,
                verifications = checks
            )
            persistManifest(finalSnap)
            partialFlagFile.delete()
            _snapshot.value = finalSnap
            finalSnap
        } catch (err: Exception) {
            val fail = RuntimeBootstrapSnapshot(
                state = RuntimeInstallState.FAILED,
                installRootPath = runtimeRoot.absolutePath,
                diskUsageBytes = folderSize(runtimeRoot),
                progressPercent = 0,
                statusMessage = "Install failed: ${err.message ?: err.javaClass.simpleName}"
            )
            _snapshot.value = fail
            fail
        }
    }

    /**
     * Rolls back an interrupted or broken installation while preserving user project files in `workspace/`.
     */
    suspend fun recoverOrRollback(): RuntimeBootstrapSnapshot = withContext(Dispatchers.IO) {
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        stagingDir.mkdirs()
        partialFlagFile.delete()
        val recoveredPkgs = packageManager.recoverIncompleteInstalls()
        val restored = if (manifestFile.exists()) {
            loadInitialSnapshot().copy(
                statusMessage = "Recovered staging area (cleaned $recoveredPkgs MEDE package(s))."
            )
        } else {
            RuntimeBootstrapSnapshot(
                state = RuntimeInstallState.NOT_INSTALLED,
                installRootPath = runtimeRoot.absolutePath,
                statusMessage = "Rolled back incomplete install cleanly (cleaned $recoveredPkgs MEDE package(s)). Ready to retry."
            )
        }
        _snapshot.value = restored
        restored
    }

    suspend fun runVerificationSuite(): List<RuntimeCheckResult> = withContext(Dispatchers.IO) {
        val checks = runVerificationSuiteInternal()
        val updated = _snapshot.value.copy(
            verifications = checks,
            diskUsageBytes = folderSize(runtimeRoot)
        )
        if (updated.state == RuntimeInstallState.INSTALLED) persistManifest(updated)
        _snapshot.value = updated
        checks
    }

    /**
     * Resumable HTTPS download with HTTP `Range`, strict host validation, forbidden-binary block,
     * and mandatory SHA-256 verification when provided.
     */
    fun downloadWithResumeAndVerify(
        url: String,
        partFile: File,
        expectedSha256: String? = null,
        allowLocalhostForTest: Boolean = false
    ): Result<File> = runCatching {
        val uri = URI(url.trim())
        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        val isLocalTest = allowLocalhostForTest && (host == "127.0.0.1" || host == "localhost")
        require(scheme == "https" || (isLocalTest && scheme == "http")) {
            "Only HTTPS downloads are allowed (got '$scheme')."
        }
        require(host in TRUSTED_DOWNLOAD_HOSTS || isLocalTest) {
            "Download host '$host' is not in the trusted allowlist."
        }
        val pathLower = uri.path.orEmpty().lowercase(Locale.ROOT)
        require(FORBIDDEN_EXEC_EXTENSIONS.none { pathLower.endsWith(it) }) {
            "Refusing to download executable binary into writable app storage."
        }

        partFile.parentFile?.mkdirs()
        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        val reqBuilder = Request.Builder().url(url).get()
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val code = resp.code
            if (code !in setOf(200, 206)) {
                error("HTTP $code downloading runtime bundle")
            }
            val append = code == 206 && existingBytes > 0L
            val bodyStream = resp.body?.byteStream() ?: error("Empty response body")
            bodyStream.use { input ->
                if (append) {
                    RandomAccessFile(partFile, "rw").use { raf ->
                        raf.seek(existingBytes)
                        val buf = ByteArray(8192)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            raf.write(buf, 0, r)
                        }
                    }
                } else {
                    FileOutputStream(partFile, false).use { out -> input.copyTo(out) }
                }
            }
        }
        if (!expectedSha256.isNullOrBlank()) {
            val actual = MedePackageManager.sha256Hex(partFile)
            if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) {
                partFile.delete()
                error("SHA-256 mismatch (expected ${expectedSha256.take(12)}…, got ${actual.take(12)}…)")
            }
        }
        partFile
    }

    private suspend fun runVerificationSuiteInternal(): List<RuntimeCheckResult> {
        val results = mutableListOf<RuntimeCheckResult>()

        // 1. POSIX shell probe
        val shPath = packageManager.probeNativeExecutablePath("sh")
        val shRes = if (shPath != null) {
            runCatching {
                val p = ProcessBuilder(shPath, "-c", "echo MAYA_SH_OK").start()
                val done = p.waitFor(4, TimeUnit.SECONDS)
                val out = p.inputStream.bufferedReader().readText().trim()
                if (!done) p.destroyForcibly()
                RuntimeCheckResult(
                    "POSIX Shell", "$shPath -c 'echo MAYA_SH_OK'",
                    passed = done && p.exitValue() == 0 && out == "MAYA_SH_OK",
                    exitCode = if (done) p.exitValue() else 124,
                    output = out, backend = "LOCAL_NATIVE"
                )
            }.getOrElse {
                RuntimeCheckResult("POSIX Shell", "sh -c ...", false, 1, it.message.orEmpty(), "LOCAL_NATIVE")
            }
        } else {
            RuntimeCheckResult("POSIX Shell", "sh", false, 127, "Not found", "UNAVAILABLE")
        }
        results += shRes

        // 2. Real embedded JavaScript (Rhino) execution
        val jsVer = EmbeddedJsRuntimeEngine.versionString()
        val jsRun = jsEngine.executeScript("console.log('MAYA_JS_OK:' + [1,2,3].reduce((a,b)=>a+b,0));")
        results += RuntimeCheckResult(
            "JavaScript (Node-compat)", "node -e \"console.log(...)\"",
            passed = jsRun.success && jsRun.stdout.contains("MAYA_JS_OK:6"),
            exitCode = if (jsRun.success) 0 else 1,
            output = "$jsVer | ${jsRun.stdout.ifBlank { jsRun.stderr }}",
            backend = jsRun.backend,
            note = "Real local execution via Mozilla Rhino (no npm native addons)."
        )

        // 3. Real embedded Git (JGit) version + init + commit + status test
        val gitVer = gitEngine.version()
        val tmpGitDir = File(context.cacheDir, "maya_git_verify_${System.nanoTime()}").apply { mkdirs() }
        val gitCheck = try {
            val initR = gitEngine.init(tmpGitDir)
            File(tmpGitDir, "verify.txt").writeText("maya-git-ok\n")
            val addR = gitEngine.add(tmpGitDir, "verify.txt")
            val commitR = gitEngine.commit(tmpGitDir, "Verify embedded JGit")
            val statusR = gitEngine.status(tmpGitDir)
            val ok = initR.success && addR.success && commitR.success && statusR.success && statusR.output.contains("clean")
            RuntimeCheckResult(
                "Git (Real VCS)", "git --version && init/add/commit/status",
                passed = ok,
                exitCode = if (ok) 0 else 1,
                output = "${gitVer.output} | ${commitR.output} | ${statusR.output.lineSequence().firstOrNull().orEmpty()}",
                backend = "EMBEDDED_JGIT"
            )
        } finally {
            tmpGitDir.deleteRecursively()
        }
        results += gitCheck

        // 4. Honest Python 3 probe (no fake success)
        val pyPath = packageManager.probeNativeExecutablePath("python3")
        results += probeNativeBinaryCheck("Python 3", "python3 --version", pyPath, "Install Termux or run via GitHub Actions cloud worker.")

        // 5. Honest FFmpeg probe (no fake success)
        val ffPath = packageManager.probeNativeExecutablePath("ffmpeg")
        results += probeNativeBinaryCheck("FFmpeg", "ffmpeg -version", ffPath, "Basic MP4 trim/audio extract uses Android MediaMuxer locally; full transcode uses cloud worker.")

        // 6. Real ZIP compress/extract roundtrip
        val zipRes = runCatching {
            val zFile = File(context.cacheDir, "maya_zip_verify_${System.nanoTime()}.zip")
            ZipOutputStream(FileOutputStream(zFile)).use { zos ->
                zos.putNextEntry(ZipEntry("hello.txt"))
                zos.write("zip-ok".toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            var extracted = ""
            ZipInputStream(FileInputStream(zFile)).use { zis ->
                if (zis.nextEntry != null) extracted = zis.readBytes().toString(Charsets.UTF_8)
            }
            zFile.delete()
            RuntimeCheckResult("ZIP Archive", "zip/unzip roundtrip", extracted == "zip-ok", 0, extracted, "JVM_ZIP")
        }.getOrElse {
            RuntimeCheckResult("ZIP Archive", "zip/unzip roundtrip", false, 1, it.message.orEmpty(), "JVM_ZIP")
        }
        results += zipRes

        // 7. Real MEDE package install + verify + remove roundtrip
        val pkgTestId = "maya.verify.probe"
        val inst = packageManager.installLocalBundle(
            packageId = pkgTestId, name = "Verify Probe", version = "1.0.0",
            type = MedePackageType.SCRIPT_BUNDLE, fileName = "probe.txt",
            content = "ok".toByteArray(Charsets.UTF_8)
        )
        val integ = packageManager.checkPackageIntegrity(pkgTestId).first
        val removed = packageManager.removePackage(pkgTestId)
        results += RuntimeCheckResult(
            "MEDE Package Manager", "pkg install/verify/remove",
            passed = inst.success && integ && removed,
            exitCode = if (inst.success && integ && removed) 0 else 1,
            output = "install=${inst.success}, sha256=$integ, remove=$removed",
            backend = "MEDE_REGISTRY"
        )

        // 8. Persistence check (config file readable)
        val confOk = envConfFile.exists() && envConfFile.readText(Charsets.UTF_8).contains("MAYA_RUNTIME_HOME=")
        results += RuntimeCheckResult(
            "Runtime Persistence", "verify maya_runtime.conf",
            passed = confOk, exitCode = if (confOk) 0 else 1,
            output = if (confOk) "Persisted at ${envConfFile.name}" else "Config missing",
            backend = "INTERNAL_STORAGE"
        )

        return results
    }

    private fun probeNativeBinaryCheck(name: String, cmd: String, path: String?, fallbackNote: String): RuntimeCheckResult {
        if (path == null) {
            return RuntimeCheckResult(
                name = name, command = cmd, passed = false, exitCode = 127,
                output = "$name binary not installed locally in Android 15 sandbox.",
                backend = "CLOUD_WORKER",
                note = fallbackNote
            )
        }
        return runCatching {
            val flag = if (name == "FFmpeg") "-version" else "--version"
            val p = ProcessBuilder(path, flag).redirectErrorStream(true).start()
            val done = p.waitFor(4, TimeUnit.SECONDS)
            val line = p.inputStream.bufferedReader().readText().lineSequence().firstOrNull().orEmpty().take(120)
            if (!done) p.destroyForcibly()
            RuntimeCheckResult(
                name = name, command = cmd,
                passed = done && p.exitValue() == 0,
                exitCode = if (done) p.exitValue() else 124,
                output = line.ifBlank { path }, backend = "LOCAL_NATIVE"
            )
        }.getOrElse {
            RuntimeCheckResult(name, cmd, false, 1, it.message.orEmpty(), "LOCAL_NATIVE", fallbackNote)
        }
    }

    private fun persistManifest(snap: RuntimeBootstrapSnapshot) {
        configDir.mkdirs()
        val checksArr = JSONArray()
        snap.verifications.forEach { c ->
            checksArr.put(
                JSONObject()
                    .put("name", c.name)
                    .put("command", c.command)
                    .put("passed", c.passed)
                    .put("exitCode", c.exitCode)
                    .put("output", c.output)
                    .put("backend", c.backend)
                    .put("note", c.note)
            )
        }
        val obj = JSONObject()
            .put("state", snap.state.name)
            .put("version", snap.version)
            .put("installedAtIso", snap.installedAtIso)
            .put("statusMessage", snap.statusMessage)
            .put("envVars", JSONObject(snap.envVars))
            .put("verifications", checksArr)
        manifestFile.writeText(obj.toString(2), Charsets.UTF_8)
    }

    private fun folderSize(dir: File): Long = runCatching {
        if (!dir.exists()) return 0L
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)
}
