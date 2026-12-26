# EXISTING_FEATURES.md — Preserved Maya AI Capabilities

All existing working subsystems are **preserved intact** (zero destructive removals):

1. **AI Reasoning & Routing:** `ApiRouterManager`, `ApiHealthTracker`, `KeyRotator`, `GeminiRestClient`, `GeminiModelResolver`, `GeminiApiGuardrails`, `LowApiContextBuilder`, `MayaToolRouter`, `MoodEngine`, `PersonaPromptEngine`, `NaturalLanguageHumanizer`.
2. **Voice & Audio:** `GeminiLiveAudioClient`, `GeminiAoedeVoiceClient`, `MayaAudioEngine`, `OfflineWakeWordEngine`, `AndroidTtsFallbackPlayer`, `VoiceLockManager`.
3. **Permanent Memory & SD Archive:** `MayaMemoryDb` / `MayaMemoryRepository` (Room), `SdCardConversationMemoryEngine`, `SdCardMemoryDatabase` (SQLite FTS4), `ConversationArchiveCrypto`, `SafBackupManager`, `TaskHistoryAndReportsStore`.
4. **Security & Permissions:** `SecurePreferencesRepository` (fail-closed AES256-GCM EncryptedSharedPreferences), `UniversalPermissionCenter`, `AntiTheftShieldEngine`, `MayaAntiTheftSmsReceiver`, `MayaDeviceAdminReceiver`.
5. **Internal Dev Runtime (MEDE):** `InternalRuntimeBootstrapManager`, `LocalDevRuntimeEngine`, `MedeTerminalSessionManager`, `AnsiTerminalBuffer`, `TermuxBootstrapCatalog`, `MedePackageManager`, `NodeMobileBridge`, `EmbeddedJsRuntimeEngine`, `MayaAutonomousControlEngine` (21 tools), `AutonomousCodingOrchestrator`, `AutonomousBuildSystem`, `SelfDevelopmentEngine`.
6. **GitHub & Repo Hub:** `GitHubAutonomousEngine`, `GitHubSkillManager`, `RealGitEngine` (Eclipse JGit), `RepositoryHubManager`.
7. **Multi-Agent Orchestration:** `MasterBrainSupervisor` (20 `SpecializedAgent` roles), `PlanActObserveAgentLoop`, `AgentMessageBus`.
8. **YouTube Creator Department:** `YouTubeCreatorPipeline`, `YouTubeApiClient`, `YouTubeGoogleServicesClient`, `YouTubeCreatorTools`, `YouTubePolicyChecker`, `LocalMediaEngine`.
9. **Device Automation & Background Services:** `PhoneAutomationCoordinator`, `MayaAccessibilityService`, `MayaNotificationListener`, `MayaCallScreeningService`, `ComputerUseEngine`, `ThermalStorageGuardian`, `MayaBackgroundSyncWorker`, `PersistentAutonomousTaskStore`.
10. **UI & 3D Character:** Jetpack Compose screens (`MayaMainScreen`, `MayaHubScreen`, `DevTerminalTabContent`, `RepoHubTabContent`, `MasterBrainTabContent`, `YouTubeDepartmentTabContent`, `ApiManagerTabContent`, `PermissionCenterTabContent`, `SdMemoryTabContent`, `TaskReportsTabContent`, `SettingsModalScreen`, `MayaOnboardingGateScreen`), `VrmWebViewFactory` (offline Three.js + three-vrm).
