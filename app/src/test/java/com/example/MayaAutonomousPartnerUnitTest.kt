package com.example

import com.example.brain.SpecializedAgent
import com.example.engines.BusinessCommandCenter
import com.example.integrations.ApiIntegrationManager
import com.example.integrations.IntegrationAuthType
import com.example.security.ActionRiskTier
import com.example.security.ApprovalDecisionStatus
import com.example.security.UniversalPermissionCenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MayaAutonomousPartnerUnitTest {

    @Test
    fun masterBrain_containsAllTwentySpecializedAgents() {
        assertEquals(20, SpecializedAgent.entries.size)
        val names = SpecializedAgent.entries.map { it.displayName }.toSet()
        assertTrue("Master Supervisor" in names)
        assertTrue("Repository Research Agent" in names)
        assertTrue("Code Analyst" in names)
        assertTrue("Android Developer" in names)
        assertTrue("Kotlin Developer" in names)
        assertTrue("Python Developer" in names)
        assertTrue("JavaScript Developer" in names)
        assertTrue("GitHub Integration Agent" in names)
        assertTrue("DevOps Agent" in names)
        assertTrue("QA Engineer" in names)
        assertTrue("Security Engineer" in names)
        assertTrue("YouTube Research Agent" in names)
        assertTrue("YouTube Script Agent" in names)
        assertTrue("Video Production Agent" in names)
        assertTrue("Video Editing Agent" in names)
        assertTrue("SEO Agent" in names)
        assertTrue("Analytics Agent" in names)
        assertTrue("Automation Agent" in names)
        assertTrue("Memory Agent" in names)
        assertTrue("Recovery Agent" in names)
    }

    @Test
    fun universalPermissionCenter_classifiesAndRequiresExplicitApproval() {
        assertEquals(ActionRiskTier.INTERNAL_SAFE, UniversalPermissionCenter.classifyCategory("RESEARCH"))
        assertEquals(ActionRiskTier.SENSITIVE, UniversalPermissionCenter.classifyCategory("ACCOUNT_ACCESS"))
        assertEquals(ActionRiskTier.EXTERNAL, UniversalPermissionCenter.classifyCategory("PUBLISH"))
        assertFalse(UniversalPermissionCenter.requiresExplicitApproval(ActionRiskTier.INTERNAL_SAFE))
        assertTrue(UniversalPermissionCenter.requiresExplicitApproval(ActionRiskTier.SENSITIVE))
        assertTrue(UniversalPermissionCenter.requiresExplicitApproval(ActionRiskTier.EXTERNAL))

        UniversalPermissionCenter.stopAllTasksAndCancelPending()
        var ran = false
        val req = UniversalPermissionCenter.submitRequest(
            agentName = "Creator Agent",
            title = "Test Publish Gate",
            actionDescription = "Publish draft video",
            targetAppOrAccount = "YouTube",
            dataInvolved = "Metadata",
            expectedConsequences = "Public upload",
            isReversible = true,
            riskTier = ActionRiskTier.EXTERNAL,
            onApprove = { ran = true; "Uploaded" }
        )
        assertFalse(ran)
        assertEquals(ApprovalDecisionStatus.PENDING, UniversalPermissionCenter.requests.value.first { it.id == req.id }.status)
        val cancelled = UniversalPermissionCenter.stopAllTasksAndCancelPending()
        assertTrue(cancelled >= 1)
        assertFalse(ran)
        UniversalPermissionCenter.clearResolvedHistory()
    }

    @Test
    fun businessRoiEstimator_handlesZeroCostSafely() {
        assertEquals(0.0, BusinessCommandCenter.computeEstimatedRoiPct(0.0, 5000.0), 0.001)
        assertEquals(150.0, BusinessCommandCenter.computeEstimatedRoiPct(2000.0, 5000.0), 0.001)
    }

    @Test
    fun apiDiscoveryCatalog_prioritizesNoKeyAndRejectsSuspiciousEntries() {
        val catalog = ApiIntegrationManager.trustedDiscoveryCatalog
        val freeNoKey = catalog.filter { it.vettedSafe && it.authType == IntegrationAuthType.NO_KEY }
        assertTrue(freeNoKey.size >= 3)
        val rejected = catalog.filter { !it.vettedSafe }
        assertTrue(rejected.isNotEmpty())
        assertTrue(rejected.all { it.warningNote.isNotBlank() })
    }
}
