package com.example.engines

import android.content.Context
import com.example.security.ActionRiskTier
import com.example.security.UniversalPermissionCenter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class CreatorStage(val label: String) {
    RESEARCH("Research"),
    TOPIC("Topic"),
    SCRIPT("Script"),
    PRODUCTION("Production"),
    EDITING("Editing"),
    THUMBNAIL("Thumbnail"),
    SEO("SEO"),
    QUALITY_CHECK("Quality Check"),
    APPROVAL("Approval"),
    PUBLISHING("Publishing")
}

data class CreatorChannelProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val niche: String,
    val language: String = "Hinglish",
    val targetAudience: String = "Indian creators & students"
)

data class CreatorProject(
    val id: String = UUID.randomUUID().toString(),
    val channelName: String,
    val title: String,
    val niche: String,
    val stage: CreatorStage = CreatorStage.RESEARCH,
    val hookIdea: String = "",
    val thumbnailConcept: String = "",
    val seoKeywords: String = "",
    val qualityPassed: Boolean = false,
    val publishApprovedByUser: Boolean = false,
    val notes: String = "",
    val updatedAtMs: Long = System.currentTimeMillis()
)

/**
 * Full YouTube Creator Pipeline & Multi-Channel Project Organizer.
 * Complements `CreatorWorkspaceEngine` (script/hook/SEO generation) without duplicating it.
 *
 * Rules:
 * - Never fabricates private YouTube Analytics, views, or guaranteed growth.
 * - Moving a project to `PUBLISHING` always requires explicit approval via `UniversalPermissionCenter`.
 */
class YouTubeCreatorPipeline(context: Context) {
    companion object {
        private const val PREFS_NAME = "maya_creator_pipeline_store"
        private const val KEY_PROJECTS = "projects_json"
        private const val KEY_CHANNELS = "channels_json"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _channels = MutableStateFlow<List<CreatorChannelProfile>>(emptyList())
    val channels: StateFlow<List<CreatorChannelProfile>> = _channels.asStateFlow()

    private val _projects = MutableStateFlow<List<CreatorProject>>(emptyList())
    val projects: StateFlow<List<CreatorProject>> = _projects.asStateFlow()

    init {
        load()
    }

    fun addChannel(name: String, niche: String, language: String = "Hinglish") {
        val cleanName = name.trim()
        if (cleanName.isBlank()) return
        val next = listOf(
            CreatorChannelProfile(name = cleanName, niche = niche.trim().ifBlank { "General" }, language = language)
        ) + _channels.value
        _channels.value = next.take(15)
        persistChannels()
    }

    fun createProject(title: String, channelName: String, niche: String, hookIdea: String = "", thumbnailConcept: String = "") {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return
        val item = CreatorProject(
            channelName = channelName.trim().ifBlank { _channels.value.firstOrNull()?.name ?: "Main Channel" },
            title = cleanTitle,
            niche = niche.trim().ifBlank { "Tech / Education" },
            stage = CreatorStage.RESEARCH,
            hookIdea = hookIdea.trim(),
            thumbnailConcept = thumbnailConcept.trim()
        )
        _projects.value = listOf(item) + _projects.value
        persistProjects()
    }

    fun advanceProjectStage(projectId: String): String {
        val current = _projects.value.firstOrNull { it.id == projectId } ?: return "Project not found."
        val stages = CreatorStage.entries
        val nextIdx = (current.stage.ordinal + 1).coerceAtMost(stages.lastIndex)
        val targetStage = stages[nextIdx]

        if (targetStage == CreatorStage.PUBLISHING && !current.publishApprovedByUser) {
            UniversalPermissionCenter.submitRequest(
                agentName = "Creator Agent",
                title = "Approve YouTube Publish: ${current.title}",
                actionDescription = "Move video project \"${current.title}\" on ${current.channelName} into PUBLISHING stage.",
                targetAppOrAccount = "YouTube Channel (${current.channelName})",
                dataInvolved = "Title, thumbnail concept, SEO keywords, and final video draft.",
                expectedConsequences = "Marks project approved for upload. Actual upload still requires connected OAuth 2.0 YouTube API.",
                isReversible = true,
                riskTier = ActionRiskTier.EXTERNAL,
                onApprove = {
                    updateProject(projectId) {
                        it.copy(
                            stage = CreatorStage.PUBLISHING,
                            publishApprovedByUser = true,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }
                    "Publish approved by user for \"${current.title}\"."
                },
                onDeny = {
                    "Publish approval declined — project remains in ${current.stage.label}."
                }
            )
            return "Approval required in Permission Center before Publishing."
        }

        updateProject(projectId) {
            it.copy(
                stage = targetStage,
                qualityPassed = it.qualityPassed || targetStage.ordinal >= CreatorStage.APPROVAL.ordinal,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        return "Moved \"${current.title}\" to ${targetStage.label}."
    }

    fun toggleQualityCheck(projectId: String) {
        updateProject(projectId) {
            it.copy(qualityPassed = !it.qualityPassed, updatedAtMs = System.currentTimeMillis())
        }
    }

    fun deleteProject(projectId: String) {
        _projects.value = _projects.value.filterNot { it.id == projectId }
        persistProjects()
    }

    fun buildQualityChecklist(project: CreatorProject): List<Pair<String, Boolean>> = listOf(
        "Clear opening 3-second hook" to project.hookIdea.isNotBlank(),
        "Thumbnail concept drafted" to project.thumbnailConcept.isNotBlank(),
        "SEO keywords added" to project.seoKeywords.isNotBlank(),
        "Quality review passed" to project.qualityPassed,
        "Explicit publish approval" to project.publishApprovedByUser
    )

    private fun updateProject(id: String, transform: (CreatorProject) -> CreatorProject) {
        _projects.value = _projects.value.map { if (it.id == id) transform(it) else it }
        persistProjects()
    }

    private fun load() {
        val rawChannels = prefs.getString(KEY_CHANNELS, "[]").orEmpty()
        val parsedChannels = runCatching {
            val arr = JSONArray(rawChannels)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        CreatorChannelProfile(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            name = o.optString("name"),
                            niche = o.optString("niche", "General"),
                            language = o.optString("language", "Hinglish"),
                            targetAudience = o.optString("targetAudience", "Creators")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
        _channels.value = parsedChannels

        val rawProjects = prefs.getString(KEY_PROJECTS, "[]").orEmpty()
        val parsedProjects = runCatching {
            val arr = JSONArray(rawProjects)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val stage = runCatching {
                        CreatorStage.valueOf(o.optString("stage", CreatorStage.RESEARCH.name))
                    }.getOrDefault(CreatorStage.RESEARCH)
                    add(
                        CreatorProject(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            channelName = o.optString("channelName", "Main Channel"),
                            title = o.optString("title"),
                            niche = o.optString("niche", "General"),
                            stage = stage,
                            hookIdea = o.optString("hookIdea"),
                            thumbnailConcept = o.optString("thumbnailConcept"),
                            seoKeywords = o.optString("seoKeywords"),
                            qualityPassed = o.optBoolean("qualityPassed", false),
                            publishApprovedByUser = o.optBoolean("publishApprovedByUser", false),
                            notes = o.optString("notes"),
                            updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis())
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
        _projects.value = parsedProjects
    }

    private fun persistChannels() {
        val arr = JSONArray()
        _channels.value.forEach { c ->
            arr.put(JSONObject().apply {
                put("id", c.id)
                put("name", c.name)
                put("niche", c.niche)
                put("language", c.language)
                put("targetAudience", c.targetAudience)
            })
        }
        prefs.edit().putString(KEY_CHANNELS, arr.toString()).apply()
    }

    private fun persistProjects() {
        val arr = JSONArray()
        _projects.value.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("channelName", p.channelName)
                put("title", p.title)
                put("niche", p.niche)
                put("stage", p.stage.name)
                put("hookIdea", p.hookIdea)
                put("thumbnailConcept", p.thumbnailConcept)
                put("seoKeywords", p.seoKeywords)
                put("qualityPassed", p.qualityPassed)
                put("publishApprovedByUser", p.publishApprovedByUser)
                put("notes", p.notes)
                put("updatedAtMs", p.updatedAtMs)
            })
        }
        prefs.edit().putString(KEY_PROJECTS, arr.toString()).apply()
    }
}
