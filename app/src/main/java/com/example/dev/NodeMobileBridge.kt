package com.example.dev

import android.content.Context
import com.example.data.MayaWorkspaceManager
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

enum class NodeBackendKind(val label: String) {
    LOCAL_LIBNODE_JNI("Local Native libnode.so (JNI)"),
    LOCAL_EMBEDDED_RHINO("Local Embedded Rhino JS (Pure JVM)"),
    CLOUD_WORKER("GitHub Actions Cloud Worker")
}

data class NodeBridgeMessage(
    val channel: String,
    val payload: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class NpmCompatibilityReport(
    val packageJsonFound: Boolean,
    val projectName: String,
    val dependencies: List<String>,
    val pureJsCompatible: List<String>,
    val nativeAddonBlocked: List<String>,
    val recommendedBackend: NodeBackendKind,
    val summary: String
)

data class NodeBridgeStatus(
    val libNodeNativeAvailable: Boolean,
    val activeBackend: NodeBackendKind,
    val projectDirPath: String,
    val engineVersion: String,
    val reason: String
)

/**
 * Clean Kotlin Node.js / JS mobile bridge adapted from the MIT-licensed architecture
 * of `nodejs-mobile/nodejs-mobile-react-native` (`RNNodeJsMobileModule.java`,
 * commit `4eb92533b8517b5b99224b1d81c9c5ab3e5ef220`) — with ZERO React Native plugin.
 *
 * Verified native status:
 * - Upstream `android/libnode/` contains headers only (`include/node/` header files) with NO prebuilt
 *   `libnode.so`, and this build container has no Android NDK or CMake.
 * - Therefore `LOCAL_LIBNODE_JNI` is probed safely without crashing; when unavailable,
 *   Maya executes JS immediately on a dedicated background worker thread via
 *   `EmbeddedJsRuntimeEngine` (`LOCAL_EMBEDDED_RHINO`) with named bi-directional message
 *   channels (`sendMessageToRuntime` / `registerChannelListener`) and routes native C++
 *   `.node` npm addons honestly to `CLOUD_WORKER` (GitHub Actions).
 */
class NodeMobileBridge(
    private val projectRootDir: File,
    private val jsEngine: EmbeddedJsRuntimeEngine = EmbeddedJsRuntimeEngine()
) {
    constructor(
        context: Context,
        jsEngine: EmbeddedJsRuntimeEngine = EmbeddedJsRuntimeEngine()
    ) : this(
        projectRootDir = File(context.filesDir, "MayaRuntime/nodejs-project"),
        jsEngine = jsEngine
    )

    companion object {
        private val KNOWN_NATIVE_ADDONS = setOf(
            "sharp", "sqlite3", "better-sqlite3", "bcrypt", "canvas", "node-sass",
            "fsevents", "re2", "grpc", "puppeteer", "playwright", "ffmpeg-static",
            "esbuild", "swc", "@swc/core", "bufferutil", "utf-8-validate", "serialport"
        )
    }

    private val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "maya-node-bridge-worker").apply { isDaemon = true }
    }
    private val workerDispatcher = workerExecutor.asCoroutineDispatcher()

    private val channelListeners = ConcurrentHashMap<String, CopyOnWriteArrayList<(NodeBridgeMessage) -> Unit>>()
    private val messageInbox = ConcurrentHashMap<String, CopyOnWriteArrayList<String>>()
    private val emittedHistory = CopyOnWriteArrayList<NodeBridgeMessage>()

    @Volatile
    private var lastWorkerThreadName: String = ""

    val libNodeNativeAvailable: Boolean by lazy {
        runCatching {
            System.loadLibrary("node")
            true
        }.getOrDefault(false)
    }

    val activeBackend: NodeBackendKind
        get() = if (libNodeNativeAvailable) NodeBackendKind.LOCAL_LIBNODE_JNI else NodeBackendKind.LOCAL_EMBEDDED_RHINO

    fun ensureProjectDir(): File = projectRootDir.apply {
        mkdirs()
        val pkg = File(this, "package.json")
        if (!pkg.exists()) {
            pkg.writeText(
                JSONObject()
                    .put("name", "maya-nodejs-workspace")
                    .put("version", "1.0.0")
                    .put("private", true)
                    .put("main", "index.js")
                    .put("description", "Persistent Maya local JS workspace")
                    .toString(2),
                Charsets.UTF_8
            )
        }
    }

    fun getStatus(): NodeBridgeStatus {
        val dir = ensureProjectDir()
        return NodeBridgeStatus(
            libNodeNativeAvailable = libNodeNativeAvailable,
            activeBackend = activeBackend,
            projectDirPath = dir.absolutePath,
            engineVersion = if (libNodeNativeAvailable) "libnode (native JNI)" else EmbeddedJsRuntimeEngine.versionString(),
            reason = if (libNodeNativeAvailable) {
                "Native libnode.so loaded successfully."
            } else {
                "Prebuilt libnode.so not bundled (upstream repo ships headers only; build container has no NDK/CMake). Running real embedded Rhino JS on dedicated background thread."
            }
        )
    }

    fun registerChannelListener(channel: String, listener: (NodeBridgeMessage) -> Unit) {
        channelListeners.getOrPut(channel) { CopyOnWriteArrayList() }.add(listener)
    }

    fun sendMessageToRuntime(channel: String, payload: String) {
        val safe = MayaWorkspaceManager.redactSecrets(payload)
        messageInbox.getOrPut(channel) { CopyOnWriteArrayList() }.add(safe)
    }

    fun getEmittedMessages(channel: String? = null): List<NodeBridgeMessage> =
        if (channel == null) emittedHistory.toList() else emittedHistory.filter { it.channel == channel }

    fun getLastWorkerThreadName(): String = lastWorkerThreadName

    suspend fun runScript(
        script: String,
        sourceName: String = "inline.js",
        workingDir: File = ensureProjectDir()
    ): JsExecutionResult = withContext(workerDispatcher) {
        lastWorkerThreadName = Thread.currentThread().name
        val wrapped = injectBridgeShim(script, workingDir)
        val result = jsEngine.executeScript(wrapped, sourceName)
        val parsed = extractBridgeChannelEvents(result.stdout)
        parsed.second.forEach { msg -> emitToApp(msg.channel, msg.payload) }
        result.copy(
            stdout = parsed.first,
            backend = activeBackend.name
        )
    }

    suspend fun runFile(file: File): JsExecutionResult = withContext(workerDispatcher) {
        if (!file.exists() || !file.isFile) {
            return@withContext JsExecutionResult(false, "", "JS file not found: ${file.name}", backend = activeBackend.name)
        }
        val script = file.readText(Charsets.UTF_8)
        runScript(script, file.name, file.parentFile ?: ensureProjectDir())
    }

    fun inspectPackageJson(dir: File = ensureProjectDir()): NpmCompatibilityReport {
        val pkgFile = File(dir, "package.json")
        if (!pkgFile.exists()) {
            return NpmCompatibilityReport(
                packageJsonFound = false,
                projectName = "",
                dependencies = emptyList(),
                pureJsCompatible = emptyList(),
                nativeAddonBlocked = emptyList(),
                recommendedBackend = activeBackend,
                summary = "No package.json found in ${dir.name}. Pure JS scripts run locally on ${activeBackend.label}."
            )
        }
        return runCatching {
            val json = JSONObject(pkgFile.readText(Charsets.UTF_8))
            val name = json.optString("name", dir.name)
            val allDeps = mutableListOf<String>()
            listOf("dependencies", "devDependencies").forEach { key ->
                val obj = json.optJSONObject(key)
                obj?.keys()?.forEach { dep -> allDeps += dep }
            }
            val nativeBlocked = allDeps.filter { dep ->
                val low = dep.lowercase()
                low in KNOWN_NATIVE_ADDONS || low.contains("gyp") || low.contains("native")
            }
            val pureJs = allDeps.filterNot { it in nativeBlocked }
            val backend = if (nativeBlocked.isNotEmpty() && !libNodeNativeAvailable) {
                NodeBackendKind.CLOUD_WORKER
            } else {
                activeBackend
            }
            val summary = buildString {
                append("package.json '$name': ${allDeps.size} dep(s) • ")
                append("Pure-JS local-safe: ${pureJs.size} • ")
                append("Native addon / cloud-only: ${nativeBlocked.size}")
                if (nativeBlocked.isNotEmpty()) append(" (${nativeBlocked.joinToString(", ")})")
                append(" • Recommended: ${backend.label}.")
                if (!libNodeNativeAvailable) append(" Note: full npm CLI install requires Node 18+/libnode or GitHub Actions cloud worker.")
            }
            NpmCompatibilityReport(
                packageJsonFound = true,
                projectName = name,
                dependencies = allDeps,
                pureJsCompatible = pureJs,
                nativeAddonBlocked = nativeBlocked,
                recommendedBackend = backend,
                summary = summary
            )
        }.getOrElse { err ->
            NpmCompatibilityReport(
                packageJsonFound = true,
                projectName = "",
                dependencies = emptyList(),
                pureJsCompatible = emptyList(),
                nativeAddonBlocked = emptyList(),
                recommendedBackend = NodeBackendKind.CLOUD_WORKER,
                summary = "Invalid package.json: ${err.message}"
            )
        }
    }

    /**
     * Inlines simple local `require('./file.js')` modules safely inside the project root
     * and exposes a lightweight `bridge.send(channel, payload)` & `bridge.poll(channel)` API
     * matching `nodejs-mobile`'s message channel contract.
     */
    private fun injectBridgeShim(script: String, baseDir: File): String {
        val baseCanon = baseDir.canonicalFile
        val inlinedModules = LinkedHashMap<String, String>()
        val requireRegex = Regex("""require\(\s*['"](\./[^'"]+\.js)['"]\s*\)""")
        for (match in requireRegex.findAll(script)) {
            val rel = match.groupValues[1]
            val target = File(baseDir, rel).canonicalFile
            if (target.path.startsWith(baseCanon.path + File.separator) && target.exists() && target.isFile && target.length() < 64_000L) {
                inlinedModules[rel] = target.readText(Charsets.UTF_8)
            }
        }
        val inboxJson = JSONObject().apply {
            messageInbox.forEach { (ch, queue) ->
                put(ch, queue.joinToString("\n"))
                queue.clear()
            }
        }.toString()

        val moduleEntries = inlinedModules.entries.joinToString("\n") { (rel, code) ->
            val escapedKey = JSONObject.quote(rel)
            val escapedCode = JSONObject.quote(code)
            "__mayaModules[$escapedKey] = $escapedCode;"
        }

        return """
            var __mayaInbox = $inboxJson;
            var __mayaModules = {};
            $moduleEntries
            var bridge = {
              send: function(ch, msg) { console.log("__MAYA_BRIDGE__" + ch + "::" + String(msg)); },
              poll: function(ch) { var v = __mayaInbox[ch] || ""; delete __mayaInbox[ch]; return v; }
            };
            var module = { exports: {} };
            var exports = module.exports;
            function require(id) {
              if (__mayaModules[id]) {
                var m = { exports: {} };
                var fn = new Function("module", "exports", "require", __mayaModules[id]);
                fn(m, m.exports, require);
                return m.exports;
              }
              throw new Error("Module '" + id + "' is not bundled locally. Use local './file.js' or run npm install in GitHub Actions cloud worker.");
            }
            $script
        """.trimIndent()
    }

    private fun extractBridgeChannelEvents(stdout: String): Pair<String, List<NodeBridgeMessage>> {
        val visible = mutableListOf<String>()
        val events = mutableListOf<NodeBridgeMessage>()
        val prefix = "__MAYA_BRIDGE__"
        for (line in stdout.lines()) {
            if (line.startsWith(prefix)) {
                val rest = line.removePrefix(prefix)
                val sep = rest.indexOf("::")
                if (sep > 0) {
                    events += NodeBridgeMessage(
                        channel = rest.substring(0, sep),
                        payload = MayaWorkspaceManager.redactSecrets(rest.substring(sep + 2))
                    )
                    continue
                }
            }
            visible += line
        }
        return visible.joinToString("\n").trimEnd() to events
    }

    private fun emitToApp(channel: String, payload: String) {
        val msg = NodeBridgeMessage(channel = channel, payload = payload)
        emittedHistory += msg
        while (emittedHistory.size > 100) emittedHistory.removeAt(0)
        channelListeners[channel]?.forEach { listener ->
            runCatching { listener(msg) }
        }
    }

    fun shutdown() {
        runCatching { workerExecutor.shutdownNow() }
    }
}
