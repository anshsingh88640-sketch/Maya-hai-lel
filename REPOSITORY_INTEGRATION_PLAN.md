# REPOSITORY_INTEGRATION_PLAN.md — Staged Safe Migration Plan

All upgrades extend existing Maya engines in small, recoverable stages (rollback archive: `.maya_audit_backup/maya_pre_master_upgrade_backup.tar.gz`):

1. **Stage 1 — Audit & Backup (DONE):** Full source scan, backup archive, and 6 audit reports.
2. **Stage 2 — Internal Runtime & Binary Verification (Phase 2):**
   - Add `<package android:name="com.termux" />` to `AndroidManifest.xml` `<queries>` for Android 15 package visibility.
   - Add `gh` probe and strict exit-code-0 execution verification in `MedePackageManager.kt`, plus `ToolAvailabilityStatus` (`LOCAL`, `REMOTE`, `UNAVAILABLE`) and official Termux bridge status.
   - Keep `targetSdk 35`, zero illegal Termux repackaging.
3. **Stage 3 — Autonomous Repo Researcher & Safe Self-Integration (Phases 3–4):**
   - Add `SafeSelfIntegrationEngine.kt` (reusing `GitHubAutonomousEngine` & `RealGitEngine`) implementing `DISCOVER → INSPECT → CLASSIFY → AUDIT → TEST → ADAPT → INTEGRATE → VERIFY → REPORT`, covering categories A–T, immutable backups, static malware/script/secret/license scanning, checksum manifest, patch/branch prep, rollback, and owner approval gate.
4. **Stage 4 — Unified Local + Cloud Execution Router (Phase 5):**
   - Add `UnifiedExecutionRouter.kt` deciding `ON_DEVICE`, `INTERNAL_RUNTIME`, `OFFICIAL_TERMUX`, `GITHUB_ACTIONS`, `CLOUD_NOTEBOOK`, or `APPROVED_EXTERNAL_API` with job queue, progress, cancellation, retry, artifact verification, and quota tracking.
5. **Stage 5 — Specialist Agent Teams (Phase 6):**
   - Add `AgentTeamDirectory.kt` organizing the existing 20 `SpecializedAgent` roles into all 18 named specialist teams with structured `AgentTaskContract` (owner, goal, input, expectedOutput, timeout, status, verification, recoveryPlan). Zero duplicate agents.
6. **Stage 6 — YouTube Workflow Fail-Fast Hardening (Phase 7):**
   - Fix `.github/workflows/youtube-automation.yml`: eliminate `|| true` & demo fallback, safe JSON via `jq`, strict video existence + size + `ffprobe` validation, mandatory metadata check, upload only verified outputs, default `private`, and require `confirm_public == 'YES'` for public publishing.
7. **Stage 7 — Device Resource & Memory Safety Upgrades (Phases 8–10):**
   - Extend `ThermalStorageGuardian.kt` with RAM/thermal/battery scheduling policy (`evaluateDeviceBudget()`), safe concurrent-agent cap, and stale temp-file cleanup.
   - Document & verify existing `SecurePreferencesRepository`, `ApiIntegrationManager`, and `SdCardConversationMemoryEngine` invariants with new unit tests.
8. **Stage 8 — Full Verification & Reports (Phase 11):**
   - Add `MasterEcosystemUpgradeTest.kt` testing verified runtime detection, Termux status, repo discovery/staging/rollback, malicious-script screening, execution routing, team mapping, device budget gating, YouTube policy/workflow rules, and secret safety.
   - Run `./gradlew :app:testDebugUnitTest :app:assembleDebug` and `compile_applet`, and update `BUILD_AND_TEST_REPORT.md` with real output.
