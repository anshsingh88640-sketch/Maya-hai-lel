package com.example.brain

/**
 * Organizes Maya's EXISTING 20 `SpecializedAgent` roles into the 18 requested specialist teams
 * (zero duplicate agent enums or classes created!).
 */
enum class SpecialistTeam(
    val number: Int,
    val displayName: String,
    val members: List<SpecializedAgent>,
    val defaultTimeoutMs: Long
) {
    MASTER_PLANNER(1, "Master Planner", listOf(SpecializedAgent.MASTER_SUPERVISOR), 30_000L),
    RESEARCH_TEAM(2, "Research Team", listOf(SpecializedAgent.REPO_RESEARCH, SpecializedAgent.YOUTUBE_RESEARCH), 25_000L),
    REPO_AUDIT_TEAM(3, "Repository Audit Team", listOf(SpecializedAgent.REPO_RESEARCH, SpecializedAgent.CODE_ANALYST, SpecializedAgent.SECURITY_ENGINEER), 35_000L),
    CODING_TEAM(4, "Coding Team", listOf(SpecializedAgent.KOTLIN_DEVELOPER, SpecializedAgent.PYTHON_DEVELOPER, SpecializedAgent.JAVASCRIPT_DEVELOPER), 45_000L),
    ANDROID_DEV_TEAM(5, "Android Development Team", listOf(SpecializedAgent.ANDROID_DEVELOPER, SpecializedAgent.KOTLIN_DEVELOPER), 45_000L),
    TESTING_TEAM(6, "Testing Team", listOf(SpecializedAgent.QA_ENGINEER), 40_000L),
    SECURITY_TEAM(7, "Security Team", listOf(SpecializedAgent.SECURITY_ENGINEER), 25_000L),
    GITHUB_TEAM(8, "GitHub Team", listOf(SpecializedAgent.GITHUB_INTEGRATION, SpecializedAgent.DEVOPS), 35_000L),
    YOUTUBE_RESEARCH_TEAM(9, "YouTube Research Team", listOf(SpecializedAgent.YOUTUBE_RESEARCH), 25_000L),
    SCRIPTWRITING_TEAM(10, "Scriptwriting Team", listOf(SpecializedAgent.YOUTUBE_SCRIPT), 25_000L),
    VOICE_AUDIO_TEAM(11, "Voice and Audio Team", listOf(SpecializedAgent.VIDEO_PRODUCTION), 30_000L),
    VIDEO_EDITING_TEAM(12, "Video Editing Team", listOf(SpecializedAgent.VIDEO_EDITING), 60_000L),
    THUMBNAIL_VISUAL_TEAM(13, "Thumbnail and Visual Team", listOf(SpecializedAgent.VIDEO_PRODUCTION, SpecializedAgent.SEO), 25_000L),
    PUBLISHING_ANALYTICS_TEAM(14, "Publishing and Analytics Team", listOf(SpecializedAgent.SEO, SpecializedAgent.ANALYTICS), 30_000L),
    MEMORY_KNOWLEDGE_TEAM(15, "Memory and Knowledge Team", listOf(SpecializedAgent.MEMORY), 20_000L),
    DEVICE_AUTOMATION_TEAM(16, "Device Automation Team", listOf(SpecializedAgent.AUTOMATION), 25_000L),
    CLOUD_EXECUTION_TEAM(17, "Cloud Execution Team", listOf(SpecializedAgent.DEVOPS, SpecializedAgent.RECOVERY), 60_000L),
    QUALITY_ASSURANCE_TEAM(18, "Quality Assurance Team", listOf(SpecializedAgent.QA_ENGINEER, SpecializedAgent.RECOVERY), 40_000L)
}

data class AgentTaskContract(
    val ownerAgent: SpecializedAgent,
    val team: SpecialistTeam,
    val goal: String,
    val input: String,
    val expectedOutput: String,
    val timeoutMs: Long = team.defaultTimeoutMs,
    val status: AgentTaskStatus = AgentTaskStatus.QUEUED,
    val verificationResult: String = "PENDING",
    val errorAndRecoveryPlan: String = "Retry at most once on transient safe failure; escalate to owner approval for sensitive/external mutations."
)

object AgentTeamDirectory {
    fun allTeams(): List<SpecialistTeam> = SpecialistTeam.entries

    fun teamsForAgent(agent: SpecializedAgent): List<SpecialistTeam> =
        SpecialistTeam.entries.filter { agent in it.members }

    fun createContract(
        team: SpecialistTeam,
        goal: String,
        input: String,
        expectedOutput: String,
        ownerOverride: SpecializedAgent? = null
    ): AgentTaskContract {
        val owner = ownerOverride ?: team.members.first()
        return AgentTaskContract(
            ownerAgent = owner,
            team = team,
            goal = goal.trim(),
            input = input.trim(),
            expectedOutput = expectedOutput.trim(),
            timeoutMs = team.defaultTimeoutMs
        )
    }

    /**
     * Task-based selective routing — never activates all 18 teams simultaneously.
     */
    fun selectTeamsForGoal(goal: String): List<SpecialistTeam> {
        val lower = goal.lowercase()
        val selected = LinkedHashSet<SpecialistTeam>()
        if (lower.contains("repo") || lower.contains("github") || lower.contains("audit")) {
            selected += SpecialistTeam.RESEARCH_TEAM
            selected += SpecialistTeam.REPO_AUDIT_TEAM
            selected += SpecialistTeam.GITHUB_TEAM
        }
        if (lower.contains("code") || lower.contains("kotlin") || lower.contains("python") || lower.contains("node") || lower.contains("js")) {
            selected += SpecialistTeam.CODING_TEAM
            selected += SpecialistTeam.TESTING_TEAM
        }
        if (lower.contains("android") || lower.contains("apk") || lower.contains("permission")) {
            selected += SpecialistTeam.ANDROID_DEV_TEAM
            selected += SpecialistTeam.SECURITY_TEAM
        }
        if (lower.contains("youtube") || lower.contains("video") || lower.contains("short")) {
            selected += SpecialistTeam.YOUTUBE_RESEARCH_TEAM
            selected += SpecialistTeam.SCRIPTWRITING_TEAM
            selected += SpecialistTeam.VIDEO_EDITING_TEAM
            selected += SpecialistTeam.PUBLISHING_ANALYTICS_TEAM
        }
        if (lower.contains("memory") || lower.contains("sd") || lower.contains("backup")) {
            selected += SpecialistTeam.MEMORY_KNOWLEDGE_TEAM
        }
        if (lower.contains("cloud") || lower.contains("build") || lower.contains("action")) {
            selected += SpecialistTeam.CLOUD_EXECUTION_TEAM
        }
        if (lower.contains("automate") || lower.contains("open ") || lower.contains("accessibility")) {
            selected += SpecialistTeam.DEVICE_AUTOMATION_TEAM
        }
        if (selected.isEmpty()) selected += SpecialistTeam.MASTER_PLANNER
        selected += SpecialistTeam.QUALITY_ASSURANCE_TEAM
        return selected.take(5).toList()
    }
}
