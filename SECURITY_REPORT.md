# SECURITY_REPORT.md — Security, Secrets & Android 15 Audit

## Verified Controls (PASS)
- **API Key Vault:** `SecurePreferencesRepository` uses AES256-SIV/GCM `EncryptedSharedPreferences` backed by Android Keystore (`MasterKey`) and **fails closed** (refuses plaintext fallback if Keystore is unavailable; actively scrubs legacy plaintext file).
- **Secret Leakage Scan:** Zero raw `AIza...`, `ghp_...`, `sk-...`, or `AKIA...` keys found in `app/src/main/` or `.github/`.
- **Backup & Network Hygiene:** `android:allowBackup="false"`, `android:usesCleartextTraffic="false"`, zero `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE`.
- **Terminal & Runtime Sandboxing:** `MedeTerminalSessionManager` enforces workspace confinement, blocks chaining operators (`&&`, `||`, `;`, `` ` ``, `$(`), strips secret env vars, redacts output secrets, and enforces timeouts. `EmbeddedJsRuntimeEngine` enforces `ClassShutter` + instruction/time budgets.
- **Package Manager Security:** `MedePackageManager` enforces HTTPS host allowlist, 64-char SHA-256 verification, 5 MB cap, and blocks `.dex`, `.jar`, `.so`, `.apk`, `.aab`, `.exe`, `.elf`, `.bin` dynamic downloads (Play DCL & W^X compliant).
- **Human-in-the-Loop Gating:** `UniversalPermissionCenter` gates `SENSITIVE`/`EXTERNAL` actions with Stop-All epoch cancellation.
- **SD Memory Privacy:** Encrypted archive storage (`ConversationArchiveCrypto`) + user-authorized SAF URI + integrity verification.

## Findings & Mitigations
1. **HIGH (Fixed in Phase 7):** `.github/workflows/youtube-automation.yml` swallowed failures via `|| true`, fell back to `npm run demo`, interpolated `$TOPIC` directly into JSON, uploaded artifacts with `if: always()`, and lacked an explicit `confirm_public` gate for public uploads.
2. **MEDIUM (Fixed in Phase 2):** `MedePackageManager.readBinaryVersionQuick()` reported `"installed"` even when version execution exited non-zero or timed out. Now requires exit code `0` and verified output.
3. **MEDIUM (Fixed in Phase 4):** Added `SafeSelfIntegrationEngine` enforcing immutable original-source backups, static security + secret + suspicious-script screening, license classification, pinned checksums, integration manifests, and explicit owner approval before production merge.
4. **MEDIUM (External Setup):** `app/google-services.json` currently has only Web OAuth client (`client_type: 3`). Android Google Sign-In (`client_type: 1`) + APK SHA-1 fingerprint must be registered in Google Cloud Console.
5. **LOW (Play Policy Review):** `AndroidManifest.xml` declares `READ_MEDIA_IMAGES` and `READ_MEDIA_VIDEO`. Keep documented for Play Store review; prefer zero-permission `PickVisualMedia` where applicable.
6. **LOW (Privacy Log Hygiene):** `MayaAntiTheftSmsReceiver.kt` logs the sender phone number on matched secret SMS (`Log.w`). Consider masking the number in future privacy hardening.
7. **Distinction — API Keys vs OAuth:** API keys (Gemini/YouTube Data API) are stored separately from OAuth tokens (YouTube Analytics/Upload). Enabling an API in Google Cloud Library alone does NOT make it operational until validated via live request.
