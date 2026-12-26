# BUILD_AND_TEST_REPORT.md — Verified Master Upgrade Results

## Final Build & Test Verification (PASS)
- **`compile_applet`:** `Build succeeded - the applet is compiled`
- **Gradle Test & APK Task:** `./gradlew :app:testDebugUnitTest :app:assembleDebug --console=plain` → **`BUILD SUCCESSFUL in 1m 9s`**
- **Unit & Robolectric Test Totals:** **`82 tests | 82 passed | 0 failed | 0 errors | 0 skipped`** across **16 test classes**:
  - `com.example.EcosystemRebuildUnitTest`: 7/7
  - `com.example.EcosystemSecurityMemoryAndYouTubeTest`: 5/5
  - `com.example.ExampleRobolectricTest`: 1/1
  - `com.example.ExampleUnitTest`: 1/1
  - `com.example.FinalAutonomousRuntimeVerificationTest`: 9/9
  - `com.example.FreePublicApisClientUnitTest`: 3/3
  - `com.example.GitHubAndBuildUnitTest`: 3/3
  - `com.example.GitHubSkillAndKeyRotatorUnitTest`: 6/6
  - `com.example.MasterEcosystemUpgradeTest`: 6/6 *(new Phase 2–10 verification suite)*
  - `com.example.MayaAutonomousPartnerUnitTest`: 4/4
  - `com.example.MayaCoreUpgradeUnitTest`: 10/10
  - `com.example.MayaEcosystemUpgradeTest`: 3/3
  - `com.example.MedeAndControlUnitTest`: 4/4
  - `com.example.SdCardMemoryUnitTest`: 7/7
  - `com.example.ThreeRepoIntegrationUnitTest`: 9/9
  - `com.example.YouTubeAndGitHubUpgradeUnitTest`: 4/4
- **APK Artifact:** `app/build/outputs/apk/debug/app-debug.apk` (**100.91 MB**, ABIs: `['arm64-v8a', 'armeabi-v7a']`)

## Rollback Instructions
Pre-upgrade backup archive is preserved at:
- `.maya_audit_backup/maya_pre_master_upgrade_backup.tar.gz` (4.6 MB)

To roll back:
```bash
tar -xzf .maya_audit_backup/maya_pre_master_upgrade_backup.tar.gz
```

## Remaining External Setup / Manual Verification
- **Google Sign-In Android OAuth client:** `app/google-services.json` currently contains only Web client (`client_type: 3`). Register Android OAuth client (`client_type: 1`) with `com.aistudio.mayaai.vrkpxm` + APK SHA-1 fingerprint in Google Cloud Console.
- **Unbundled Local Native Binaries:** `python3`, `pip`, `ffmpeg`, `gh`, `gradle`, and native `libnode.so` are not bundled locally on Android 15 (correctly reported `REMOTE`/`UNAVAILABLE` and routed to GitHub Actions or optional official Termux).
