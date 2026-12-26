package com.example.repos

import com.example.data.MayaWorkspaceManager
import com.example.dev.MedePackageManager
import com.example.github.GitHubAutonomousEngine
import com.example.github.RepoDeepAnalysisReport
import com.example.security.ActionRiskTier
import com.example.security.UniversalPermissionCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class RepoResearchCategory(val code: String, val label: String, val defaultQuery: String) {
    AI_AGENTS("A", "AI Agent Frameworks", "ai agent framework tool calling kotlin OR python"),
    MULTI_AGENT("B", "Multi-Agent Orchestration", "multi agent orchestration supervisor workflow"),
    AUTONOMOUS_CODING("C", "Autonomous Coding", "autonomous coding agent repo edit test"),
    ANDROID_DEV_TOOLS("D", "Android Dev Tools", "android terminal kotlin development tools"),
    GIT_AUTOMATION("E", "Git & GitHub Automation", "git github automation jgit actions workflow"),
    VOICE_RECOGNITION("F", "Voice Recognition", "android offline speech recognition hindi"),
    TEXT_TO_SPEECH("G", "Text-to-Speech", "android text to speech tts natural voice"),
    VIDEO_GENERATION("H", "Video Generation", "ai video generation automation python ffmpeg"),
    VIDEO_EDITING("I", "Video Editing", "ffmpeg automated video editing shorts"),
    YOUTUBE_AUTOMATION("J", "YouTube Automation", "youtube automation upload analytics api"),
    IMAGE_GENERATION("K", "Image Generation", "thumbnail image generation automation"),
    BROWSER_AUTOMATION("L", "Browser Automation", "browser automation playwright agent"),
    COMPUTER_USE("M", "Computer Use", "android accessibility computer use agent"),
    DOCUMENT_PROCESSING("N", "Document Processing", "android pdf docx extraction parser"),
    LONG_TERM_MEMORY("O", "Long-Term Memory", "agent long term memory sqlite fts"),
    KNOWLEDGE_RETRIEVAL("P", "Knowledge Retrieval", "rag local knowledge retrieval sqlite"),
    TASK_SCHEDULING("Q", "Task Scheduling", "android workmanager job scheduler queue"),
    CLOUD_EXECUTION("R", "Cloud Execution", "github actions cloud worker ci automation"),
    TESTING_MONITORING("S", "Testing & Monitoring", "android robolectric unit testing ci"),
    SECURITY_SANDBOXING("T", "Security & Sandboxing", "static security scanner secret detection")
}

enum class IntegrationStage(val label: String) {
    DISCOVER("DISCOVER"),
    INSPECT("INSPECT"),
    CLASSIFY("CLASSIFY"),
    AUDIT("AUDIT"),
    TEST("TEST"),
    ADAPT("ADAPT"),
    INTEGRATE("INTEGRATE"),
    VERIFY("VERIFY"),
    REPORT("REPORT"),
    ROLLED_BACK("ROLLED_BACK"),
    BLOCKED("BLOCKED")
}

data class StagedIntegrationManifest(
    val moduleId: String,
    val repoFullName: String,
    val repoUrl: String,
    val version: String,
    val license: String,
    val targetPlacement: String, // LOCAL_ANDROID | APK_DEPENDENCY | CLOUD_WORKER | REFERENCE_ONLY
    val stage: IntegrationStage,
    val stagingPath: String,
    val backupPath: String,
    val manifestChecksumSha256: String,
    val fileChecksums: Map<String, String>,
    val securityFindings: List<String>,
    val malwareFlags: List<String>,
    val approvedByOwner: Boolean,
    val targetMayaComponent: String,
    val integrationPlan: String,
    val createdAtIso: String
)

data class RepoCandidateReport(
    val category: RepoResearchCategory,
    val repoFullName: String,
    val url: String,
    val license: String,
    val stars: Int,
    val language: String,
    val androidCompatible: Boolean,
    val securityConcerns: List<String>,
    val placement: String,
    val estimatedStorageMb: Int,
    val existingMayaComponent: String,
    val integrationPlan: String
)

/**
 * Autonomous Repository Researcher & Safe Self-Integration Engine (Phases 3 & 4).
 *
 * Reuses existing `GitHubAutonomousEngine` (no duplicate HTTP client!).
 * Never executes arbitrary repository scripts, never pastes untrusted code into production,
 * keeps immutable original-source backups, records pinned SHA-256 manifests, scans for
 * secrets/suspicious scripts, supports rollback, and gates production merges behind owner approval.
 */
class SafeSelfIntegrationEngine(
    private val workspace: MayaWorkspaceManager,
    private val githubEngine: GitHubAutonomousEngine? = null
) {
    companion object {
        private val SUSPICIOUS_SCRIPT_PATTERNS = listOf(
            Regex("""curl\s+[^|\n]+\|\s*(sh|bash)""", RegexOption.IGNORE_CASE) to "Remote pipe-to-shell dropper (curl | sh)",
            Regex("""wget\s+[^|\n]+\|\s*(sh|bash)""", RegexOption.IGNORE_CASE) to "Remote pipe-to-shell dropper (wget | sh)",
            Regex("""rm\s+-rf\s+/(\s|$)""", RegexOption.IGNORE_CASE) to "Destructive root filesystem deletion",
            Regex("""base64\s+(-d|--decode)\s*\|\s*(sh|bash|python)""", RegexOption.IGNORE_CASE) to "Obfuscated base64 payload execution",
            Regex("""chmod\s+777\s+/""", RegexOption.IGNORE_CASE) to "Unsafe root permission escalation",
            Regex("""DexClassLoader|PathClassLoader.*\.dex""", RegexOption.IGNORE_CASE) to "Dynamic Code Loading (.dex) forbidden by Play policy",
            Regex("""Runtime\.getRuntime\(\)\.exec\(["']su["']""", RegexOption.IGNORE_CASE) to "Root privilege escalation attempt"
        )

        private val LICENSE_COPYLEFT_WARNING = setOf("GPL-3.0", "GPL-3.0-only", "AGPL-3.0", "AGPL-3.0-only", "SSPL-1.0")

        fun scanForMalwareAndUnsafeScripts(content: String, fileName: String): List<String> {
            val flags = mutableListOf<String>()
            SUSPICIOUS_SCRIPT_PATTERNS.forEach { (rx, label) ->
                if (rx.containsMatchIn(content)) {
                    flags += "[$fileName] $label"
                }
            }
            flags += GitHubAutonomousEngine.scanTextForSecurityRisks(content, fileName)
            return flags.distinct()
        }

        fun classifyPlacement(language: String, license: String): String = when {
            license in LICENSE_COPYLEFT_WARNING -> "REFERENCE_ONLY (copyleft license — clean-room design only)"
            language.equals("Kotlin", true) || language.equals("Java", true) -> "APK_DEPENDENCY_CANDIDATE (after audit)"
            language.equals("Python", true) -> "CLOUD_WORKER (GitHub Actions)"
            language.equals("Markdown", true) -> "REFERENCE_ONLY (prompt/spec)"
            else -> "CLOUD_WORKER_OR_ADAPTER"
        }

        fun mapCategoryToMayaComponent(category: RepoResearchCategory): String = when (category) {
            RepoResearchCategory.AI_AGENTS, RepoResearchCategory.MULTI_AGENT -> "MasterBrainSupervisor + PlanActObserveAgentLoop"
            RepoResearchCategory.AUTONOMOUS_CODING -> "AutonomousCodingOrchestrator"
            RepoResearchCategory.ANDROID_DEV_TOOLS -> "MedeTerminalSessionManager + MedePackageManager"
            RepoResearchCategory.GIT_AUTOMATION -> "RealGitEngine + GitHubAutonomousEngine"
            RepoResearchCategory.VOICE_RECOGNITION -> "OfflineWakeWordEngine"
            RepoResearchCategory.TEXT_TO_SPEECH -> "GeminiAoedeVoiceClient + AndroidTtsFallbackPlayer"
            RepoResearchCategory.VIDEO_GENERATION, RepoResearchCategory.VIDEO_EDITING -> "YouTubeCreatorTools + LocalMediaEngine + youtube-automation.yml"
            RepoResearchCategory.YOUTUBE_AUTOMATION -> "YouTubeApiClient + YouTubeGoogleServicesClient"
            RepoResearchCategory.IMAGE_GENERATION -> "YouTubeCreatorPipeline (Thumbnail Studio)"
            RepoResearchCategory.BROWSER_AUTOMATION, RepoResearchCategory.COMPUTER_USE -> "ComputerUseEngine + MayaAccessibilityService"
            RepoResearchCategory.DOCUMENT_PROCESSING -> "DocsAndFilesEngine + KnowledgeDocumentEngine"
            RepoResearchCategory.LONG_TERM_MEMORY, RepoResearchCategory.KNOWLEDGE_RETRIEVAL -> "MayaMemoryRepository + SdCardConversationMemoryEngine"
            RepoResearchCategory.TASK_SCHEDULING -> "MayaBackgroundSyncWorker + PersistentAutonomousTaskStore"
            RepoResearchCategory.CLOUD_EXECUTION -> "UnifiedExecutionRouter + AutonomousBuildSystem"
            RepoResearchCategory.TESTING_MONITORING -> "Robolectric unit suite + ThermalStorageGuardian"
            RepoResearchCategory.SECURITY_SANDBOXING -> "SafeSelfIntegrationEngine + UniversalPermissionCenter"
        }
    }

    private val stagingRoot: File by lazy {
        workspace.resolveFolder("Projects/Staging").apply { mkdirs() }
    }
    private val backupRoot: File by lazy {
        workspace.resolveFolder("Projects/StagingBackups").apply { mkdirs() }
    }
    private val manifestsRoot: File by lazy {
        workspace.resolveFolder("Projects/IntegrationManifests").apply { mkdirs() }
    }

    suspend fun discoverCandidates(
        category: RepoResearchCategory,
        customQuery: String = "",
        limit: Int = 5
    ): Result<List<RepoCandidateReport>> = withContext(Dispatchers.IO) {
        val gh = githubEngine
            ?: return@withContext Result.failure(IllegalStateException("GitHubAutonomousEngine not wired."))
        val query = customQuery.trim().ifBlank { category.defaultQuery }
        val res = gh.searchRepositories(query, limit = limit.coerceIn(1, 10))
        res.map { items ->
            items.map { item ->
                val placement = classifyPlacement(item.language, item.license)
                val concerns = buildList {
                    if (item.license in LICENSE_COPYLEFT_WARNING) add("Copyleft license (${item.license}) — do not copy directly into Maya.")
                    if (item.license.equals("Unspecified", true) || item.license.equals("NONE", true)) add("Missing license — treat as all-rights-reserved.")
                    if (item.language.equals("Python", true)) add("Python runtime unbundled on Android 15 — run on cloud worker.")
                }
                RepoCandidateReport(
                    category = category,
                    repoFullName = item.fullName,
                    url = item.url,
                    license = item.license,
                    stars = item.stars,
                    language = item.language,
                    androidCompatible = item.language.equals("Kotlin", true) || item.language.equals("Java", true),
                    securityConcerns = concerns,
                    placement = placement,
                    estimatedStorageMb = if (item.language.equals("Python", true)) 120 else 25,
                    existingMayaComponent = mapCategoryToMayaComponent(category),
                    integrationPlan = "Stage -> backup -> scan -> test in isolation -> branch -> owner approval before merge."
                )
            }
        }
    }

    suspend fun stageAndAuditLocalDirectory(
        moduleId: String,
        repoFullName: String,
        repoUrl: String,
        version: String,
        license: String,
        language: String,
        sourceDir: File,
        category: RepoResearchCategory
    ): Result<StagedIntegrationManifest> = withContext(Dispatchers.IO) {
        runCatching {
            require(sourceDir.exists() && sourceDir.isDirectory) { "Source directory does not exist: ${sourceDir.name}" }
            val safeId = moduleId.replace(Regex("[^A-Za-z0-9._\\-]"), "_").take(48).ifBlank { "mod_${UUID.randomUUID().toString().take(8)}" }
            val safeVer = version.replace(Regex("[^A-Za-z0-9._\\-]"), "_").take(24).ifBlank { "0.1.0" }
            val stageDir = File(stagingRoot, "${safeId}_$safeVer").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            val backupDir = File(backupRoot, "${safeId}_${safeVer}_orig").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }

            val checksums = LinkedHashMap<String, String>()
            val malwareFlags = mutableListOf<String>()
            val securityFindings = mutableListOf<String>()

            if (license in LICENSE_COPYLEFT_WARNING) {
                securityFindings += "Copyleft license '$license' detected — blocked from direct APK merge."
            }

            sourceDir.walkTopDown()
                .filter { it.isFile && !it.path.contains("/.git/") && it.length() <= 512_000L }
                .take(200)
                .forEach { file ->
                    val rel = file.relativeTo(sourceDir).path.replace('\\', '/')
                    val stagedTarget = File(stageDir, rel)
                    val backupTarget = File(backupDir, rel)
                    stagedTarget.parentFile?.mkdirs()
                    backupTarget.parentFile?.mkdirs()
                    file.copyTo(stagedTarget, overwrite = true)
                    file.copyTo(backupTarget, overwrite = true)
                    checksums[rel] = MedePackageManager.sha256Hex(stagedTarget)

                    val text = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
                    if (text.isNotEmpty()) {
                        malwareFlags += scanForMalwareAndUnsafeScripts(text, rel)
                    }
                }

            val hasCriticalBlock = malwareFlags.any {
                it.contains("dropper", true) || it.contains("Dynamic Code Loading", true) || it.contains("Root privilege", true) || it.contains("Destructive root", true)
            }
            val stage = if (hasCriticalBlock) IntegrationStage.BLOCKED else IntegrationStage.AUDIT
            val nowIso = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val manifestBody = JSONObject()
                .put("moduleId", safeId)
                .put("repoFullName", repoFullName)
                .put("repoUrl", repoUrl)
                .put("version", safeVer)
                .put("license", license)
                .put("stage", stage.name)
                .put("stagingPath", stageDir.absolutePath)
                .put("backupPath", backupDir.absolutePath)
                .put("approvedByOwner", false)
                .put("targetMayaComponent", mapCategoryToMayaComponent(category))
                .put("securityFindings", JSONArray(securityFindings))
                .put("malwareFlags", JSONArray(malwareFlags))
                .put("fileChecksums", JSONObject(checksums))
                .put("createdAtIso", nowIso)
                .toString(2)

            val manifestFile = File(manifestsRoot, "${safeId}_$safeVer.json")
            manifestFile.writeText(manifestBody, Charsets.UTF_8)
            val manifestSha = MedePackageManager.sha256Hex(manifestFile)

            StagedIntegrationManifest(
                moduleId = safeId,
                repoFullName = repoFullName,
                repoUrl = repoUrl,
                version = safeVer,
                license = license,
                targetPlacement = classifyPlacement(language, license),
                stage = stage,
                stagingPath = stageDir.absolutePath,
                backupPath = backupDir.absolutePath,
                manifestChecksumSha256 = manifestSha,
                fileChecksums = checksums,
                securityFindings = securityFindings,
                malwareFlags = malwareFlags,
                approvedByOwner = false,
                targetMayaComponent = mapCategoryToMayaComponent(category),
                integrationPlan = if (hasCriticalBlock) "BLOCKED by static security screening — do NOT integrate." else "Review manifest, run isolated tests on feature branch, then approve merge.",
                createdAtIso = nowIso
            )
        }
    }

    fun requestOwnerMergeApproval(manifest: StagedIntegrationManifest): String {
        if (manifest.stage == IntegrationStage.BLOCKED) {
            return "Refused: module '${manifest.moduleId}' is BLOCKED by security screening (${manifest.malwareFlags.size} critical flags)."
        }
        UniversalPermissionCenter.submitRequest(
            agentName = "Repository Audit Team",
            title = "Approve Production Merge: ${manifest.repoFullName} (${manifest.version})",
            actionDescription = "Merge staged module '${manifest.moduleId}' into ${manifest.targetMayaComponent} via feature branch.",
            targetAppOrAccount = manifest.repoUrl,
            dataInvolved = "License=${manifest.license}, files=${manifest.fileChecksums.size}, manifestSha=${manifest.manifestChecksumSha256.take(12)}…",
            expectedConsequences = "Production merge requires explicit owner confirmation. Immutable backup retained at ${File(manifest.backupPath).name}.",
            isReversible = true,
            riskTier = ActionRiskTier.EXTERNAL,
            onApprove = { "Owner approved integration request for '${manifest.moduleId}'." },
            onDeny = { "Owner declined integration for '${manifest.moduleId}' — staged copy left isolated." }
        )
        return "Merge approval requested in Permission Center for '${manifest.moduleId}'."
    }

    fun rollbackModule(moduleId: String, version: String): Result<String> {
        val safeId = moduleId.replace(Regex("[^A-Za-z0-9._\\-]"), "_")
        val safeVer = version.replace(Regex("[^A-Za-z0-9._\\-]"), "_")
        val stageDir = File(stagingRoot, "${safeId}_$safeVer")
        val backupDir = File(backupRoot, "${safeId}_${safeVer}_orig")
        if (!backupDir.exists() || !backupDir.isDirectory) {
            return Result.failure(IllegalStateException("Immutable backup not found for $safeId@$safeVer"))
        }
        return runCatching {
            if (stageDir.exists()) stageDir.deleteRecursively()
            stageDir.mkdirs()
            var restored = 0
            backupDir.walkTopDown().filter { it.isFile }.forEach { orig ->
                val rel = orig.relativeTo(backupDir).path
                val dst = File(stageDir, rel)
                dst.parentFile?.mkdirs()
                orig.copyTo(dst, overwrite = true)
                restored++
            }
            "Rolled back '$safeId@$safeVer' from immutable backup ($restored file(s) restored)."
        }
    }

    fun summarizeAnalysis(report: RepoDeepAnalysisReport): String =
        "${report.fullName} | lang=${report.language} | license=${report.license} | ★${report.stars} | safeToStage=${report.safeToStage}"
}
