package com.example.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiProviderKind
import com.example.ai.ApiHealthTracker
import com.example.ai.ApiRouterManager
import com.example.ai.GeminiRestClient
import com.example.ai.NetworkUsageSnapshot
import com.example.audio.EnrolledVoiceProfile
import com.example.audio.VoiceLockManager
import com.example.data.DeviceResourceSnapshot
import com.example.data.MayaSettingsData
import com.example.data.MayaWorkspaceManager
import com.example.data.OfflineDataManager
import com.example.data.SafBackupManager
import com.example.data.SecurePreferencesRepository
import com.example.data.TaskHistoryAndReportsStore
import com.example.data.TaskHistoryRecord
import com.example.data.WorkspaceHealthSummary
import com.example.dev.AutoSetupCoordinator
import com.example.dev.AutoSetupReport
import com.example.dev.LocalDevRuntimeEngine
import com.example.dev.LocalRuntimeSnapshot
import com.example.dev.ManagedBackgroundTask
import com.example.dev.RecoveryCheckpoint
import com.example.dev.SelfDevAuditSnapshot
import com.example.dev.SelfDevelopmentEngine
import com.example.dev.TerminalEntry
import com.example.dev.WorkspaceFileItem
import com.example.db.ExpenseEntity
import com.example.db.ImportantVaultEntity
import com.example.db.IndexedDocumentEntity
import com.example.db.MayaMemoryRepository
import com.example.db.MemoryEntity
import com.example.db.NotificationHistoryEntity
import com.example.db.ScheduledRoutineEntity
import com.example.db.SkillExecutionLogEntity
import com.example.db.SkillLibraryEntity
import com.example.engines.AgentSkillsRegistry
import com.example.engines.CreatorDeliverableType
import com.example.engines.CreatorOutput
import com.example.engines.CreatorWorkspaceEngine
import com.example.engines.DeviceHealthSnapshot
import com.example.engines.DiagnosticsRecoveryManager
import com.example.engines.DocumentQaResult
import com.example.engines.InstalledAppEntry
import com.example.engines.KnowledgeDocumentEngine
import com.example.engines.OnDeviceMlKitEngine
import com.example.engines.PendingSensitiveAction
import com.example.brain.MasterBrainRun
import com.example.brain.MasterBrainSupervisor
import com.example.brain.SpecializedAgent
import com.example.engines.AffiliateResearchItem
import com.example.engines.BusinessCommandCenter
import com.example.engines.BusinessOpportunityItem
import com.example.engines.CreatorChannelProfile
import com.example.engines.CreatorProject
import com.example.engines.DigitalProductItem
import com.example.engines.FreelanceClientLead
import com.example.engines.MoneyLedgerSnapshot
import com.example.engines.PhoneAutomationCoordinator
import com.example.engines.SchedulerFocusEngine
import com.example.engines.StudyTeacherEngine
import com.example.engines.YouTubeCreatorPipeline
import com.example.integrations.ApiIntegrationManager
import com.example.integrations.ManagedIntegration
import com.example.integrations.YouTubeSetupWizardState
import com.example.repos.EvaluatedRepository
import com.example.repos.RepositoryHubManager
import com.example.repos.SelfUpgradePlan
import com.example.security.PermissionApprovalRequest
import com.example.security.UniversalPermissionCenter
import com.example.engines.ComputerUseEngine
import com.example.engines.ComputerUseState
import com.example.github.GitHubArtifactInfo
import com.example.github.GitHubAutonomousEngine
import com.example.github.GitHubSearchRepoItem
import com.example.github.GitHubSkillManager
import com.example.github.GitHubWorkflowInfo
import com.example.github.GitHubWorkflowRunInfo
import com.example.github.RepoDeepAnalysisReport
import com.example.youtube.department.GoogleServiceProbeResult
import com.example.youtube.department.PolicyAuditResult
import com.example.youtube.department.YouTubeAnalyticsReportRow
import com.example.youtube.department.YouTubeCalendarItem
import com.example.youtube.department.YouTubeCommentItem
import com.example.youtube.department.YouTubeGoogleServicesClient
import com.example.youtube.department.YouTubePolicyChecker
import com.example.memory.sdcard.ConversationRecord
import com.example.memory.sdcard.MemorySearchResult
import com.example.memory.sdcard.SdBackupMetadata
import com.example.memory.sdcard.SdCardConversationMemoryEngine
import com.example.memory.sdcard.SdCardStatus
import com.example.memory.sdcard.SdMemoryStats
import com.example.memory.sdcard.StoredMessageRecord
import com.example.model.MayaLiveSnapshot
import com.example.model.MayaPersona
import com.example.model.MayaRuntimeBus
import com.example.model.WhiteboardDrawCommand
import com.example.model.WhiteboardNote
import com.example.model.WhiteboardStroke
import com.example.service.MayaAssistantService
import com.example.service.MayaEdgeOverlayService
import com.example.ui.screens.StudyTeacherUiState
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MayaUiControlState(
    val showWhiteboard: Boolean = false,
    val showSettings: Boolean = false,
    val showPermissionOnboarding: Boolean = false,
    val showKeyboardInput: Boolean = false,
    val showPersonaQuickBar: Boolean = false,
    val typedMessage: String = "",
    val settingsFeedback: String? = null,
    val isTestingGeminiKey: Boolean = false,
    val geminiTestStatusText: String? = null,
    val geminiTestSucceeded: Boolean? = null,
    // Whiteboard drawing state
    val whiteboardStrokes: List<WhiteboardStroke> = emptyList(),
    val selectedInkArgb: Long = 0xFF00E5FFL,
    val strokeWidth: Float = 6f,
    val isEraserMode: Boolean = false,
    val whiteboardQuery: String = "",
    val voiceLockPinFeedback: String? = null,
    // Onboarding & Voice Guard state
    val enrolledVoiceSamplesCount: Int = 0,
    val enrolledVoiceProfiles: List<EnrolledVoiceProfile> = emptyList(),
    val isRecordingVoiceGuard5s: Boolean = false,
    val isKeyVerified: Boolean = false,
    val isVoiceVerified: Boolean = false,
    val isAutoListeningVoice: Boolean = false,
    // Unified Maya Hub state
    val showMayaHub: Boolean = false,
    val hubStatusBanner: String? = null,
    val isHubBusy: Boolean = false,
    val filteredMemories: List<MemoryEntity>? = null,
    val creatorOutput: CreatorOutput? = null,
    val docQaResult: DocumentQaResult? = null,
    val morningBriefing: String = "",
    val installedApps: List<InstalledAppEntry> = emptyList(),
    val healthSnapshot: DeviceHealthSnapshot? = null,
    val pendingSensitiveAction: PendingSensitiveAction? = null,
    val isBackupBusy: Boolean = false,
    val backupStatusMessage: String? = null,
    // Lightweight Cloud Refactor: single Google Cloud Console API Key + Colab/GitHub Worker Bridge
    val googleCloudApiKey: String = "",
    val youtubeChannelId: String = "",
    val googleCloudStatus: String? = null,
    val isFetchingGoogleStats: Boolean = false,
    val youtubeTopTopics: List<String> = emptyList(),
    val youtubeVideoStats: List<com.example.youtube.VideoPerformanceItem> = emptyList(),
    val remoteWorkerWebhookUrl: String = "",
    val remoteWorkerStatus: String? = null,
    val isPingingWorker: Boolean = false,
    // Automated Daily YouTube Content Pipeline state
    val isDailyPipelineRunning: Boolean = false,
    val dailyPipelineProgress: Int = 0,
    val dailyPipelineStage: String? = null,
    val dailyPipelineScheduleEnabled: Boolean = false,
    val channelGrowthInsights: com.example.youtube.ChannelGrowthInsights? = null
)

class MayaViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefsRepo = SecurePreferencesRepository(appContext)
    private val memoryRepo = MayaMemoryRepository(appContext)
    private val safBackupManager = SafBackupManager(appContext, memoryRepo, prefsRepo)
    val apiHealthTracker = ApiHealthTracker(appContext)
    val workspaceManager = MayaWorkspaceManager(appContext)
    val sdMemoryEngine = SdCardConversationMemoryEngine.getInstance(appContext)
    val offlineDataManager = OfflineDataManager(appContext, workspaceManager, apiHealthTracker)
    val apiRouterManager = ApiRouterManager(
        prefsRepo = prefsRepo,
        healthTracker = apiHealthTracker,
        isOfflineModeEnabled = { offlineDataManager.isOfflineMode.value }
    )
    private val knowledgeEngine = KnowledgeDocumentEngine(appContext, memoryRepo, apiRouterManager)
    private val creatorEngine = CreatorWorkspaceEngine(apiRouterManager)
    val creatorPipeline = YouTubeCreatorPipeline(appContext)
    val businessCenter = BusinessCommandCenter(appContext)
    val integrationManager = ApiIntegrationManager(appContext, prefsRepo)
    val taskHistoryStore = TaskHistoryAndReportsStore(appContext, workspaceManager)
    val gitHubSkillManager = GitHubSkillManager(prefsRepo, memoryRepo, workspaceManager)
    val gitHubAutonomousEngine = GitHubAutonomousEngine(prefsRepo, workspaceManager)
    val youTubeApiClient = com.example.youtube.YouTubeApiClient(prefsRepo)
    val youTubeGoogleServices = YouTubeGoogleServicesClient(prefsRepo)
    val remoteWorkerBridge = com.example.cloud.RemoteWorkerBridgeClient(prefsRepo)
    val dailyMetadataGenerator = com.example.youtube.DailyVideoMetadataGenerator(apiRouterManager)
    val galleryVideoDownloader = com.example.youtube.GalleryVideoDownloader(appContext)
    val readyToUploadStore = com.example.youtube.ReadyToUploadStore(appContext)
    val readyToUploadItems: StateFlow<List<com.example.youtube.ReadyToUploadItem>> = readyToUploadStore.items
    val realGitEngine = com.example.github.RealGitEngine(prefsRepo)
    val embeddedJsEngine = com.example.dev.EmbeddedJsRuntimeEngine()
    val nodeBridge = com.example.dev.NodeMobileBridge(appContext, embeddedJsEngine)
    val localDevRuntime = LocalDevRuntimeEngine(appContext, workspaceManager, realGitEngine, embeddedJsEngine)
    val medePackageManager = com.example.dev.MedePackageManager(appContext, workspaceManager)
    val executionRouter = com.example.dev.UnifiedExecutionRouter(
        packageManager = medePackageManager,
        nodeBridge = nodeBridge
    )
    val safeSelfIntegrationEngine = com.example.repos.SafeSelfIntegrationEngine(
        workspace = workspaceManager,
        githubEngine = gitHubAutonomousEngine
    )
    val medeTerminalManager = com.example.dev.MedeTerminalSessionManager(
        workspaceManager = workspaceManager,
        packageManager = medePackageManager,
        gitEngine = realGitEngine,
        jsEngine = embeddedJsEngine,
        nodeBridge = nodeBridge
    )
    val runtimeBootstrap = com.example.dev.InternalRuntimeBootstrapManager(
        context = appContext,
        packageManager = medePackageManager,
        gitEngine = realGitEngine,
        jsEngine = embeddedJsEngine
    )
    val autonomousBuildSystem = com.example.dev.AutonomousBuildSystem(
        context = appContext,
        packageManager = medePackageManager,
        githubEngine = gitHubAutonomousEngine,
        githubSkillManager = gitHubSkillManager
    )
    val controlEngine = com.example.dev.MayaAutonomousControlEngine(
        terminal = medeTerminalManager,
        packageManager = medePackageManager,
        githubEngine = gitHubAutonomousEngine,
        buildSystem = autonomousBuildSystem,
        nodeBridge = nodeBridge
    )
    val planActObserveLoop = com.example.brain.PlanActObserveAgentLoop(
        apiRouter = apiRouterManager,
        memoryRepo = memoryRepo,
        controlEngine = controlEngine,
        nodeBridge = nodeBridge
    )
    val codingOrchestrator = com.example.dev.AutonomousCodingOrchestrator(
        controlEngine = controlEngine,
        jsEngine = embeddedJsEngine,
        gitEngine = realGitEngine,
        apiRouter = apiRouterManager,
        taskHistory = taskHistoryStore
    )
    val localMediaEngine = com.example.youtube.department.LocalMediaEngine()
    val autoSetupCoordinator = AutoSetupCoordinator(appContext, prefsRepo, workspaceManager, localDevRuntime, memoryRepo, youTubeApiClient)
    val computerUseEngine = ComputerUseEngine(UniversalPermissionCenter)
    val selfDevEngine = SelfDevelopmentEngine(workspaceManager, memoryRepo)
    val repoHubManager = RepositoryHubManager(appContext, workspaceManager, taskHistoryStore)
    val phoneAutomation = PhoneAutomationCoordinator(appContext)
    val masterBrain = MasterBrainSupervisor(
        apiRouter = apiRouterManager,
        memoryRepo = memoryRepo,
        creatorEngine = creatorEngine,
        phoneAutomation = phoneAutomation,
        taskHistory = taskHistoryStore,
        controlEngine = controlEngine,
        githubEngine = gitHubAutonomousEngine,
        packageManager = medePackageManager,
        buildSystem = autonomousBuildSystem,
        youtubeGoogleServices = youTubeGoogleServices,
        sdMemoryEngine = sdMemoryEngine,
        gitEngine = realGitEngine,
        jsEngine = embeddedJsEngine,
        runtimeBootstrap = runtimeBootstrap,
        codingOrchestrator = codingOrchestrator,
        nodeBridge = nodeBridge,
        planActObserveLoop = planActObserveLoop
    )
    private val schedulerEngine = SchedulerFocusEngine(appContext)
    private val geminiRestClient = GeminiRestClient(
        prefsRepo = prefsRepo,
        onModelAutoResolved = { resolvedModel ->
            prefsRepo.setGeminiModelId(resolvedModel)
            MayaRuntimeBus.update { it.copy(activeLiveModel = "$resolvedModel • Aoede") }
        }
    )
    private val mlKitEngine = OnDeviceMlKitEngine()
    private val studyTeacherEngine = StudyTeacherEngine(appContext, geminiRestClient)

    val settings: StateFlow<MayaSettingsData> = prefsRepo.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = prefsRepo.readSync()
    )

    val liveSnapshot: StateFlow<MayaLiveSnapshot> = MayaRuntimeBus.snapshot
    val whiteboardNotes: StateFlow<List<WhiteboardNote>> = MayaRuntimeBus.whiteboardNotes
    val whiteboardCommands: StateFlow<List<WhiteboardDrawCommand>> = MayaRuntimeBus.whiteboardCommands
    val whiteboardVisibleRequest: StateFlow<Boolean?> = MayaRuntimeBus.whiteboardVisibleRequest

    val importantVault: StateFlow<List<ImportantVaultEntity>> = memoryRepo.importantVault.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val recentExpenses: StateFlow<List<ExpenseEntity>> = memoryRepo.recentExpenses.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val installedSkills: StateFlow<List<SkillLibraryEntity>> = memoryRepo.skillLibrary.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val recentMemories: StateFlow<List<MemoryEntity>> = memoryRepo.recentMemories.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val notificationHistory: StateFlow<List<NotificationHistoryEntity>> = memoryRepo.notificationHistory.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val indexedDocuments: StateFlow<List<IndexedDocumentEntity>> = memoryRepo.indexedDocuments.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val scheduledRoutines: StateFlow<List<ScheduledRoutineEntity>> = memoryRepo.scheduledRoutines.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val skillExecutionLogs: StateFlow<List<SkillExecutionLogEntity>> = memoryRepo.skillExecutionLogs.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val activeBrainRun: StateFlow<MasterBrainRun?> = masterBrain.activeRun
    val brainAgentStatuses: StateFlow<Map<SpecializedAgent, String>> = masterBrain.agentStatus
    val brainRunHistory: StateFlow<List<MasterBrainRun>> = masterBrain.runHistory
    val managedIntegrations: StateFlow<List<ManagedIntegration>> = integrationManager.integrations
    val youtubeWizardState: StateFlow<YouTubeSetupWizardState> = integrationManager.youtubeWizard
    val permissionRequests: StateFlow<List<PermissionApprovalRequest>> = UniversalPermissionCenter.requests
    val creatorChannels: StateFlow<List<CreatorChannelProfile>> = creatorPipeline.channels
    val creatorProjects: StateFlow<List<CreatorProject>> = creatorPipeline.projects
    val businessClients: StateFlow<List<FreelanceClientLead>> = businessCenter.clients
    val businessProducts: StateFlow<List<DigitalProductItem>> = businessCenter.products
    val businessOpportunities: StateFlow<List<BusinessOpportunityItem>> = businessCenter.opportunities
    val businessAffiliates: StateFlow<List<AffiliateResearchItem>> = businessCenter.affiliates
    private val _githubTestStatus = MutableStateFlow<String?>(null)
    val githubTestStatus: StateFlow<String?> = _githubTestStatus.asStateFlow()

    private val _isTestingGitHub = MutableStateFlow(false)
    val isTestingGitHub: StateFlow<Boolean> = _isTestingGitHub.asStateFlow()

    private val _githubRepos = MutableStateFlow<List<com.example.github.GitHubRepoSummary>>(emptyList())
    val githubRepos: StateFlow<List<com.example.github.GitHubRepoSummary>> = _githubRepos.asStateFlow()

    private val _isFetchingGitHubRepos = MutableStateFlow(false)
    val isFetchingGitHubRepos: StateFlow<Boolean> = _isFetchingGitHubRepos.asStateFlow()

    private val _youtubeTestStatus = MutableStateFlow<String?>(null)
    val youtubeTestStatus: StateFlow<String?> = _youtubeTestStatus.asStateFlow()

    private val _isTestingYouTube = MutableStateFlow(false)
    val isTestingYouTube: StateFlow<Boolean> = _isTestingYouTube.asStateFlow()

    private val _githubSkillImportLog = MutableStateFlow<String?>(null)
    val githubSkillImportLog: StateFlow<String?> = _githubSkillImportLog.asStateFlow()

    private val _isImportingGitHubSkill = MutableStateFlow(false)
    val isImportingGitHubSkill: StateFlow<Boolean> = _isImportingGitHubSkill.asStateFlow()
    val evaluatedRepos: StateFlow<List<EvaluatedRepository>> = repoHubManager.repositories
    val selfUpgradePlans: StateFlow<List<SelfUpgradePlan>> = repoHubManager.upgradePlans
    val taskHistoryRecords: StateFlow<List<TaskHistoryRecord>> = taskHistoryStore.records
    val latestDailyReport: StateFlow<String> = taskHistoryStore.latestDailyReport

    private val _workspaceHealth = MutableStateFlow<WorkspaceHealthSummary?>(null)
    val workspaceHealth: StateFlow<WorkspaceHealthSummary?> = _workspaceHealth.asStateFlow()

    private val _historyQueryReply = MutableStateFlow<String?>(null)
    val historyQueryReply: StateFlow<String?> = _historyQueryReply.asStateFlow()

    // Ecosystem rebuild StateFlows (Parts 2-12)
    val terminalHistory: StateFlow<List<TerminalEntry>> = localDevRuntime.history
    val terminalCwd: StateFlow<String> = localDevRuntime.cwdRelative
    val localRuntimeSnapshot: StateFlow<LocalRuntimeSnapshot?> = localDevRuntime.runtimeSnapshot
    val backgroundTasks: StateFlow<List<ManagedBackgroundTask>> = localDevRuntime.backgroundTasks
    val autoSetupReport: StateFlow<AutoSetupReport?> = autoSetupCoordinator.report
    val isAutoSetupRunning: StateFlow<Boolean> = autoSetupCoordinator.isRunning
    private val _workspaceFiles = MutableStateFlow<List<WorkspaceFileItem>>(emptyList())
    val workspaceFiles: StateFlow<List<WorkspaceFileItem>> = _workspaceFiles.asStateFlow()

    val networkUsageSnapshot: StateFlow<NetworkUsageSnapshot> = offlineDataManager.networkUsage
    val isOfflineMode: StateFlow<Boolean> = offlineDataManager.isOfflineMode
    val deviceResources: StateFlow<DeviceResourceSnapshot?> = offlineDataManager.deviceResources

    val computerUseState: StateFlow<ComputerUseState> = computerUseEngine.state
    val selfDevAudit: StateFlow<SelfDevAuditSnapshot?> = selfDevEngine.audit
    val recoveryCheckpoints: StateFlow<List<RecoveryCheckpoint>> = selfDevEngine.checkpoints
    val selfDevMessage: StateFlow<String> = selfDevEngine.lastActionMessage

    private val _ghSearchResults = MutableStateFlow<List<GitHubSearchRepoItem>>(emptyList())
    val ghSearchResults: StateFlow<List<GitHubSearchRepoItem>> = _ghSearchResults.asStateFlow()
    private val _ghDeepAnalysis = MutableStateFlow<RepoDeepAnalysisReport?>(null)
    val ghDeepAnalysis: StateFlow<RepoDeepAnalysisReport?> = _ghDeepAnalysis.asStateFlow()
    private val _ghWorkflows = MutableStateFlow<List<GitHubWorkflowInfo>>(emptyList())
    val ghWorkflows: StateFlow<List<GitHubWorkflowInfo>> = _ghWorkflows.asStateFlow()
    private val _ghWorkflowRuns = MutableStateFlow<List<GitHubWorkflowRunInfo>>(emptyList())
    val ghWorkflowRuns: StateFlow<List<GitHubWorkflowRunInfo>> = _ghWorkflowRuns.asStateFlow()
    private val _ghRunArtifacts = MutableStateFlow<List<GitHubArtifactInfo>>(emptyList())
    val ghRunArtifacts: StateFlow<List<GitHubArtifactInfo>> = _ghRunArtifacts.asStateFlow()

    private val _ytServiceProbes = MutableStateFlow<List<GoogleServiceProbeResult>>(emptyList())
    val ytServiceProbes: StateFlow<List<GoogleServiceProbeResult>> = _ytServiceProbes.asStateFlow()
    private val _ytAnalyticsRows = MutableStateFlow<List<YouTubeAnalyticsReportRow>>(emptyList())
    val ytAnalyticsRows: StateFlow<List<YouTubeAnalyticsReportRow>> = _ytAnalyticsRows.asStateFlow()
    private val _ytComments = MutableStateFlow<List<YouTubeCommentItem>>(emptyList())
    val ytComments: StateFlow<List<YouTubeCommentItem>> = _ytComments.asStateFlow()
    private val _ytPolicyAudit = MutableStateFlow<PolicyAuditResult?>(null)
    val ytPolicyAudit: StateFlow<PolicyAuditResult?> = _ytPolicyAudit.asStateFlow()
    private val _ytCalendarItems = MutableStateFlow<List<YouTubeCalendarItem>>(emptyList())
    val ytCalendarItems: StateFlow<List<YouTubeCalendarItem>> = _ytCalendarItems.asStateFlow()

    // SD Card Permanent Conversation Memory StateFlows
    val sdStatus: StateFlow<SdCardStatus> = sdMemoryEngine.sdStatus
    val sdStats: StateFlow<SdMemoryStats> = sdMemoryEngine.stats
    val sdConversations: StateFlow<List<ConversationRecord>> = sdMemoryEngine.conversations
    val sdSearchResult: StateFlow<MemorySearchResult?> = sdMemoryEngine.lastSearchResult
    val sdBackups: StateFlow<List<SdBackupMetadata>> = sdMemoryEngine.backups
    val sdAlertBanner: StateFlow<String?> = sdMemoryEngine.alertBanner
    private val _selectedSdConvId = MutableStateFlow<String?>(null)
    val selectedSdConvId: StateFlow<String?> = _selectedSdConvId.asStateFlow()
    private val _selectedSdConvMessages = MutableStateFlow<List<StoredMessageRecord>>(emptyList())
    val selectedSdConvMessages: StateFlow<List<StoredMessageRecord>> = _selectedSdConvMessages.asStateFlow()

    private val _uiState = MutableStateFlow(MayaUiControlState())
    val uiState: StateFlow<MayaUiControlState> = _uiState.asStateFlow()

    private val _studyTeacherState = MutableStateFlow(StudyTeacherUiState())
    val studyTeacherState: StateFlow<StudyTeacherUiState> = _studyTeacherState.asStateFlow()

    private val biometricEngine = VoiceLockManager(appContext)

    init {
        DiagnosticsRecoveryManager.installCrashLogger(appContext)
        viewModelScope.launch {
            val initial = prefsRepo.getCurrentSettings()
            MayaRuntimeBus.update { it.copy(persona = initial.activePersona) }
            // Seed built-in local SKILL specs if missing (never overwrites user toggles)
            AgentSkillsRegistry.builtInSkills.forEach { spec ->
                if (memoryRepo.getSkillById(spec.skillId) == null) {
                    memoryRepo.upsertSkill(AgentSkillsRegistry.toRoomEntity(spec))
                }
            }
            val samplesCount = biometricEngine.getEnrolledSamplesCount()
            val profiles = biometricEngine.getEnrolledProfiles()
            val fullyEnrolled = biometricEngine.isFullyEnrolled()
            val needsGate = !initial.onboardingCompleted
            _uiState.update {
                it.copy(
                    showPermissionOnboarding = needsGate,
                    enrolledVoiceSamplesCount = samplesCount,
                    enrolledVoiceProfiles = profiles,
                    isKeyVerified = apiRouterManager.hasAnyConfiguredProvider(),
                    isVoiceVerified = fullyEnrolled
                )
            }
            MayaRuntimeBus.update {
                it.copy(voiceGuardThresholdPct = (initial.voiceGuardSensitivity * 100f).roundToInt())
            }
            // Refresh SD Card permanent memory status & auto-sync any encrypted offline queue
            runCatching { sdMemoryEngine.refreshStatusAndAutoSync() }
        }

        // Observe voice-driven 15-Photo Study Teacher requests & hands-free Voice Q&A Revision answers
        viewModelScope.launch {
            MayaRuntimeBus.studyTeacherOpenRequest.collectLatest { openReq ->
                if (openReq == true) {
                    MayaRuntimeBus.consumeStudyTeacherOpenRequest()
                    _uiState.update {
                        it.copy(
                            showWhiteboard = true,
                            showSettings = false,
                            showPersonaQuickBar = false
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            MayaRuntimeBus.studyRevisionAnswerInput.collectLatest { spokenAnswer ->
                if (!spokenAnswer.isNullOrBlank()) {
                    MayaRuntimeBus.consumeVoiceRevisionAnswer()
                    submitStudyRevisionAnswer(spokenAnswer)
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        mlKitEngine.close()
    }

    fun bootAssistantFromUserLaunch() {
        prefsRepo.setManuallyKilled(false)
        MayaRuntimeBus.clearTotalShutdownFlag()
        runCatching { MayaAssistantService.start(appContext, forceManualBoot = true) }
        runCatching { MayaEdgeOverlayService.startIfEnabled(appContext) }
    }

    fun startAssistantServiceSafe() {
        if (prefsRepo.isManuallyKilledSync()) return
        runCatching { MayaAssistantService.start(appContext) }
        runCatching { MayaEdgeOverlayService.startIfEnabled(appContext) }
    }

    fun triggerTotalShutdownGamingMode() {
        _uiState.update {
            it.copy(
                showSettings = false,
                settingsFeedback = "Gaming Mode ON — Maya is shutting down completely to free RAM & GPU!"
            )
        }
        MayaRuntimeBus.requestTotalShutdownAndDestroyVrm()
        MayaAssistantService.dispatchAction(
            appContext,
            MayaAssistantService.ACTION_TOTAL_SHUTDOWN_GAMING
        )
    }

    fun toggleCreatorEditingMode(enable: Boolean) {
        MayaAssistantService.dispatchAction(
            appContext,
            MayaAssistantService.ACTION_CREATOR_EDITING_MODE,
            if (enable) "on" else "off"
        )
        _uiState.update {
            it.copy(
                settingsFeedback = if (enable) {
                    "Creator Editing Mode ON — DND, Busy Auto-Reply, Brightness 78% & CapCut!"
                } else {
                    "Creator Editing Mode OFF"
                }
            )
        }
    }

    fun toggleMicrophone() {
        MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_TOGGLE_MIC)
    }

    fun wakeMicrophone() {
        MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_WAKE_MIC)
    }

    fun stopMayaSpeaking() {
        MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_STOP_SPEAKING)
    }

    fun launchFloatingOverlay() {
        MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_SHOW_OVERLAY)
    }

    fun hideFloatingOverlay() {
        MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_HIDE_OVERLAY)
    }

    fun toggleKeyboardInput() {
        _uiState.update { it.copy(showKeyboardInput = !it.showKeyboardInput) }
    }

    fun updateTypedMessage(value: String) {
        _uiState.update { it.copy(typedMessage = value) }
    }

    fun sendTypedMessage() {
        val text = _uiState.value.typedMessage.trim()
        if (text.isEmpty()) return
        _uiState.update { it.copy(typedMessage = "", showKeyboardInput = false) }
        MayaAssistantService.dispatchAction(
            appContext,
            MayaAssistantService.ACTION_SEND_TEXT,
            text
        )
    }

    fun toggleWhiteboard() {
        _uiState.update {
            it.copy(
                showWhiteboard = !it.showWhiteboard,
                showSettings = false,
                showPersonaQuickBar = false
            )
        }
    }

    fun setWhiteboardVisibleFromVoice(visible: Boolean) {
        _uiState.update {
            it.copy(
                showWhiteboard = visible,
                showSettings = if (visible) false else it.showSettings
            )
        }
        MayaRuntimeBus.consumeWhiteboardVisibilityRequest()
    }

    fun closeWhiteboard() {
        _uiState.update { it.copy(showWhiteboard = false) }
    }

    fun toggleSettings() {
        val freshProfiles = biometricEngine.getEnrolledProfiles()
        _uiState.update {
            it.copy(
                showSettings = !it.showSettings,
                showWhiteboard = false,
                showPersonaQuickBar = false,
                enrolledVoiceProfiles = freshProfiles,
                enrolledVoiceSamplesCount = biometricEngine.getEnrolledSamplesCount(),
                googleCloudApiKey = prefsRepo.getGoogleCloudApiKey(),
                youtubeChannelId = prefsRepo.getYouTubeChannelId(),
                remoteWorkerWebhookUrl = remoteWorkerBridge.getWebhookUrl(),
                dailyPipelineScheduleEnabled = com.example.work.DailyYouTubePipelineWorker.isScheduled(appContext),
                settingsFeedback = null
            )
        }
    }

    fun closeSettings() {
        _uiState.update { it.copy(showSettings = false, settingsFeedback = null) }
    }

    fun openPermissionOnboarding() {
        _uiState.update { it.copy(showPermissionOnboarding = true, showSettings = false) }
    }

    fun completePermissionOnboarding() {
        viewModelScope.launch {
            prefsRepo.setOnboardingCompleted(true)
            _uiState.update { it.copy(showPermissionOnboarding = false) }
            startAssistantServiceSafe()
        }
    }

    // ==================== ENGINE VERIFICATION ====================

    fun testKeyAndAoedeVoice(
        apiKeyDraft: String = settings.value.geminiApiKey,
        modelIdDraft: String = settings.value.geminiModelId
    ) {
        val savedKey = prefsRepo.saveGeminiConfigSync(apiKeyDraft, modelIdDraft)
        if (savedKey.isEmpty()) {
            val err = "Missing API Key — paste your Google AI Studio key (AIza...) first"
            Toast.makeText(appContext, err, Toast.LENGTH_SHORT).show()
            _uiState.update {
                it.copy(
                    isTestingGeminiKey = false,
                    geminiTestSucceeded = false,
                    geminiTestStatusText = err,
                    settingsFeedback = err
                )
            }
            return
        }
        Toast.makeText(appContext, "Key Saved (${savedKey.take(6)}...) — Testing Google Aoede Voice…", Toast.LENGTH_SHORT).show()
        _uiState.update {
            it.copy(
                isTestingGeminiKey = true,
                geminiTestSucceeded = null,
                geminiTestStatusText = "Auto-resolving best Gemini Flash model & speaking live Google Aoede greeting…",
                settingsFeedback = "Testing Gemini API Key + Google Aoede Voice…"
            )
        }
        MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_TEST_KEY_AND_AOEDE)

        viewModelScope.launch {
            val res = geminiRestClient.testApiKey(savedKey, SecurePreferencesRepository.normalizeModelId(modelIdDraft))
            if (res.isSuccess) {
                prefsRepo.setGeminiModelId(res.activeModel)
            }
            _uiState.update {
                it.copy(
                    isTestingGeminiKey = false,
                    geminiTestSucceeded = res.isSuccess,
                    geminiTestStatusText = if (res.isSuccess) {
                        "200 OK • models/${res.activeModel} — Playing live Google Aoede greeting!"
                    } else {
                        res.message
                    },
                    settingsFeedback = res.message
                )
            }
        }
    }

    fun verifyNativeMic() {
        MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_VERIFY_STT)
    }

    fun verifyFfmpegStudio() {
        MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_VERIFY_FFMPEG)
    }

    fun startAutoVadEnrollment() {
        _uiState.update { it.copy(isAutoListeningVoice = true) }
        MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_AUTO_VAD_ENROLL_VOICE)
        viewModelScope.launch {
            delay(5500L)
            val count = biometricEngine.getEnrolledSamplesCount()
            _uiState.update {
                it.copy(
                    isAutoListeningVoice = false,
                    enrolledVoiceSamplesCount = count,
                    isVoiceVerified = biometricEngine.isFullyEnrolled()
                )
            }
        }
    }

    fun enrollVoiceSample() {
        startAutoVadEnrollment()
    }

    fun testVoiceMatch() {
        MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_TEST_VOICE_MATCH)
    }

    fun clearVoiceEnrollment() {
        biometricEngine.clearEnrollment()
        _uiState.update {
            it.copy(
                enrolledVoiceSamplesCount = 0,
                enrolledVoiceProfiles = emptyList(),
                isVoiceVerified = false
            )
        }
        MayaRuntimeBus.update {
            it.copy(
                voiceGuardStatusText = "5s continuous boliye — yahan live match dikhega.",
                voiceGuardMatchState = "IDLE",
                voiceGuardBestMatchPct = 0,
                voiceGuardStrikeCount = 0
            )
        }
        Toast.makeText(appContext, "Cleared all enrolled voices.", Toast.LENGTH_SHORT).show()
    }

    fun addVoiceProfile5s(profileName: String) {
        if (_uiState.value.isRecordingVoiceGuard5s) return
        val cleanName = profileName.trim().ifBlank { "Boss" }
        _uiState.update {
            it.copy(
                isRecordingVoiceGuard5s = true,
                settingsFeedback = "Recording 5s voice sample for '$cleanName'… continuously boliye!"
            )
        }
        MayaAssistantService.dispatchAction(
            appContext,
            MayaAssistantService.ACTION_ENROLL_5S_VOICE_PROFILE,
            cleanName
        )
        viewModelScope.launch {
            delay(5900L)
            val profiles = biometricEngine.getEnrolledProfiles()
            _uiState.update {
                it.copy(
                    isRecordingVoiceGuard5s = false,
                    enrolledVoiceProfiles = profiles,
                    enrolledVoiceSamplesCount = biometricEngine.getEnrolledSamplesCount(),
                    isVoiceVerified = biometricEngine.hasAnyEnrolledVoice(),
                    settingsFeedback = "Voice Guard profiles updated (${profiles.size} voice(s) enrolled)."
                )
            }
        }
    }

    fun removeVoiceProfile(profileId: String) {
        val updated = biometricEngine.removeVoiceProfile(profileId)
        _uiState.update {
            it.copy(
                enrolledVoiceProfiles = updated,
                enrolledVoiceSamplesCount = biometricEngine.getEnrolledSamplesCount(),
                isVoiceVerified = biometricEngine.hasAnyEnrolledVoice(),
                settingsFeedback = "Voice profile removed."
            )
        }
    }

    fun runLive5sVoiceGuardTest() {
        if (_uiState.value.isRecordingVoiceGuard5s) return
        _uiState.update {
            it.copy(
                isRecordingVoiceGuard5s = true,
                settingsFeedback = "5s continuous boliye — live Voice Guard match check chal raha hai…"
            )
        }
        MayaAssistantService.dispatchAction(
            appContext,
            MayaAssistantService.ACTION_LIVE_5S_VOICE_TEST
        )
        viewModelScope.launch {
            delay(5900L)
            _uiState.update { it.copy(isRecordingVoiceGuard5s = false) }
        }
    }

    fun verifyApiKeyOnboarding(apiKey: String, modelId: String) {
        val saved = prefsRepo.saveGeminiConfigSync(apiKey, modelId)
        if (saved.isBlank()) {
            Toast.makeText(appContext, "Please enter a valid Gemini API Key", Toast.LENGTH_SHORT).show()
            return
        }
        viewModelScope.launch {
            val res = geminiRestClient.testApiKey(saved, modelId)
            if (res.isSuccess) {
                prefsRepo.setGeminiModelId(res.activeModel)
                _uiState.update { it.copy(isKeyVerified = true, settingsFeedback = "Key Verified ✓ • models/${res.activeModel}") }
                Toast.makeText(appContext, "Gemini Key & Aoede Voice Verified successfully!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(appContext, "Verification failed: ${res.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ==================== 15-PHOTO INTERACTIVE STUDY TEACHER + VOICE Q&A REVISION ====================

    fun addStudyPhotos(newUris: List<Uri>) {
        if (newUris.isEmpty()) return
        val current = _studyTeacherState.value.selectedPhotos
        val merged = (current + newUris).distinct()
        val capped = merged.take(StudyTeacherEngine.MAX_STUDY_PHOTOS)
        val hitCap = merged.size > StudyTeacherEngine.MAX_STUDY_PHOTOS || capped.size >= StudyTeacherEngine.MAX_STUDY_PHOTOS
        _studyTeacherState.update {
            it.copy(
                selectedPhotos = capped,
                statusMessage = if (hitCap) {
                    "15/15 Max photos selected! Tap 'Teach (${capped.size})' so Maya can explain every page & start Voice Q&A."
                } else {
                    "${capped.size}/15 study photos ready — tap 'Teach (${capped.size})' whenever ready!"
                }
            )
        }
        if (merged.size > StudyTeacherEngine.MAX_STUDY_PHOTOS) {
            Toast.makeText(appContext, "Limit reached: Max 15 study photos allowed per lesson!", Toast.LENGTH_SHORT).show()
        }
    }

    fun removeStudyPhoto(uri: Uri) {
        _studyTeacherState.update { st ->
            val updated = st.selectedPhotos.filterNot { it == uri }
            st.copy(
                selectedPhotos = updated,
                statusMessage = if (updated.isEmpty()) null else "${updated.size}/15 study photos selected"
            )
        }
    }

    fun clearStudyPhotos() {
        MayaRuntimeBus.setStudyRevisionActive(false)
        _studyTeacherState.update { StudyTeacherUiState() }
    }

    fun teachSelectedStudyPhotos() {
        val st = _studyTeacherState.value
        if (st.selectedPhotos.isEmpty() || st.isAnalyzingPhotos) return
        val questionHint = _uiState.value.whiteboardQuery.trim()
        if (questionHint.isNotEmpty()) {
            _uiState.update { it.copy(whiteboardQuery = "") }
        }

        viewModelScope.launch {
            _studyTeacherState.update {
                it.copy(
                    isAnalyzingPhotos = true,
                    statusMessage = "Maya is reading all ${st.selectedPhotos.size} page(s) & diagrams via Gemini Vision…"
                )
            }
            val cfg = prefsRepo.readSync()
            val lesson = studyTeacherEngine.teachFromStudyPhotos(
                photoUris = st.selectedPhotos,
                userQuestionHint = questionHint,
                apiKey = cfg.geminiApiKey,
                preferredModel = cfg.geminiModelId
            )

            if (!lesson.isSuccess) {
                val err = lesson.errorMessage ?: "Could not analyze study photos."
                _studyTeacherState.update {
                    it.copy(isAnalyzingPhotos = false, statusMessage = err)
                }
                Toast.makeText(appContext, err, Toast.LENGTH_LONG).show()
                return@launch
            }

            // Stream dynamic Whiteboard diagrams & page notes smoothly
            val timeLabel = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
            lesson.pageNotes.reversed().forEach { (title, body) ->
                MayaRuntimeBus.addWhiteboardNote(title, body, timeLabel)
            }
            viewModelScope.launch {
                for (cmd in lesson.whiteboardCommands) {
                    MayaRuntimeBus.emitWhiteboardCommand(cmd)
                    delay(320L)
                }
            }

            val hasQuiz = lesson.revisionQuestions.isNotEmpty()
            MayaRuntimeBus.setStudyRevisionActive(hasQuiz)
            _studyTeacherState.update {
                it.copy(
                    isAnalyzingPhotos = false,
                    activeTopicTitle = lesson.topicTitle,
                    statusMessage = "Lesson Ready: ${lesson.topicTitle} • ${lesson.revisionQuestions.size} Q&A Revision questions unlocked!",
                    isRevisionActive = hasQuiz,
                    revisionQuestions = lesson.revisionQuestions,
                    currentQuestionIndex = 0,
                    correctCount = 0,
                    lastEvaluationFeedback = null
                )
            }

            val firstQuestionPrompt = lesson.revisionQuestions.firstOrNull()?.let { q1 ->
                " Ab chhota sa revision check! Pehla sawaal: ${q1.question}"
            }.orEmpty()
            MayaAssistantService.dispatchAction(
                appContext,
                MayaAssistantService.ACTION_SPEAK_TEXT,
                lesson.spokenExplanation + firstQuestionPrompt
            )
        }
    }

    fun submitStudyRevisionAnswer(answer: String) {
        val st = _studyTeacherState.value
        val activeQ = st.currentQuestion ?: return
        if (!st.isRevisionActive || answer.isBlank()) return

        viewModelScope.launch {
            _studyTeacherState.update {
                it.copy(statusMessage = "Checking your answer for Q${activeQ.number}…")
            }
            val cfg = prefsRepo.readSync()
            val eval = studyTeacherEngine.evaluateRevisionAnswer(
                question = activeQ,
                userAnswer = answer,
                topicTitle = st.activeTopicTitle,
                apiKey = cfg.geminiApiKey,
                preferredModel = cfg.geminiModelId
            )

            val newCorrect = st.correctCount + if (eval.isCorrect) 1 else 0
            val nextIdx = st.currentQuestionIndex + 1
            val totalQs = st.revisionQuestions.size

            if (nextIdx < totalQs) {
                val nextQ = st.revisionQuestions[nextIdx]
                _studyTeacherState.update {
                    it.copy(
                        currentQuestionIndex = nextIdx,
                        correctCount = newCorrect,
                        lastEvaluationFeedback = eval.feedbackHinglish,
                        statusMessage = "Q${nextIdx + 1}/$totalQs ready — speak or type your answer!"
                    )
                }
                MayaAssistantService.dispatchAction(
                    appContext,
                    MayaAssistantService.ACTION_SPEAK_TEXT,
                    "${eval.feedbackHinglish} Agla sawaal number ${nextIdx + 1}: ${nextQ.question}"
                )
            } else {
                MayaRuntimeBus.setStudyRevisionActive(false)
                val finalSummary = "${eval.feedbackHinglish} Shabash Ansh! Revision complete — tumhara score $newCorrect out of $totalQs hai! Ab ye topic tumhe pakka yaad rahega!"
                _studyTeacherState.update {
                    it.copy(
                        isRevisionActive = false,
                        correctCount = newCorrect,
                        lastEvaluationFeedback = finalSummary,
                        statusMessage = "Revision Complete! Score: $newCorrect/$totalQs"
                    )
                }
                MayaAssistantService.dispatchAction(
                    appContext,
                    MayaAssistantService.ACTION_SPEAK_TEXT,
                    finalSummary
                )
            }
        }
    }

    fun skipStudyRevisionQuestion() {
        val st = _studyTeacherState.value
        if (!st.isRevisionActive) return
        val skippedQ = st.currentQuestion
        val nextIdx = st.currentQuestionIndex + 1
        if (nextIdx < st.revisionQuestions.size) {
            val nextQ = st.revisionQuestions[nextIdx]
            val msg = "Koi baat nahi Ansh! Iska concept tha: ${skippedQ?.expectedConcept.orEmpty()}. Agla sawaal: ${nextQ.question}"
            _studyTeacherState.update {
                it.copy(
                    currentQuestionIndex = nextIdx,
                    lastEvaluationFeedback = msg
                )
            }
            MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_SPEAK_TEXT, msg)
        } else {
            endStudyRevisionMode()
        }
    }

    fun endStudyRevisionMode() {
        val st = _studyTeacherState.value
        MayaRuntimeBus.setStudyRevisionActive(false)
        _studyTeacherState.update {
            it.copy(
                isRevisionActive = false,
                statusMessage = "Revision ended • Score: ${st.correctCount}/${st.revisionQuestions.size}"
            )
        }
    }

    // ==================== STAGE 4: VOICE LOCK FALLBACK PIN ====================

    fun verifyVoiceLockPinFallback(enteredPin: String) {
        val savedPin = prefsRepo.getAutoUnlockPin()
        val msg = when {
            savedPin.length < 4 -> "No fallback PIN saved yet — set a 4–8 digit Auto-Unlock PIN in Settings first."
            biometricEngine.verifyFallbackPin(enteredPin, savedPin) -> "Fallback PIN verified ✓ — Voice Lock bypass works safely."
            else -> "Incorrect PIN — try again."
        }
        _uiState.update { it.copy(voiceLockPinFeedback = msg, settingsFeedback = msg) }
    }

    // ==================== PERSONA & GEMINI CONFIG ====================

    fun togglePersonaQuickBar() {
        _uiState.update { it.copy(showPersonaQuickBar = !it.showPersonaQuickBar) }
    }

    fun selectLockedPersona(persona: MayaPersona) {
        viewModelScope.launch {
            prefsRepo.setLockedPersona(persona)
            MayaRuntimeBus.update {
                it.copy(
                    persona = persona,
                    liveSubtitle = when (persona) {
                        MayaPersona.DOST -> "DOST mode locked! Bol Ansh bhai, kya scene hai? 🔥"
                        MayaPersona.GF -> "GF mode locked jaan! Ab sirf main aur tum, bolo babu 💖"
                        MayaPersona.BIWI -> "BIWI mode locked Ansh! Bolo kya hukum hai mere liye? ✨"
                    }
                )
            }
            _uiState.update {
                it.copy(
                    showPersonaQuickBar = false,
                    settingsFeedback = "Persona locked to ${persona.displayName}"
                )
            }
            MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_RELOAD_CONFIG)
        }
    }

    fun saveGeminiApiKey(apiKey: String, modelId: String) {
        val savedKey = prefsRepo.saveGeminiConfigSync(apiKey, modelId)
        val toastText = if (savedKey.isNotEmpty()) {
            "Key Saved (${savedKey.take(6)}...)"
        } else {
            "Gemini API Key cleared (OfflineFallback active)"
        }
        Toast.makeText(appContext, toastText, Toast.LENGTH_SHORT).show()

        _uiState.update {
            it.copy(
                settingsFeedback = if (savedKey.isEmpty()) {
                    "Gemini Key cleared — offline dev workspace & local tools still active."
                } else {
                    "Key Saved (${savedKey.take(6)}...) — Discovering active Gemini models…"
                },
                geminiTestStatusText = null,
                geminiTestSucceeded = null
            )
        }
        MayaRuntimeBus.update { it.copy(lastConnectionError = null) }
        MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_RELOAD_CONFIG)

        if (savedKey.isNotEmpty()) {
            viewModelScope.launch {
                val resolved = geminiRestClient.discoverAndCacheModels(savedKey, forceRefresh = true)
                if (resolved.fromLiveDiscovery) {
                    prefsRepo.setGeminiModelId(resolved.chatModelId)
                    MayaRuntimeBus.update { it.copy(activeLiveModel = "${resolved.chatModelId} • Aoede") }
                    _uiState.update {
                        it.copy(
                            settingsFeedback = "Key Saved • Auto-resolved: ${resolved.chatModelName} (tap 'Test Key & Aoede Voice')"
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            settingsFeedback = "Key Saved (${savedKey.take(6)}...) — tap 'Test Key & Aoede Voice' to verify!"
                        )
                    }
                }
            }
        }
    }

    fun setDarkThemeEnabled(enabled: Boolean) {
        prefsRepo.setDarkThemeEnabled(enabled)
    }

    fun saveApiKeySlots(
        geminiSlots: List<String>,
        groqSlots: List<String>,
        openRouterSlots: List<String>,
        huggingFaceKey: String,
        optionalInternalToken: String?
    ) {
        prefsRepo.saveApiKeySlots(
            geminiSlots = geminiSlots,
            groqSlots = groqSlots,
            openRouterSlots = openRouterSlots,
            huggingFaceKey = huggingFaceKey,
            optionalInternalToken = optionalInternalToken
        )
        val gemCount = prefsRepo.getGeminiKeyPool().size
        val groqCount = prefsRepo.getGroqKeyPool().size
        val orCount = prefsRepo.getOpenRouterKeyPool().size
        val hfCount = prefsRepo.getHuggingFaceKeyPool().size
        val summary = "API Key Slots saved (encrypted) • Gemini $gemCount/5 • Groq $groqCount/2 • OpenRouter $orCount/2 • HF $hfCount/1"
        _uiState.update {
            it.copy(
                isKeyVerified = apiRouterManager.hasAnyConfiguredProvider(),
                settingsFeedback = summary
            )
        }
        MayaRuntimeBus.update { it.copy(lastConnectionError = null) }
        Toast.makeText(appContext, "API key slots saved securely.", Toast.LENGTH_SHORT).show()
        MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_RELOAD_CONFIG)
    }

    fun saveEmergencyContact(contact: String) {
        viewModelScope.launch {
            prefsRepo.setEmergencyContact(contact)
            _uiState.update {
                it.copy(settingsFeedback = "Code Red emergency contact saved: ${contact.ifBlank { "Mummy" }}")
            }
        }
    }

    fun setAutoOverlayOnBackground(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAutoOverlayOnBackground(enabled)
        }
    }

    fun setStrictVoiceLockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setStrictVoiceLockEnabled(enabled)
            _uiState.update {
                it.copy(
                    settingsFeedback = if (enabled) {
                        "Voice Guard ON — Boss voice protection active!"
                    } else {
                        "Voice Guard OFF — open live mic listening active"
                    }
                )
            }
        }
    }

    fun setAwayGuardModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAwayGuardModeEnabled(enabled)
            _uiState.update {
                it.copy(
                    settingsFeedback = if (enabled) {
                        "Away / Guard Mode ON — Strike 1 warning, Strike 2 auto-locks phone!"
                    } else {
                        "Away / Guard Mode OFF"
                    }
                )
            }
        }
    }

    fun setVoiceGuardSensitivity(value: Float) {
        val clamped = value.coerceIn(0.15f, 0.95f)
        prefsRepo.setVoiceGuardSensitivity(clamped)
        MayaRuntimeBus.update {
            it.copy(voiceGuardThresholdPct = (clamped * 100f).roundToInt())
        }
    }

    fun setPermanentRainbowEdgeGlow(enabled: Boolean) {
        prefsRepo.setPermanentRainbowEdgeGlow(enabled)
        if (enabled) {
            MayaEdgeOverlayService.startIfEnabled(appContext)
        } else {
            MayaEdgeOverlayService.stop(appContext)
        }
        _uiState.update {
            it.copy(
                settingsFeedback = if (enabled) {
                    "Permanent Rainbow Edge Glow ON — visible across all apps & lock screen"
                } else {
                    "Permanent Rainbow Edge Glow OFF"
                }
            )
        }
    }

    fun setOfflineWakeWordEnabled(enabled: Boolean) {
        prefsRepo.setOfflineWakeWordEnabled(enabled)
        _uiState.update {
            it.copy(
                settingsFeedback = if (enabled) {
                    "Offline 'Maya' Wake Word ON (0 API quota on lock screen & background)"
                } else {
                    "Offline 'Maya' Wake Word OFF"
                }
            )
        }
    }

    fun setBusyModeEnabled(enabled: Boolean) {
        prefsRepo.setBusyModeEnabled(enabled)
        MayaRuntimeBus.update { it.copy(isAwayModeActive = enabled) }
        _uiState.update {
            it.copy(
                settingsFeedback = if (enabled) {
                    "Busy Mode ON — Maya will silently auto-reply on WhatsApp, Instagram & Gmail"
                } else {
                    "Busy Mode OFF — Maya will read your summary & ask before replying"
                }
            )
        }
    }

    fun saveAutoUnlockPin(pin: String) {
        val ok = prefsRepo.saveAutoUnlockPin(pin)
        val msg = if (ok) {
            "Auto-Unlock PIN encrypted & saved via EncryptedSharedPreferences ✓"
        } else {
            "Enter at least 4 digits for Auto-Unlock PIN"
        }
        _uiState.update { it.copy(settingsFeedback = msg) }
        Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
    }

    fun clearAutoUnlockPin() {
        prefsRepo.clearAutoUnlockPin()
        val msg = "Auto-Unlock PIN removed from encrypted storage."
        _uiState.update { it.copy(settingsFeedback = msg) }
        Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
    }

    fun saveAntiTheftSecretCode(code: String) {
        val ok = prefsRepo.saveAntiTheftSecretCode(code)
        val msg = if (ok) {
            "Anti-Theft Secret SMS Code encrypted & armed ✓"
        } else {
            "Enter a secret recovery code of at least 4 characters"
        }
        _uiState.update { it.copy(settingsFeedback = msg) }
        Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
    }

    fun clearAntiTheftSecretCode() {
        prefsRepo.clearAntiTheftSecretCode()
        val msg = "Anti-Theft Secret SMS Code cleared."
        _uiState.update { it.copy(settingsFeedback = msg) }
        Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
    }

    fun exportMonthlyExpensesXlsx() {
        MayaAssistantService.dispatchAction(appContext, MayaAssistantService.ACTION_EXPORT_EXPENSES_XLSX)
        _uiState.update { it.copy(settingsFeedback = "Exporting monthly expenses to Downloads/MayaAI/ (.xlsx)…") }
    }

    // Maya Hub manages built-in skills, memory, creator workspace, docs, scheduling & diagnostics.

    // ==================== WHITEBOARD ACTIONS ====================

    fun addWhiteboardStroke(stroke: WhiteboardStroke) {
        if (stroke.points.size < 2) return
        _uiState.update { it.copy(whiteboardStrokes = it.whiteboardStrokes + stroke) }
    }

    fun selectWhiteboardInk(argb: Long) {
        _uiState.update { it.copy(selectedInkArgb = argb, isEraserMode = false) }
    }

    fun toggleWhiteboardEraser() {
        _uiState.update { it.copy(isEraserMode = !it.isEraserMode) }
    }

    fun cycleStrokeWidth() {
        _uiState.update { current ->
            val next = when {
                current.strokeWidth < 5f -> 6f
                current.strokeWidth < 10f -> 12f
                else -> 3.5f
            }
            current.copy(strokeWidth = next)
        }
    }

    fun undoWhiteboardStroke() {
        _uiState.update { current ->
            if (current.whiteboardStrokes.isEmpty()) current
            else current.copy(whiteboardStrokes = current.whiteboardStrokes.dropLast(1))
        }
    }

    fun clearWhiteboard() {
        _uiState.update { it.copy(whiteboardStrokes = emptyList()) }
        MayaRuntimeBus.clearWhiteboardNotes()
    }

    fun updateWhiteboardQuery(q: String) {
        _uiState.update { it.copy(whiteboardQuery = q) }
    }

    fun askMayaOnWhiteboard() {
        val query = _uiState.value.whiteboardQuery.trim()
        if (query.isEmpty()) return
        _uiState.update { it.copy(whiteboardQuery = "") }

        // If 15-Photo Study Teacher Q&A Revision mode is active, treat input as Ansh's quiz answer!
        if (_studyTeacherState.value.isRevisionActive) {
            submitStudyRevisionAnswer(query)
            return
        }

        MayaAssistantService.dispatchAction(
            appContext,
            MayaAssistantService.ACTION_SEND_WHITEBOARD_QUERY,
            query
        )
    }

    // ==================== UNIFIED MAYA HUB WORKSPACE ACTIONS ====================

    fun openMayaHub() {
        _uiState.update {
            it.copy(
                showMayaHub = true,
                showSettings = false,
                showWhiteboard = false,
                showPersonaQuickBar = false,
                hubStatusBanner = null
            )
        }
        refreshHealthDiagnostics()
        refreshMorningBriefing()
        viewModelScope.launch(Dispatchers.IO) {
            val apps = phoneAutomation.listInstalledApps()
            _uiState.update { it.copy(installedApps = apps) }
        }
    }

    fun closeMayaHub() {
        _uiState.update { it.copy(showMayaHub = false) }
    }

    fun toggleBuiltInSkill(skillId: String, enabled: Boolean) {
        viewModelScope.launch {
            val nextStatus = if (enabled) "INSTALLED" else "DISABLED"
            val msg = if (enabled) "Enabled" else "Paused"
            val existing = memoryRepo.getSkillById(skillId)
            if (existing != null) {
                memoryRepo.updateSkillStatusAndTest(skillId, nextStatus, msg)
                memoryRepo.logSkillEvent(skillId, existing.name, nextStatus, msg)
            } else {
                AgentSkillsRegistry.builtInSkills.find { it.skillId == skillId }?.let { spec ->
                    memoryRepo.upsertSkill(AgentSkillsRegistry.toRoomEntity(spec, enabled = enabled))
                    memoryRepo.logSkillEvent(skillId, spec.name, nextStatus, msg)
                }
            }
            _uiState.update {
                it.copy(hubStatusBanner = "Skill ${if (enabled) "enabled" else "paused"}.")
            }
        }
    }

    fun searchMemoriesSemantic(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(filteredMemories = null, hubStatusBanner = null) }
            return
        }
        viewModelScope.launch {
            val hits = memoryRepo.semanticSearchMemories(trimmed, limit = 20)
            _uiState.update {
                it.copy(
                    filteredMemories = hits,
                    hubStatusBanner = "Found ${hits.size} matching memory item(s)."
                )
            }
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch {
            memoryRepo.deleteMemory(id)
            _uiState.update { st ->
                st.copy(
                    filteredMemories = st.filteredMemories?.filterNot { it.id == id },
                    hubStatusBanner = "Memory entry deleted."
                )
            }
        }
    }

    fun generateCreatorAsset(topic: String, type: CreatorDeliverableType) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(isHubBusy = true, hubStatusBanner = "Generating ${type.label}…")
            }
            val extraSkills = runCatching {
                buildString {
                    append(memoryRepo.buildEnabledSkillsPromptBlock("youtube script seo hook title $topic"))
                    val ytStats = youTubeApiClient.getCachedAnalyticsSummary()
                    if (ytStats.isNotBlank()) {
                        append("\nReal YouTube Channel Context: ")
                        append(ytStats)
                    }
                }
            }.getOrDefault("")
            val output = creatorEngine.generate(
                topic = topic,
                deliverable = type,
                extraSkillsContext = extraSkills
            )
            _uiState.update {
                it.copy(
                    isHubBusy = false,
                    creatorOutput = output,
                    hubStatusBanner = "Generated ${type.label} (${output.sourceLabel})."
                )
            }
        }
    }

    fun clearNotificationHistory() {
        viewModelScope.launch {
            memoryRepo.clearNotificationHistory()
            _uiState.update { it.copy(hubStatusBanner = "Notification history cleared.") }
        }
    }

    fun refreshMorningBriefing() {
        viewModelScope.launch(Dispatchers.IO) {
            val routines = memoryRepo.getEnabledRoutinesSnapshot().map { "${it.timeLabel} — ${it.title}" }
            val snap = DiagnosticsRecoveryManager.collectSnapshot(appContext, apiRouterManager)
            val briefing = schedulerEngine.buildMorningBriefing(
                routineTitles = routines,
                freeStorageGb = snap.freeStorageGb
            )
            _uiState.update { it.copy(morningBriefing = briefing, healthSnapshot = snap) }
        }
    }

    fun addRoutine(title: String, timeLabel: String) {
        viewModelScope.launch {
            memoryRepo.addScheduledRoutine(title = title, timeLabel = timeLabel)
            _uiState.update { it.copy(hubStatusBanner = "Routine saved: $title at $timeLabel") }
            refreshMorningBriefing()
        }
    }

    fun toggleRoutine(id: Long, enabled: Boolean) {
        viewModelScope.launch {
            memoryRepo.setRoutineEnabled(id, enabled)
            refreshMorningBriefing()
        }
    }

    fun deleteRoutine(id: Long) {
        viewModelScope.launch {
            memoryRepo.deleteScheduledRoutine(id)
            _uiState.update { it.copy(hubStatusBanner = "Routine removed.") }
            refreshMorningBriefing()
        }
    }

    fun indexPdfFromUri(uri: Uri) {
        safBackupManager.persistReadPermission(uri)
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Indexing PDF document…") }
            val res = knowledgeEngine.indexPdfFromUri(uri)
            res.onSuccess { doc ->
                _uiState.update {
                    it.copy(
                        isHubBusy = false,
                        hubStatusBanner = "Indexed '${doc.title}' (${doc.contentText.length} chars)."
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isHubBusy = false,
                        hubStatusBanner = "PDF indexing failed: ${err.message ?: "Unreadable PDF"}"
                    )
                }
            }
        }
    }

    fun indexArticleUrl(url: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Fetching HTTPS article…") }
            val res = knowledgeEngine.indexPublicWebArticle(url)
            res.onSuccess { doc ->
                _uiState.update {
                    it.copy(
                        isHubBusy = false,
                        hubStatusBanner = "Indexed article '${doc.title}' (${doc.contentText.length} chars)."
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isHubBusy = false,
                        hubStatusBanner = "Article fetch blocked/failed: ${err.message ?: "Invalid URL"}"
                    )
                }
            }
        }
    }

    fun askDocuments(question: String) {
        val clean = question.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Searching indexed documents…") }
            val result = knowledgeEngine.answerQuestion(clean)
            _uiState.update {
                it.copy(
                    isHubBusy = false,
                    docQaResult = result,
                    hubStatusBanner = if (result.matchedDocTitles.isEmpty()) {
                        "No matching excerpts found in indexed docs."
                    } else {
                        "Matched ${result.matchedDocTitles.size} document(s)."
                    }
                )
            }
        }
    }

    fun deleteIndexedDocument(id: Long) {
        viewModelScope.launch {
            memoryRepo.deleteIndexedDocument(id)
            _uiState.update { it.copy(hubStatusBanner = "Document removed from index.") }
        }
    }

    fun launchInstalledApp(packageName: String) {
        val msg = phoneAutomation.launchAppByPackage(packageName)
        _uiState.update { it.copy(hubStatusBanner = msg) }
    }

    fun openSystemShortcut(action: String) {
        val msg = phoneAutomation.openSystemSettings(action)
        _uiState.update { it.copy(hubStatusBanner = msg) }
    }

    fun refreshHealthDiagnostics() {
        viewModelScope.launch(Dispatchers.IO) {
            val snap = DiagnosticsRecoveryManager.collectSnapshot(appContext, apiRouterManager)
            _uiState.update { it.copy(healthSnapshot = snap) }
        }
    }

    fun clearCrashLog() {
        DiagnosticsRecoveryManager.clearCrashLog(appContext)
        refreshHealthDiagnostics()
        _uiState.update { it.copy(hubStatusBanner = "Crash diagnostic log cleared.") }
    }

    fun requestSensitiveConfirmation(action: PendingSensitiveAction) {
        _uiState.update { it.copy(pendingSensitiveAction = action) }
    }

    fun confirmPendingAction() {
        val pending = _uiState.value.pendingSensitiveAction ?: return
        _uiState.update { it.copy(pendingSensitiveAction = null) }
        val result = runCatching { pending.onConfirm.invoke() }
            .getOrElse { "Action failed: ${it.message ?: "unknown error"}" }
        _uiState.update { it.copy(hubStatusBanner = result, settingsFeedback = result) }
    }

    fun cancelPendingAction() {
        _uiState.update { it.copy(pendingSensitiveAction = null, hubStatusBanner = "Action cancelled.") }
    }

    fun clearSkillExecutionLogs() {
        viewModelScope.launch {
            memoryRepo.clearSkillExecutionLogs()
        }
    }


    fun onSafBackupFolderPicked(treeUri: Uri) {
        safBackupManager.persistTreePermission(treeUri)
        _uiState.update {
            it.copy(backupStatusMessage = "Backup folder linked via Android SAF ✓ (no broad storage permission used)")
        }
    }

    fun onOfflineVrmFilePicked(docUri: Uri) {
        safBackupManager.persistReadPermission(docUri)
        _uiState.update {
            it.copy(backupStatusMessage = "Offline .vrm avatar reference saved safely via SAF ✓")
        }
    }

    fun exportBackupToSaf() {
        val folderUri = settings.value.backupFolderUri
        if (folderUri.isBlank()) {
            _uiState.update { it.copy(backupStatusMessage = "Pick an SD card or backup folder first.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBackupBusy = true, backupStatusMessage = "Exporting memories & skills JSON…") }
            val res = safBackupManager.exportBackupToTree(folderUri)
            res.onSuccess { summary ->
                val msg = "Exported ${summary.fileName} (${summary.memoriesCount} memories, ${summary.skillsCount} skills, ${summary.logsCount} logs). Secrets excluded."
                memoryRepo.logSkillEvent("backup", "SAF", "BACKUP_EXPORT", msg)
                _uiState.update { it.copy(isBackupBusy = false, backupStatusMessage = msg) }
            }.onFailure { err ->
                val msg = "Export failed: ${err.message ?: "Unknown SAF error"}"
                memoryRepo.logSkillEvent("backup", "SAF", "FAILED", msg, isError = true)
                _uiState.update { it.copy(isBackupBusy = false, backupStatusMessage = msg) }
            }
        }
    }

    fun restoreBackupFromSaf() {
        val folderUri = settings.value.backupFolderUri
        if (folderUri.isBlank()) {
            _uiState.update { it.copy(backupStatusMessage = "Pick your SD card / backup folder first.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBackupBusy = true, backupStatusMessage = "Restoring memories & skills JSON…") }
            val res = safBackupManager.restoreBackupFromTree(folderUri)
            res.onSuccess { summary ->
                val msg = "Restored ${summary.memoriesCount} memories, ${summary.skillsCount} skills, ${summary.logsCount} logs. Credentials remain excluded from backup."
                memoryRepo.logSkillEvent("backup", "SAF", "BACKUP_RESTORE", msg)
                _uiState.update { it.copy(isBackupBusy = false, backupStatusMessage = msg) }
            }.onFailure { err ->
                val msg = "Restore failed: ${err.message ?: "Invalid or missing backup JSON"}"
                memoryRepo.logSkillEvent("backup", "SAF", "FAILED", msg, isError = true)
                _uiState.update { it.copy(isBackupBusy = false, backupStatusMessage = msg) }
            }
        }
    }

    // ==================== MASTER BRAIN, API MANAGER, PERMISSIONS, CREATOR & BUSINESS ====================

    fun runMasterBrainGoal(goal: String) {
        if (goal.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Master Brain delegating goal across agents…") }
            val result = masterBrain.executeGoal(goal)
            _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = result.completedReport) }
        }
    }

    fun stopAllAutonomousTasks() {
        masterBrain.cancelActiveRun()
        _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Stopped all running tasks & cancelled pending approvals.") }
    }

    fun approvePermissionRequest(id: String) {
        val msg = UniversalPermissionCenter.approve(id)
        _uiState.update { it.copy(hubStatusBanner = msg) }
    }

    fun denyPermissionRequest(id: String) {
        val msg = UniversalPermissionCenter.deny(id)
        _uiState.update { it.copy(hubStatusBanner = msg) }
    }

    fun clearResolvedPermissions() {
        UniversalPermissionCenter.clearResolvedHistory()
    }

    fun testManagedIntegration(id: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Testing live integration health…") }
            val updated = integrationManager.testIntegration(id)
            val note = "${updated.name}: ${updated.status.label}" +
                if (updated.lastError.isNotBlank()) " (${updated.lastError})" else ""
            _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = note) }
        }
    }

    fun toggleManagedIntegration(id: String, enabled: Boolean) {
        integrationManager.setIntegrationEnabled(id, enabled)
    }

    fun disconnectManagedIntegration(id: String) {
        integrationManager.disconnectIntegration(id)
        _uiState.update { it.copy(hubStatusBanner = "Integration disconnected cleanly.") }
    }

    fun removeOptionalIntegration(id: String) {
        integrationManager.removeOptionalIntegration(id)
    }

    fun restoreOptionalIntegrations() {
        integrationManager.restoreRemovedIntegrations()
        _uiState.update { it.copy(hubStatusBanner = "Optional integrations restored.") }
    }

    fun openOfficialGoogleUrl(url: String) {
        val opened = integrationManager.openOfficialGooglePage(url)
        if (!opened) _uiState.update { it.copy(hubStatusBanner = "Could not open official Google Console URL.") }
    }

    fun saveYouTubeCredentials(clientId: String, accessToken: String, apiKey: String) {
        integrationManager.saveYouTubeCredentials(clientId, accessToken, apiKey)
        youTubeApiClient.saveCredentials(apiKey, clientId, accessToken)
        _uiState.update { it.copy(hubStatusBanner = "YouTube credentials saved encrypted locally.") }
    }

    fun saveYouTubeApiSettings(apiKey: String, clientId: String, accessToken: String) {
        youTubeApiClient.saveCredentials(apiKey, clientId, accessToken)
        integrationManager.saveYouTubeCredentials(clientId, accessToken, apiKey)
        _youtubeTestStatus.value = null
        val msg = "YouTube API credentials encrypted & saved locally."
        _uiState.update { it.copy(settingsFeedback = msg) }
        Toast.makeText(appContext, "YouTube API saved securely.", Toast.LENGTH_SHORT).show()
    }

    fun testYouTubeAndLearnAnalytics(apiKeyDraft: String, accessTokenDraft: String) {
        if (_isTestingYouTube.value) return
        viewModelScope.launch {
            _isTestingYouTube.value = true
            _youtubeTestStatus.value = "YouTube API se channel stats check ho rahe hain…"
            val res = youTubeApiClient.fetchChannelAnalytics(
                overrideAccessToken = accessTokenDraft.ifBlank { null },
                overrideApiKey = apiKeyDraft.ifBlank { null }
            )
            _isTestingYouTube.value = false
            _youtubeTestStatus.value = res.summaryMessage
            _uiState.update { it.copy(settingsFeedback = res.summaryMessage) }
        }
    }

    fun onYouTubeOAuthTokenReceived(accessToken: String) {
        val clean = accessToken.trim()
        if (clean.isEmpty()) {
            onYouTubeOAuthError("Google ne empty token return kiya — dubara try karein.")
            return
        }
        val existingKey = youTubeApiClient.getSavedDataApiKey()
        val existingClientId = youTubeApiClient.getSavedOAuthClientId()
        youTubeApiClient.saveCredentials(existingKey, existingClientId, clean)
        integrationManager.saveYouTubeCredentials(existingClientId, clean, existingKey)
        _youtubeTestStatus.value = "Google OAuth token save ho gaya ✓ Ab channel stats fetch kar rahi hoon…"
        viewModelScope.launch {
            _isTestingYouTube.value = true
            val res = youTubeApiClient.fetchChannelAnalytics(overrideAccessToken = clean)
            _isTestingYouTube.value = false
            _youtubeTestStatus.value = res.summaryMessage
            _uiState.update { it.copy(settingsFeedback = res.summaryMessage) }
        }
    }

    fun onYouTubeOAuthError(message: String) {
        _isTestingYouTube.value = false
        _youtubeTestStatus.value = message
        _uiState.update { it.copy(settingsFeedback = message) }
    }

    fun refreshCloudBridgePrefs() {
        _uiState.update {
            it.copy(
                googleCloudApiKey = prefsRepo.getGoogleCloudApiKey(),
                youtubeChannelId = prefsRepo.getYouTubeChannelId(),
                remoteWorkerWebhookUrl = remoteWorkerBridge.getWebhookUrl()
            )
        }
    }

    fun saveGoogleCloudSingleKey(rawKey: String, channelId: String) {
        val result = prefsRepo.saveGoogleCloudApiKey(rawKey)
        prefsRepo.saveYouTubeChannelId(channelId)
        result.onSuccess { savedKey ->
            val msg = if (savedKey.isBlank()) {
                "Google Cloud API Key cleared."
            } else {
                "Google Cloud Console API Key encrypted & saved ✓"
            }
            _uiState.update {
                it.copy(
                    googleCloudApiKey = savedKey,
                    youtubeChannelId = channelId.trim(),
                    googleCloudStatus = msg,
                    settingsFeedback = msg
                )
            }
            Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            val msg = err.message ?: "Invalid Google Cloud API Key."
            _uiState.update { it.copy(googleCloudStatus = msg, settingsFeedback = msg) }
            Toast.makeText(appContext, msg, Toast.LENGTH_LONG).show()
        }
    }

    fun fetchYouTubePerformanceWithSingleKey(apiKeyOverride: String, channelIdOverride: String) {
        if (_uiState.value.isFetchingGoogleStats) return
        val cleanChannel = channelIdOverride.trim()
        val cleanKey = apiKeyOverride.trim()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isFetchingGoogleStats = true,
                    googleCloudStatus = "YouTube Data API v3 se channel stats fetch ho rahe hain…"
                )
            }
            val res = youTubeApiClient.fetchChannelVideoPerformance(
                channelIdOrHandle = cleanChannel,
                overrideApiKey = cleanKey.ifBlank { null },
                maxVideos = 10
            )
            _uiState.update {
                it.copy(
                    isFetchingGoogleStats = false,
                    googleCloudStatus = res.summaryMessage,
                    youtubeTopTopics = res.topPerformingTopics,
                    youtubeVideoStats = res.videos,
                    settingsFeedback = res.summaryMessage
                )
            }
        }
    }

    fun saveRemoteWorkerWebhook(rawUrl: String) {
        val result = remoteWorkerBridge.saveWebhookUrl(rawUrl)
        result.onSuccess { savedUrl ->
            val msg = if (savedUrl.isBlank()) {
                "Remote worker webhook cleared."
            } else {
                "Colab / GitHub Worker Webhook URL encrypted & saved ✓"
            }
            _uiState.update {
                it.copy(
                    remoteWorkerWebhookUrl = savedUrl,
                    remoteWorkerStatus = msg,
                    settingsFeedback = msg
                )
            }
            Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            val msg = err.message ?: "Invalid webhook URL."
            _uiState.update { it.copy(remoteWorkerStatus = msg, settingsFeedback = msg) }
            Toast.makeText(appContext, msg, Toast.LENGTH_LONG).show()
        }
    }

    fun pingRemoteWorker(overrideUrl: String) {
        if (_uiState.value.isPingingWorker) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isPingingWorker = true,
                    remoteWorkerStatus = "Remote Colab / GitHub worker ping ho raha hai…"
                )
            }
            val res = remoteWorkerBridge.pingWorker(overrideUrl.trim().ifBlank { null })
            _uiState.update {
                it.copy(
                    isPingingWorker = false,
                    remoteWorkerStatus = res.message,
                    settingsFeedback = res.message
                )
            }
        }
    }

    fun dispatchRemoteVideoJob(
        task: com.example.cloud.RemoteWorkerTask,
        topic: String,
        format: String = "shorts",
        language: String = "hinglish"
    ) {
        if (_uiState.value.isPingingWorker) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isPingingWorker = true,
                    remoteWorkerStatus = "${task.label} remote worker ko dispatch ho raha hai…"
                )
            }
            val res = remoteWorkerBridge.dispatchTask(
                task = task,
                topic = topic,
                format = format,
                language = language,
                channelTopTopics = _uiState.value.youtubeTopTopics,
                privacyStatus = "private"
            )
            _uiState.update {
                it.copy(
                    isPingingWorker = false,
                    remoteWorkerStatus = res.message,
                    settingsFeedback = res.message
                )
            }
        }
    }

    /**
     * Automated Daily YouTube Content Pipeline (NO OAuth auto-upload!):
     * 1. Fetch channel stats, tags, views, likes & comments via single Google Cloud API key (`AIza...`).
     * 2. Run self-improvement analyzer -> feed verified insights into next daily script prompt.
     * 3. Generate unique, humanized, monetization-safe script + 3 titles + SEO description + tags/hashtags.
     * 4. Submit JSON render job (`auto_upload = false`) to Colab T4 / GitHub worker & poll live progress.
     * 5. Download finished MP4 directly into Gallery (`Movies/Maya/YYYY-MM-DD_video.mp4`) & save metadata
     *    in Ready to Upload library with one-tap Copy buttons.
     */
    fun runDailyYouTubePipeline(
        format: String = "shorts",
        workerEngine: String = "money_printer_turbo",
        language: String = "hinglish",
        customTopic: String = ""
    ) {
        if (_uiState.value.isDailyPipelineRunning) return
        viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        isDailyPipelineRunning = true,
                        dailyPipelineProgress = 8,
                        dailyPipelineStage = "1/5 Analyzing channel videos & audience comments…"
                    )
                }

                // Step 1: Fetch real YouTube Data API v3 stats + comments
                val channelId = prefsRepo.getYouTubeChannelId()
                val analytics = if (prefsRepo.getGoogleCloudApiKey().isNotBlank() && channelId.isNotBlank()) {
                    youTubeApiClient.fetchChannelVideoPerformance(channelId, maxVideos = 10)
                } else {
                    com.example.youtube.YouTubeChannelAnalytics(
                        success = false,
                        summaryMessage = "Using baseline insights (add AIza key + channel handle for live self-improvement)."
                    )
                }
                val commentsByVideo = mutableMapOf<String, List<String>>()
                analytics.videos.take(3).forEach { v ->
                    commentsByVideo[v.videoId] = youTubeApiClient.fetchVideoComments(v.videoId, maxResults = 8)
                }
                val insights = com.example.youtube.YouTubeAnalyticsSelfImprovementEngine.analyze(analytics, commentsByVideo)

                _uiState.update {
                    it.copy(
                        channelGrowthInsights = insights,
                        youtubeTopTopics = insights.topTopics,
                        youtubeVideoStats = if (analytics.videos.isNotEmpty()) analytics.videos else it.youtubeVideoStats,
                        dailyPipelineProgress = 25,
                        dailyPipelineStage = "2/5 Writing unique humanized script & SEO metadata…"
                    )
                }

                // Step 2: Generate unique, monetization-safe daily plan
                val plan = dailyMetadataGenerator.generateDailyPlan(
                    insights = insights,
                    recentTitlesToAvoid = readyToUploadStore.listRecentTitles(),
                    format = format,
                    language = language,
                    workerEngine = workerEngine,
                    requestedTopic = customTopic
                )

                val webhookConfigured = remoteWorkerBridge.getWebhookUrl().isNotBlank()
                if (!webhookConfigured) {
                    // Save plan-only item so metadata is immediately usable & copyable even before Colab URL is set
                    readyToUploadStore.upsert(
                        com.example.youtube.ReadyToUploadItem(
                            id = plan.id,
                            dateIso = plan.dateIso,
                            videoFileName = "${plan.dateIso}_video.mp4",
                            galleryUri = "",
                            relativePath = "Movies/Maya/${plan.dateIso}_video.mp4",
                            titleOptions = plan.titleOptions,
                            selectedTitle = plan.titleOptions.firstOrNull().orEmpty(),
                            description = plan.description,
                            tags = plan.tags,
                            hashtags = plan.hashtags,
                            humanizedScript = plan.humanizedScript,
                            engineUsed = workerEngine,
                            insightsSummary = insights.summaryLine,
                            monetizationNote = plan.monetizationSafetyNote,
                            status = "PLAN_ONLY"
                        )
                    )
                    _uiState.update {
                        it.copy(
                            isDailyPipelineRunning = false,
                            dailyPipelineProgress = 100,
                            dailyPipelineStage = "Plan & metadata saved to Ready to Upload ✓ (Add Colab/GitHub Webhook URL to render MP4)"
                        )
                    }
                    return@launch
                }

                // Step 3: Dispatch render payload to Colab T4 / GitHub worker (auto_upload = false)
                _uiState.update {
                    it.copy(
                        dailyPipelineProgress = 38,
                        dailyPipelineStage = "3/5 Dispatching render payload to remote GPU worker…"
                    )
                }
                val dispatch = remoteWorkerBridge.submitDailyRenderJob(plan)
                if (!dispatch.success) {
                    readyToUploadStore.upsert(
                        com.example.youtube.ReadyToUploadItem(
                            id = plan.id,
                            dateIso = plan.dateIso,
                            videoFileName = "${plan.dateIso}_video.mp4",
                            galleryUri = "",
                            relativePath = "Movies/Maya/${plan.dateIso}_video.mp4",
                            titleOptions = plan.titleOptions,
                            selectedTitle = plan.titleOptions.firstOrNull().orEmpty(),
                            description = plan.description,
                            tags = plan.tags,
                            hashtags = plan.hashtags,
                            humanizedScript = plan.humanizedScript,
                            engineUsed = workerEngine,
                            insightsSummary = insights.summaryLine,
                            monetizationNote = plan.monetizationSafetyNote,
                            status = "PLAN_ONLY"
                        )
                    )
                    _uiState.update {
                        it.copy(
                            isDailyPipelineRunning = false,
                            dailyPipelineProgress = 0,
                            dailyPipelineStage = "Plan saved, but worker dispatch failed: ${dispatch.message}"
                        )
                    }
                    return@launch
                }

                // Step 4: Poll background job status with live progress bar
                var downloadUrl = dispatch.artifactUrl
                if (downloadUrl.isBlank() && dispatch.jobId.isNotBlank()) {
                    val finalStatus = remoteWorkerBridge.pollUntilComplete(
                        jobId = dispatch.jobId,
                        pollIntervalMs = 3_000L,
                        maxPolls = 100
                    ) { status ->
                        val mappedPct = 40 + ((status.progressPercent * 45) / 100)
                        _uiState.update {
                            it.copy(
                                dailyPipelineProgress = mappedPct.coerceIn(40, 85),
                                dailyPipelineStage = "4/5 Rendering (${status.progressPercent}%): ${status.stageMessage}"
                            )
                        }
                    }
                    if (!finalStatus.isCompleted || finalStatus.downloadUrl.isBlank()) {
                        _uiState.update {
                            it.copy(
                                isDailyPipelineRunning = false,
                                dailyPipelineProgress = 0,
                                dailyPipelineStage = "Remote render did not finish: ${finalStatus.errorMessage.ifBlank { finalStatus.stageMessage }}"
                            )
                        }
                        return@launch
                    }
                    downloadUrl = finalStatus.downloadUrl
                }

                // Step 5: Download MP4 directly into Gallery (Movies/Maya/YYYY-MM-DD_video.mp4)
                _uiState.update {
                    it.copy(
                        dailyPipelineProgress = 88,
                        dailyPipelineStage = "5/5 Downloading MP4 to Movies/Maya/…"
                    )
                }
                val saved = galleryVideoDownloader.downloadAndSaveToGallery(
                    downloadUrl = downloadUrl,
                    dateIso = plan.dateIso
                ) { dlPct ->
                    _uiState.update {
                        it.copy(dailyPipelineProgress = (88 + (dlPct * 12) / 100).coerceIn(88, 100))
                    }
                }

                readyToUploadStore.upsert(
                    com.example.youtube.ReadyToUploadItem(
                        id = plan.id,
                        dateIso = plan.dateIso,
                        videoFileName = saved.displayName.ifBlank { "${plan.dateIso}_video.mp4" },
                        galleryUri = saved.savedUriString,
                        relativePath = saved.relativePath.ifBlank { "Movies/Maya/${plan.dateIso}_video.mp4" },
                        titleOptions = plan.titleOptions,
                        selectedTitle = plan.titleOptions.firstOrNull().orEmpty(),
                        description = plan.description,
                        tags = plan.tags,
                        hashtags = plan.hashtags,
                        humanizedScript = plan.humanizedScript,
                        engineUsed = workerEngine,
                        insightsSummary = insights.summaryLine,
                        monetizationNote = plan.monetizationSafetyNote,
                        status = if (saved.success) "READY_TO_UPLOAD" else "PLAN_ONLY"
                    )
                )

                _uiState.update {
                    it.copy(
                        isDailyPipelineRunning = false,
                        dailyPipelineProgress = 100,
                        dailyPipelineStage = if (saved.success) {
                            "Ready to Upload ✓ ${saved.relativePath}"
                        } else {
                            "Metadata saved, Gallery download failed: ${saved.message}"
                        }
                    )
                }
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(
                        isDailyPipelineRunning = false,
                        dailyPipelineProgress = 0,
                        dailyPipelineStage = "Pipeline error: ${err.message ?: err.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    fun toggleDailyYouTubeSchedule(enabled: Boolean, format: String, engine: String, language: String) {
        com.example.work.DailyYouTubePipelineWorker.setSchedule(
            context = appContext,
            enabled = enabled,
            format = format,
            workerEngine = engine,
            language = language
        )
        _uiState.update {
            it.copy(
                dailyPipelineScheduleEnabled = enabled,
                dailyPipelineStage = if (enabled) {
                    "Daily 24h auto-pipeline enabled (no auto-upload)."
                } else {
                    "Daily auto-pipeline paused."
                }
            )
        }
    }

    fun selectReadyUploadTitle(itemId: String, title: String) {
        readyToUploadStore.selectTitle(itemId, title)
    }

    fun deleteReadyUploadItem(itemId: String) {
        readyToUploadStore.delete(itemId)
    }

    fun addCreatorChannel(name: String, niche: String) {
        creatorPipeline.addChannel(name, niche)
        _uiState.update { it.copy(hubStatusBanner = "Channel profile added.") }
    }

    fun createCreatorProject(title: String, channelName: String, niche: String, hook: String, thumb: String) {
        creatorPipeline.createProject(title, channelName, niche, hook, thumb)
        _uiState.update { it.copy(hubStatusBanner = "Creator project added to pipeline.") }
    }

    fun advanceCreatorProject(projectId: String) {
        val msg = creatorPipeline.advanceProjectStage(projectId)
        _uiState.update { it.copy(hubStatusBanner = msg) }
    }

    fun toggleCreatorQualityCheck(projectId: String) {
        creatorPipeline.toggleQualityCheck(projectId)
    }

    fun deleteCreatorProject(projectId: String) {
        creatorPipeline.deleteProject(projectId)
    }

    fun updateMemoryEntry(id: Long, content: String, tags: String) {
        viewModelScope.launch {
            memoryRepo.updateMemory(id, content, tags)
            _uiState.update { it.copy(hubStatusBanner = "Memory updated & sanitized.") }
        }
    }

    fun preferredReplyLanguage(): String = prefsRepo.getPreferredReplyLanguage()
    fun setPreferredReplyLanguage(language: String) = prefsRepo.setPreferredReplyLanguage(language)
    fun isAdaptiveEmpathyEnabled(): Boolean = prefsRepo.isAdaptiveEmpathyEnabled()
    fun setAdaptiveEmpathyEnabled(enabled: Boolean) = prefsRepo.setAdaptiveEmpathyEnabled(enabled)

    fun addBusinessClient(name: String, niche: String, quote: Double, note: String) {
        businessCenter.addClientLead(name, niche, quote, note)
    }

    fun advanceBusinessClient(id: String) = businessCenter.advanceClientStatus(id)
    fun deleteBusinessClient(id: String) = businessCenter.deleteClient(id)

    fun addBusinessProduct(title: String, format: String, problem: String, price: Double) {
        businessCenter.addDigitalProduct(title, format, problem, price)
    }

    fun recordBusinessProductSale(id: String, amount: Double) = businessCenter.recordProductSale(id, amount)
    fun deleteBusinessProduct(id: String) = businessCenter.deleteProduct(id)

    fun addBusinessOpportunity(
        title: String,
        problem: String,
        model: String,
        cost: Double,
        estRev: Double,
        risk: String,
        validation: String
    ) {
        businessCenter.addOpportunity(title, problem, model, cost, estRev, risk, validation)
    }

    fun deleteBusinessOpportunity(id: String) = businessCenter.deleteOpportunity(id)

    fun addBusinessAffiliate(product: String, terms: String, commissionPct: Double, notes: String) {
        businessCenter.addAffiliate(product, terms, commissionPct, notes)
    }

    fun deleteBusinessAffiliate(id: String) = businessCenter.deleteAffiliate(id)

    fun buildCurrentMoneyLedger(expenses: List<ExpenseEntity>): MoneyLedgerSnapshot {
        val totalExpenses = expenses.sumOf { it.amount }
        return businessCenter.buildMoneyLedger(totalExpenses)
    }

    // ==================== WORKSPACE, GITHUB AUTOMATION, REPOSITORY HUB & DAILY REPORTS ====================

    fun initializeMayaWorkspace() {
        viewModelScope.launch(Dispatchers.IO) {
            val summary = workspaceManager.initializeWorkspace()
            _workspaceHealth.value = summary
            _uiState.update {
                it.copy(hubStatusBanner = "Workspace ready (${summary.createdFolderCount}/${summary.totalFolderCount} folders).")
            }
        }
    }

    fun saveGitHubConfig(pat: String, repoSlug: String, workflowFile: String) {
        val parsed = GitHubSkillManager.parseOwnerRepo(repoSlug)
        val owner = parsed?.first.orEmpty()
        val repo = parsed?.second.orEmpty()
        val cleanWorkflow = workflowFile.trim().ifBlank { "build-apk.yml" }
        prefsRepo.saveGitHubActionsConfig(
            rawToken = pat,
            owner = owner,
            repo = repo,
            workflowFile = cleanWorkflow
        )
        val repoNote = if (owner.isNotBlank() && repo.isNotBlank()) " • $owner/$repo" else ""
        val msg = "GitHub PAT encrypted & saved$repoNote ($cleanWorkflow)."
        _githubTestStatus.value = null
        _uiState.update { it.copy(settingsFeedback = msg) }
        Toast.makeText(appContext, "GitHub settings saved securely.", Toast.LENGTH_SHORT).show()
    }

    fun testGitHubConnection(patDraft: String) {
        if (_isTestingGitHub.value) return
        viewModelScope.launch {
            _isTestingGitHub.value = true
            _githubTestStatus.value = "GitHub API se connection check ho raha hai…"
            val res = gitHubSkillManager.testConnection(patDraft.ifBlank { null })
            _isTestingGitHub.value = false
            _githubTestStatus.value = res.message
            _uiState.update { it.copy(settingsFeedback = res.message) }
        }
    }

    fun fetchMyGitHubRepos(patDraft: String) {
        if (_isFetchingGitHubRepos.value) return
        viewModelScope.launch {
            _isFetchingGitHubRepos.value = true
            _githubTestStatus.value = "Tumhare GitHub repos dhoondh rahi hoon…"
            val res = gitHubSkillManager.listUserRepos(limit = 15, overrideToken = patDraft.ifBlank { null })
            _isFetchingGitHubRepos.value = false
            res.fold(
                onSuccess = { list ->
                    _githubRepos.value = list
                    val msg = if (list.isEmpty()) {
                        "GitHub connected ✓ par koi repo nahi mila."
                    } else {
                        "${list.size} repo(s) mil gaye ✓ Niche kisi pe tap karke select karo (ya khaali chhod do, Maya auto-detect kar legi)."
                    }
                    _githubTestStatus.value = msg
                    _uiState.update { it.copy(settingsFeedback = msg) }
                },
                onFailure = { err ->
                    val msg = err.message ?: "GitHub repos fetch fail hua."
                    _githubTestStatus.value = msg
                    _uiState.update { it.copy(settingsFeedback = msg) }
                }
            )
        }
    }

    fun selectDefaultGitHubRepo(fullName: String) {
        val parsed = GitHubSkillManager.parseOwnerRepo(fullName) ?: return
        val current = prefsRepo.readSync()
        prefsRepo.saveGitHubActionsConfig(
            rawToken = current.githubPat,
            owner = parsed.first,
            repo = parsed.second,
            workflowFile = current.githubWorkflowFile.ifBlank { "youtube-automation.yml" }
        )
        val msg = "Default repo set: ${parsed.first}/${parsed.second} ✓"
        _githubTestStatus.value = msg
        _uiState.update { it.copy(settingsFeedback = msg) }
    }

    fun importSkillFromGitHubRepo(repoUrl: String) {
        if (_isImportingGitHubSkill.value) return
        viewModelScope.launch {
            _isImportingGitHubSkill.value = true
            _githubSkillImportLog.value = "GitHub repo fetch & parse ho raha hai…"
            val res = gitHubSkillManager.importSkillFromRepo(repoUrl)
            _isImportingGitHubSkill.value = false
            _githubSkillImportLog.value = res.message
            _uiState.update { it.copy(hubStatusBanner = res.message) }
        }
    }

    fun deleteSkill(skillId: String) {
        viewModelScope.launch {
            val target = memoryRepo.getSkillById(skillId)
            memoryRepo.deleteSkill(skillId)
            val msg = "Skill '${target?.name ?: skillId}' delete kar di gayi."
            _githubSkillImportLog.value = msg
            _uiState.update { it.copy(hubStatusBanner = msg) }
        }
    }

    fun exportSkillsLibraryBackup() {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Skill backup JSON ban rahi hai…") }
            val result = gitHubSkillManager.exportSkillsBackupToDownloads(appContext)
            val msg = result.getOrElse { err ->
                "Skill backup fail hua: ${err.message ?: "storage error"}"
            }
            _githubSkillImportLog.value = msg
            _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = msg) }
        }
    }

    fun inspectGitHubRepo(url: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Inspecting GitHub repository metadata…") }
            val res = repoHubManager.inspectGitHubRepository(url)
            res.onSuccess { repo ->
                _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Evaluated ${repo.fullName} → ${repo.targetRuntime.label}") }
            }.onFailure { err ->
                _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Inspection failed: ${err.message}") }
            }
        }
    }

    fun requestRepoIntegration(repoId: String) {
        val msg = repoHubManager.requestRepositoryIntegration(repoId)
        _uiState.update { it.copy(hubStatusBanner = msg) }
    }

    fun toggleRepoDisabled(repoId: String) = repoHubManager.toggleRepoDisabled(repoId)
    fun removeRepo(repoId: String) = repoHubManager.removeRepo(repoId)

    fun createSelfUpgradePlan(feature: String) {
        val plan = repoHubManager.createSelfUpgradeWorkflowPlan(feature)
        _uiState.update { it.copy(hubStatusBanner = "Created branch plan ${plan.featureBranch} — approval queued in Perms.") }
    }

    fun refreshTodayReport() {
        taskHistoryStore.refreshTodayReport(saveToDisk = true)
        _uiState.update { it.copy(hubStatusBanner = "Today's report refreshed & saved to Maya/Brain/Daily_Reports/.") }
    }

    fun askHistoryQuery(query: String) {
        _historyQueryReply.value = taskHistoryStore.answerHistoryQuery(query, masterBrain.currentlyActiveAgentNames())
    }

    fun clearTaskHistory() {
        taskHistoryStore.clearHistory()
        _historyQueryReply.value = null
        _uiState.update { it.copy(hubStatusBanner = "Task history cleared.") }
    }

    // ==================== ECOSYSTEM REBUILD ACTIONS (PARTS 2–12) ====================

    fun executeLocalTerminalCommand(command: String) {
        viewModelScope.launch {
            localDevRuntime.executeCommand(command)
            _workspaceFiles.value = localDevRuntime.listWorkspaceFiles(localDevRuntime.cwdRelative.value)
        }
    }

    fun probeLocalRuntime() {
        viewModelScope.launch {
            localDevRuntime.probeRuntime()
            _workspaceFiles.value = localDevRuntime.listWorkspaceFiles(localDevRuntime.cwdRelative.value)
            _uiState.update { it.copy(hubStatusBanner = "Local runtime binaries & Termux status updated.") }
        }
    }

    fun refreshWorkspaceFiles() {
        _workspaceFiles.value = localDevRuntime.listWorkspaceFiles(localDevRuntime.cwdRelative.value)
    }

    fun scaffoldLocalProject(name: String, kind: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = localDevRuntime.createProjectScaffold(name, kind)
            _workspaceFiles.value = localDevRuntime.listWorkspaceFiles(localDevRuntime.cwdRelative.value)
            val msg = res.fold(
                onSuccess = { "Created $kind workspace project '${it.name}'." },
                onFailure = { "Project create failed: ${it.message}" }
            )
            _uiState.update { it.copy(hubStatusBanner = msg) }
        }
    }

    fun cancelLocalBackgroundTasks() {
        localDevRuntime.cancelAllTrackedJobs()
        _uiState.update { it.copy(hubStatusBanner = "All tracked background tasks cancelled.") }
    }

    fun runSequentialAutoSetup() {
        viewModelScope.launch {
            _uiState.update { it.copy(hubStatusBanner = "Running sequential ecosystem diagnostics…") }
            val report = autoSetupCoordinator.runFullSequentialDiagnostics()
            _workspaceFiles.value = localDevRuntime.listWorkspaceFiles(localDevRuntime.cwdRelative.value)
            _uiState.update {
                it.copy(hubStatusBanner = "Setup report: ${report.verifiedCount} OK • ${report.warningCount} Warn • ${report.actionRequiredCount} Action needed.")
            }
        }
    }

    val runtimeBootstrapSnapshot: StateFlow<com.example.dev.RuntimeBootstrapSnapshot> = runtimeBootstrap.snapshot

    fun installInternalRuntimeWithConsent() {
        viewModelScope.launch {
            _uiState.update { it.copy(hubStatusBanner = "Installing Maya internal runtime (JGit, Rhino JS, private workspace)…") }
            val snap = runtimeBootstrap.installInternalRuntime(userConsentGranted = true)
            _uiState.update { it.copy(hubStatusBanner = snap.statusMessage) }
        }
    }

    fun recoverInternalRuntime() {
        viewModelScope.launch {
            val snap = runtimeBootstrap.recoverOrRollback()
            _uiState.update { it.copy(hubStatusBanner = snap.statusMessage) }
        }
    }

    fun verifyInternalRuntime() {
        viewModelScope.launch {
            val checks = runtimeBootstrap.runVerificationSuite()
            _uiState.update {
                it.copy(hubStatusBanner = "Runtime check: ${checks.count { c -> c.passed }}/${checks.size} passed.")
            }
        }
    }

    fun setProviderModelOverride(provider: AiProviderKind, modelId: String) {
        apiHealthTracker.setModelOverride(provider, modelId)
        _uiState.update { it.copy(hubStatusBanner = "${provider.displayName} preferred model set to $modelId.") }
    }

    fun saveYouTubeClientSecret(secret: String) {
        val clean = secret.trim()
        if (clean.isBlank()) return
        prefsRepo.saveEncryptedCustomSecret(YouTubeGoogleServicesClient.SLOT_OAUTH_CLIENT_SECRET, clean)
        _uiState.update { it.copy(hubStatusBanner = "YouTube OAuth Client Secret encrypted & saved.") }
    }

    fun searchGitHubRepositories(query: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Searching GitHub repositories…") }
            gitHubAutonomousEngine.searchRepositories(query).fold(
                onSuccess = { list ->
                    _ghSearchResults.value = list
                    _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Found ${list.size} repositories for '$query'.") }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "GitHub search failed: ${err.message}") }
                }
            )
        }
    }

    fun deepAnalyzeGitHubRepo(repoInput: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Deep-analyzing $repoInput…") }
            gitHubAutonomousEngine.analyzeRepositoryDeep(repoInput).fold(
                onSuccess = { report ->
                    _ghDeepAnalysis.value = report
                    _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Deep audit saved for ${report.fullName}.") }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Deep audit failed: ${err.message}") }
                }
            )
        }
    }

    fun loadGitHubActionsInfo(repoInput: String) {
        val settingsData = prefsRepo.readSync()
        val resolved = repoInput.trim().ifBlank {
            if (settingsData.githubRepoOwner.isNotBlank() && settingsData.githubRepoName.isNotBlank()) {
                "${settingsData.githubRepoOwner}/${settingsData.githubRepoName}"
            } else ""
        }
        if (resolved.isBlank()) {
            _uiState.update { it.copy(hubStatusBanner = "Enter owner/repo or configure default GitHub repo in Settings.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Loading GitHub Actions for $resolved…") }
            val wf = gitHubAutonomousEngine.listWorkflows(resolved).getOrDefault(emptyList())
            val runs = gitHubAutonomousEngine.listWorkflowRuns(resolved).getOrDefault(emptyList())
            _ghWorkflows.value = wf
            _ghWorkflowRuns.value = runs
            _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Loaded ${wf.size} workflow(s) and ${runs.size} run(s) from $resolved.") }
        }
    }

    fun loadGitHubRunArtifacts(repoInput: String, runId: Long) {
        val s = prefsRepo.readSync()
        val resolved = repoInput.trim().ifBlank { "${s.githubRepoOwner}/${s.githubRepoName}" }
        viewModelScope.launch {
            gitHubAutonomousEngine.listRunArtifacts(resolved, runId).fold(
                onSuccess = { list ->
                    _ghRunArtifacts.value = list
                    _uiState.update { it.copy(hubStatusBanner = "Loaded ${list.size} artifact(s) for run #$runId.") }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(hubStatusBanner = "Artifacts failed: ${err.message}") }
                }
            )
        }
    }

    fun rerunGitHubFailedJobs(repoInput: String, runId: Long) {
        val s = prefsRepo.readSync()
        val resolved = repoInput.trim().ifBlank { "${s.githubRepoOwner}/${s.githubRepoName}" }
        viewModelScope.launch {
            val msg = gitHubAutonomousEngine.rerunFailedJobs(resolved, runId)
                .getOrElse { "Rerun failed: ${it.message}" }
            _uiState.update { it.copy(hubStatusBanner = msg) }
        }
    }

    fun probeYouTubeGoogleServices() {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Probing Google APIs…") }
            val reporting = youTubeGoogleServices.probeReportingApi()
            val drive = youTubeGoogleServices.probeGoogleDriveFiles()
            val analyticsRes = youTubeGoogleServices.fetchAnalyticsLast28Days()
            val analyticsProbe = GoogleServiceProbeResult(
                serviceName = "YouTube Analytics API v2",
                connected = analyticsRes.isSuccess,
                detail = analyticsRes.fold(
                    onSuccess = { "Connected ✓ (${it.size} days returned)" },
                    onFailure = { it.message ?: "OAuth scope missing" }
                )
            )
            analyticsRes.getOrNull()?.let { _ytAnalyticsRows.value = it }
            _ytServiceProbes.value = listOf(analyticsProbe, reporting, drive)
            _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Google services probe completed.") }
        }
    }

    fun fetchYouTubeAnalytics28d() {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Fetching real 28d YouTube analytics…") }
            youTubeGoogleServices.fetchAnalyticsLast28Days().fold(
                onSuccess = { rows ->
                    _ytAnalyticsRows.value = rows
                    _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Fetched ${rows.size} real analytics day rows.") }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Analytics error: ${err.message}") }
                }
            )
        }
    }

    fun fetchYouTubeComments(videoId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Fetching video comments…") }
            youTubeGoogleServices.fetchRecentVideoComments(videoId).fold(
                onSuccess = { list ->
                    _ytComments.value = list
                    _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Fetched ${list.size} comment(s).") }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Comments error: ${err.message}") }
                }
            )
        }
    }

    fun exportYouTubeSheetReport(title: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Creating Google Sheet report…") }
            val rows = buildList {
                add(listOf("Date", "Views", "WatchMinutes", "AvgViewSec", "SubsGained"))
                _ytAnalyticsRows.value.forEach { r ->
                    add(listOf(r.date, r.views.toString(), r.estimatedMinutesWatched.toString(), r.averageViewDurationSec.toString(), r.subscribersGained.toString()))
                }
            }
            val msg = youTubeGoogleServices.createGoogleSheetReport(title, rows)
                .getOrElse { "Sheets export error: ${it.message}" }
            _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = msg) }
        }
    }

    fun runYouTubePolicyCheck(title: String, description: String, script: String) {
        _ytPolicyAudit.value = YouTubePolicyChecker.auditDraft(title, description, script)
    }

    fun addYouTubeCalendarItem(title: String, dateIso: String) {
        _ytCalendarItems.update {
            (listOf(YouTubeCalendarItem(title = title, targetDateIso = dateIso)) + it).take(30)
        }
    }

    fun observeComputerUseScreen() {
        computerUseEngine.observeScreen()
    }

    fun runComputerUseAction(actionType: String, target: String, valueText: String) {
        viewModelScope.launch {
            computerUseEngine.runGuidedAction(actionType, target, valueText, userExplicitlyApproved = false)
        }
    }

    fun clearComputerUseLog() = computerUseEngine.clearLog()

    fun setOfflineMode(enabled: Boolean) {
        offlineDataManager.setOfflineMode(enabled)
        _uiState.update { it.copy(hubStatusBanner = if (enabled) "Offline Mode ON — cloud API calls paused." else "Online Mode ON — API routing enabled.") }
    }

    fun refreshDeviceResources() {
        viewModelScope.launch {
            offlineDataManager.refreshResourceSnapshot()
        }
    }

    fun resetDataUsageCounters() {
        offlineDataManager.resetDataUsageCounters()
        _uiState.update { it.copy(hubStatusBanner = "API data usage counters reset.") }
    }

    fun refreshSelfDevAudit() {
        viewModelScope.launch { selfDevEngine.refreshAudit() }
    }

    fun createSelfDevCheckpoint(label: String) {
        viewModelScope.launch {
            selfDevEngine.createRecoveryCheckpoint(label).fold(
                onSuccess = { cp -> _uiState.update { it.copy(hubStatusBanner = "Checkpoint saved: ${cp.label} (sha:${cp.manifestHash})") } },
                onFailure = { err -> _uiState.update { it.copy(hubStatusBanner = "Checkpoint failed: ${err.message}") } }
            )
        }
    }

    fun generateSelfDevModule(name: String, kind: String) {
        viewModelScope.launch {
            selfDevEngine.generateSandboxModule(name, kind).fold(
                onSuccess = { f -> _uiState.update { it.copy(hubStatusBanner = "Sandbox draft created: ${f.name}") } },
                onFailure = { err -> _uiState.update { it.copy(hubStatusBanner = "Scaffold failed: ${err.message}") } }
            )
        }
    }

    fun rollbackSelfDevCheckpoint(checkpointId: String) {
        viewModelScope.launch {
            val msg = selfDevEngine.rollbackToCheckpoint(checkpointId)
                .getOrElse { "Rollback failed: ${it.message}" }
            _uiState.update { it.copy(hubStatusBanner = msg) }
        }
    }

    // ==================== SD CARD PERMANENT CONVERSATION MEMORY ====================

    fun onSdMemoryFolderPicked(treeUri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Verifying SD card MayaMemory folder structure…") }
            sdMemoryEngine.authorizeAndSetupFolder(treeUri).fold(
                onSuccess = { status ->
                    _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = status.statusMessage) }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "SD folder setup failed: ${err.message}") }
                }
            )
        }
    }

    fun refreshSdMemoryStatus() {
        viewModelScope.launch {
            val status = sdMemoryEngine.refreshStatusAndAutoSync()
            _uiState.update { it.copy(hubStatusBanner = status.statusMessage) }
        }
    }

    fun syncSdMemoryQueue() {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Syncing encrypted offline queue to SD card…") }
            val count = sdMemoryEngine.syncPendingQueueToSdCard()
            _uiState.update {
                it.copy(
                    isHubBusy = false,
                    hubStatusBanner = if (count > 0) "Synced & verified $count queued record(s) on SD card ✓" else "No pending records synced (check SD card connection)."
                )
            }
        }
    }

    fun searchSdMemory(query: String, project: String?, startDate: String?, endDate: String?) {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Searching offline SD memory SQLite + FTS4…") }
            val res = sdMemoryEngine.searchOffline(
                query = query,
                projectFilter = project,
                startDateIso = startDate,
                endDateIso = endDate
            )
            _uiState.update {
                it.copy(
                    isHubBusy = false,
                    hubStatusBanner = "Found ${res.verifiedOriginalMessages.size} verified original(s), ${res.generatedSummaries.size} summary(ies)."
                )
            }
        }
    }

    fun selectSdConversation(conversationId: String) {
        if (_selectedSdConvId.value == conversationId) {
            _selectedSdConvId.value = null
            _selectedSdConvMessages.value = emptyList()
            return
        }
        _selectedSdConvId.value = conversationId
        viewModelScope.launch {
            _selectedSdConvMessages.value = sdMemoryEngine.getConversationHistory(conversationId)
        }
    }

    fun verifySdMemoryIntegrity() {
        viewModelScope.launch {
            val (ok, detail) = sdMemoryEngine.verifyIntegrityNow()
            _uiState.update {
                it.copy(hubStatusBanner = if (ok) "SQLite integrity OK ✓ ($detail)" else "Integrity issue: $detail")
            }
        }
    }

    fun compressSdMemoryArchives() {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Compressing older conversation archives (GZIP+AES)…") }
            sdMemoryEngine.compressOlderArchives(olderThanDays = 30).fold(
                onSuccess = { count ->
                    _uiState.update {
                        it.copy(
                            isHubBusy = false,
                            hubStatusBanner = if (count > 0) "Compressed $count older archive(s) onto SD card (originals kept in SQLite)." else "No conversations older than 30 days to compress."
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Compress failed: ${err.message}") }
                }
            )
        }
    }

    fun createSdMemoryBackup() {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Creating encrypted SD card backup…") }
            sdMemoryEngine.createManualBackup().fold(
                onSuccess = { meta ->
                    _uiState.update {
                        it.copy(
                            isHubBusy = false,
                            hubStatusBanner = "Backup saved: ${meta.fileName} (${meta.messageCount} msgs, sha:${meta.sha256Checksum.take(10)})"
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Backup failed: ${err.message}") }
                }
            )
        }
    }

    fun restoreSdMemoryBackup() {
        viewModelScope.launch {
            _uiState.update { it.copy(isHubBusy = true, hubStatusBanner = "Restoring & deduplicating latest SD backup…") }
            sdMemoryEngine.restoreLatestBackup().fold(
                onSuccess = { msg -> _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = msg) } },
                onFailure = { err -> _uiState.update { it.copy(isHubBusy = false, hubStatusBanner = "Restore failed: ${err.message}") } }
            )
        }
    }

    fun exportSdMemoryJson() {
        viewModelScope.launch {
            sdMemoryEngine.exportUnencryptedReportJson().fold(
                onSuccess = { file ->
                    _uiState.update { it.copy(hubStatusBanner = "Exported conversation JSON: ${file.name}") }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(hubStatusBanner = "Export failed: ${err.message}") }
                }
            )
        }
    }

    fun deleteSdConversation(conversationId: String) {
        viewModelScope.launch {
            sdMemoryEngine.deleteConversationByUser(conversationId)
            if (_selectedSdConvId.value == conversationId) {
                _selectedSdConvId.value = null
                _selectedSdConvMessages.value = emptyList()
            }
            _uiState.update { it.copy(hubStatusBanner = "Conversation deleted by user request.") }
        }
    }
}
