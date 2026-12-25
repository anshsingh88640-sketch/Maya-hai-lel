# Maya AI — Stage 1 Full Audit & Migration Plan

- **Backup Archive:** `.maya_audit_backup/maya_pre_rebuild_backup.tar.gz` (4.6 MB)
- **SHA-256:** `5ac3864b49d63ea62ab6ed851b7d78ee3a61a624f668f619fc3bcbe29f64549a`
- **Package / Application ID:** `com.aistudio.mayaai.vrkpxm` (preserved)
- **Namespace:** `com.example` (preserved)
- **Target Device:** Android 15 (targetSdk 35, minSdk 26, compileSdk 36.1)

## Preserved Working Systems
1. 3D VRM Avatar (`assets/vrm_viewer.html`, Three.js, HDR lighting, PBR textures).
2. Voice & Wake Word (`GeminiLiveAudioClient`, `GeminiAoedeVoiceClient`, `AndroidTtsFallbackPlayer`, `OfflineWakeWordEngine`, `VoiceLockManager`).
3. Personalities & Memory (`MayaPersona`, Room `MayaMemoryDb`, `SafBackupManager`).
4. Multi-slot Encrypted Key Vault (`SecurePreferencesRepository`: 5 Gemini, 2 Groq, 2 OpenRouter, 1 Hugging Face, GitHub PAT, YouTube secrets).
5. Accessibility & System Control (`MayaAccessibilityService`), ML Kit bundled models (`OnDeviceMlKitEngine`), Study Teacher, Docs/PDF/DOCX/XLSX engines.
6. GitHub Skill Manager (`GitHubSkillManager`) & `YouTubeApiClient` (Data API v3 + OAuth `AuthorizationClient`).

## Key Bugs & Gaps Identified for Rebuild
1. **Busy Mode Generic Reply Bug** (`MayaAssistantService.kt:2770`, `MayaNotificationListener.kt:279`):
   - System prompt forced `"mention Ansh is busy right now"`.
   - Local fallback always replied `"Ansh abhi busy hai"` and promised `"turant call karega"`.
   - Bypassed `ApiRouterManager` (failed to fall back to Groq/OpenRouter/HF when Gemini was unavailable).
   - **Fix:** Replace with `MessageIntentClassifier` + `ContextAwareBusyModeEngine` (no forced busy spam, no unverified call promises, priority routing, response verification, summary for Ansh, routed through `ApiRouterManager`).
2. **Missing Local Termux-Compatible Dev Runtime**:
   - **Fix:** Add `LocalDevRuntimeEngine` (sandboxed `ProcessBuilder` shell execution inside `Maya/Workspace/`, real binary probe for `sh`/`toybox`/`python3`/`node`/`git`/`gh`/`curl`/`ffmpeg`, Termux `com.termux` bridge detection, file manager, background task/process monitor).
3. **Missing First-Launch Sequential Auto-Setup & Final Report**:
   - **Fix:** Add `AutoSetupCoordinator` (device compatibility, permissions, runtime, APIs, GitHub, YouTube, SHA-256 skill verification, final setup report).
4. **API Management Tracking & Manual Model Selection**:
   - **Fix:** Add `ApiHealthTracker` (per-provider usage, success/fail/429 counts, latency, model overrides) + separate `yt_oauth_client_secret` encrypted slot.
5. **GitHub Autonomous Engine & Actions Manager**:
   - **Fix:** Upgrade with `GitHubAutonomousEngine` (repo search, README & tree inspection, dependency detection, static security scan, Android compatibility check, isolated staging, Actions workflow list/runs/artifacts/retry).
6. **Master Brain Supervisor**:
   - **Fix:** Upgrade from 15 to all **20 requested specialized agents** with selective task-based routing & recovery.
7. **YouTube Department Modular Rebuild**:
   - **Fix:** Backup existing pipeline state, add modular `com.example.youtube.department` package with **17 YouTube specialist agents**, `YouTubeGoogleServicesClient` (Analytics API, Reporting API, CommentThreads, Google Sheets API, Google Drive API), `YouTubePolicyChecker` (copyright/spam/disclosure audit), content calendar, and revenue/performance dashboard.
8. **Visual Computer Control Loop**:
   - **Fix:** Add `ComputerUseEngine` implementing `OBSERVE -> UNDERSTAND -> PLAN -> ACT -> VERIFY` with screen-change check and sensitive-window/action confirmation guard.
9. **Maya Self-Development System**:
   - **Fix:** Add `SelfDevelopmentEngine` (module scan, SHA-256 recovery checkpoints, isolated sandbox module/skill generator, rollback, persistent dev logs).
10. **Offline/Online Mode & Data Manager**:
    - **Fix:** Add `OfflineDataManager` (explicit Online/Offline mode toggle, daily/monthly bytes & requests tracking, storage breakdown, RAM/battery telemetry).

## Honest Android Platform Boundaries
- Embedding a full upstream Termux APK distribution inside another APK is blocked by Android W^X/SELinux execution rules on `targetSdk 35` and Termux packaging/signing separation. Maya provides a real app-private `ProcessBuilder` workspace runtime AND detects/bridges the separate official Termux app when installed.
- Firebase `google-services.json` currently lacks Android `certificate_hash` (`62306dd50dab1b7e753d5b1cdc51248fbf3f5500`); Firebase setup is left untouched pending manual SHA-1 registration in Firebase Console.
- Local APK bundling omits `ffmpeg-kit` binary (previously removed to keep APK size small); FFmpeg tasks run via optional Termux binary or `.github/workflows/youtube-automation.yml` cloud workflow.
