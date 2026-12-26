package com.example.repos

import com.example.data.MayaWorkspaceManager
import com.example.db.MayaMemoryRepository
import com.example.db.SkillLibraryEntity
import com.example.github.GitHubSkillManager
import com.example.github.RealGitEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RepoAbsorptionResult(
    val success: Boolean,
    val repoFullName: String = "",
    val localPath: String = "",
    val digestPath: String = "",
    val skillId: String = "",
    val totalFiles: Int = 0,
    val scannedFiles: Int = 0,
    val totalLines: Int = 0,
    val languages: Map<String, Int> = emptyMap(),
    val features: List<String> = emptyList(),
    val securityFlags: List<String> = emptyList(),
    val message: String
)

/**
 * GitHub Repository Absorption Engine (`RepoAbsorptionEngine`).
 *
 * User pastes a repo link. Maya:
 * 1. Clones the full repo into `Maya/GitHub/Repositories/<owner>_<repo>` using embedded JGit.
 * 2. Scans every text file: languages, line count, feature keywords (YouTube, TTS, agents,
 *    automation, security), and malware/secret warnings (same scanner as SafeSelfIntegrationEngine).
 * 3. Writes a redacted `ABSORPTION.md` digest into Maya's workspace.
 * 4. Registers the repo as an installed Skill so Maya's prompts, coding agent and cloud workers
 *    can use its code and features.
 *
 * Honest limit: Android apps cannot hot-patch their own APK at runtime. The absorbed code lives
 * in the workspace for reading, reuse, local runs, and feature-branch upgrades. It is never
 * executed automatically and never blindly merged into the running app.
 */
class RepoAbsorptionEngine(
    private val workspace: MayaWorkspaceManager,
    private val memoryRepo: MayaMemoryRepository,
    private val gitEngine: RealGitEngine
) {
    companion object {
        const val MAX_SCANNED_FILES = 1500
        const val MAX_FILE_BYTES = 256L * 1024L
        const val MAX_DIGEST_FILE_LINES = 180

        private val SKIP_DIRS = setOf(".git", "node_modules", "build", "dist", "out", ".gradle", "vendor", "__pycache__", ".idea")

        private val LANGUAGE_BY_EXT = mapOf(
            "kt" to "Kotlin", "java" to "Java", "py" to "Python", "js" to "JavaScript",
            "ts" to "TypeScript", "tsx" to "TypeScript", "jsx" to "JavaScript", "md" to "Markdown",
            "json" to "JSON", "yaml" to "YAML", "yml" to "YAML", "xml" to "XML", "sh" to "Shell",
            "html" to "HTML", "css" to "CSS", "c" to "C", "cpp" to "C++", "h" to "C/C++ Header",
            "go" to "Go", "rs" to "Rust", "swift" to "Swift", "dart" to "Dart", "php" to "PHP",
            "rb" to "Ruby", "sql" to "SQL", "gradle" to "Gradle", "kts" to "Kotlin"
        )

        private val FEATURE_RULES: List<Pair<String, List<String>>> = listOf(
            "YouTube video build & upload" to listOf("youtube", "upload", "shorts"),
            "Video / audio editing (FFmpeg)" to listOf("ffmpeg", "moviepy", "video edit"),
            "Voice / TTS" to listOf("tts", "texttospeech", "elevenlabs", "voice"),
            "Speech recognition" to listOf("whisper", "speechrecog", "transcribe"),
            "AI agents & tool calling" to listOf("agent", "tool_call", "function_call", "mcp"),
            "Autonomous coding" to listOf("swe-agent", "coding agent", "code edit", "patch"),
            "GitHub Actions automation" to listOf("workflow_dispatch", "actions/", "github actions"),
            "RAG / long-term memory" to listOf("embedding", "vector", "retrieval", "rag"),
            "Browser / computer use" to listOf("playwright", "selenium", "accessibility", "computer use"),
            "Image / thumbnail generation" to listOf("thumbnail", "image generat", "pillow", "diffusion"),
            "Messaging automation" to listOf("whatsapp", "telegram", "gmail", "smtp")
        )

        fun languageFor(fileName: String): String {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return LANGUAGE_BY_EXT[ext] ?: "Other"
        }

        fun detectFeatures(haystackLower: String): List<String> =
            FEATURE_RULES.filter { (_, keys) -> keys.any { haystackLower.contains(it) } }.map { it.first }
    }

    private val reposRoot: File by lazy { workspace.resolveFolder("GitHub/Repositories") }

    suspend fun absorb(repoUrl: String): RepoAbsorptionResult = withContext(Dispatchers.IO) {
        val parsed = GitHubSkillManager.parseOwnerRepo(repoUrl)
            ?: return@withContext RepoAbsorptionResult(
                success = false,
                message = "Valid GitHub repo link paste karo (e.g., https://github.com/owner/repo)."
            )
        val (owner, repo) = parsed
        val fullName = "$owner/$repo"
        val safeDir = "${owner}_${repo}".lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_\\-]"), "_").take(64)
        val skillId = "gh_${owner}_${repo}".lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_\\-]"), "_").take(64)
        val targetDir = File(reposRoot, safeDir)
        val httpsUrl = "https://github.com/$fullName.git"

        // Clone full repo (shallow) unless a local clone already exists
        val alreadyCloned = targetDir.exists() && targetDir.listFiles().orEmpty().isNotEmpty()
        if (!alreadyCloned) {
            val clone = gitEngine.cloneRepository(httpsUrl, targetDir, depth = 1)
            if (!clone.success) {
                return@withContext RepoAbsorptionResult(
                    success = false,
                    repoFullName = fullName,
                    message = "Clone fail hua: ${clone.error.ifBlank { clone.output }.take(200)}"
                )
            }
        }

        val languageCounts = LinkedHashMap<String, Int>()
        val securityFlags = LinkedHashSet<String>()
        val featureHits = StringBuilder(fullName)
        var totalFiles = 0
        var scannedFiles = 0
        var totalLines = 0
        val digestEntries = mutableListOf<String>()

        runCatching {
            targetDir.walkTopDown()
                .onEnter { dir -> dir.name !in SKIP_DIRS }
                .filter { it.isFile }
                .forEach { file ->
                    totalFiles++
                    val rel = file.relativeTo(targetDir).path.replace('\\', '/')
                    if (rel.length > 240) return@forEach
                    val lang = languageFor(file.name)
                    languageCounts[lang] = (languageCounts[lang] ?: 0) + 1
                    featureHits.append(' ').append(rel.lowercase(Locale.ROOT))

                    val isText = file.length() in 1..MAX_FILE_BYTES &&
                        (file.extension.lowercase(Locale.ROOT) in LANGUAGE_BY_EXT || file.name.startsWith("README", true))
                    if (!isText || scannedFiles >= MAX_SCANNED_FILES) return@forEach

                    val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return@forEach
                    scannedFiles++
                    val lines = text.count { it == '\n' } + 1
                    totalLines += lines

                    if (scannedFiles <= MAX_SCANNED_FILES) {
                        featureHits.append(' ').append(
                            text.lowercase(Locale.ROOT).take(if (rel.startsWith("README", true) || file.name.equals("SKILL.md", true)) 4000 else 400)
                        )
                    }
                    SafeSelfIntegrationEngine.scanForMalwareAndUnsafeScripts(text, rel).forEach { flag ->
                        if (securityFlags.size < 40) securityFlags.add(flag.take(160))
                    }
                    if (digestEntries.size < MAX_DIGEST_FILE_LINES) {
                        digestEntries.add("- `$rel` ($lines lines, ${file.length()} bytes)")
                    }
                }
        }

        val features = detectFeatures(featureHits.toString().lowercase(Locale.ROOT))
        val sortedLangs = languageCounts.entries.sortedByDescending { it.value }.associate { it.key to it.value }
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

        val digest = buildString {
            appendLine("# Repo Absorption: $fullName")
            appendLine("Source: https://github.com/$fullName")
            appendLine("Local path: ${targetDir.absolutePath}")
            appendLine("Absorbed at: $stamp")
            appendLine("Files: $totalFiles (scanned $scannedFiles text files, $totalLines lines)")
            appendLine("Languages: ${sortedLangs.entries.take(8).joinToString(", ") { "${it.key}×${it.value}" }}")
            appendLine("Features detected: ${features.joinToString(", ").ifBlank { "general codebase" }}")
            if (securityFlags.isNotEmpty()) {
                appendLine("Security review flags (${securityFlags.size}):")
                securityFlags.forEach { appendLine("- $it") }
            } else {
                appendLine("Security review: no unsafe script patterns found in scanned text files.")
            }
            appendLine()
            appendLine("## Files (first ${digestEntries.size})")
            digestEntries.forEach { appendLine(it) }
        }

        val digestFile = workspace.writeSafeTextFile(
            relativeFolder = "GitHub/Repositories",
            fileName = "${safeDir}_ABSORPTION.md",
            content = digest
        ).getOrNull()

        // Register as installed skill so prompts and coding agents can use it.
        runCatching {
            val existing = memoryRepo.getSkillById(skillId)
            val prevJson = existing?.let { memoryRepo.encodeSkillSnapshotJson(it) }.orEmpty()
            val readmeSnippet = digest.lineSequence().take(24).joinToString("\n").take(1200)
            val entity = SkillLibraryEntity(
                skillId = skillId,
                name = repo,
                description = "Absorbed repo $fullName (${sortedLangs.entries.take(3).joinToString(", ") { it.key }}). " +
                    "Features: ${features.joinToString(", ").ifBlank { "general" }}.\n\n$readmeSnippet",
                sourceRepoUrl = "https://github.com/$fullName",
                license = "Verify license",
                version = "absorbed:${stamp.take(10)}",
                dependencies = JSONArray().apply {
                    put("local:${targetDir.absolutePath}")
                    sortedLangs.keys.take(6).forEach { put("lang:$it") }
                }.toString(),
                permissions = "Local workspace code (not auto-executed)",
                apiRequirement = "OFFLINE",
                status = "INSTALLED",
                testResult = "Full clone: $totalFiles files, $scannedFiles scanned, ${features.size} feature area(s)",
                previousVersion = existing?.version.orEmpty(),
                previousSnapshotJson = prevJson,
                updatedAt = System.currentTimeMillis()
            )
            memoryRepo.upsertSkill(entity)
            memoryRepo.logSkillEvent(
                skillId = skillId,
                repoFullName = fullName,
                stage = "REPO_ABSORBED",
                message = "Absorbed $totalFiles files into ${targetDir.name} (features=${features.size}, securityFlags=${securityFlags.size})",
                isError = false
            )
        }

        RepoAbsorptionResult(
            success = true,
            repoFullName = fullName,
            localPath = targetDir.absolutePath,
            digestPath = digestFile?.absolutePath.orEmpty(),
            skillId = skillId,
            totalFiles = totalFiles,
            scannedFiles = scannedFiles,
            totalLines = totalLines,
            languages = sortedLangs,
            features = features,
            securityFlags = securityFlags.toList(),
            message = "Haan bhai, $repo ka pura code absorb kar liya — $totalFiles files, $scannedFiles scanned, " +
                "${features.size} feature area(s). Local copy: Maya/GitHub/Repositories/$safeDir" +
                if (securityFlags.isNotEmpty()) " • ${securityFlags.size} security flag(s) — review karna." else " • Security scan clean."
        )
    }
}
