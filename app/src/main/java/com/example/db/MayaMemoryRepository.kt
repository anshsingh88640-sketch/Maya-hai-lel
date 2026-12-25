package com.example.db

import android.content.Context
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MayaMemoryRepository(context: Context) {

    private val dao = MayaMemoryDb.getInstance(context).dao()

    val recentMemories: Flow<List<MemoryEntity>> = dao.observeRecentMemories(30)
    val importantVault: Flow<List<ImportantVaultEntity>> = dao.observeImportantVault()
    val recentExpenses: Flow<List<ExpenseEntity>> = dao.observeRecentExpenses()
    val savedMacros: Flow<List<MacroEntity>> = dao.observeMacros()

    companion object {
        private val AUTOMATION_KEYWORDS = setOf(
            "youtube", "script", "scripting", "seo", "title", "hook", "thumbnail",
            "code", "coding", "kotlin", "python", "debug", "automation", "workflow",
            "ffmpeg", "video", "hashtag", "description", "api", "prompt", "agent"
        )

        /**
         * Pure helper selecting and formatting enabled saved skills into a compact system prompt block.
         * Prioritizes user-imported GitHub skills and keyword matches for YouTube scripting, SEO, coding, or automation.
         */
        fun formatSkillsForPrompt(
            enabledSkills: List<SkillLibraryEntity>,
            userPrompt: String,
            maxChars: Int = 2200
        ): String {
            if (enabledSkills.isEmpty() || maxChars < 120) return ""
            val lowerPrompt = userPrompt.lowercase(Locale.ROOT)
            val promptTokens = lowerPrompt
                .replace(Regex("[^a-z0-9\\s]"), " ")
                .split(Regex("\\s+"))
                .filter { it.length >= 3 }
                .toSet()
            val isTaskRelevant = promptTokens.any { it in AUTOMATION_KEYWORDS }

            val scored = enabledSkills.mapNotNull { skill ->
                val isGitHubSkill = skill.skillId.startsWith("gh_") ||
                    skill.sourceRepoUrl.contains("github.com", ignoreCase = true)
                val hay = "${skill.name} ${skill.description}".lowercase(Locale.ROOT)
                val overlap = promptTokens.count { token -> hay.contains(token) }
                // Always include enabled imported GitHub skills; include built-in skills when prompt matches
                if (!isGitHubSkill && !isTaskRelevant && overlap == 0) {
                    null
                } else {
                    val priority = (if (isGitHubSkill) 10 else 0) + overlap * 3
                    skill to priority
                }
            }.sortedWith(compareByDescending<Pair<SkillLibraryEntity, Int>> { it.second }.thenByDescending { it.first.updatedAt })

            if (scored.isEmpty()) return ""

            val sb = StringBuilder()
            for ((skill, _) in scored.take(5)) {
                val safeDesc = com.example.data.MayaWorkspaceManager.redactSecrets(skill.description)
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .take(420)
                val line = "- [${skill.name}] $safeDesc"
                if (sb.length + line.length + 1 > maxChars) break
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(line)
            }
            return sb.toString().trim()
        }

        private val secretPatterns = listOf(
            Regex("AIza[0-9A-Za-z_\\-]{20,}"),
            Regex("sk-[0-9A-Za-z_\\-]{16,}"),
            Regex("gsk_[0-9A-Za-z_\\-]{16,}"),
            Regex("hf_[0-9A-Za-z]{16,}"),
            Regex("ghp_[0-9A-Za-z]{16,}"),
            Regex("(?i)(api[_\\s-]?key|password|passwd|secret|bearer|auth[_\\s-]?token)\\s*[:=]\\s*\\S+"),
            Regex("(?i)\\b(otp|one[\\s-]?time[\\s-]?password)\\b.*?\\b\\d{4,8}\\b")
        )

        fun containsSecretOrCredential(text: String): Boolean =
            secretPatterns.any { it.containsMatchIn(text) }

        fun sanitizeForStorage(raw: String): String {
            var cleaned = raw.trim()
            secretPatterns.forEach { regex ->
                cleaned = cleaned.replace(regex, "[REDACTED_SECRET]")
            }
            return cleaned
        }

        private fun tokenize(text: String): Map<String, Int> {
            val stop = setOf(
                "the", "and", "for", "with", "that", "this", "from", "are", "was", "have",
                "mera", "meri", "mere", "hai", "hain", "tha", "thi", "aur", "mein", "ko", "ka", "ki", "ke"
            )
            val counts = HashMap<String, Int>()
            text.lowercase(Locale.ROOT)
                .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
                .split(Regex("\\s+"))
                .filter { it.length >= 2 && it !in stop }
                .forEach { token -> counts[token] = (counts[token] ?: 0) + 1 }
            return counts
        }

        fun cosineSimilarity(a: String, b: String): Double {
            val va = tokenize(a)
            val vb = tokenize(b)
            if (va.isEmpty() || vb.isEmpty()) return 0.0
            var dot = 0.0
            var normA = 0.0
            var normB = 0.0
            va.forEach { (k, v) ->
                normA += v * v
                vb[k]?.let { bv -> dot += v * bv }
            }
            vb.values.forEach { normB += it * it }
            val denom = kotlin.math.sqrt(normA) * kotlin.math.sqrt(normB)
            return if (denom == 0.0) 0.0 else dot / denom
        }
    }

    suspend fun saveMemory(category: String, content: String, tags: String = ""): Long {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return -1L
        val safeContent = sanitizeForStorage(trimmed)
        return dao.insertMemory(
            MemoryEntity(
                category = category.ifBlank { "general" },
                content = safeContent,
                tags = tags.trim()
            )
        )
    }

    suspend fun deleteMemory(id: Long) = dao.deleteMemoryById(id)

    suspend fun updateMemory(id: Long, newContent: String, newTags: String = "") {
        val safe = sanitizeForStorage(newContent)
        if (safe.isNotEmpty()) {
            dao.updateMemoryById(id, safe, newTags.trim())
        }
    }

    suspend fun semanticSearchMemories(query: String, limit: Int = 8): List<MemoryEntity> {
        val pool = dao.getRecentMemoriesSnapshot(120)
        val q = query.trim()
        if (q.isEmpty()) return pool.take(limit)
        return pool
            .map { mem ->
                val text = "${mem.category} ${mem.tags} ${mem.content}"
                val cosine = cosineSimilarity(q, text)
                val exactBoost = if (text.contains(q, ignoreCase = true)) 0.35 else 0.0
                mem to (cosine + exactBoost)
            }
            .filter { it.second > 0.05 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    suspend fun compressRecentMemories(maxChars: Int = 600): String {
        val recent = dao.getRecentMemoriesSnapshot(20)
        if (recent.isEmpty()) return "No saved memories yet."
        return recent.groupBy { it.category }
            .entries
            .joinToString(" | ") { (cat, items) ->
                val snippet = items.take(3).joinToString("; ") { it.content.take(55) }
                "$cat: $snippet"
            }.take(maxChars)
    }

    suspend fun recallMemories(query: String): List<MemoryEntity> {
        return if (query.isBlank()) {
            dao.getRecentMemoriesSnapshot(15)
        } else {
            dao.searchMemories(query.trim())
        }
    }

    suspend fun getRecentMemoriesSnapshot(limit: Int = 40): List<MemoryEntity> =
        dao.getRecentMemoriesSnapshot(limit)

    suspend fun getRecentEmotionalMemories(limit: Int = 5): List<String> {
        val recent = dao.getRecentMemoriesSnapshot(20)
        return recent
            .filter {
                it.category.equals("emotional_memory", ignoreCase = true) ||
                    it.tags.contains("mummy", ignoreCase = true) ||
                    it.tags.contains("youtube", ignoreCase = true) ||
                    it.tags.contains("tired", ignoreCase = true) ||
                    it.tags.contains("stress", ignoreCase = true)
            }
            .ifEmpty { recent }
            .take(limit)
            .map { "[${it.tags.ifBlank { it.category }}] ${it.content}" }
    }

    suspend fun saveImportant(title: String, content: String): Long {
        return dao.insertImportant(
            ImportantVaultEntity(
                title = title.ifBlank { "Important Note" }.trim(),
                content = content.trim()
            )
        )
    }

    suspend fun getAllImportant(): List<ImportantVaultEntity> = dao.getAllImportantSnapshot(30)

    suspend fun logExpense(amount: Double, category: String, note: String): ExpenseEntity {
        val now = Date()
        val dateIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now)
        val yearMonth = SimpleDateFormat("yyyy-MM", Locale.US).format(now)
        val entity = ExpenseEntity(
            amount = amount,
            category = category.ifBlank { "General" }.trim(),
            note = note.ifBlank { category }.trim(),
            dateIso = dateIso,
            yearMonth = yearMonth
        )
        val id = dao.insertExpense(entity)
        return entity.copy(id = id)
    }

    suspend fun getExpensesForCurrentMonth(): Pair<String, List<ExpenseEntity>> {
        val ym = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
        return ym to dao.getExpensesForMonth(ym)
    }

    suspend fun getExpensesForMonth(yearMonth: String): List<ExpenseEntity> {
        val ym = yearMonth.ifBlank { SimpleDateFormat("yyyy-MM", Locale.US).format(Date()) }
        return dao.getExpensesForMonth(ym)
    }

    suspend fun getMonthlyTotal(yearMonth: String = ""): Double {
        val ym = yearMonth.ifBlank { SimpleDateFormat("yyyy-MM", Locale.US).format(Date()) }
        return dao.getMonthlyTotal(ym)
    }

    suspend fun saveMacro(name: String, steps: List<String>): Long {
        val arr = JSONArray()
        steps.forEach { arr.put(it.trim()) }
        return dao.insertMacro(
            MacroEntity(
                name = name.trim(),
                stepsJson = arr.toString()
            )
        )
    }

    suspend fun findMacroSteps(name: String): Pair<String, List<String>>? {
        val macro = dao.findMacroByName(name.trim()) ?: return null
        val arr = runCatching { JSONArray(macro.stepsJson) }.getOrNull() ?: JSONArray()
        val steps = buildList {
            for (i in 0 until arr.length()) {
                val step = arr.optString(i).trim()
                if (step.isNotEmpty()) add(step)
            }
        }
        return macro.name to steps
    }

    suspend fun listMacros(): List<MacroEntity> = dao.getAllMacrosSnapshot()

    // ==================== CLIPBOARD & SCREENSHOT SECOND BRAIN ====================

    val secondBrainEntries: Flow<List<SecondBrainEntity>> = dao.observeSecondBrain(50)

    suspend fun saveSecondBrainEntry(
        entryType: String,
        content: String,
        uriString: String = "",
        tags: String = "",
        timestampMs: Long = System.currentTimeMillis()
    ): Long {
        val cleaned = content.trim()
        if (cleaned.isEmpty()) return -1L
        val dateLabel = SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(Date(timestampMs))
        return dao.insertSecondBrain(
            SecondBrainEntity(
                entryType = entryType.uppercase(Locale.ROOT),
                content = cleaned,
                uriString = uriString.trim(),
                tags = tags.trim(),
                dateLabel = dateLabel,
                createdAt = timestampMs
            )
        )
    }

    /**
     * Natural Hinglish/English Second Brain recall:
     * Understands relative dates ("parso raat", "kal raat", "kal", "aaj", "yesterday", "last night", "2 din pehle"),
     * entry types ("link", "copy kiya", "clipboard", "screenshot"), and topic keywords.
     */
    suspend fun querySecondBrainNatural(naturalQuery: String): List<SecondBrainEntity> {
        val lower = naturalQuery.lowercase(Locale.ROOT).trim()
        val now = System.currentTimeMillis()
        val dayMs = 24L * 60L * 60L * 1000L

        val wantsScreenshot = lower.contains("screenshot") || lower.contains("screen shot") || naturalQuery.contains("स्क्रीनशॉट")
        val wantsLink = lower.contains("link") || lower.contains("url") || lower.contains("http") ||
            lower.contains("website") || lower.contains("video link")
        val wantsClipboard = wantsLink || lower.contains("copy") || lower.contains("clipboard") || lower.contains("copied")

        // Determine relative time window in Hinglish/English
        val range: Pair<Long, Long>? = when {
            lower.contains("parso") || lower.contains("day before") || lower.contains("2 din pehle") || lower.contains("do din pehle") -> {
                (now - 3 * dayMs) to (now - dayMs + 6 * 3600_000L)
            }
            lower.contains("kal") || lower.contains("yesterday") || lower.contains("last night") -> {
                (now - 2 * dayMs) to (now - 4 * 3600_000L)
            }
            lower.contains("aaj") || lower.contains("today") || lower.contains("abhi") -> {
                (now - dayMs) to now
            }
            lower.contains("hafte") || lower.contains("week") -> {
                (now - 7 * dayMs) to now
            }
            else -> null
        }

        val wantsNight = lower.contains("raat") || lower.contains("night")
        val wantsMorning = lower.contains("subah") || lower.contains("morning")

        val basePool = if (range != null) {
            dao.getSecondBrainInRange(range.first, range.second, 50).ifEmpty {
                dao.getRecentSecondBrain(60)
            }
        } else {
            dao.getRecentSecondBrain(60)
        }

        val stopWords = setOf(
            "maya", "parso", "raat", "kal", "aaj", "jo", "link", "copy", "kiya", "tha", "wo", "woh",
            "dikha", "dikhao", "batao", "bata", "show", "find", "clipboard", "screenshot", "copied",
            "last", "night", "yesterday", "today", "mein", "ka", "ki", "ke", "se", "please", "mujhe"
        )
        val keywords = lower
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 3 && it !in stopWords }

        val scored = basePool.map { entry ->
            var score = 0
            if (wantsScreenshot && entry.entryType == "SCREENSHOT") score += 4
            if (wantsClipboard && !wantsScreenshot && entry.entryType == "CLIPBOARD") score += 3
            if (wantsLink && (entry.tags.contains("link", true) || entry.content.contains("http", true) || entry.content.contains("www.", true))) {
                score += 5
            }
            if (wantsNight && entry.tags.contains("night", true)) score += 3
            if (wantsMorning && entry.tags.contains("morning", true)) score += 3
            if (range != null && entry.createdAt in range.first..range.second) score += 3

            val haystack = "${entry.content} ${entry.tags} ${entry.dateLabel}".lowercase(Locale.ROOT)
            for (kw in keywords) {
                if (haystack.contains(kw)) score += 4
            }
            entry to score
        }

        val filtered = scored
            .filter { (_, s) -> s > 0 || (keywords.isEmpty() && !wantsLink && !wantsScreenshot) }
            .sortedWith(compareByDescending<Pair<SecondBrainEntity, Int>> { it.second }.thenByDescending { it.first.createdAt })
            .map { it.first }
            .take(5)

        if (filtered.isNotEmpty()) return filtered
        return when {
            wantsScreenshot -> dao.getRecentSecondBrainByType("SCREENSHOT", 5)
            wantsClipboard -> dao.getRecentSecondBrainByType("CLIPBOARD", 5)
            else -> dao.getRecentSecondBrain(5)
        }
    }

    // ==================== STAGE 3: PERMANENT SKILL LIBRARY & EXECUTION LOGS ====================

    val skillLibrary: Flow<List<SkillLibraryEntity>> = dao.observeSkillLibrary()
    val skillExecutionLogs: Flow<List<SkillExecutionLogEntity>> = dao.observeSkillExecutionLogs(100)

    suspend fun getSkillById(skillId: String): SkillLibraryEntity? = dao.getSkillById(skillId)

    suspend fun upsertSkill(skill: SkillLibraryEntity) = dao.upsertSkill(skill)

    suspend fun updateSkillStatusAndTest(skillId: String, status: String, testResult: String) {
        dao.updateSkillStatusAndTest(
            skillId = skillId,
            status = status,
            testResult = testResult,
            updatedAt = System.currentTimeMillis()
        )
    }

    suspend fun rollbackSkillToPrevious(skillId: String): SkillLibraryEntity? {
        val current = dao.getSkillById(skillId) ?: return null
        if (current.previousSnapshotJson.isBlank()) return null
        val snap = runCatching { JSONObject(current.previousSnapshotJson) }.getOrNull() ?: return null
        val restored = SkillLibraryEntity(
            skillId = current.skillId,
            name = snap.optString("name", current.name),
            description = snap.optString("description", current.description),
            sourceRepoUrl = snap.optString("sourceRepoUrl", current.sourceRepoUrl),
            license = snap.optString("license", current.license),
            version = snap.optString("version", current.previousVersion.ifBlank { "1.0.0" }),
            dependencies = snap.optString("dependencies", current.dependencies),
            permissions = snap.optString("permissions", current.permissions),
            apiRequirement = snap.optString("apiRequirement", current.apiRequirement),
            status = snap.optString("status", "INSTALLED"),
            testResult = "Rolled back cleanly to v${snap.optString("version", current.previousVersion)}",
            previousVersion = "",
            previousSnapshotJson = "",
            updatedAt = System.currentTimeMillis()
        )
        dao.upsertSkill(restored)
        return restored
    }

    suspend fun deleteSkill(skillId: String) = dao.deleteSkillById(skillId)

    suspend fun getEnabledSkillsSnapshot(): List<SkillLibraryEntity> =
        dao.getAllSkillsSnapshot().filter { it.status == "INSTALLED" }

    /**
     * Builds a bounded, secret-redacted system prompt block from enabled saved skills
     * whenever the user asks about YouTube scripting, SEO, coding, automation, or general chat.
     */
    suspend fun buildEnabledSkillsPromptBlock(userPrompt: String, maxChars: Int = 2200): String {
        val enabled = runCatching { getEnabledSkillsSnapshot() }.getOrDefault(emptyList())
        return formatSkillsForPrompt(enabled, userPrompt, maxChars)
    }

    /**
     * Serializes the saved Skill Library into a portable, secret-redacted JSON object for backup/export.
     */
    suspend fun buildSkillsLibraryBackupJson(): JSONObject {
        val allSkills = dao.getAllSkillsSnapshot()
        val arr = JSONArray().apply {
            allSkills.forEach {
                put(
                    JSONObject()
                        .put("skillId", it.skillId)
                        .put("name", it.name)
                        .put("description", com.example.data.MayaWorkspaceManager.redactSecrets(it.description))
                        .put("sourceRepoUrl", it.sourceRepoUrl)
                        .put("license", it.license)
                        .put("version", it.version)
                        .put("dependencies", it.dependencies)
                        .put("permissions", it.permissions)
                        .put("apiRequirement", it.apiRequirement)
                        .put("status", it.status)
                        .put("testResult", it.testResult)
                        .put("updatedAt", it.updatedAt)
                )
            }
        }
        return JSONObject()
            .put("schema", "maya_skill_library_backup_v1")
            .put("exportedAt", System.currentTimeMillis())
            .put("skillCount", allSkills.size)
            .put("skills", arr)
    }

    suspend fun logSkillEvent(
        skillId: String,
        repoFullName: String,
        stage: String,
        message: String,
        isError: Boolean = false
    ) {
        dao.insertSkillExecutionLog(
            SkillExecutionLogEntity(
                skillId = skillId,
                repoFullName = repoFullName,
                stage = stage,
                message = message,
                isError = isError,
                createdAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun clearSkillExecutionLogs() = dao.clearSkillExecutionLogs()

    fun encodeSkillSnapshotJson(skill: SkillLibraryEntity): String = JSONObject()
        .put("skillId", skill.skillId)
        .put("name", skill.name)
        .put("description", skill.description)
        .put("sourceRepoUrl", skill.sourceRepoUrl)
        .put("license", skill.license)
        .put("version", skill.version)
        .put("dependencies", skill.dependencies)
        .put("permissions", skill.permissions)
        .put("apiRequirement", skill.apiRequirement)
        .put("status", skill.status)
        .put("testResult", skill.testResult)
        .toString()

    suspend fun exportAllMemoryAndSkillsJson(): JSONObject {
        val memoriesArr = JSONArray().apply {
            dao.getAllMemoriesForBackup().forEach {
                put(JSONObject().put("id", it.id).put("category", it.category).put("content", it.content).put("tags", it.tags).put("createdAt", it.createdAt))
            }
        }
        val importantArr = JSONArray().apply {
            dao.getAllImportantForBackup().forEach {
                put(JSONObject().put("id", it.id).put("title", it.title).put("content", it.content).put("createdAt", it.createdAt))
            }
        }
        val expensesArr = JSONArray().apply {
            dao.getAllExpensesForBackup().forEach {
                put(JSONObject().put("id", it.id).put("amount", it.amount).put("category", it.category).put("note", it.note).put("dateIso", it.dateIso).put("yearMonth", it.yearMonth).put("createdAt", it.createdAt))
            }
        }
        val macrosArr = JSONArray().apply {
            dao.getAllMacrosSnapshot().forEach {
                put(JSONObject().put("id", it.id).put("name", it.name).put("stepsJson", it.stepsJson).put("createdAt", it.createdAt))
            }
        }
        val secondBrainArr = JSONArray().apply {
            dao.getAllSecondBrainForBackup().forEach {
                put(JSONObject().put("id", it.id).put("entryType", it.entryType).put("content", it.content).put("uriString", it.uriString).put("tags", it.tags).put("dateLabel", it.dateLabel).put("createdAt", it.createdAt))
            }
        }
        val skillsArr = JSONArray().apply {
            dao.getAllSkillsSnapshot().forEach {
                put(
                    JSONObject()
                        .put("skillId", it.skillId)
                        .put("name", it.name)
                        .put("description", it.description)
                        .put("sourceRepoUrl", it.sourceRepoUrl)
                        .put("license", it.license)
                        .put("version", it.version)
                        .put("dependencies", it.dependencies)
                        .put("permissions", it.permissions)
                        .put("apiRequirement", it.apiRequirement)
                        .put("status", it.status)
                        .put("testResult", it.testResult)
                        .put("previousVersion", it.previousVersion)
                        .put("previousSnapshotJson", it.previousSnapshotJson)
                        .put("updatedAt", it.updatedAt)
                )
            }
        }
        val logsArr = JSONArray().apply {
            dao.getSkillExecutionLogsSnapshot(100).forEach {
                put(
                    JSONObject()
                        .put("id", it.id)
                        .put("skillId", it.skillId)
                        .put("repoFullName", it.repoFullName)
                        .put("stage", it.stage)
                        .put("message", it.message)
                        .put("isError", it.isError)
                        .put("createdAt", it.createdAt)
                )
            }
        }
        return JSONObject()
            .put("memories", memoriesArr)
            .put("important_vault", importantArr)
            .put("expenses", expensesArr)
            .put("macros", macrosArr)
            .put("second_brain_entries", secondBrainArr)
            .put("skill_library", skillsArr)
            .put("skill_execution_logs", logsArr)
    }

    suspend fun importMemoryAndSkillsJson(roomData: JSONObject): Triple<Int, Int, Int> {
        var memoriesRestored = 0
        roomData.optJSONArray("memories")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                dao.insertMemory(
                    MemoryEntity(
                        id = o.optLong("id", 0L),
                        category = o.optString("category", "general"),
                        content = o.optString("content"),
                        tags = o.optString("tags"),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis())
                    )
                )
                memoriesRestored++
            }
        }
        roomData.optJSONArray("important_vault")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                dao.insertImportant(
                    ImportantVaultEntity(
                        id = o.optLong("id", 0L),
                        title = o.optString("title", "Important Note"),
                        content = o.optString("content"),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis())
                    )
                )
            }
        }
        roomData.optJSONArray("expenses")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                dao.insertExpense(
                    ExpenseEntity(
                        id = o.optLong("id", 0L),
                        amount = o.optDouble("amount", 0.0),
                        category = o.optString("category", "General"),
                        note = o.optString("note"),
                        dateIso = o.optString("dateIso"),
                        yearMonth = o.optString("yearMonth"),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis())
                    )
                )
            }
        }
        roomData.optJSONArray("macros")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                dao.insertMacro(
                    MacroEntity(
                        id = o.optLong("id", 0L),
                        name = o.optString("name"),
                        stepsJson = o.optString("stepsJson", "[]"),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis())
                    )
                )
            }
        }
        roomData.optJSONArray("second_brain_entries")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                dao.insertSecondBrain(
                    SecondBrainEntity(
                        id = o.optLong("id", 0L),
                        entryType = o.optString("entryType", "CLIPBOARD"),
                        content = o.optString("content"),
                        uriString = o.optString("uriString"),
                        tags = o.optString("tags"),
                        dateLabel = o.optString("dateLabel"),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis())
                    )
                )
            }
        }
        var skillsRestored = 0
        roomData.optJSONArray("skill_library")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val skillId = o.optString("skillId").trim()
                if (skillId.isEmpty()) continue
                dao.upsertSkill(
                    SkillLibraryEntity(
                        skillId = skillId,
                        name = o.optString("name", skillId),
                        description = o.optString("description"),
                        sourceRepoUrl = o.optString("sourceRepoUrl"),
                        license = o.optString("license", "Unknown"),
                        version = o.optString("version", "1.0.0"),
                        dependencies = o.optString("dependencies", "[]"),
                        permissions = o.optString("permissions", "None"),
                        apiRequirement = o.optString("apiRequirement", "OFFLINE"),
                        status = o.optString("status", "DISABLED"),
                        testResult = o.optString("testResult"),
                        previousVersion = o.optString("previousVersion"),
                        previousSnapshotJson = o.optString("previousSnapshotJson"),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
                skillsRestored++
            }
        }
        var logsRestored = 0
        roomData.optJSONArray("skill_execution_logs")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                dao.insertSkillExecutionLog(
                    SkillExecutionLogEntity(
                        id = o.optLong("id", 0L),
                        skillId = o.optString("skillId"),
                        repoFullName = o.optString("repoFullName"),
                        stage = o.optString("stage", "RESTORED"),
                        message = o.optString("message"),
                        isError = o.optBoolean("isError", false),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis())
                    )
                )
                logsRestored++
            }
        }
        return Triple(memoriesRestored, skillsRestored, logsRestored)
    }

    // ==================== V4: SMART NOTIFICATIONS, CONVERSATION, DOCS, ROUTINES ====================

    val notificationHistory: Flow<List<NotificationHistoryEntity>> = dao.observeNotificationHistory(80)
    val conversationHistory: Flow<List<ConversationTurnEntity>> = dao.observeConversationHistory(100)
    val indexedDocuments: Flow<List<IndexedDocumentEntity>> = dao.observeIndexedDocuments(60)
    val scheduledRoutines: Flow<List<ScheduledRoutineEntity>> = dao.observeScheduledRoutines()

    suspend fun logNotificationHistory(entry: NotificationHistoryEntity): Long =
        dao.insertNotificationHistory(entry.copy(safePreview = sanitizeForStorage(entry.safePreview)))

    suspend fun clearNotificationHistory() = dao.clearNotificationHistory()

    suspend fun saveConversationTurn(
        role: String,
        content: String,
        mood: String = "NEUTRAL",
        provider: String = ""
    ): Long {
        val safe = sanitizeForStorage(content)
        if (safe.isEmpty()) return -1L
        return dao.insertConversationTurn(
            ConversationTurnEntity(
                role = role,
                content = safe,
                mood = mood,
                provider = provider
            )
        )
    }

    suspend fun searchConversations(query: String): List<ConversationTurnEntity> =
        dao.searchConversationHistory(query.trim())

    suspend fun clearConversationHistory() = dao.clearConversationHistory()

    suspend fun saveIndexedDocument(doc: IndexedDocumentEntity): Long =
        dao.insertIndexedDocument(
            doc.copy(
                summary = sanitizeForStorage(doc.summary),
                contentText = sanitizeForStorage(doc.contentText)
            )
        )

    suspend fun getIndexedDocumentsSnapshot(limit: Int = 60): List<IndexedDocumentEntity> =
        dao.getIndexedDocumentsSnapshot(limit)

    suspend fun deleteIndexedDocument(id: Long) = dao.deleteIndexedDocument(id)

    suspend fun addScheduledRoutine(
        title: String,
        timeLabel: String,
        kind: String = "ROUTINE",
        notes: String = ""
    ): Long = dao.insertScheduledRoutine(
        ScheduledRoutineEntity(
            title = title.trim().ifBlank { "Daily Check-in" },
            timeLabel = timeLabel.trim().ifBlank { "08:00" },
            kind = kind,
            notes = notes.trim()
        )
    )

    suspend fun getEnabledRoutinesSnapshot(): List<ScheduledRoutineEntity> =
        dao.getEnabledRoutinesSnapshot()

    suspend fun setRoutineEnabled(id: Long, enabled: Boolean) = dao.setRoutineEnabled(id, enabled)

    suspend fun deleteScheduledRoutine(id: Long) = dao.deleteScheduledRoutine(id)
}
