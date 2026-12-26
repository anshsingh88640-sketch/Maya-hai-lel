package com.example

import com.example.data.MayaWorkspaceManager
import com.example.data.TaskHistoryAndReportsStore
import com.example.data.TaskHistoryRecord
import com.example.repos.RepoTargetRuntime
import com.example.repos.RepositoryHubManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MayaEcosystemUpgradeUnitTest {

    @Test
    fun repositoryHub_validatesStrictGitHubUrlsAndEvaluatesAllTenCandidates() {
        assertNotNull(RepositoryHubManager.parseGitHubOwnerRepo("https://github.com/FoundationAgents/MetaGPT"))
        assertNotNull(RepositoryHubManager.parseGitHubOwnerRepo("https://github.com/public-apis/public-apis.git"))
        assertNull(RepositoryHubManager.parseGitHubOwnerRepo("http://github.com/owner/repo"))
        assertNull(RepositoryHubManager.parseGitHubOwnerRepo("https://evil.example/owner/repo"))
        assertNull(RepositoryHubManager.parseGitHubOwnerRepo("https://github.com/../etc/passwd"))

        val repos = RepositoryHubManager.initialCandidateRepos
        assertTrue("Expected at least 10 curated candidates, got ${repos.size}", repos.size >= 10)
        val metaGpt = repos.first { it.fullName == "FoundationAgents/MetaGPT" }
        assertEquals(RepoTargetRuntime.CLOUD_OR_BACKEND, metaGpt.targetRuntime)
        val freeCatalog = repos.first { it.fullName == "open-free-llm-api/awesome-freellm-apis" }
        assertEquals(RepoTargetRuntime.CATALOG_REFERENCE, freeCatalog.targetRuntime)
    }

    @Test
    fun workspaceManager_redactsSecretsAndSanitizesPaths() {
        val leaked = "token=MY_TEST_SECRET_VALUE_999 key=OTHER_TEST_KEY_12345"
        val safe = MayaWorkspaceManager.redactSecrets(leaked)
        assertFalse(safe.contains("MY_TEST_SECRET_VALUE_999"))
        assertFalse(safe.contains("OTHER_TEST_KEY_12345"))
        assertTrue(safe.contains("[REDACTED]"))
        assertFalse(MayaWorkspaceManager.safeFileName("../../etc/passwd").contains("/"))
    }

    @Test
    fun taskHistory_buildsAccurateDailyReportSummary() {
        val recs = listOf(
            TaskHistoryRecord(
                taskId = "task-12345678",
                userRequest = "YouTube script and SEO plan",
                startedAtMs = 1_000L,
                completedAtMs = 2_250L,
                assignedAgents = listOf("YouTube Strategy Agent", "Script & Content Agent"),
                actionsSummary = "Completed 2/2",
                providerUsed = "Google Gemini",
                executionMode = "PARALLEL_BOUNDED",
                finalStatus = "COMPLETED"
            ),
            TaskHistoryRecord(
                taskId = "task-87654321",
                userRequest = "Run untrusted script",
                startedAtMs = 3_000L,
                completedAtMs = 3_100L,
                assignedAgents = listOf("Security Agent"),
                actionsSummary = "Blocked",
                errors = "Approval required",
                finalStatus = "AWAITING_APPROVAL"
            )
        )
        val report = TaskHistoryAndReportsStore.buildDailyReportText("2026-12-24", recs)
        assertTrue(report.contains("2 task(s)"))
        assertTrue(report.contains("1 completed"))
        assertTrue(report.contains("1 awaiting approval"))
        assertTrue(report.contains("PARALLEL_BOUNDED"))
        assertTrue(report.contains("1250ms"))
    }
}
