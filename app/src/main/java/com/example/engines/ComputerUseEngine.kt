package com.example.engines

import com.example.security.ActionRiskTier
import com.example.security.UniversalPermissionCenter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ComputerUsePhase(val label: String) {
    IDLE("Idle"),
    OBSERVE("Observe"),
    UNDERSTAND("Understand"),
    PLAN("Plan"),
    AWAITING_APPROVAL("Awaiting Approval"),
    ACT("Act"),
    VERIFY("Verify"),
    COMPLETED("Completed"),
    BLOCKED("Blocked by Safety")
}

data class ComputerUseStepRecord(
    val timestamp: String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()),
    val phase: ComputerUsePhase,
    val detail: String,
    val verifiedChanged: Boolean? = null
)

data class ComputerUseState(
    val phase: ComputerUsePhase = ComputerUsePhase.IDLE,
    val activePackage: String = "",
    val lastObservation: String = "",
    val lastPlan: String = "",
    val safetyMessage: String = "",
    val isSensitiveWindowBlocked: Boolean = false,
    val stepsLog: List<ComputerUseStepRecord> = emptyList()
)

/**
 * Part 10: Safe Visual & Accessibility Computer-Use Engine (`ComputerUseEngine`).
 *
 * Implements the explicit loop:
 * **OBSERVE → UNDERSTAND → PLAN → ACT → VERIFY**
 *
 * Strict safety invariants:
 * - Blocks automated interaction on banking, UPI/payments, password managers, authenticator,
 *   and system security/permission dialogs.
 * - Requires explicit user approval via [UniversalPermissionCenter] for sensitive/irreversible actions.
 * - Verifies post-action state by diffing active window / Accessibility hierarchy before reporting success.
 * - Never claims success if Accessibility Service is off or the action did not verify.
 */
class ComputerUseEngine(
    private val permissionCenter: UniversalPermissionCenter? = null
) {
    companion object {
        private val SENSITIVE_PACKAGE_TOKENS = listOf(
            "pay", "paisa", "bank", "gpay", "phonepe", "paytm", "bhim", "cred",
            "wallet", "authenticator", "bitwarden", "1password", "lastpass",
            "keepass", "binance", "coinbase", "zerodha", "groww", "upstox",
            "packageinstaller", "permissioncontroller"
        )

        private val SENSITIVE_ACTION_KEYWORDS = listOf(
            "delete", "uninstall", "pay", "transfer", "send money", "confirm purchase",
            "buy now", "factory reset", "remove account", "clear data", "format",
            "post", "publish", "upload", "send email", "share publicly"
        )

        fun isSensitivePackage(pkg: String): Boolean {
            val lower = pkg.lowercase(Locale.ROOT)
            return SENSITIVE_PACKAGE_TOKENS.any { lower.contains(it) }
        }

        fun isIrreversibleAction(target: String): Boolean {
            val lower = target.lowercase(Locale.ROOT)
            return SENSITIVE_ACTION_KEYWORDS.any { lower.contains(it) }
        }
    }

    private val _state = MutableStateFlow(ComputerUseState())
    val state: StateFlow<ComputerUseState> = _state.asStateFlow()

    fun observeScreen(): ComputerUseState {
        val svc = MayaAccessibilityService.instance
        if (svc == null) {
            return record(
                ComputerUsePhase.BLOCKED,
                "Accessibility Service is OFF — enable Maya Accessibility in Android Settings first.",
                blocked = false,
                safety = "Accessibility consent required."
            )
        }

        val activePkg = MayaAccessibilityService.activePackageFlow.value.ifBlank { "unknown" }
        if (isSensitivePackage(activePkg)) {
            return record(
                ComputerUsePhase.BLOCKED,
                "Sensitive app detected ($activePkg) — automated observation/interaction paused for security.",
                activePkg = activePkg,
                blocked = true,
                safety = "Blocked sensitive financial/auth window: $activePkg"
            )
        }

        val tree = svc.getUiHierarchySummary(maxNodes = 40)
        val nodeCount = tree.lines().count { it.startsWith("•") }
        _state.update {
            it.copy(
                phase = ComputerUsePhase.OBSERVE,
                activePackage = activePkg,
                lastObservation = tree,
                isSensitiveWindowBlocked = false,
                safetyMessage = "Observed $nodeCount interactive/text elements on $activePkg.",
                stepsLog = (listOf(
                    ComputerUseStepRecord(
                        phase = ComputerUsePhase.OBSERVE,
                        detail = "Captured $nodeCount elements from $activePkg"
                    )
                ) + it.stepsLog).take(30)
            )
        }
        return _state.value
    }

    suspend fun runGuidedAction(
        actionType: String,
        target: String,
        valueText: String = "",
        userExplicitlyApproved: Boolean = false
    ): ComputerUseState {
        val svc = MayaAccessibilityService.instance
            ?: return record(
                ComputerUsePhase.BLOCKED,
                "Cannot execute: Accessibility Service is OFF.",
                safety = "Enable Accessibility Service first."
            )

        // 1. OBSERVE
        val beforeObs = observeScreen()
        if (beforeObs.isSensitiveWindowBlocked) return beforeObs
        val beforeTree = beforeObs.lastObservation
        val beforePkg = beforeObs.activePackage

        // 2. UNDERSTAND
        val normalizedAction = actionType.trim().lowercase(Locale.ROOT)
        val understanding = "Action='$normalizedAction' target='$target' on app='$beforePkg'"
        record(ComputerUsePhase.UNDERSTAND, understanding, activePkg = beforePkg)

        // 3. PLAN + SAFETY GATE
        val needsApproval = !userExplicitlyApproved && (isIrreversibleAction(target) || isIrreversibleAction(valueText))
        val plan = when (normalizedAction) {
            "open_app" -> "Launch app matching '$target' and verify foreground package changes."
            "click" -> "Locate and click UI element matching '$target', then verify UI change."
            "type" -> "Type text into field '${target.ifBlank { "active input" }}' and verify hierarchy."
            "scroll" -> "Swipe '$target' and verify screen state update."
            else -> "Unsupported computer-use action '$normalizedAction'."
        }
        record(ComputerUsePhase.PLAN, plan, activePkg = beforePkg)

        if (normalizedAction !in setOf("open_app", "click", "type", "scroll")) {
            return record(ComputerUsePhase.BLOCKED, plan, activePkg = beforePkg, safety = "Unsupported action.")
        }

        if (needsApproval) {
            permissionCenter?.submitRequest(
                agentName = "Computer-Use Agent",
                title = "Approve sensitive screen action",
                actionDescription = "Run $normalizedAction on '$target' in $beforePkg",
                targetAppOrAccount = beforePkg,
                dataInvolved = valueText.ifBlank { target },
                expectedConsequences = "Performs UI interaction on the active app window.",
                isReversible = !isIrreversibleAction(target),
                riskTier = ActionRiskTier.SENSITIVE,
                onApprove = { "Approved: re-run action '$normalizedAction' on '$target'." }
            )
            return record(
                ComputerUsePhase.AWAITING_APPROVAL,
                "Paused before irreversible/sensitive action '$target'. Confirm explicitly in Perms tab.",
                activePkg = beforePkg,
                safety = "Approval required for sensitive action."
            )
        }

        // 4. ACT
        val actionResult = when (normalizedAction) {
            "open_app" -> svc.openApp(target)
            "click" -> svc.clickUiElement(target)
            "type" -> svc.typeIntoField(text = valueText, fieldHint = target.takeIf { it.isNotBlank() }, pressSend = false)
            "scroll" -> svc.scrollScreen(target.ifBlank { "DOWN" })
            else -> "No-op"
        }
        record(ComputerUsePhase.ACT, actionResult, activePkg = beforePkg)

        // 5. VERIFY
        delay(450L)
        val afterPkg = MayaAccessibilityService.activePackageFlow.value.ifBlank { beforePkg }
        val afterTree = if (!isSensitivePackage(afterPkg)) svc.getUiHierarchySummary(maxNodes = 40) else ""
        val changed = (afterPkg != beforePkg) || (afterTree.isNotBlank() && afterTree != beforeTree)
        val verifyDetail = when {
            isSensitivePackage(afterPkg) -> "Navigated into sensitive window ($afterPkg); stopped further auto-inspection."
            changed -> "Verified ✓ screen changed ($beforePkg → $afterPkg)."
            else -> "Action ran ('$actionResult'), no visual tree change detected — verify on screen."
        }

        _state.update {
            it.copy(
                phase = ComputerUsePhase.COMPLETED,
                activePackage = afterPkg,
                lastObservation = if (afterTree.isNotBlank()) afterTree else it.lastObservation,
                lastPlan = plan,
                safetyMessage = verifyDetail,
                stepsLog = (listOf(
                    ComputerUseStepRecord(
                        phase = ComputerUsePhase.VERIFY,
                        detail = verifyDetail,
                        verifiedChanged = changed
                    )
                ) + it.stepsLog).take(30)
            )
        }
        return _state.value
    }

    fun clearLog() {
        _state.update { it.copy(stepsLog = emptyList(), phase = ComputerUsePhase.IDLE, safetyMessage = "") }
    }

    private fun record(
        phase: ComputerUsePhase,
        detail: String,
        activePkg: String = _state.value.activePackage,
        blocked: Boolean = _state.value.isSensitiveWindowBlocked,
        safety: String = _state.value.safetyMessage
    ): ComputerUseState {
        _state.update {
            it.copy(
                phase = phase,
                activePackage = activePkg,
                lastPlan = if (phase == ComputerUsePhase.PLAN) detail else it.lastPlan,
                isSensitiveWindowBlocked = blocked,
                safetyMessage = safety,
                stepsLog = (listOf(ComputerUseStepRecord(phase = phase, detail = detail)) + it.stepsLog).take(30)
            )
        }
        return _state.value
    }
}
