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
    fun masterBrain_containsAllFifteenSpecializedAgents() {
        assertEquals(15, SpecializedAgent.entries.size)
        val names = SpecializedAgent.entries.map { it.displayName }.toSet()
        assertTrue("Master Supervisor Agent" in names)
        assertTrue("Task Planner Agent" in names)
        assertTrue("Research Agent" in names)
        assertTrue("Coding Architect Agent" in names)
        assertTrue("Coding Developer Agent" in names)
        assertTrue("Code Review Agent" in names)
        assertTrue("Testing & Debugging Agent" in names)
        assertTrue("Security Agent" in names)
        assertTrue("Android Automation Agent" in names)
        assertTrue("YouTube Strategy Agent" in names)
        assertTrue("Script & Content Agent" in names)
        assertTrue("Video Workflow Agent" in names)
        assertTrue("API Discovery Agent" in names)
        assertTrue("API Integration Agent" in names)
        assertTrue("Memory & Documentation Agent" in names)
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
