package com.example.github

import com.example.data.MayaWorkspaceManager
import com.example.data.SecurePreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.TimeUnit

data class GitHubSearchRepoItem(
    val fullName: String,
    val url: String,
    val description: String,
    val language: String,
    val license: String,
    val stars: Int,
    val archived: Boolean
)

data class RepoDeepAnalysisReport(
    val fullName: String,
    val defaultBranch: String,
    val language: String,
    val license: String,
    val stars: Int,
    val detectedDependencies: List<String>,
    val securityFindings: List<String>,
    val androidCompatibility: String,
    val readmeSummary: String,
    val stagedWorkspacePath: String,
    val safeToStage: Boolean
)

data class GitHubWorkflowInfo(
    val id: Long,
    val name: String,
    val path: String,
    val state: String
)

data class GitHubWorkflowRunInfo(
    val id: Long,
    val name: String,
    val status: String,
    val conclusion: String,
    val branch: String,
    val htmlUrl: String,
    val updatedAt: String
)

data class GitHubArtifactInfo(
    val id: Long,
    val name: String,
    val sizeBytes: Long,
    val expired: Boolean,
    val archiveDownloadUrl: String
)

/**
 * Part 5 & Part 6: GitHub Autonomous Engine & Actions Resource Manager.
 *
 * Security & policy invariants:
 * - Communicates strictly over HTTPS with `api.github.com`.
 * - Never executes downloaded repository code inside the Android APK.
 * - Stages README/metadata/audit reports strictly inside isolated `Maya/GitHub/Repositories/`.
 * - Respects GitHub usage policies & rate limits; uses a single encrypted user PAT.
 * - Scans fetched README & manifest snippets for hardcoded secrets, suspicious shell calls,
 *   and cleartext HTTP URLs before recommending staging.
 */
class GitHubAutonomousEngine(
    private val prefsRepo: SecurePreferencesRepository,
    private val workspaceManager: MayaWorkspaceManager,
    private val baseApiUrl: String = "https://api.github.com",
    private val client: OkHttpClient = defaultClient()
) {
    companion object {
        private val SECRET_PATTERNS = listOf(
            Regex("AIza[0-9A-Za-z_\\-]{20,}"),
            Regex("(ghp_|github_pat_|sk-|gsk_|hf_)[0-9A-Za-z_\\-]{16,}"),
            Regex("(?i)aws_secret_access_key\\s*[:=]")
        )
        private val RISKY_EXEC_PATTERNS = listOf(
            Regex("(?i)curl\\s+.*\\|\\s*(sh|bash)"),
            Regex("(?i)wget\\s+.*\\|\\s*(sh|bash)"),
            Regex("(?i)rm\\s+-rf\\s+/"),
            Regex("(?i)Runtime\\.getRuntime\\(\\)\\.exec"),
            Regex("(?i)eval\\(")
        )

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        private fun encode(v: String): String =
            URLEncoder.encode(v.trim(), StandardCharsets.UTF_8.name())

        fun parseOwnerRepo(raw: String): Pair<String, String>? {
            val cleaned = raw.trim()
                .removePrefix("https://github.com/")
                .removePrefix("http://github.com/")
                .removePrefix("github.com/")
                .removeSuffix(".git")
                .trim('/')
            val parts = cleaned.split('/').filter { it.isNotBlank() }
            if (parts.size < 2) return null
            val owner = parts[0]
            val repo = parts[1]
            if (!owner.matches(Regex("^[A-Za-z0-9._\\-]+$")) || !repo.matches(Regex("^[A-Za-z0-9._\\-]+$"))) return null
            if (owner.contains("..") || repo.contains("..")) return null
            return owner to repo
        }

        fun scanTextForSecurityRisks(text: String, fileName: String): List<String> {
            val findings = mutableListOf<String>()
            SECRET_PATTERNS.forEach { rx ->
                if (rx.containsMatchIn(text)) findings.add("Potential hardcoded secret pattern in $fileName")
            }
            RISKY_EXEC_PATTERNS.forEach { rx ->
                if (rx.containsMatchIn(text)) findings.add("Risky shell/exec pattern in $fileName")
            }
            if (text.contains("http://") && !text.contains("http://localhost") && !text.contains("http://127.0.0.1")) {
                findings.add("Contains cleartext http:// URL reference in $fileName")
            }
            return findings.distinct()
        }
    }

    private val apiRoot = baseApiUrl.trimEnd('/')
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun buildRequest(path: String, tokenOverride: String? = null): Request.Builder {
        val token = (tokenOverride ?: prefsRepo.getEncryptedGitHubPat()).trim()
        return Request.Builder()
            .url("$apiRoot$path")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "MayaAI-Android/2.0")
            .apply {
                if (token.isNotBlank()) header("Authorization", "Bearer $token")
            }
    }

    suspend fun searchRepositories(query: String, limit: Int = 8): Result<List<GitHubSearchRepoItem>> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Search query cannot be empty."))
            runCatching {
                val req = buildRequest("/search/repositories?q=${encode(q)}&sort=stars&per_page=${limit.coerceIn(1, 15)}")
                    .get().build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("GitHub search failed (HTTP ${resp.code})")
                    val items = JSONObject(resp.body?.string().orEmpty()).optJSONArray("items") ?: JSONArray()
                    buildList {
                        for (i in 0 until items.length()) {
                            val o = items.getJSONObject(i)
                            add(
                                GitHubSearchRepoItem(
                                    fullName = o.optString("full_name"),
                                    url = o.optString("html_url"),
                                    description = o.optString("description", "No description").ifBlank { "No description" },
                                    language = o.optString("language", "Unknown").ifBlank { "Unknown" },
                                    license = o.optJSONObject("license")?.optString("spdx_id", "Unspecified") ?: "Unspecified",
                                    stars = o.optInt("stargazers_count", 0),
                                    archived = o.optBoolean("archived", false)
                                )
                            )
                        }
                    }
                }
            }
        }

    suspend fun analyzeRepositoryDeep(repoInput: String): Result<RepoDeepAnalysisReport> =
        withContext(Dispatchers.IO) {
            val (owner, repo) = parseOwnerRepo(repoInput)
                ?: return@withContext Result.failure(IllegalArgumentException("Invalid GitHub URL or owner/repo."))
            val fullName = "$owner/$repo"
            runCatching {
                // 1. Metadata
                val metaReq = buildRequest("/repos/$owner/$repo").get().build()
                val metaJson = client.newCall(metaReq).execute().use { resp ->
                    if (!resp.isSuccessful) error("GitHub repo fetch failed (HTTP ${resp.code})")
                    JSONObject(resp.body?.string().orEmpty())
                }
                val defaultBranch = metaJson.optString("default_branch", "main").ifBlank { "main" }
                val lang = metaJson.optString("language", "Unknown").ifBlank { "Unknown" }
                val license = metaJson.optJSONObject("license")?.optString("spdx_id", "Unspecified") ?: "Unspecified"
                val stars = metaJson.optInt("stargazers_count", 0)
                val archived = metaJson.optBoolean("archived", false)

                // 2. Root file tree & dependency detection
                val rootItems = fetchRootContents(owner, repo, defaultBranch)
                val detectedDeps = mutableListOf<String>()
                val findings = mutableListOf<String>()

                if (archived) findings.add("Repository is archived (unmaintained)")
                if (license == "Unspecified") findings.add("No explicit SPDX license detected — verify before reuse")

                val manifestNames = listOf("build.gradle.kts", "build.gradle", "package.json", "requirements.txt", "pyproject.toml", "SKILL.md")
                rootItems.filter { it in manifestNames }.take(4).forEach { manifest ->
                    val text = fetchFileText(owner, repo, manifest, defaultBranch).orEmpty()
                    if (text.isNotBlank()) {
                        detectedDeps.addAll(extractDependenciesHint(manifest, text))
                        findings.addAll(scanTextForSecurityRisks(text, manifest))
                    }
                }

                // 3. README inspection
                val readmeText = fetchFileText(owner, repo, "README.md", defaultBranch)
                    ?: fetchFileText(owner, repo, "readme.md", defaultBranch)
                    ?: ""
                if (readmeText.isNotBlank()) {
                    findings.addAll(scanTextForSecurityRisks(readmeText, "README.md"))
                }
                val readmeSummary = MayaWorkspaceManager.redactSecrets(readmeText)
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() && !it.startsWith("![") && !it.startsWith("[![") }
                    .take(6)
                    .joinToString(" ")
                    .take(360)
                    .ifBlank { "No README summary available." }

                val androidCompat = when {
                    rootItems.any { it == "build.gradle.kts" || it == "build.gradle" } && (lang.equals("Kotlin", true) || lang.equals("Java", true)) ->
                        "Android/Gradle candidate — review module boundaries & minSdk before isolated integration."
                    rootItems.any { it == "SKILL.md" } || lang.equals("Markdown", true) ->
                        "Skill / Prompt spec — safe to import as Maya prompt skill after review."
                    lang.equals("Python", true) || rootItems.any { it == "requirements.txt" || it == "pyproject.toml" } ->
                        "Python backend/workflow — run via Termux or GitHub Actions, not bundled in APK."
                    lang.equals("JavaScript", true) || lang.equals("TypeScript", true) ->
                        "JS/Node tool — run via Termux/cloud or adapt logic to Kotlin."
                    else ->
                        "Manual inspection required (language: $lang)."
                }

                val safeToStage = findings.none { it.contains("hardcoded secret", true) || it.contains("Risky shell/exec", true) }

                // 4. Write audit report into isolated staging workspace
                val reportText = buildString {
                    appendLine("# Deep Repository Analysis: $fullName")
                    appendLine("Branch: $defaultBranch | Language: $lang | License: $license | Stars: $stars")
                    appendLine("Android Compatibility: $androidCompat")
                    appendLine("Detected Root Files: ${rootItems.take(25).joinToString()}")
                    appendLine("Dependencies Hint: ${detectedDeps.distinct().take(15).joinToString().ifBlank { "None detected" }}")
                    appendLine("Security Findings: ${if (findings.isEmpty()) "None detected" else findings.joinToString(" | ")}")
                    appendLine()
                    appendLine("README Summary:")
                    appendLine(readmeSummary)
                }
                val saved = workspaceManager.writeSafeTextFile(
                    "GitHub/Repositories",
                    "${owner}_${repo}_deep_audit.md",
                    reportText
                ).getOrNull()

                RepoDeepAnalysisReport(
                    fullName = fullName,
                    defaultBranch = defaultBranch,
                    language = lang,
                    license = license,
                    stars = stars,
                    detectedDependencies = detectedDeps.distinct().take(15),
                    securityFindings = findings.distinct(),
                    androidCompatibility = androidCompat,
                    readmeSummary = readmeSummary,
                    stagedWorkspacePath = saved?.absolutePath.orEmpty(),
                    safeToStage = safeToStage
                )
            }
        }

    // ==================== PART 6: GITHUB ACTIONS RESOURCE MANAGER ====================

    suspend fun listWorkflows(repoInput: String): Result<List<GitHubWorkflowInfo>> = withContext(Dispatchers.IO) {
        val (owner, repo) = parseOwnerRepo(repoInput)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid owner/repo."))
        runCatching {
            val req = buildRequest("/repos/$owner/$repo/actions/workflows").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code} listing workflows")
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("workflows") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        add(
                            GitHubWorkflowInfo(
                                id = o.optLong("id"),
                                name = o.optString("name"),
                                path = o.optString("path"),
                                state = o.optString("state")
                            )
                        )
                    }
                }
            }
        }
    }

    suspend fun listWorkflowRuns(repoInput: String, limit: Int = 10): Result<List<GitHubWorkflowRunInfo>> =
        withContext(Dispatchers.IO) {
            val (owner, repo) = parseOwnerRepo(repoInput)
                ?: return@withContext Result.failure(IllegalArgumentException("Invalid owner/repo."))
            runCatching {
                val req = buildRequest("/repos/$owner/$repo/actions/runs?per_page=${limit.coerceIn(1, 20)}")
                    .get().build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code} listing runs")
                    val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("workflow_runs") ?: JSONArray()
                    buildList {
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            add(
                                GitHubWorkflowRunInfo(
                                    id = o.optLong("id"),
                                    name = o.optString("name", "workflow"),
                                    status = o.optString("status", "unknown"),
                                    conclusion = o.optString("conclusion", "pending").ifBlank { "pending" },
                                    branch = o.optString("head_branch", "main"),
                                    htmlUrl = o.optString("html_url"),
                                    updatedAt = o.optString("updated_at")
                                )
                            )
                        }
                    }
                }
            }
        }

    suspend fun listRunArtifacts(repoInput: String, runId: Long): Result<List<GitHubArtifactInfo>> =
        withContext(Dispatchers.IO) {
            val (owner, repo) = parseOwnerRepo(repoInput)
                ?: return@withContext Result.failure(IllegalArgumentException("Invalid owner/repo."))
            runCatching {
                val req = buildRequest("/repos/$owner/$repo/actions/runs/$runId/artifacts").get().build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code} listing artifacts")
                    val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("artifacts") ?: JSONArray()
                    buildList {
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            add(
                                GitHubArtifactInfo(
                                    id = o.optLong("id"),
                                    name = o.optString("name"),
                                    sizeBytes = o.optLong("size_in_bytes"),
                                    expired = o.optBoolean("expired", false),
                                    archiveDownloadUrl = o.optString("archive_download_url")
                                )
                            )
                        }
                    }
                }
            }
        }

    suspend fun rerunFailedJobs(repoInput: String, runId: Long): Result<String> = withContext(Dispatchers.IO) {
        val (owner, repo) = parseOwnerRepo(repoInput)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid owner/repo."))
        if (prefsRepo.getEncryptedGitHubPat().isBlank()) {
            return@withContext Result.failure(IllegalStateException("GitHub PAT required to rerun workflow jobs."))
        }
        runCatching {
            val req = buildRequest("/repos/$owner/$repo/actions/runs/$runId/rerun-failed-jobs")
                .post("{}".toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 201 || resp.isSuccessful) "Re-queued failed jobs for run #$runId on $owner/$repo."
                else error("Rerun failed (HTTP ${resp.code}).")
            }
        }
    }

    private fun fetchRootContents(owner: String, repo: String, ref: String): List<String> = runCatching {
        val req = buildRequest("/repos/$owner/$repo/contents?ref=${encode(ref)}").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val arr = JSONArray(resp.body?.string().orEmpty())
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() } }
        }
    }.getOrDefault(emptyList())

    private fun fetchFileText(owner: String, repo: String, path: String, ref: String): String? = runCatching {
        val req = buildRequest("/repos/$owner/$repo/contents/$path?ref=${encode(ref)}").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val json = JSONObject(resp.body?.string().orEmpty())
            if (json.optString("encoding") == "base64") {
                val b64 = json.optString("content").replace("\n", "").replace("\r", "")
                String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8)
            } else {
                json.optString("content").takeIf { it.isNotBlank() }
            }
        }
    }.getOrNull()

    private fun extractDependenciesHint(manifest: String, content: String): List<String> = when (manifest) {
        "package.json" -> runCatching {
            val obj = JSONObject(content)
            val deps = obj.optJSONObject("dependencies")?.keys()?.asSequence()?.toList().orEmpty()
            deps.take(10).map { "npm:$it" }
        }.getOrDefault(emptyList())
        "requirements.txt" -> content.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .take(10)
            .map { "pip:${it.substringBefore("==").substringBefore(">=")}" }
        "build.gradle.kts", "build.gradle" -> Regex("""(?:implementation|api)\(["']([^"']+)["']\)""")
            .findAll(content).map { "gradle:${it.groupValues[1]}" }.take(10).toList()
        else -> emptyList()
    }

    // ==================== FULL REPOSITORY LIFECYCLE (REST GIT DATA API) ====================

    private fun checkGitHubResponseError(resp: okhttp3.Response, contextLabel: String) {
        if (resp.isSuccessful) return
        val remaining = resp.header("X-RateLimit-Remaining")
        when (resp.code) {
            401 -> error("$contextLabel failed (HTTP 401): Invalid or expired GitHub PAT.")
            403 -> if (remaining == "0") error("$contextLabel failed (HTTP 403): GitHub API rate limit exhausted.")
                   else error("$contextLabel failed (HTTP 403): Missing repository permission scope.")
            404 -> error("$contextLabel failed (HTTP 404): Repository, branch, or path not found.")
            422 -> error("$contextLabel failed (HTTP 422): Validation conflict or branch already exists.")
            429 -> error("$contextLabel failed (HTTP 429): Rate limit exceeded. Retry later.")
            else -> error("$contextLabel failed (HTTP ${resp.code}).")
        }
    }

    /**
     * Downloads a repository source archive via GitHub's zipball endpoint into isolated
     * workspace storage with Zip-Slip path-traversal protection and SHA-256 verification.
     *
     * Explicitly classified as `ZIP_SNAPSHOT` (distinct from a full `git clone` with commit history).
     */
    suspend fun downloadRepositoryZipball(
        repoInput: String,
        ref: String = "HEAD",
        extractToSubdir: String? = null
    ): Result<RepoDownloadResult> = withContext(Dispatchers.IO) {
        val (owner, repo) = parseOwnerRepo(repoInput)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid GitHub URL or owner/repo."))
        val safeRef = ref.trim().ifBlank { "HEAD" }
        if (!safeRef.matches(Regex("^[A-Za-z0-9._/\\-]{1,100}$")) || safeRef.contains("..")) {
            return@withContext Result.failure(IllegalArgumentException("Invalid git ref."))
        }
        runCatching {
            val req = buildRequest("/repos/$owner/$repo/zipball/${encode(safeRef)}").get().build()
            val targetDir = workspaceManager.resolveFolder(
                extractToSubdir ?: "GitHub/Repositories/${owner}_${repo}"
            ).apply { mkdirs() }
            val zipFile = java.io.File(targetDir.parentFile, "${owner}_${repo}_snapshot.zip")
            client.newCall(req).execute().use { resp ->
                checkGitHubResponseError(resp, "Zipball download")
                val bytes = resp.body?.bytes() ?: error("Empty archive response.")
                if (bytes.size > 40 * 1024 * 1024) error("Archive exceeds 40 MB mobile safety cap.")
                zipFile.writeBytes(bytes)
            }
            val sha = computeFileSha256(zipFile)
            val canonRoot = targetDir.canonicalPath + java.io.File.separator
            var extracted = 0
            java.util.zip.ZipInputStream(java.io.FileInputStream(zipFile)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val stripped = entry.name.substringAfter('/', entry.name)
                    if (stripped.isBlank()) { zis.closeEntry(); continue }
                    val out = java.io.File(targetDir, stripped)
                    if (!out.canonicalPath.startsWith(canonRoot)) {
                        throw SecurityException("Zip-Slip traversal blocked: ${entry.name}")
                    }
                    if (entry.isDirectory) out.mkdirs() else {
                        out.parentFile?.mkdirs()
                        java.io.FileOutputStream(out).use { zis.copyTo(it) }
                        extracted++
                    }
                    zis.closeEntry()
                }
            }
            RepoDownloadResult(
                fullName = "$owner/$repo",
                ref = safeRef,
                mode = "ZIP_SNAPSHOT", // Honest: NOT full .git history clone
                archivePath = zipFile.absolutePath,
                extractedDir = targetDir.absolutePath,
                extractedFileCount = extracted,
                sha256 = sha
            )
        }
    }

    suspend fun createBranch(
        repoInput: String,
        newBranch: String,
        baseBranch: String = "main"
    ): Result<GitBranchResult> = withContext(Dispatchers.IO) {
        val (owner, repo) = parseOwnerRepo(repoInput)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid owner/repo."))
        if (prefsRepo.getEncryptedGitHubPat().isBlank()) {
            return@withContext Result.failure(IllegalStateException("GitHub PAT required to create branches."))
        }
        val cleanNew = newBranch.trim()
        val cleanBase = baseBranch.trim()
        if (!cleanNew.matches(Regex("^[A-Za-z0-9._/\\-]{2,80}$")) || cleanNew.contains("..")) {
            return@withContext Result.failure(IllegalArgumentException("Invalid new branch name."))
        }
        runCatching {
            val refReq = buildRequest("/repos/$owner/$repo/git/ref/heads/${encode(cleanBase)}").get().build()
            val baseSha = client.newCall(refReq).execute().use { resp ->
                checkGitHubResponseError(resp, "Fetch base branch '$cleanBase'")
                JSONObject(resp.body?.string().orEmpty()).getJSONObject("object").getString("sha")
            }
            val body = JSONObject()
                .put("ref", "refs/heads/$cleanNew")
                .put("sha", baseSha)
            val createReq = buildRequest("/repos/$owner/$repo/git/refs")
                .post(body.toString().toRequestBody(jsonMedia))
                .build()
            val createdSha = client.newCall(createReq).execute().use { resp ->
                checkGitHubResponseError(resp, "Create branch '$cleanNew'")
                JSONObject(resp.body?.string().orEmpty()).optJSONObject("object")?.optString("sha", baseSha) ?: baseSha
            }
            GitBranchResult(fullName = "$owner/$repo", branch = cleanNew, sha = createdSha, baseBranch = cleanBase)
        }
    }

    /**
     * Modifies or creates a file, commits, and pushes it directly to the target GitHub branch
     * using the REST Contents API (`PUT /repos/{owner}/{repo}/contents/{path}`).
     */
    suspend fun commitFileChange(
        repoInput: String,
        branch: String,
        filePath: String,
        newContent: String,
        commitMessage: String
    ): Result<GitCommitResult> = withContext(Dispatchers.IO) {
        val (owner, repo) = parseOwnerRepo(repoInput)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid owner/repo."))
        if (prefsRepo.getEncryptedGitHubPat().isBlank()) {
            return@withContext Result.failure(IllegalStateException("GitHub PAT required to commit changes."))
        }
        val safePath = filePath.trim().trimStart('/')
        if (safePath.isBlank() || safePath.contains("..") || safePath.contains('\\')) {
            return@withContext Result.failure(IllegalArgumentException("Invalid file path."))
        }
        val safeMsg = commitMessage.trim().ifBlank { "Update $safePath via Maya AI" }.take(200)
        runCatching {
            val existingSha = runCatching {
                val getReq = buildRequest("/repos/$owner/$repo/contents/$safePath?ref=${encode(branch)}").get().build()
                client.newCall(getReq).execute().use { resp ->
                    if (resp.isSuccessful) JSONObject(resp.body?.string().orEmpty()).optString("sha").takeIf { it.isNotBlank() }
                    else null
                }
            }.getOrNull()

            val encodedContent = Base64.getEncoder().encodeToString(newContent.toByteArray(StandardCharsets.UTF_8))
            val body = JSONObject()
                .put("message", safeMsg)
                .put("content", encodedContent)
                .put("branch", branch.trim())
            if (existingSha != null) body.put("sha", existingSha)

            val putReq = buildRequest("/repos/$owner/$repo/contents/$safePath")
                .put(body.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(putReq).execute().use { resp ->
                checkGitHubResponseError(resp, "Commit '$safePath' on '$branch'")
                val json = JSONObject(resp.body?.string().orEmpty())
                val commitObj = json.optJSONObject("commit")
                GitCommitResult(
                    fullName = "$owner/$repo",
                    branch = branch.trim(),
                    path = safePath,
                    commitSha = commitObj?.optString("sha").orEmpty(),
                    htmlUrl = commitObj?.optString("html_url").orEmpty()
                )
            }
        }
    }

    suspend fun createPullRequest(
        repoInput: String,
        title: String,
        headBranch: String,
        baseBranch: String = "main",
        bodyText: String = ""
    ): Result<GitPullRequestResult> = withContext(Dispatchers.IO) {
        val (owner, repo) = parseOwnerRepo(repoInput)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid owner/repo."))
        if (prefsRepo.getEncryptedGitHubPat().isBlank()) {
            return@withContext Result.failure(IllegalStateException("GitHub PAT required to create pull requests."))
        }
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return@withContext Result.failure(IllegalArgumentException("PR title cannot be empty."))
        runCatching {
            val body = JSONObject()
                .put("title", cleanTitle.take(160))
                .put("head", headBranch.trim())
                .put("base", baseBranch.trim())
                .put("body", MayaWorkspaceManager.redactSecrets(bodyText).take(4000))
            val req = buildRequest("/repos/$owner/$repo/pulls")
                .post(body.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { resp ->
                checkGitHubResponseError(resp, "Create PR")
                val json = JSONObject(resp.body?.string().orEmpty())
                GitPullRequestResult(
                    fullName = "$owner/$repo",
                    number = json.optInt("number"),
                    title = json.optString("title", cleanTitle),
                    state = json.optString("state", "open"),
                    htmlUrl = json.optString("html_url")
                )
            }
        }
    }

    suspend fun compareBranches(
        repoInput: String,
        baseBranch: String,
        headBranch: String
    ): Result<GitCompareResult> = withContext(Dispatchers.IO) {
        val (owner, repo) = parseOwnerRepo(repoInput)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid owner/repo."))
        runCatching {
            val req = buildRequest("/repos/$owner/$repo/compare/${encode(baseBranch)}...${encode(headBranch)}")
                .get().build()
            client.newCall(req).execute().use { resp ->
                checkGitHubResponseError(resp, "Compare branches")
                val j = JSONObject(resp.body?.string().orEmpty())
                val files = j.optJSONArray("files") ?: JSONArray()
                val fileNames = (0 until files.length()).mapNotNull { files.optJSONObject(it)?.optString("filename") }
                GitCompareResult(
                    fullName = "$owner/$repo",
                    status = j.optString("status", "unknown"),
                    aheadBy = j.optInt("ahead_by", 0),
                    behindBy = j.optInt("behind_by", 0),
                    totalCommits = j.optInt("total_commits", 0),
                    changedFiles = fileNames
                )
            }
        }
    }

    suspend fun rollbackBranchToCommit(
        repoInput: String,
        branch: String,
        targetCommitSha: String,
        allowForce: Boolean = false
    ): Result<GitBranchResult> = withContext(Dispatchers.IO) {
        val (owner, repo) = parseOwnerRepo(repoInput)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid owner/repo."))
        if (prefsRepo.getEncryptedGitHubPat().isBlank()) {
            return@withContext Result.failure(IllegalStateException("GitHub PAT required to update branch refs."))
        }
        val shaClean = targetCommitSha.trim().lowercase()
        if (!shaClean.matches(Regex("^[a-f0-9]{40}$"))) {
            return@withContext Result.failure(IllegalArgumentException("Valid 40-char commit SHA required for rollback."))
        }
        runCatching {
            val body = JSONObject().put("sha", shaClean).put("force", allowForce)
            val req = buildRequest("/repos/$owner/$repo/git/refs/heads/${encode(branch.trim())}")
                .patch(body.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { resp ->
                checkGitHubResponseError(resp, "Rollback branch '$branch'")
                val updatedSha = JSONObject(resp.body?.string().orEmpty()).optJSONObject("object")?.optString("sha", shaClean) ?: shaClean
                GitBranchResult(fullName = "$owner/$repo", branch = branch.trim(), sha = updatedSha, baseBranch = branch.trim())
            }
        }
    }

    suspend fun getWorkflowRunDetail(repoInput: String, runId: Long): Result<GitHubWorkflowRunInfo> =
        withContext(Dispatchers.IO) {
            val (owner, repo) = parseOwnerRepo(repoInput)
                ?: return@withContext Result.failure(IllegalArgumentException("Invalid owner/repo."))
            runCatching {
                val req = buildRequest("/repos/$owner/$repo/actions/runs/$runId").get().build()
                client.newCall(req).execute().use { resp ->
                    checkGitHubResponseError(resp, "Fetch workflow run #$runId")
                    val o = JSONObject(resp.body?.string().orEmpty())
                    GitHubWorkflowRunInfo(
                        id = o.optLong("id"),
                        name = o.optString("name", "workflow"),
                        status = o.optString("status", "unknown"),
                        conclusion = o.optString("conclusion", "pending").ifBlank { "pending" },
                        branch = o.optString("head_branch", "main"),
                        htmlUrl = o.optString("html_url"),
                        updatedAt = o.optString("updated_at")
                    )
                }
            }
        }

    /**
     * Downloads a GitHub Actions artifact ZIP, safely extracts any `.apk` files with
     * Zip-Slip protection, and computes SHA-256 verification checksums.
     */
    suspend fun downloadArtifactZipAndExtract(
        repoInput: String,
        artifactId: Long,
        outputSubdir: String = "GitHub/Artifacts"
    ): Result<DownloadedArtifactResult> = withContext(Dispatchers.IO) {
        val (owner, repo) = parseOwnerRepo(repoInput)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid owner/repo."))
        if (prefsRepo.getEncryptedGitHubPat().isBlank()) {
            return@withContext Result.failure(IllegalStateException("GitHub PAT required to download workflow artifacts."))
        }
        runCatching {
            val outDir = workspaceManager.resolveFolder("$outputSubdir/artifact_$artifactId").apply { mkdirs() }
            val zipFile = java.io.File(outDir, "artifact_$artifactId.zip")
            val req = buildRequest("/repos/$owner/$repo/actions/artifacts/$artifactId/zip").get().build()
            client.newCall(req).execute().use { resp ->
                checkGitHubResponseError(resp, "Download artifact #$artifactId")
                val bytes = resp.body?.bytes() ?: error("Empty artifact ZIP.")
                zipFile.writeBytes(bytes)
            }
            val zipSha = computeFileSha256(zipFile)
            val canonRoot = outDir.canonicalPath + java.io.File.separator
            val extractedFiles = mutableListOf<String>()
            var apkPath: String? = null
            var apkSha = ""
            java.util.zip.ZipInputStream(java.io.FileInputStream(zipFile)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val out = java.io.File(outDir, entry.name)
                    if (!out.canonicalPath.startsWith(canonRoot)) {
                        throw SecurityException("Zip-Slip traversal blocked: ${entry.name}")
                    }
                    if (entry.isDirectory) out.mkdirs() else {
                        out.parentFile?.mkdirs()
                        java.io.FileOutputStream(out).use { zis.copyTo(it) }
                        extractedFiles.add(out.absolutePath)
                        if (out.extension.equals("apk", ignoreCase = true) && apkPath == null) {
                            apkPath = out.absolutePath
                            apkSha = computeFileSha256(out)
                        }
                    }
                    zis.closeEntry()
                }
            }
            DownloadedArtifactResult(
                artifactId = artifactId,
                zipPath = zipFile.absolutePath,
                zipSha256 = zipSha,
                extractedFiles = extractedFiles,
                apkPath = apkPath,
                apkSha256 = apkSha
            )
        }
    }

    private fun computeFileSha256(file: java.io.File): String = runCatching {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    suspend fun listCommits(
        repoInput: String,
        branch: String = "main",
        limit: Int = 15
    ): Result<List<GitHubCommitRecord>> = withContext(Dispatchers.IO) {
        runCatching {
            val (owner, repo) = parseOwnerRepo(repoInput) ?: error("Invalid repo format.")
            val req = buildRequest("/repos/$owner/$repo/commits?sha=${encode(branch)}&per_page=${limit.coerceIn(1, 50)}").get().build()
            client.newCall(req).execute().use { resp ->
                checkGitHubResponseError(resp, "listCommits")
                val arr = JSONArray(resp.body?.string().orEmpty())
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    val c = o.optJSONObject("commit") ?: JSONObject()
                    val author = c.optJSONObject("author") ?: JSONObject()
                    GitHubCommitRecord(
                        sha = o.optString("sha"),
                        shortSha = o.optString("sha").take(7),
                        message = c.optString("message").lineSequence().firstOrNull().orEmpty(),
                        author = author.optString("name"),
                        dateIso = author.optString("date")
                    )
                }
            }
        }
    }

    suspend fun listIssues(
        repoInput: String,
        state: String = "open",
        limit: Int = 20
    ): Result<List<GitHubIssueRecord>> = withContext(Dispatchers.IO) {
        runCatching {
            val (owner, repo) = parseOwnerRepo(repoInput) ?: error("Invalid repo format.")
            val cleanState = if (state in setOf("open", "closed", "all")) state else "open"
            val req = buildRequest("/repos/$owner/$repo/issues?state=$cleanState&per_page=${limit.coerceIn(1, 50)}").get().build()
            client.newCall(req).execute().use { resp ->
                checkGitHubResponseError(resp, "listIssues")
                val arr = JSONArray(resp.body?.string().orEmpty())
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.getJSONObject(i)
                    if (o.has("pull_request")) return@mapNotNull null // Exclude PRs from issues list
                    GitHubIssueRecord(
                        number = o.optInt("number"),
                        title = o.optString("title"),
                        state = o.optString("state"),
                        url = o.optString("html_url"),
                        body = o.optString("body").take(500)
                    )
                }
            }
        }
    }

    suspend fun createIssue(
        repoInput: String,
        title: String,
        body: String = "",
        labels: List<String> = emptyList()
    ): Result<GitHubIssueRecord> = withContext(Dispatchers.IO) {
        runCatching {
            val (owner, repo) = parseOwnerRepo(repoInput) ?: error("Invalid repo format.")
            require(title.isNotBlank()) { "Issue title cannot be blank." }
            val payload = JSONObject()
                .put("title", title.trim())
                .put("body", body.trim())
            if (labels.isNotEmpty()) payload.put("labels", JSONArray(labels))
            val req = buildRequest("/repos/$owner/$repo/issues")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                checkGitHubResponseError(resp, "createIssue")
                val o = JSONObject(resp.body?.string().orEmpty())
                GitHubIssueRecord(
                    number = o.optInt("number"),
                    title = o.optString("title"),
                    state = o.optString("state"),
                    url = o.optString("html_url"),
                    body = o.optString("body").take(500)
                )
            }
        }
    }

    suspend fun updateIssueState(
        repoInput: String,
        issueNumber: Int,
        state: String
    ): Result<GitHubIssueRecord> = withContext(Dispatchers.IO) {
        runCatching {
            val (owner, repo) = parseOwnerRepo(repoInput) ?: error("Invalid repo format.")
            require(state in setOf("open", "closed")) { "State must be 'open' or 'closed'." }
            val payload = JSONObject().put("state", state)
            val req = buildRequest("/repos/$owner/$repo/issues/$issueNumber")
                .patch(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                checkGitHubResponseError(resp, "updateIssueState")
                val o = JSONObject(resp.body?.string().orEmpty())
                GitHubIssueRecord(
                    number = o.optInt("number"),
                    title = o.optString("title"),
                    state = o.optString("state"),
                    url = o.optString("html_url"),
                    body = o.optString("body").take(500)
                )
            }
        }
    }

    suspend fun deleteRepositoryFile(
        repoInput: String,
        branch: String,
        filePath: String,
        commitMessage: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val (owner, repo) = parseOwnerRepo(repoInput) ?: error("Invalid repo format.")
            val cleanPath = filePath.trimStart('/')
            require(cleanPath.isNotBlank() && !cleanPath.contains("..")) { "Invalid repository file path." }
            val getReq = buildRequest("/repos/$owner/$repo/contents/$cleanPath?ref=${encode(branch)}").get().build()
            val sha = client.newCall(getReq).execute().use { resp ->
                checkGitHubResponseError(resp, "deleteRepositoryFile GET")
                JSONObject(resp.body?.string().orEmpty()).optString("sha")
            }
            require(sha.isNotBlank()) { "Could not resolve file SHA for deletion." }
            val payload = JSONObject()
                .put("message", commitMessage.ifBlank { "Delete $cleanPath" })
                .put("sha", sha)
                .put("branch", branch)
            val delReq = buildRequest("/repos/$owner/$repo/contents/$cleanPath")
                .delete(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(delReq).execute().use { resp ->
                checkGitHubResponseError(resp, "deleteRepositoryFile DELETE")
                val obj = JSONObject(resp.body?.string().orEmpty())
                obj.optJSONObject("commit")?.optString("sha").orEmpty().ifBlank { "deleted" }
            }
        }
    }
}

data class GitHubCommitRecord(
    val sha: String,
    val shortSha: String,
    val message: String,
    val author: String,
    val dateIso: String
)

data class GitHubIssueRecord(
    val number: Int,
    val title: String,
    val state: String,
    val url: String,
    val body: String
)

data class RepoDownloadResult(
    val fullName: String,
    val ref: String,
    val mode: String, // ZIP_SNAPSHOT (not full git history)
    val archivePath: String,
    val extractedDir: String,
    val extractedFileCount: Int,
    val sha256: String
)

data class GitBranchResult(
    val fullName: String,
    val branch: String,
    val sha: String,
    val baseBranch: String
)

data class GitCommitResult(
    val fullName: String,
    val branch: String,
    val path: String,
    val commitSha: String,
    val htmlUrl: String
)

data class GitPullRequestResult(
    val fullName: String,
    val number: Int,
    val title: String,
    val state: String,
    val htmlUrl: String
)

data class GitCompareResult(
    val fullName: String,
    val status: String,
    val aheadBy: Int,
    val behindBy: Int,
    val totalCommits: Int,
    val changedFiles: List<String>
)

data class DownloadedArtifactResult(
    val artifactId: Long,
    val zipPath: String,
    val zipSha256: String,
    val extractedFiles: List<String>,
    val apkPath: String?,
    val apkSha256: String
)
