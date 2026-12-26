# DUPLICATE_COMPONENTS.md — Overlap & Consolidation Analysis

Rather than creating duplicate engines, this upgrade **consolidates and extends** existing classes:

| Overlap Pair | Current State | Resolution |
|---|---|---|
| `LocalDevRuntimeEngine` vs `MedeTerminalSessionManager` | Both handle local command dispatch and binary probing (`probeNativeExecutablePath` / `readQuickVersion`). | Preserve both for UI compatibility; standardize verified binary execution checks inside `MedePackageManager` (`verifyBinaryAndVersion`) and surface unified `LOCAL` / `REMOTE` / `UNAVAILABLE` tool status. |
| `RepositoryHubManager` vs `GitHubAutonomousEngine` | `RepositoryHubManager` holds evaluated catalog & upgrade plans; `GitHubAutonomousEngine` performs real GitHub REST search, deep inspection, zipball download, and security scanning. | Extend `RepositoryHubManager` to delegate real search/audit/staging directly to `GitHubAutonomousEngine` via a single `SafeSelfIntegrationEngine` — zero duplicate HTTP clients! |
| `YouTubeApiClient` vs `YouTubeGoogleServicesClient` | `YouTubeApiClient` handles uploads, thumbnails, and channel analytics; `YouTubeGoogleServicesClient` handles Analytics v2, Reporting API, Comments, Sheets, Drive. | Keep both cleanly separated by API surface; both share `SecurePreferencesRepository`. |
| `EmbeddedJsRuntimeEngine` vs `NodeMobileBridge` | `NodeMobileBridge` wraps `EmbeddedJsRuntimeEngine` with background thread, channels, `require('./file.js')`, and `package.json` inspection. | Single source of JS execution (Rhino + libnode probe) — no duplicate JS engine. |
| `MasterBrainSupervisor` (20 roles) vs requested 18 specialist teams | Existing enum already covers nearly every requested team. | Map existing 20 `SpecializedAgent` roles cleanly into the 18 teams via `AgentTeamDirectory` — **zero duplicate agent enums or classes**. |
