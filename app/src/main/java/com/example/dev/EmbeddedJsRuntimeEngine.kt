package com.example.dev

import com.example.data.MayaWorkspaceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context as RhinoContext
import org.mozilla.javascript.FunctionObject
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import java.io.File

data class JsExecutionResult(
    val success: Boolean,
    val stdout: String,
    val stderr: String,
    val returnValue: String = "",
    val durationMs: Long = 0L,
    val backend: String = "EMBEDDED_RHINO"
)

/**
 * REAL embedded JavaScript runtime powered by Mozilla Rhino (pure JVM, interpreted mode
 * `optimizationLevel = -1` for Android 15 ART compatibility — ZERO external Termux required).
 *
 * Security invariants:
 * - Strict `ClassShutter` blocks arbitrary Java reflection (`Runtime`, `ProcessBuilder`, `File`, etc.)
 *   from untrusted JS scripts.
 * - Instruction-count & wall-clock guards stop infinite loops safely.
 * - Provides real `console.log`, `console.error`, `console.warn`, and `print`.
 * - Secret values in stdout/stderr are redacted via `MayaWorkspaceManager.redactSecrets`.
 */
class EmbeddedJsRuntimeEngine(
    private val maxInstructions: Long = 200_000L,
    private val maxExecutionMs: Long = 5_000L
) {
    companion object {
        const val ENGINE_VERSION = "1.7.15 (embedded Rhino ES6-partial)"

        fun versionString(): String = "node-compat (rhino $ENGINE_VERSION)"
    }

    private class TimeoutError(msg: String) : Error(msg)

    private class SandboxedRhinoContextFactory(
        private val maxMs: Long
    ) : org.mozilla.javascript.ContextFactory() {
        @Volatile
        private var startTimeMs: Long = 0L
        @Volatile
        private var instructionCount: Long = 0L
        @Volatile
        private var maxInst: Long = 200_000L

        fun resetBudget(maxInstructions: Long) {
            startTimeMs = System.currentTimeMillis()
            instructionCount = 0L
            maxInst = maxInstructions
        }

        override fun makeContext(): RhinoContext =
            super.makeContext().apply {
                optimizationLevel = -1 // Required on Android ART (no JVM bytecode emission)
                languageVersion = RhinoContext.VERSION_ES6
                instructionObserverThreshold = 10_000
                setClassShutter(ClassShutter { fullClassName ->
                    // Block arbitrary JVM/Android host escape from scripts
                    fullClassName.startsWith("java.lang.String") ||
                        fullClassName.startsWith("java.lang.Math") ||
                        fullClassName.startsWith("java.lang.Number")
                })
            }

        override fun observeInstructionCount(cx: RhinoContext, count: Int) {
            instructionCount += count
            if (instructionCount > maxInst) {
                throw TimeoutError("Script exceeded instruction budget ($maxInst).")
            }
            if (System.currentTimeMillis() - startTimeMs > maxMs) {
                throw TimeoutError("Script exceeded execution timeout (${maxMs}ms).")
            }
        }
    }

    suspend fun executeScript(script: String, sourceName: String = "script.js"): JsExecutionResult =
        withContext(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            val stdout = StringBuilder()
            val stderr = StringBuilder()
            val factory = SandboxedRhinoContextFactory(maxExecutionMs).also {
                it.resetBudget(maxInstructions)
            }
            val cx = factory.enterContext()
            try {
                val scope: Scriptable = cx.initSafeStandardObjects()

                // Wire real print() and console.log/warn/error
                val printFn = object : org.mozilla.javascript.BaseFunction() {
                    override fun call(
                        ctx: RhinoContext,
                        s: Scriptable,
                        thisObj: Scriptable,
                        args: Array<out Any?>
                    ): Any {
                        val line = args.joinToString(" ") { RhinoContext.toString(it) }
                        if (stdout.length < 16_000) stdout.appendLine(line)
                        return org.mozilla.javascript.Undefined.instance
                    }
                }
                val errFn = object : org.mozilla.javascript.BaseFunction() {
                    override fun call(
                        ctx: RhinoContext,
                        s: Scriptable,
                        thisObj: Scriptable,
                        args: Array<out Any?>
                    ): Any {
                        val line = args.joinToString(" ") { RhinoContext.toString(it) }
                        if (stderr.length < 8_000) stderr.appendLine(line)
                        return org.mozilla.javascript.Undefined.instance
                    }
                }
                ScriptableObject.putProperty(scope, "print", printFn)
                val consoleObj = cx.newObject(scope)
                ScriptableObject.putProperty(consoleObj, "log", printFn)
                ScriptableObject.putProperty(consoleObj, "info", printFn)
                ScriptableObject.putProperty(consoleObj, "warn", errFn)
                ScriptableObject.putProperty(consoleObj, "error", errFn)
                ScriptableObject.putProperty(scope, "console", consoleObj)

                val result = cx.evaluateString(scope, script, sourceName, 1, null)
                val retStr = if (result == null || result === org.mozilla.javascript.Undefined.instance) {
                    ""
                } else {
                    RhinoContext.toString(result)
                }
                JsExecutionResult(
                    success = true,
                    stdout = MayaWorkspaceManager.redactSecrets(stdout.toString().trimEnd()),
                    stderr = MayaWorkspaceManager.redactSecrets(stderr.toString().trimEnd()),
                    returnValue = MayaWorkspaceManager.redactSecrets(retStr),
                    durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                )
            } catch (te: TimeoutError) {
                JsExecutionResult(
                    success = false,
                    stdout = MayaWorkspaceManager.redactSecrets(stdout.toString().trimEnd()),
                    stderr = te.message ?: "JS execution timed out",
                    durationMs = System.currentTimeMillis() - started
                )
            } catch (ex: Throwable) {
                JsExecutionResult(
                    success = false,
                    stdout = MayaWorkspaceManager.redactSecrets(stdout.toString().trimEnd()),
                    stderr = MayaWorkspaceManager.redactSecrets(ex.message ?: ex.javaClass.simpleName),
                    durationMs = System.currentTimeMillis() - started
                )
            } finally {
                RhinoContext.exit()
            }
        }

    suspend fun executeFile(file: File): JsExecutionResult = withContext(Dispatchers.IO) {
        if (!file.exists() || !file.isFile) {
            return@withContext JsExecutionResult(false, "", "JS file not found: ${file.name}")
        }
        if (file.length() > 256_000L) {
            return@withContext JsExecutionResult(false, "", "JS file too large (max 256 KB).")
        }
        executeScript(file.readText(Charsets.UTF_8), file.name)
    }
}
