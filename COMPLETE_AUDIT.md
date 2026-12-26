# COMPLETE_AUDIT.md — Maya AI Full Source Audit (Phase 1)

**Project:** `com.aistudio.mayaai.vrkpxm` (`namespace = "com.example"`)  
**SDKs:** `compileSdk = 36.1`, `targetSdk = 35`, `minSdk = 26`, Kotlin `2.4.21`, AGP `9.1.1`  
**Codebase Scale:** **118 Kotlin source files** (~**38,786 LOC**), 2 GitHub Actions workflows, 15 unit/Robolectric test classes.  
**Pre-Upgrade Backup:** `.maya_audit_backup/maya_pre_master_upgrade_backup.tar.gz` (4.6 MB, verified).

---

## Dependency Map (Core Subsystems)

```text
MayaViewModel
 ├── Security & Storage
 │    ├── SecurePreferencesRepository (AES256-GCM EncryptedSharedPreferences, fail-closed)
 │    ├── MayaWorkspaceManager (confined app-private workspace + secret redaction)
 │    ├── SdCardConversationMemoryEngine (SAF URI + SQLite FTS4 + encrypted archives)
 │    └── UniversalPermissionCenter (risk-tiered human approval + Stop-All epoch)
 ├── AI & Voice
 │    ├── ApiRouterManager + ApiHealthTracker + KeyRotator
 │    ├── GeminiLiveAudioClient / GeminiAoedeVoiceClient / GeminiRestClient
 │    ├── OfflineWakeWordEngine + AndroidTtsFallbackPlayer + VoiceLockManager
 │    └── MayaToolRouter
 ├── Autonomous Brain & Agents
 │    ├── MasterBrainSupervisor (20 SpecializedAgent roles + Semaphore(3) bounded concurrency)
 │    ├── PlanActObserveAgentLoop (MIT-adapted, Room thread checkpoint + 21 tools)
 │    └── AgentMessageBus
 ├── Internal Runtime & Self-Development
 │    ├── InternalRuntimeBootstrapManager (consent-gated setup, SHA-256, rollback)
 │    ├── LocalDevRuntimeEngine + MedeTerminalSessionManager + AnsiTerminalBuffer
 │    ├── MedePackageManager (allowlisted host/SHA-256 bundle manager + binary probes)
 │    ├── NodeMobileBridge + EmbeddedJsRuntimeEngine (Rhino ES6-partial, ClassShutter)
 │    ├── MayaAutonomousControlEngine (21 unified tools + audit log)
 │    ├── AutonomousCodingOrchestrator + AutonomousBuildSystem
 │    └── SelfDevelopmentEngine (sandbox drafts + SHA-256 checkpoints)
 ├── GitHub & Repository Research
 │    ├── GitHubAutonomousEngine (search, deep audit, zipball, REST Git Data API, CI)
 │    ├── RealGitEngine (embedded Eclipse JGit 6.10.0)
 │    ├── GitHubSkillManager
 │    └── RepositoryHubManager (candidate catalog + self-upgrade plans)
 ├── YouTube Creator Department
 │    ├── YouTubeCreatorPipeline + YouTubeCreatorTools + LocalMediaEngine
 │    ├── YouTubeApiClient + YouTubeGoogleServicesClient
 │    └── YouTubePolicyChecker
 └── Device, Thermal & Automation
      ├── ThermalStorageGuardian (BatteryManager temp + StatFs storage)
      ├── PhoneAutomationCoordinator + MayaAccessibilityService + ComputerUseEngine
      └── MayaBackgroundSyncWorker + TaskHistoryAndReportsStore
```

---

## Verified Phase 1 Findings (Issues to Fix)

| # | Area | Finding | Severity | Action |
|---|---|---|---|---|
| 1 | `.github/workflows/youtube-automation.yml` | Swallows failures with `\|\| true`, falls back to `npm run demo \|\| true`, skips video existence/non-empty/`ffprobe` validation, uses unescaped shell JSON for `TOPIC`, uploads with `if: always()` even when empty, and allows `public` without explicit confirmation gate. | **HIGH** | Fix workflow in Phase 7 with strict fail-fast validation, `jq` JSON, `ffprobe` check, and `confirm_public` gate. |
| 2 | `MedePackageManager.kt` | `NATIVE_RUNTIME_PROBES` is missing `gh` (GitHub CLI); `readBinaryVersionQuick()` returns `"installed"` on timeout/failure/empty output instead of verifying real exec exit code `0`. | **MEDIUM** | Add `gh`, require exit code `0` & non-blank output for verified version, report `UNAVAILABLE`/`UNVERIFIED` honestly. |
| 3 | `AndroidManifest.xml` | `<queries>` missing `<package android:name="com.termux" />` needed for Android 11–15 official Termux detection. | **MEDIUM** | Add `<package android:name="com.termux" />` (package visibility only, no illegal repackaging). |
| 4 | `RepositoryHubManager.kt` + `GitHubAutonomousEngine.kt` | No unified autonomous `DISCOVER → INSPECT → CLASSIFY → AUDIT → TEST → ADAPT → INTEGRATE → VERIFY → REPORT` pipeline covering all 20 categories (A–T), no immutable original-source staging backup + manifest + patch/rollback helper. | **MEDIUM** | Extend existing classes with `AutonomousRepoResearcher` + `SafeSelfIntegrationEngine` (no duplicate GitHub API client). |
| 5 | Execution Routing | Local vs Termux vs Rhino vs JGit vs GitHub Actions vs Approved API routing is spread across engines; lacks a single unified `ExecutionRouter` with job queue, retry policy, cost/quota cap, and artifact verification. | **MEDIUM** | Add `UnifiedExecutionRouter.kt` delegating to existing engines. |
| 6 | Agent Teams | 20 `SpecializedAgent` roles exist, but aren't explicitly grouped into the 18 requested specialist teams with structured owner/goal/input/expectedOutput/timeout/recovery contract. | **LOW** | Add `AgentTeamDirectory.kt` mapping existing 20 roles (zero duplicates!). |
| 7 | `ThermalStorageGuardian.kt` | Monitors battery temp & storage, but lacks RAM-pressure & battery-level scheduling gates (`shouldAllowLocalTask`, `maxConcurrentAgents`) and safe temp-cache cleanup. | **LOW** | Extend `ThermalStorageGuardian.kt` with `evaluateDeviceBudget()` & `cleanupStaleTempFiles()`. |
| 8 | `app/google-services.json` | Only contains `oauth_client` type `[3]` (Web client). Android OAuth client (`client_type: 1`) + APK SHA-1 still requires manual Google Cloud Console setup. | **EXTERNAL BLOCKER** | Document clearly in API instructions. |
| 9 | `AndroidManifest.xml` | Declares `READ_MEDIA_IMAGES` and `READ_MEDIA_VIDEO` (flag for Google Play policy review — prefer zero-permission Photo Picker where possible). | **LOW / POLICY** | Document in `SECURITY_REPORT.md`; preserve existing working functionality without destructive removal. |
| 10 | `app/src/main/java/com/example/security/MayaAntiTheftSmsReceiver.kt` | Logs SMS sender phone number via `Log.w`. Not an API secret, but worth noting in privacy audit. | **LOW** | Document in `SECURITY_REPORT.md`. |

---

## Verified Clean Checks
- **Hardcoded secrets scan:** `CLEAN_NO_RAW_KEYS` across `app/src/main/` and `.github/`.
- **Forbidden storage/backup/cleartext scan:** Zero `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `allowBackup="true"`, `usesCleartextTraffic="true"`, or `signInAnonymously()` calls.
- **Prior build & test baseline:** `76/76` unit tests passed across 15 test classes in prior run; current upgrade Gradle run hit a transient 504 gateway timeout — will re-verify cleanly in Phase 11.
