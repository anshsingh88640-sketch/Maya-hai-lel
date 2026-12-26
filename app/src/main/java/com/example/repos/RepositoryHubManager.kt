package com.example.repos

import android.content.Context
import com.example.data.MayaWorkspaceManager
import com.example.data.TaskHistoryAndReportsStore
import com.example.data.TaskHistoryRecord
import com.example.security.ActionRiskTier
import com.example.security.UniversalPermissionCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class RepoTargetRuntime(val label: String) {
    CLOUD_OR_BACKEND("GitHub Actions / Cloud Backend"),
    CATALOG_REFERENCE("Reference Catalog Only"),
    ANDROID_EVALUATION("Evaluate for Android 15"),
    SKILL_PROMPT_SPEC("Skill / Workflow Spec"),
    UNVERIFIED("Needs Inspection")
}

data class EvaluatedRepository(
    val id: String = UUID.randomUUID().toString(),
    val fullName: String, // owner/repo
    val url: String,
    val description: String,
    val primaryLanguage: String,
    val licenseName: String,
    val targetRuntime: RepoTargetRuntime,
    val riskSummary: String,
    val integrationNotes: String,
    val stars: Int = 0,
    val isArchived: Boolean = false,
    val status: String = "EVALUATED", // EVALUATED / PENDING_APPROVAL / REGISTERED / DISABLED
    val versionTag: String = "main"
)

data class SelfUpgradePlan(
    val taskId: String = UUID.randomUUID().toString(),
    val featureRequest: String,
    val featureBranch: String,
    val steps: List<String>,
    val status: String = "AWAITING_APPROVAL"
)

/**
 * Repository & Skill Evaluation Hub + Controlled Self-Upgrade Workflow Planner.
 *
 * Safety invariants:
 * - Strictly validates GitHub HTTPS URLs (`https://github.com/<owner>/<repo>`).
 * - Never blindly clones/merges external repositories into Maya's Android APK.
 * - Never executes untrusted downloaded code without explicit approval & isolated runtime.
 * - Self-upgrade plans always enforce feature branches -> review -> tests -> APK build -> user approval before merge.
 */
class RepositoryHubManager(
    context: Context,
    private val workspace: MayaWorkspaceManager,
    private val taskHistory: TaskHistoryAndReportsStore,
    private val httpClient: OkHttpClient = defaultClient()
) {
    companion object {
        private const val PREFS_NAME = "maya_repo_hub_store"
        private const val KEY_REPOS = "repos_json"
        private val GITHUB_URL_REGEX = Regex("^https://github\\.com/([A-Za-z0-9._\\-]+)/([A-Za-z0-9._\\-]+)/?$")

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()

        fun parseGitHubOwnerRepo(rawUrl: String): Pair<String, String>? {
            val trimmed = rawUrl.trim().removeSuffix(".git")
            val match = GITHUB_URL_REGEX.matchEntire(trimmed) ?: return null
            val owner = match.groupValues[1]
            val repo = match.groupValues[2]
            if (owner.contains("..") || repo.contains("..")) return null
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", true) || !uri.host.equals("github.com", true)) return null
            return owner to repo
        }

        val initialCandidateRepos: List<EvaluatedRepository> = listOf(
            EvaluatedRepository(
                fullName = "Jakeschincariol/youtube-agent-skill",
                url = "https://github.com/Jakeschincariol/youtube-agent-skill",
                description = "Candidate YouTube workflow/skill spec for creator automation.",
                primaryLanguage = "Markdown / Python",
                licenseName = "Verify before install",
                targetRuntime = RepoTargetRuntime.SKILL_PROMPT_SPEC,
                riskSummary = "Low if read strictly as workflow spec; inspect any scripts first.",
                integrationNotes = "Adapt useful prompts into Maya's Creator Studio — do not execute scripts directly."
            ),
            EvaluatedRepository(
                fullName = "FoundationAgents/MetaGPT",
                url = "https://github.com/FoundationAgents/MetaGPT",
                description = "Multi-agent Python software company framework.",
                primaryLanguage = "Python",
                licenseName = "MIT (verify latest)",
                targetRuntime = RepoTargetRuntime.CLOUD_OR_BACKEND,
                riskSummary = "Heavy Python deps & high LLM token usage.",
                integrationNotes = "Backend / Codespaces only — NOT a direct Android APK dependency."
            ),
            EvaluatedRepository(
                fullName = "open-free-llm-api/awesome-freellm-apis",
                url = "https://github.com/open-free-llm-api/awesome-freellm-apis",
                description = "Community list of free-tier LLM APIs.",
                primaryLanguage = "Markdown",
                licenseName = "Community list",
                targetRuntime = RepoTargetRuntime.CATALOG_REFERENCE,
                riskSummary = "Reference only — NOT an API key generator.",
                integrationNotes = "Check provider ToS and rate limits before manually adding official keys."
            ),
            EvaluatedRepository(
                fullName = "JMAN730/opendroid",
                url = "https://github.com/JMAN730/opendroid",
                description = "Android automation candidate project.",
                primaryLanguage = "Kotlin / Python",
                licenseName = "Verify before install",
                targetRuntime = RepoTargetRuntime.ANDROID_EVALUATION,
                riskSummary = "Check Android 15 Accessibility restrictions & overlap with MayaAccessibilityService.",
                integrationNotes = "Audit carefully before reusing any module to prevent duplicate accessibility services."
            ),
            EvaluatedRepository(
                fullName = "QwenAudio/SenseVoice",
                url = "https://github.com/QwenAudio/SenseVoice",
                description = "Multilingual speech recognition & emotion/event model.",
                primaryLanguage = "Python / PyTorch",
                licenseName = "Verify model license",
                targetRuntime = RepoTargetRuntime.CLOUD_OR_BACKEND,
                riskSummary = "Large model footprint — avoid bundling in APK.",
                integrationNotes = "Test Hindi/Hinglish accuracy in backend/Codespaces before adopting."
            ),
            EvaluatedRepository(
                fullName = "BerriAI/litellm",
                url = "https://github.com/BerriAI/litellm",
                description = "Unified Python proxy/router for 100+ LLM APIs.",
                primaryLanguage = "Python",
                licenseName = "MIT",
                targetRuntime = RepoTargetRuntime.CLOUD_OR_BACKEND,
                riskSummary = "Backend proxy candidate; Maya already has native Kotlin ApiRouterManager.",
                integrationNotes = "Use only on optional FastAPI backend/Codespaces."
            ),
            EvaluatedRepository(
                fullName = "public-apis/public-apis",
                url = "https://github.com/public-apis/public-apis",
                description = "Large community catalog of public APIs.",
                primaryLanguage = "Markdown",
                licenseName = "MIT",
                targetRuntime = RepoTargetRuntime.CATALOG_REFERENCE,
                riskSummary = "Contains outdated or broken entries — verify live HTTPS & license first.",
                integrationNotes = "Use as discovery source only; never auto-trust listed APIs."
            ),
            EvaluatedRepository(
                fullName = "kalil0321/reverse-api-engineer",
                url = "https://github.com/kalil0321/reverse-api-engineer",
                description = "API analysis tool candidate.",
                primaryLanguage = "Python",
                licenseName = "Verify before install",
                targetRuntime = RepoTargetRuntime.CLOUD_OR_BACKEND,
                riskSummary = "Never use to bypass provider restrictions, auth, or ToS.",
                integrationNotes = "Evaluate strictly for documenting authorized APIs."
            ),
            EvaluatedRepository(
                fullName = "google-research/android_world",
                url = "https://github.com/google-research/android_world",
                description = "Research benchmark environment for Android agents.",
                primaryLanguage = "Python",
                licenseName = "Apache 2.0",
                targetRuntime = RepoTargetRuntime.CLOUD_OR_BACKEND,
                riskSummary = "Benchmark/evaluation toolkit — not for on-device APK bundling.",
                integrationNotes = "Useful on desktop/Codespaces for testing agent planning."
            ),
            EvaluatedRepository(
                fullName = "google-research/AndroidControl",
                url = "https://github.com/google-research/AndroidControl",
                description = "Android UI control research dataset/framework.",
                primaryLanguage = "Python",
                licenseName = "Apache 2.0",
                targetRuntime = RepoTargetRuntime.ANDROID_EVALUATION,
                riskSummary = "Research reference — check compatibility with Android 15 security rules.",
                integrationNotes = "Use ideas to improve Maya's legitimate Accessibility Service workflows."
            ),
            EvaluatedRepository(
                fullName = "cjhutto/vaderSentiment",
                url = "https://github.com/cjhutto/vaderSentiment",
                description = "VADER rule-based sentiment analysis lexicon and scoring engine (MIT).",
                primaryLanguage = "Python / Lexicon",
                licenseName = "MIT",
                targetRuntime = RepoTargetRuntime.ANDROID_EVALUATION,
                riskSummary = "Low risk: lexicon + rules only, no code execution. English-focused; Hinglish add-on added by Maya.",
                integrationNotes = "INTEGRATED: lexicon bundled at assets/emotion/vader_lexicon.txt and ported to com.example.ai.VaderSentimentEngine."
            ),
            EvaluatedRepository(
                fullName = "k2-fsa/sherpa-onnx",
                url = "https://github.com/k2-fsa/sherpa-onnx",
                description = "On-device offline speech recognition and neural TTS with Android/Kotlin support.",
                primaryLanguage = "C++ / Kotlin",
                licenseName = "Apache 2.0",
                targetRuntime = RepoTargetRuntime.ANDROID_EVALUATION,
                riskSummary = "APK grows by tens of MB per voice model; model weight licenses must be checked separately.",
                integrationNotes = "Optional future on-device neural voice. Maya currently uses Gemini Aoede + natural-cadence Android TTS fallback."
            ),
            EvaluatedRepository(
                fullName = "darkzOGx/youtube-automation-agent",
                url = "https://github.com/darkzOGx/youtube-automation-agent",
                description = "End-to-end YouTube automation agent (script, voice, footage, thumbnail, upload).",
                primaryLanguage = "JavaScript / Node.js",
                licenseName = "MIT",
                targetRuntime = RepoTargetRuntime.CLOUD_OR_BACKEND,
                riskSummary = "Runs on GitHub Actions runners only; needs user-supplied AI/YouTube secrets.",
                integrationNotes = "INTEGRATED via .github/workflows/youtube-automation.yml (generate + verified artifact + optional upload)."
            ),
            EvaluatedRepository(
                fullName = "metiutek/tube-assistant",
                url = "https://github.com/metiutek/tube-assistant",
                description = "Python YouTube content pipeline: script, TTS, footage, FFmpeg edit, thumbnails, upload.",
                primaryLanguage = "Python",
                licenseName = "MIT",
                targetRuntime = RepoTargetRuntime.CLOUD_OR_BACKEND,
                riskSummary = "Server/desktop dependencies; not embeddable in APK.",
                integrationNotes = "Reference for Maya's heavy cloud YouTube worker. Fetch and audit before adopting."
            ),
            EvaluatedRepository(
                fullName = "SWE-agent/mini-swe-agent",
                url = "https://github.com/SWE-agent/mini-swe-agent",
                description = "Minimal autonomous software-engineering agent (Python, MIT).",
                primaryLanguage = "Python",
                licenseName = "MIT",
                targetRuntime = RepoTargetRuntime.CLOUD_OR_BACKEND,
                riskSummary = "Needs sandboxed compute; never run on device without approval gating.",
                integrationNotes = "Pattern reference for Maya's coding team; Maya's native PlanActObserveAgentLoop already implements the loop."
            ),
            EvaluatedRepository(
                fullName = "cline/cline",
                url = "https://github.com/cline/cline",
                description = "Autonomous coding agent with SDK and headless CLI (TypeScript).",
                primaryLanguage = "TypeScript",
                licenseName = "Apache 2.0",
                targetRuntime = RepoTargetRuntime.CLOUD_OR_BACKEND,
                riskSummary = "Large Node.js toolchain; needs user API keys.",
                integrationNotes = "Can be called as a GitHub Actions coding worker later; not bundled in APK."
            ),
            EvaluatedRepository(
                fullName = "OpenHands/OpenHands",
                url = "https://github.com/OpenHands/OpenHands",
                description = "Self-hosted autonomous coding agent platform (MIT).",
                primaryLanguage = "Python / TypeScript",
                licenseName = "MIT",
                targetRuntime = RepoTargetRuntime.CLOUD_OR_BACKEND,
                riskSummary = "Needs its own runtime container; not an Android library.",
                integrationNotes = "Optional remote coding backend; inspect license and resource needs before adopting."
            )
        )
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _repositories = MutableStateFlow<List<EvaluatedRepository>>(emptyList())
    val repositories: StateFlow<List<EvaluatedRepository>> = _repositories.asStateFlow()

    private val _upgradePlans = MutableStateFlow<List<SelfUpgradePlan>>(emptyList())
    val upgradePlans: StateFlow<List<SelfUpgradePlan>> = _upgradePlans.asStateFlow()

    init {
        load()
    }

    suspend fun inspectGitHubRepository(rawUrl: String): Result<EvaluatedRepository> = withContext(Dispatchers.IO) {
        val parsed = parseGitHubOwnerRepo(rawUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("Enter a valid https://github.com/owner/repo URL."))
        val (owner, repo) = parsed
        val fullName = "$owner/$repo"
        val cleanUrl = "https://github.com/$fullName"
        val apiUrl = "https://api.github.com/repos/$owner/$repo"
        val started = System.currentTimeMillis()

        val req = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "MayaAI-Android/1.0")
            .get()
            .build()

        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("GitHub API returned HTTP ${resp.code}")
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                val lang = json.optString("language", "Unknown").ifBlank { "Unknown" }
                val license = json.optJSONObject("license")?.optString("spdx_id", "Unspecified")
                    ?.ifBlank { "Unspecified" } ?: "Unspecified"
                val desc = json.optString("description", "No description provided.").ifBlank { "No description provided." }
                val archived = json.optBoolean("archived", false)
                val stars = json.optInt("stargazers_count", 0)
                val runtime = when {
                    lang.equals("Python", true) -> RepoTargetRuntime.CLOUD_OR_BACKEND
                    lang.equals("Kotlin", true) || lang.equals("Java", true) -> RepoTargetRuntime.ANDROID_EVALUATION
                    lang.equals("Markdown", true) || desc.contains("awesome", true) -> RepoTargetRuntime.CATALOG_REFERENCE
                    else -> RepoTargetRuntime.UNVERIFIED
                }
                val entry = EvaluatedRepository(
                    fullName = fullName,
                    url = cleanUrl,
                    description = desc,
                    primaryLanguage = lang,
                    licenseName = license,
                    targetRuntime = runtime,
                    riskSummary = if (archived) "Archived/discontinued — review carefully." else "Review code, dependencies & license before installing.",
                    integrationNotes = "Recommended target: ${runtime.label}. Do not merge blindly into APK.",
                    stars = stars,
                    isArchived = archived,
                    status = "EVALUATED"
                )
                upsertRepo(entry)
                workspace.writeSafeTextFile(
                    "GitHub/Repositories",
                    "${owner}_${repo}_audit.txt",
                    "Repo: $fullName\nLanguage: $lang\nLicense: $license\nStars: $stars\nArchived: $archived\nTarget: ${runtime.label}\nDescription: $desc\n"
                )
                taskHistory.recordTask(
                    TaskHistoryRecord(
                        taskId = UUID.randomUUID().toString(),
                        userRequest = "Inspect repository $fullName",
                        startedAtMs = started,
                        completedAtMs = System.currentTimeMillis(),
                        assignedAgents = listOf("Research Agent", "Security Agent", "API Discovery Agent"),
                        actionsSummary = "Inspected $fullName ($lang, license=$license, target=${runtime.label})",
                        repositoriesAffected = listOf(fullName),
                        providerUsed = "GitHub REST API",
                        finalStatus = "COMPLETED"
                    )
                )
                entry
            }
        }
    }

    fun requestRepositoryIntegration(repoId: String): String {
        val target = _repositories.value.firstOrNull { it.id == repoId } ?: return "Repository not found."
        UniversalPermissionCenter.submitRequest(
            agentName = "Security Agent",
            title = "Approve Repo Integration: ${target.fullName}",
            actionDescription = "Register ${target.fullName} for target runtime: ${target.targetRuntime.label}.",
            targetAppOrAccount = target.url,
            dataInvolved = "Public metadata (${target.primaryLanguage}, License: ${target.licenseName}).",
            expectedConsequences = "Marks repo approved for isolated evaluation. No remote code is executed inside the APK.",
            isReversible = true,
            riskTier = ActionRiskTier.SENSITIVE,
            onApprove = {
                updateRepoStatus(repoId, "REGISTERED")
                "Registered ${target.fullName} safely as evaluated integration."
            },
            onDeny = {
                "Integration declined for ${target.fullName}."
            }
        )
        updateRepoStatus(repoId, "PENDING_APPROVAL")
        return "Approval requested in Permission Center for ${target.fullName}."
    }

    fun toggleRepoDisabled(repoId: String) {
        _repositories.value = _repositories.value.map { r ->
            if (r.id == repoId) {
                r.copy(status = if (r.status == "DISABLED") "EVALUATED" else "DISABLED")
            } else r
        }
        persist()
    }

    fun removeRepo(repoId: String) {
        _repositories.value = _repositories.value.filterNot { it.id == repoId }
        persist()
    }

    fun createSelfUpgradeWorkflowPlan(featureRequest: String): SelfUpgradePlan {
        val clean = featureRequest.trim().ifBlank { "New Maya capability" }
        val slug = clean.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(32).ifBlank { "feature" }
        val branch = "feature/maya-$slug"
        val plan = SelfUpgradePlan(
            featureRequest = clean,
            featureBranch = branch,
            steps = listOf(
                "1. Inspect existing Kotlin modules & avoid duplicate classes",
                "2. Create isolated branch `$branch` (never edit production `main` directly)",
                "3. Assign Coding Architect & Developer agents for minimal diff",
                "4. Run Code Review & Security Agent checks (no secrets, safe URLs/SQL)",
                "5. Run `./gradlew :app:testDebugUnitTest` & debug APK build via GitHub Actions",
                "6. Generate change report & pause for explicit user approval before merging"
            )
        )
        _upgradePlans.value = (listOf(plan) + _upgradePlans.value).take(10)
        workspace.writeSafeTextFile(
            "Projects/Maya_Source",
            "upgrade_$slug.txt",
            "Feature Request: $clean\nBranch: $branch\n\n" + plan.steps.joinToString("\n")
        )
        UniversalPermissionCenter.submitRequest(
            agentName = "Coding Architect Agent",
            title = "Approve Self-Upgrade Plan: ${clean.take(40)}",
            actionDescription = "Create controlled development plan on branch `$branch` (no direct writes to main).",
            targetAppOrAccount = "Maya GitHub Repository",
            dataInvolved = "Task specification & branch plan only.",
            expectedConsequences = "Prepares branch workflow in workspace; merging to main always requires final approval.",
            isReversible = true,
            riskTier = ActionRiskTier.SENSITIVE,
            onApprove = { "Approved planning workflow for branch `$branch`." },
            onDeny = { "Self-upgrade plan declined." }
        )
        return plan
    }

    private fun upsertRepo(entry: EvaluatedRepository) {
        _repositories.value = listOf(entry) + _repositories.value.filterNot { it.fullName.equals(entry.fullName, true) }
        persist()
    }

    private fun updateRepoStatus(id: String, status: String) {
        _repositories.value = _repositories.value.map { if (it.id == id) it.copy(status = status) else it }
        persist()
    }

    private fun load() {
        val raw = prefs.getString(KEY_REPOS, "").orEmpty()
        if (raw.isBlank()) {
            _repositories.value = initialCandidateRepos
            persist()
            return
        }
        _repositories.value = runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        EvaluatedRepository(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            fullName = o.optString("fullName"),
                            url = o.optString("url"),
                            description = o.optString("description"),
                            primaryLanguage = o.optString("primaryLanguage"),
                            licenseName = o.optString("licenseName"),
                            targetRuntime = runCatching { RepoTargetRuntime.valueOf(o.optString("targetRuntime")) }.getOrDefault(RepoTargetRuntime.UNVERIFIED),
                            riskSummary = o.optString("riskSummary"),
                            integrationNotes = o.optString("integrationNotes"),
                            stars = o.optInt("stars", 0),
                            isArchived = o.optBoolean("isArchived", false),
                            status = o.optString("status", "EVALUATED"),
                            versionTag = o.optString("versionTag", "main")
                        )
                    )
                }
            }
        }.getOrDefault(initialCandidateRepos)
    }

    private fun persist() {
        val arr = JSONArray()
        _repositories.value.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id); put("fullName", r.fullName); put("url", r.url)
                put("description", r.description); put("primaryLanguage", r.primaryLanguage)
                put("licenseName", r.licenseName); put("targetRuntime", r.targetRuntime.name)
                put("riskSummary", r.riskSummary); put("integrationNotes", r.integrationNotes)
                put("stars", r.stars); put("isArchived", r.isArchived)
                put("status", r.status); put("versionTag", r.versionTag)
            })
        }
        prefs.edit().putString(KEY_REPOS, arr.toString()).apply()
    }
}
