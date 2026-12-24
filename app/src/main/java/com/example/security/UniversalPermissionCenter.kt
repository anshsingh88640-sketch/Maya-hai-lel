package com.example.security

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

enum class ActionRiskTier(val label: String) {
    INTERNAL_SAFE("Internal Safe"),
    SENSITIVE("Sensitive"),
    EXTERNAL("External Action")
}

enum class ApprovalDecisionStatus(val label: String) {
    PENDING("Pending Approval"),
    APPROVED("Approved"),
    DENIED("Denied"),
    CANCELLED("Cancelled")
}

data class PermissionApprovalRequest(
    val id: String = UUID.randomUUID().toString(),
    val agentName: String,
    val title: String,
    val actionDescription: String,
    val targetAppOrAccount: String,
    val dataInvolved: String,
    val expectedConsequences: String,
    val isReversible: Boolean,
    val riskTier: ActionRiskTier,
    val status: ApprovalDecisionStatus = ApprovalDecisionStatus.PENDING,
    val outcomeMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val resolvedAtMs: Long? = null
)

/**
 * Shared Universal Permission & Approval System used by every Maya AI agent.
 *
 * Security invariants:
 * - Classifies every action as INTERNAL_SAFE, SENSITIVE, or EXTERNAL.
 * - Requires explicit user approval for SENSITIVE and EXTERNAL actions.
 * - Silence never counts as approval.
 * - Provides an immediate global Stop-All signal to halt running autonomous tasks.
 */
object UniversalPermissionCenter {

    private const val MAX_HISTORY = 80

    private val pendingCallbacks = HashMap<String, Pair<() -> String, () -> String>>()

    private val _requests = MutableStateFlow<List<PermissionApprovalRequest>>(emptyList())
    val requests: StateFlow<List<PermissionApprovalRequest>> = _requests.asStateFlow()

    private val _stopAllEpoch = MutableStateFlow(0L)
    val stopAllEpoch: StateFlow<Long> = _stopAllEpoch.asStateFlow()

    fun requiresExplicitApproval(tier: ActionRiskTier): Boolean =
        tier != ActionRiskTier.INTERNAL_SAFE

    fun classifyCategory(category: String): ActionRiskTier = when (category.trim().uppercase()) {
        "RESEARCH", "DRAFT", "ANALYSIS", "CALCULATION", "PLANNING", "LOCAL_READ", "INTERNAL_SAFE" ->
            ActionRiskTier.INTERNAL_SAFE
        "ACCOUNT_ACCESS", "NEW_INTEGRATION", "NEW_PERMISSION", "PRIVATE_DATA", "FILE_CHANGE", "SKILL_INSTALL", "SENSITIVE" ->
            ActionRiskTier.SENSITIVE
        "MESSAGE", "CALL", "DELETE", "PAYMENT", "PUBLISH", "UPLOAD", "PURCHASE", "FORM_SUBMIT",
        "CLIENT_CONTACT", "EXTERNAL_ACCOUNT_CHANGE", "SHARE", "SECURITY", "EXTERNAL" ->
            ActionRiskTier.EXTERNAL
        else -> ActionRiskTier.SENSITIVE
    }

    @Synchronized
    fun submitRequest(
        agentName: String,
        title: String,
        actionDescription: String,
        targetAppOrAccount: String,
        dataInvolved: String,
        expectedConsequences: String,
        isReversible: Boolean,
        riskTier: ActionRiskTier,
        onApprove: () -> String,
        onDeny: () -> String = { "Denied by user — action was not executed." }
    ): PermissionApprovalRequest {
        val req = PermissionApprovalRequest(
            agentName = agentName.ifBlank { "Master Brain" },
            title = title.trim().ifBlank { "Approval Required" },
            actionDescription = actionDescription.trim(),
            targetAppOrAccount = targetAppOrAccount.trim().ifBlank { "Local Device" },
            dataInvolved = dataInvolved.trim().ifBlank { "None specified" },
            expectedConsequences = expectedConsequences.trim().ifBlank { "Review carefully before approving." },
            isReversible = isReversible,
            riskTier = riskTier
        )
        pendingCallbacks[req.id] = onApprove to onDeny
        _requests.update { listOf(req) + it.take(MAX_HISTORY - 1) }
        return req
    }

    @Synchronized
    fun approve(requestId: String): String {
        val target = _requests.value.firstOrNull { it.id == requestId }
            ?: return "Approval request not found."
        if (target.status != ApprovalDecisionStatus.PENDING) {
            return "Request already resolved (${target.status.label})."
        }
        val callback = pendingCallbacks.remove(requestId)?.first
        val outcome = runCatching { callback?.invoke() ?: "Approved." }
            .getOrElse { "Action failed after approval: ${it.message}" }
        updateStatus(requestId, ApprovalDecisionStatus.APPROVED, outcome)
        return outcome
    }

    @Synchronized
    fun deny(requestId: String): String {
        val target = _requests.value.firstOrNull { it.id == requestId }
            ?: return "Approval request not found."
        if (target.status != ApprovalDecisionStatus.PENDING) {
            return "Request already resolved (${target.status.label})."
        }
        val callback = pendingCallbacks.remove(requestId)?.second
        val outcome = runCatching { callback?.invoke() ?: "Denied by user." }
            .getOrDefault("Denied by user.")
        updateStatus(requestId, ApprovalDecisionStatus.DENIED, outcome)
        return outcome
    }

    @Synchronized
    fun stopAllTasksAndCancelPending(): Int {
        _stopAllEpoch.value = _stopAllEpoch.value + 1L
        val now = System.currentTimeMillis()
        var cancelledCount = 0
        pendingCallbacks.clear()
        _requests.update { list ->
            list.map { item ->
                if (item.status == ApprovalDecisionStatus.PENDING) {
                    cancelledCount++
                    item.copy(
                        status = ApprovalDecisionStatus.CANCELLED,
                        outcomeMessage = "Stopped immediately by user.",
                        resolvedAtMs = now
                    )
                } else item
            }
        }
        return cancelledCount
    }

    @Synchronized
    fun clearResolvedHistory() {
        _requests.update { list -> list.filter { it.status == ApprovalDecisionStatus.PENDING } }
    }

    fun pendingCount(): Int = _requests.value.count { it.status == ApprovalDecisionStatus.PENDING }

    private fun updateStatus(requestId: String, status: ApprovalDecisionStatus, outcome: String) {
        val now = System.currentTimeMillis()
        _requests.update { list ->
            list.map { item ->
                if (item.id == requestId) {
                    item.copy(status = status, outcomeMessage = outcome, resolvedAtMs = now)
                } else item
            }
        }
    }
}
