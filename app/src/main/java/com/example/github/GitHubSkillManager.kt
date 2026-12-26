package com.example.github

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.data.MayaWorkspaceManager
import com.example.data.SecurePreferencesRepository
import com.example.db.MayaMemoryRepository
import com.example.db.SkillLibraryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class GitHubConnectionResult(
    val connected: Boolean,
    val username: String = "",
    val displayName: String = "",
    val message: String
)

data class GitHubSkillImportResult(
    val success: Boolean,
    val skillId: String = "",
    val repoFullName: String = "",
    val extractedTitle: String = "",
    val filesInspected: List<String> = emptyList(),
    val message: String
)

data class GitHubWorkflowResult(
    val success: Boolean,
    val repoFullName: String = "",
    val workflowFile: String = "",
    val httpCode: Int = 0,
    val message: String
)

data class GitHubWorkflowRunStatus(
    val success: Boolean,
    val status: String = "unknown",     // queued | in_progress | completed
    val conclusion: String = "",        // success | failure | cancelled | ""
    val runNumber: Int = 0,
    val htmlUrl: String = "",
    val message: String
)

data class GitHubRepoSummary(
    val fullName: String,
    val description: String,
    val isPrivate: Boolean,
    val defaultBranch: String
)

/**
 * GitHub API Skill Importer & Cloud Actions Workflow Trigger (`GitHubSkillManager`).
 *
 * Security invariants:
 * - Communicates strictly over HTTPS with `api.github.com`.
 * - Reads the user's GitHub Personal Access Token (PAT) from `EncryptedSharedPreferences`.
 * - Never logs, persists in plain files, or echoes the token.
 * - Validates `owner/repo` segments and workflow filenames strictly to prevent path traversal.
 * - Never crashes on offline, rate-limit, timeout, or auth failures (returns Hinglish/English status).
 */
class GitHubSkillManager(
    private val prefsRepo: SecurePreferencesRepository,
    private val memoryRepo: MayaMemoryRepository,
    private val workspace: MayaWorkspaceManager,
    private val baseApiUrl: String = DEFAULT_API_BASE_URL,
    private val client: OkHttpClient = defaultClient()
) {
    companion object {
        const val DEFAULT_API_BASE_URL = "https://api.github.com"
        private const val MAX_FETCH_CONTENT_CHARS = 12_000
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val SAFE_SEGMENT = Regex("^[A-Za-z0-9._\\-]{1,100}$")
        private val SAFE_WORKFLOW_FILE = Regex("^[A-Za-z0-9._\\-]{1,100}\\.(ya?ml)$", RegexOption.IGNORE_CASE)
        private val SKILL_FILE_CANDIDATES = listOf(
            "SKILL.md", "skill.md", "AGENT.md", "agent.md", "PROMPT.md", "prompts.json", "agent.json", "README.md"
        )

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        /**
         * Parses `owner/repo` from any clean GitHub URL or shorthand (`owner/repo`).
         * Supports `/tree/...`, `/blob/...`, and `.git` suffixes while rejecting non-GitHub hosts and `..`.
         */
        fun parseOwnerRepo(rawInput: String): Pair<String, String>? {
            val cleaned = rawInput.trim().trimEnd('/')
            if (cleaned.isEmpty()) return null

            val candidatePath = if (cleaned.startsWith("http://", true) || cleaned.startsWith("https://", true)) {
                val uri = runCatching { URI(cleaned) }.getOrNull() ?: return null
                if (!uri.scheme.equals("https", true)) return null
                val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
                if (host != "github.com" && host != "www.github.com") return null
                uri.path.orEmpty().trim('/')
            } else if (cleaned.startsWith("github.com/", true)) {
                cleaned.substringAfter("github.com/").trim('/')
            } else {
                cleaned.trim('/')
            }

            val parts = candidatePath.split('/').filter { it.isNotBlank() }
            if (parts.size < 2) return null
            val owner = parts[0]
            val repo = parts[1].removeSuffix(".git")
            if (owner.contains("..") || repo.contains("..")) return null
            if (!SAFE_SEGMENT.matches(owner) || !SAFE_SEGMENT.matches(repo)) return null
            return owner to repo
        }

        fun extractSkillSummaryFromMarkdown(repoName: String, content: String): String {
            val lines = content.lineSequence()
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.startsWith("![") && !it.startsWith("[![") && !it.startsWith("---") }
                .take(18)
                .toList()
            val joined = lines.joinToString("\n").take(900)
            return joined.ifBlank { "Imported workflow & skill instructions from $repoName." }
        }
    }

    private val apiRoot = baseApiUrl.trimEnd('/')

    /**
     * Verifies the provided (or saved encrypted) GitHub PAT via `GET /user`.
     */
    suspend fun testConnection(overrideToken: String? = null): GitHubConnectionResult = withContext(Dispatchers.IO) {
        val token = SecurePreferencesRepository.cleanKey(overrideToken ?: prefsRepo.getEncryptedGitHubPat())
        if (token.isEmpty()) {
            return@withContext GitHubConnectionResult(
                connected = false,
                message = "Pehle apna GitHub Personal Access Token (PAT) save karein."
            )
        }

        val request = buildGitHubGet("$apiRoot/user", token)
        try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                when (response.code) {
                    in 200..299 -> {
                        val json = runCatching { JSONObject(body) }.getOrNull()
                        val login = json?.optString("login").orEmpty().ifBlank { "GitHub User" }
                        val name = json?.optString("name").orEmpty().ifBlank { login }
                        GitHubConnectionResult(
                            connected = true,
                            username = login,
                            displayName = name,
                            message = "GitHub connected ✓ (@$login)"
                        )
                    }
                    401 -> GitHubConnectionResult(false, message = "Token invalid ya expired hai (HTTP 401). Naya PAT check karein.")
                    403 -> GitHubConnectionResult(false, message = "GitHub access denied / rate limit (HTTP 403). Token scopes check karein.")
                    else -> GitHubConnectionResult(false, message = "GitHub connection fail hua (HTTP ${response.code}).")
                }
            }
        } catch (_: SocketTimeoutException) {
            GitHubConnectionResult(false, message = "GitHub connection timeout ho gaya — internet check karein.")
        } catch (_: IOException) {
            GitHubConnectionResult(false, message = "Offline ya GitHub unreachable hai — internet connection check karein.")
        } catch (err: Exception) {
            GitHubConnectionResult(false, message = "GitHub test error: ${err.message ?: "unknown"}")
        }
    }

    /**
     * Parses any GitHub repo URL, fetches metadata + README.md / SKILL.md / agent JSON files,
     * extracts instructions/workflow details, and persists them into Maya's Room Skill Library.
     */
    suspend fun importSkillFromRepo(repoUrl: String, overrideToken: String? = null): GitHubSkillImportResult = withContext(Dispatchers.IO) {
        val parsed = parseOwnerRepo(repoUrl)
            ?: return@withContext GitHubSkillImportResult(
                success = false,
                message = "Valid GitHub HTTPS repo link paste karein (e.g., https://github.com/owner/repo)."
            )
        val (owner, repo) = parsed
        val fullName = "$owner/$repo"
        val token = SecurePreferencesRepository.cleanKey(overrideToken ?: prefsRepo.getEncryptedGitHubPat())
        val skillId = "gh_${owner}_${repo}".lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_\\-]"), "_").take(64)

        try {
            // 1. Fetch repo metadata
            val metaJson = fetchJsonObject("$apiRoot/repos/$owner/$repo", token)
                ?: return@withContext recordImportFailure(skillId, fullName, "Repo '$fullName' nahi mila ya access denied hai (private repo ho to PAT save karein).")

            val defaultBranch = metaJson.optString("default_branch").ifBlank { "main" }
            val description = metaJson.optString("description").ifBlank { "Imported from GitHub ($fullName)" }
            val language = metaJson.optString("language").ifBlank { "Markdown/Config" }
            val license = metaJson.optJSONObject("license")?.optString("spdx_id").orEmpty().ifBlank { "Verify license" }
            val htmlUrl = metaJson.optString("html_url").ifBlank { "https://github.com/$fullName" }

            // 2. Discover root-level files via Contents API to avoid blind 404 storms
            val rootEntries = fetchJsonArray("$apiRoot/repos/$owner/$repo/contents", token)
            val discoveredFiles = mutableListOf<String>()
            val existingNames = mutableSetOf<String>()
            if (rootEntries != null) {
                for (i in 0 until rootEntries.length()) {
                    val item = rootEntries.optJSONObject(i) ?: continue
                    val name = item.optString("name")
                    val type = item.optString("type")
                    if (type == "file" && name.isNotBlank()) {
                        existingNames += name
                    }
                }
            }

            // Pick prioritized skill/agent/readme files
            val toFetch = SKILL_FILE_CANDIDATES.filter { candidate ->
                existingNames.any { it.equals(candidate, ignoreCase = true) }
            }.ifEmpty {
                listOf("SKILL.md", "README.md")
            } + existingNames.filter { name ->
                val lower = name.lowercase(Locale.ROOT)
                (lower.endsWith(".json") || lower.endsWith(".md")) &&
                    (lower.contains("agent") || lower.contains("prompt") || lower.contains("skill") || lower.contains("workflow"))
            }.distinct().take(4)

            val extractedBlocks = StringBuilder()
            val uniqueTargets = toFetch.distinctBy { it.lowercase(Locale.ROOT) }.take(5)
            for (fileName in uniqueTargets) {
                val raw = fetchRepoFileText(owner, repo, fileName, defaultBranch, token) ?: continue
                discoveredFiles += fileName
                val safeText = MayaWorkspaceManager.redactSecrets(raw).take(MAX_FETCH_CONTENT_CHARS)
                extractedBlocks.appendLine("=== $fileName ===")
                extractedBlocks.appendLine(extractSkillSummaryFromMarkdown(fullName, safeText))
                extractedBlocks.appendLine()
            }

            val finalNotes = extractedBlocks.toString().trim().ifBlank { description }
            val apiReq = if (language.equals("Python", true) || language.equals("TypeScript", true)) "EXTERNAL_KEY" else "OFFLINE"

            // 3. Persist in Room Skill Library (preserves previous snapshot if updating)
            val existing = memoryRepo.getSkillById(skillId)
            val prevJson = existing?.let { memoryRepo.encodeSkillSnapshotJson(it) }.orEmpty()
            val entity = SkillLibraryEntity(
                skillId = skillId,
                name = repo,
                description = "${description.take(220)}\n\n${finalNotes.take(1500)}",
                sourceRepoUrl = htmlUrl,
                license = license,
                version = defaultBranch,
                dependencies = JSONArray().apply {
                    put("lang:$language")
                    discoveredFiles.forEach { put("file:$it") }
                }.toString(),
                permissions = if (apiReq == "EXTERNAL_KEY") "Cloud Workflow / GitHub PAT" else "Read-only Skill Spec",
                apiRequirement = apiReq,
                status = "INSTALLED",
                testResult = if (discoveredFiles.isNotEmpty()) {
                    "Imported ${discoveredFiles.size} file(s): ${discoveredFiles.joinToString(", ")}"
                } else {
                    "Imported metadata (no SKILL.md/README.md found)"
                },
                previousVersion = existing?.version.orEmpty(),
                previousSnapshotJson = prevJson,
                updatedAt = System.currentTimeMillis()
            )
            memoryRepo.upsertSkill(entity)

            // 4. Also save safe redacted copy inside Maya/Skills/Installed/
            workspace.writeSafeTextFile(
                relativeFolder = "Skills/Installed",
                fileName = "${skillId}.md",
                content = "# $fullName\nSource: $htmlUrl\nBranch: $defaultBranch\nLicense: $license\n\n$finalNotes\n"
            )

            memoryRepo.logSkillEvent(
                skillId = skillId,
                repoFullName = fullName,
                stage = "IMPORT_SUCCESS",
                message = "Imported ${discoveredFiles.size} file(s): ${discoveredFiles.joinToString(", ").ifBlank { "metadata only" }}",
                isError = false
            )

            GitHubSkillImportResult(
                success = true,
                skillId = skillId,
                repoFullName = fullName,
                extractedTitle = repo,
                filesInspected = discoveredFiles,
                message = "Haan bhai, $repo add kar liya! (${discoveredFiles.size} file(s): ${discoveredFiles.joinToString(", ").ifBlank { "metadata" }})"
            )
        } catch (_: SocketTimeoutException) {
            recordImportFailure(skillId, fullName, "GitHub import timeout ho gaya — network check karke dubara try karein.")
        } catch (_: IOException) {
            recordImportFailure(skillId, fullName, "Offline ya GitHub unreachable hai — internet check karein.")
        } catch (err: Exception) {
            recordImportFailure(skillId, fullName, "Import fail hua: ${err.message ?: "unknown error"}")
        }
    }

    /**
     * Triggers a GitHub Actions `workflow_dispatch` event for heavy cloud automation
     * (YouTube automation, script generation, thumbnail creation, video processing).
     */
    suspend fun triggerWorkflow(
        repo: String,
        workflowFile: String,
        inputsJson: String = "{}",
        refBranch: String? = null
    ): GitHubWorkflowResult = withContext(Dispatchers.IO) {
        val settings = prefsRepo.readSync()
        val token = SecurePreferencesRepository.cleanKey(settings.githubPat)
        if (token.isEmpty()) {
            return@withContext GitHubWorkflowResult(
                success = false,
                message = "Cloud workflow chalane se pehle Settings mein apna GitHub PAT save karein."
            )
        }

        val targetRepoInput = repo.trim().ifBlank {
            if (settings.githubRepoOwner.isNotBlank() && settings.githubRepoName.isNotBlank()) {
                "${settings.githubRepoOwner}/${settings.githubRepoName}"
            } else {
                resolveAutoRepo(token, workflowFile)
            }
        }
        val parsed = parseOwnerRepo(targetRepoInput)
            ?: return@withContext GitHubWorkflowResult(
                success = false,
                message = "Koi GitHub repo nahi mila — Settings mein PAT check karein ya 'Auto-Detect Repos' dabayein."
            )
        val (owner, repoName) = parsed
        val fullName = "$owner/$repoName"

        val cleanWorkflow = workflowFile.trim().ifBlank { settings.githubWorkflowFile.ifBlank { "build-apk.yml" } }
        if (!SAFE_WORKFLOW_FILE.matches(cleanWorkflow)) {
            return@withContext GitHubWorkflowResult(
                success = false,
                repoFullName = fullName,
                workflowFile = cleanWorkflow,
                message = "Invalid workflow filename '$cleanWorkflow' (only .yml / .yaml allowed)."
            )
        }

        val inputsObj = runCatching {
            val trimmed = inputsJson.trim()
            if (trimmed.isEmpty()) JSONObject() else JSONObject(trimmed)
        }.getOrNull() ?: return@withContext GitHubWorkflowResult(
            success = false,
            repoFullName = fullName,
            workflowFile = cleanWorkflow,
            message = "Workflow inputs JSON invalid hai."
        )

        val branch = (refBranch ?: settings.githubBaseBranch).trim().ifBlank { "main" }
        val payload = JSONObject()
            .put("ref", branch)
            .put("inputs", inputsObj)
            .toString()

        val request = Request.Builder()
            .url("$apiRoot/repos/$owner/$repoName/actions/workflows/$cleanWorkflow/dispatches")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/vnd.github+json")
            .header("Authorization", "Bearer $token")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "MayaAI-Android")
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                when (response.code) {
                    204, 200, 201 -> GitHubWorkflowResult(
                        success = true,
                        repoFullName = fullName,
                        workflowFile = cleanWorkflow,
                        httpCode = response.code,
                        message = "Cloud workflow '$cleanWorkflow' triggered on $fullName ($branch) ✓"
                    )
                    401 -> GitHubWorkflowResult(false, fullName, cleanWorkflow, 401, "GitHub PAT invalid ya expired hai (HTTP 401).")
                    403 -> GitHubWorkflowResult(false, fullName, cleanWorkflow, 403, "PAT mein 'workflow' / Actions write permission nahi hai (HTTP 403).")
                    404 -> GitHubWorkflowResult(false, fullName, cleanWorkflow, 404, "Repo '$fullName' ya workflow '$cleanWorkflow' nahi mila (HTTP 404).")
                    422 -> {
                        val detail = runCatching { JSONObject(rawBody).optString("message") }.getOrDefault("").ifBlank { "Check branch/inputs" }
                        GitHubWorkflowResult(false, fullName, cleanWorkflow, 422, "Workflow dispatch reject hua: $detail")
                    }
                    else -> GitHubWorkflowResult(false, fullName, cleanWorkflow, response.code, "Workflow trigger fail hua (HTTP ${response.code}).")
                }
            }
        } catch (_: SocketTimeoutException) {
            GitHubWorkflowResult(false, fullName, cleanWorkflow, 0, "GitHub workflow request timeout ho gayi — internet check karein.")
        } catch (_: IOException) {
            GitHubWorkflowResult(false, fullName, cleanWorkflow, 0, "Offline ya GitHub unreachable hai — cloud workflow trigger nahi ho saka.")
        } catch (err: Exception) {
            GitHubWorkflowResult(false, fullName, cleanWorkflow, 0, "Workflow error: ${err.message ?: "unknown"}")
        }
    }

    /**
     * Triggers the YouTube automation GitHub Actions workflow (`darkzOGx/youtube-automation-agent` runner)
     * with structured `topic`, `format` (`shorts`/`long`), `mode`, and `privacy_status` inputs.
     */
    suspend fun triggerYouTubeAutomation(
        topic: String,
        format: String = "shorts",
        language: String = "hi",
        mode: String = "generate",
        privacyStatus: String = "private",
        confirmPublic: String = "NO",
        workflowFile: String = "youtube-automation.yml"
    ): GitHubWorkflowResult {
        val cleanFormat = if (format.equals("long", ignoreCase = true)) "long" else "shorts"
        val cleanLanguage = if (language in setOf("hi", "bho", "hinglish", "en")) language else "hi"
        val cleanMode = if (mode.equals("publish", ignoreCase = true)) "publish" else "generate"
        val cleanPrivacy = if (privacyStatus in setOf("private", "unlisted", "public")) privacyStatus else "private"
        val cleanConfirm = if (confirmPublic.equals("YES", ignoreCase = true)) "YES" else "NO"
        val inputs = JSONObject()
            .put("topic", topic.trim().take(240).ifBlank { "Trending AI Tech Short" })
            .put("format", cleanFormat)
            .put("language", cleanLanguage)
            .put("mode", cleanMode)
            .put("privacy_status", cleanPrivacy)
            .put("confirm_public", cleanConfirm)
            .toString()
        val settings = prefsRepo.readSync()
        val chosenWorkflow = workflowFile.ifBlank { settings.githubWorkflowFile.ifBlank { "youtube-automation.yml" } }
        return triggerWorkflow(repo = "", workflowFile = chosenWorkflow, inputsJson = inputs)
    }

    /**
     * Checks the latest GitHub Actions run status so Maya can announce when a cloud video finishes!
     */
    suspend fun checkLatestWorkflowRunStatus(
        repo: String = "",
        workflowFile: String = ""
    ): GitHubWorkflowRunStatus = withContext(Dispatchers.IO) {
        val settings = prefsRepo.readSync()
        val token = SecurePreferencesRepository.cleanKey(settings.githubPat)
        if (token.isEmpty()) {
            return@withContext GitHubWorkflowRunStatus(false, message = "GitHub PAT save nahi hai.")
        }
        val targetRepo = repo.trim().ifBlank {
            if (settings.githubRepoOwner.isNotBlank() && settings.githubRepoName.isNotBlank()) {
                "${settings.githubRepoOwner}/${settings.githubRepoName}"
            } else {
                resolveAutoRepo(token, workflowFile)
            }
        }
        val parsed = parseOwnerRepo(targetRepo)
            ?: return@withContext GitHubWorkflowRunStatus(false, message = "Koi GitHub repo auto-detect nahi hua — PAT ya repo check karein.")
        val (owner, repoName) = parsed
        val cleanWf = workflowFile.trim().ifBlank { settings.githubWorkflowFile.ifBlank { "youtube-automation.yml" } }
        if (!SAFE_WORKFLOW_FILE.matches(cleanWf)) {
            return@withContext GitHubWorkflowRunStatus(false, message = "Invalid workflow file '$cleanWf'.")
        }

        val req = buildGitHubGet("$apiRoot/repos/$owner/$repoName/actions/workflows/$cleanWf/runs?per_page=1", token)
        try {
            client.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext GitHubWorkflowRunStatus(false, message = "Workflow status fetch fail hua (HTTP ${res.code}).")
                }
                val run = JSONObject(raw).optJSONArray("workflow_runs")?.optJSONObject(0)
                    ?: return@withContext GitHubWorkflowRunStatus(false, message = "Abhi tak '$cleanWf' ka koi run nahi mila.")
                val status = run.optString("status", "unknown")
                val conclusion = run.optString("conclusion", "")
                val runNum = run.optInt("run_number", 0)
                val htmlUrl = run.optString("html_url", "")
                val msg = when {
                    status == "completed" && conclusion == "success" ->
                        "Haan bhai, video workflow #$runNum complete ho gaya! Artifact/YouTube check kar lo. $htmlUrl"
                    status == "completed" ->
                        "Video workflow #$runNum fail/stop hua ($conclusion). Check: $htmlUrl"
                    else ->
                        "Video workflow #$runNum abhi chal raha hai ($status)…"
                }
                GitHubWorkflowRunStatus(
                    success = true,
                    status = status,
                    conclusion = conclusion,
                    runNumber = runNum,
                    htmlUrl = htmlUrl,
                    message = msg
                )
            }
        } catch (_: SocketTimeoutException) {
            GitHubWorkflowRunStatus(false, message = "Workflow status timeout ho gaya.")
        } catch (_: IOException) {
            GitHubWorkflowRunStatus(false, message = "Offline ya GitHub unreachable hai.")
        } catch (err: Exception) {
            GitHubWorkflowRunStatus(false, message = "Status error: ${err.message ?: "unknown"}")
        }
    }

    /**
     * Lists the authenticated user's recent GitHub repositories using the saved encrypted PAT
     * (or an optional draft PAT before saving).
     */
    suspend fun listUserRepos(
        limit: Int = 8,
        overrideToken: String? = null
    ): Result<List<GitHubRepoSummary>> = withContext(Dispatchers.IO) {
        val token = SecurePreferencesRepository.cleanKey(
            if (!overrideToken.isNullOrBlank()) overrideToken else prefsRepo.getEncryptedGitHubPat()
        )
        if (token.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Pehle Settings mein GitHub PAT save karein."))
        }
        val capped = limit.coerceIn(1, 30)
        runCatching {
            val req = buildGitHubGet("$apiRoot/user/repos?per_page=$capped&sort=updated", token)
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("GitHub repos fetch fail hua (HTTP ${res.code}).")
                val arr = JSONArray(res.body?.string().orEmpty())
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val fn = o.optString("full_name")
                    if (fn.isBlank()) null
                    else GitHubRepoSummary(
                        fullName = fn,
                        description = o.optString("description").take(120),
                        isPrivate = o.optBoolean("private", false),
                        defaultBranch = o.optString("default_branch", "main")
                    )
                }
            }
        }
    }

    /**
     * Auto-picks the best repository from the authenticated user's GitHub account when
     * no default `owner/repo` was entered manually.
     */
    private fun resolveAutoRepo(token: String, workflowHint: String): String {
        val req = buildGitHubGet("$apiRoot/user/repos?per_page=15&sort=updated", token)
        return runCatching {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use ""
                val arr = JSONArray(res.body?.string().orEmpty())
                val names = (0 until arr.length()).mapNotNull { idx ->
                    arr.optJSONObject(idx)?.optString("full_name")?.takeIf { it.isNotBlank() }
                }
                if (names.isEmpty()) return@use ""
                val lowerHint = workflowHint.lowercase(Locale.ROOT)
                names.firstOrNull {
                    val ln = it.lowercase(Locale.ROOT)
                    (lowerHint.contains("youtube") && (ln.contains("youtube") || ln.contains("maya"))) ||
                        ln.contains("maya") || ln.contains("automation")
                } ?: names.first()
            }
        }.getOrDefault("")
    }

    /**
     * Exports the entire saved Skill Library as a formatted, secret-redacted JSON file inside `Downloads/Maya`.
     * Uses MediaStore on Android 10+ (API 29+, including Android 15) so zero storage permissions are needed.
     */
    suspend fun exportSkillsBackupToDownloads(context: Context): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val backupJson = memoryRepo.buildSkillsLibraryBackupJson()
            val skillCount = backupJson.optInt("skillCount", 0)
            val pretty = MayaWorkspaceManager.redactSecrets(backupJson.toString(2))
            val bytes = pretty.toByteArray(StandardCharsets.UTF_8)
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "maya_skills_backup_$stamp.json"

            val savedLocation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/json")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Maya")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: error("Output stream open nahi hua.")
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    "Downloads/Maya/$fileName"
                } else {
                    writeFallbackSkillBackupFile(context, fileName, bytes)
                }
            } else {
                writeFallbackSkillBackupFile(context, fileName, bytes)
            }

            "Haan bhai, Skill Backup save ho gaya: $savedLocation ($skillCount skills)"
        }
    }

    private fun writeFallbackSkillBackupFile(context: Context, fileName: String, bytes: ByteArray): String {
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        val targetDir = File(baseDir, "Maya").apply { mkdirs() }
        val file = File(targetDir, fileName)
        file.writeBytes(bytes)
        return "Maya/$fileName"
    }

    private suspend fun recordImportFailure(skillId: String, fullName: String, message: String): GitHubSkillImportResult {
        runCatching {
            memoryRepo.logSkillEvent(
                skillId = skillId,
                repoFullName = fullName,
                stage = "IMPORT_FAILED",
                message = message,
                isError = true
            )
        }
        return GitHubSkillImportResult(success = false, skillId = skillId, repoFullName = fullName, message = message)
    }

    private fun fetchJsonObject(url: String, token: String): JSONObject? {
        val req = buildGitHubGet(url, token)
        return client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            val body = res.body?.string().orEmpty()
            runCatching { JSONObject(body) }.getOrNull()
        }
    }

    private fun fetchJsonArray(url: String, token: String): JSONArray? {
        val req = buildGitHubGet(url, token)
        return client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            val body = res.body?.string().orEmpty()
            runCatching { JSONArray(body) }.getOrNull()
        }
    }

    private fun fetchRepoFileText(owner: String, repo: String, path: String, ref: String, token: String): String? {
        val req = Request.Builder()
            .url("$apiRoot/repos/$owner/$repo/contents/$path?ref=$ref")
            .get()
            .header("Accept", "application/vnd.github.raw+json")
            .apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "MayaAI-Android")
            .build()
        return client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            res.body?.string()?.takeIf { it.isNotBlank() }
        }
    }

    private fun buildGitHubGet(url: String, token: String): Request =
        Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/vnd.github+json")
            .apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "MayaAI-Android")
            .build()
}
