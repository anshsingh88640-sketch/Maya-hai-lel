package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Assessment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.BusinessCenter
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Engineering
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Source
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.MayaSettingsData
import com.example.db.IndexedDocumentEntity
import com.example.db.MemoryEntity
import com.example.db.NotificationHistoryEntity
import com.example.db.ScheduledRoutineEntity
import com.example.db.SkillLibraryEntity
import com.example.engines.AgentSkillsRegistry
import com.example.engines.CreatorDeliverableType
import com.example.engines.CreatorOutput
import com.example.engines.DeviceHealthSnapshot
import com.example.engines.DocumentQaResult
import com.example.engines.InstalledAppEntry
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen

import com.example.brain.MasterBrainRun
import com.example.brain.SpecializedAgent
import com.example.engines.AffiliateResearchItem
import com.example.engines.BusinessOpportunityItem
import com.example.engines.CreatorChannelProfile
import com.example.engines.CreatorProject
import com.example.engines.DigitalProductItem
import com.example.engines.FreelanceClientLead
import com.example.engines.MoneyLedgerSnapshot
import com.example.data.TaskHistoryRecord
import com.example.data.WorkspaceHealthSummary
import com.example.integrations.ManagedIntegration
import com.example.integrations.YouTubeSetupWizardState
import com.example.repos.EvaluatedRepository
import com.example.repos.SelfUpgradePlan
import com.example.security.PermissionApprovalRequest

import com.example.ai.AiProviderKind
import com.example.ai.NetworkUsageSnapshot
import com.example.data.DeviceResourceSnapshot
import com.example.dev.AutoSetupReport
import com.example.dev.LocalRuntimeSnapshot
import com.example.dev.ManagedBackgroundTask
import com.example.dev.RecoveryCheckpoint
import com.example.dev.SelfDevAuditSnapshot
import com.example.dev.TerminalEntry
import com.example.dev.WorkspaceFileItem
import com.example.engines.ComputerUseState
import com.example.github.GitHubArtifactInfo
import com.example.github.GitHubSearchRepoItem
import com.example.github.GitHubWorkflowInfo
import com.example.github.GitHubWorkflowRunInfo
import com.example.github.RepoDeepAnalysisReport
import com.example.youtube.department.GoogleServiceProbeResult
import com.example.youtube.department.PolicyAuditResult
import com.example.youtube.department.YouTubeAnalyticsReportRow
import com.example.youtube.department.YouTubeCalendarItem
import com.example.youtube.department.YouTubeCommentItem
import com.example.memory.sdcard.ConversationRecord
import com.example.memory.sdcard.MemorySearchResult
import com.example.memory.sdcard.SdBackupMetadata
import com.example.memory.sdcard.SdCardStatus
import com.example.memory.sdcard.SdMemoryStats
import com.example.memory.sdcard.StoredMessageRecord

enum class MayaHubTab(val label: String, val icon: ImageVector) {
    BRAIN("Brain", Icons.Rounded.Hub),
    DEV_TERM("Dev", Icons.Rounded.Terminal),
    APIS("APIs", Icons.Rounded.Api),
    REPOS("Repos", Icons.Rounded.Source),
    YOUTUBE_DEPT("YT Dept", Icons.Rounded.SmartDisplay),
    COMPUTER_USE("Screen", Icons.Rounded.TouchApp),
    OFFLINE_DATA("Data", Icons.Rounded.WifiOff),
    SELF_DEV("SelfDev", Icons.Rounded.Engineering),
    PERMS("Perms", Icons.Rounded.Security),
    REPORTS("Reports", Icons.Rounded.Assessment),
    BUSINESS("Business", Icons.Rounded.BusinessCenter),
    CREATOR("Creator", Icons.Rounded.VideoLibrary),
    SKILLS("Skills", Icons.Rounded.AutoAwesome),
    SD_MEMORY("SD Mem", Icons.Rounded.SdStorage),
    MEMORY("Memory", Icons.Rounded.Memory),
    NOTIFS("Notifs", Icons.Rounded.NotificationsActive),
    SCHEDULER("Schedule", Icons.Rounded.Schedule),
    DOCS("Docs", Icons.Rounded.Description),
    APPS("Apps", Icons.Rounded.Apps),
    HEALTH("Health", Icons.Rounded.HealthAndSafety)
}

/**
 * Unified Maya AI Hub Workspace.
 * Cleanly organizes Skills, Memory, Creator Studio, Smart Notifications, Scheduler,
 * Knowledge/Docs, App Launcher, and Diagnostics/Health.
 */
@Composable
fun MayaHubScreen(
    settings: MayaSettingsData,
    skills: List<SkillLibraryEntity>,
    memories: List<MemoryEntity>,
    notificationHistory: List<NotificationHistoryEntity>,
    indexedDocs: List<IndexedDocumentEntity>,
    routines: List<ScheduledRoutineEntity>,
    installedApps: List<InstalledAppEntry>,
    quickShortcuts: List<Pair<String, String>>,
    healthSnapshot: DeviceHealthSnapshot?,
    morningBriefing: String,
    creatorOutput: CreatorOutput?,
    docQaResult: DocumentQaResult?,
    statusBanner: String?,
    isBusy: Boolean,
    onToggleSkill: (String, Boolean) -> Unit,
    onSearchMemories: (String) -> Unit,
    onDeleteMemory: (Long) -> Unit,
    onPickSafBackupFolder: () -> Unit,
    onExportBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onPickOfflineVrm: () -> Unit,
    onGenerateCreatorAsset: (String, CreatorDeliverableType) -> Unit,
    onClearNotifications: () -> Unit,
    onRefreshBriefing: () -> Unit,
    onAddRoutine: (String, String) -> Unit,
    onToggleRoutine: (Long, Boolean) -> Unit,
    onDeleteRoutine: (Long) -> Unit,
    onPickPdfDocument: () -> Unit,
    onIndexArticleUrl: (String) -> Unit,
    onAskDocuments: (String) -> Unit,
    onDeleteDocument: (Long) -> Unit,
    onLaunchApp: (String) -> Unit,
    onOpenShortcut: (String) -> Unit,
    onRefreshHealth: () -> Unit,
    onClearCrashLog: () -> Unit,
    onClose: () -> Unit,
    // Autonomous Partner Upgrade parameters (with safe defaults for callers)
    activeBrainRun: MasterBrainRun? = null,
    brainAgentStatuses: Map<SpecializedAgent, String> = emptyMap(),
    brainRunHistory: List<MasterBrainRun> = emptyList(),
    managedIntegrations: List<ManagedIntegration> = emptyList(),
    youtubeWizardState: YouTubeSetupWizardState = YouTubeSetupWizardState(),
    permissionRequests: List<PermissionApprovalRequest> = emptyList(),
    creatorChannels: List<CreatorChannelProfile> = emptyList(),
    creatorProjects: List<CreatorProject> = emptyList(),
    moneyLedger: MoneyLedgerSnapshot = MoneyLedgerSnapshot(0.0, 0.0, 0.0, 0.0, 0.0),
    businessClients: List<FreelanceClientLead> = emptyList(),
    businessProducts: List<DigitalProductItem> = emptyList(),
    businessOpportunities: List<BusinessOpportunityItem> = emptyList(),
    businessAffiliates: List<AffiliateResearchItem> = emptyList(),
    preferredReplyLanguage: String = "Hinglish",
    adaptiveEmpathyEnabled: Boolean = true,
    onRunMasterBrainGoal: (String) -> Unit = {},
    onStopAllTasks: () -> Unit = {},
    onApprovePermission: (String) -> Unit = {},
    onDenyPermission: (String) -> Unit = {},
    onClearResolvedPermissions: () -> Unit = {},
    onTestIntegration: (String) -> Unit = {},
    onToggleIntegration: (String, Boolean) -> Unit = { _, _ -> },
    onDisconnectIntegration: (String) -> Unit = {},
    onRemoveOptionalIntegration: (String) -> Unit = {},
    onRestoreOptionalIntegrations: () -> Unit = {},
    onOpenOfficialGoogleUrl: (String) -> Unit = {},
    onSaveYouTubeCredentials: (String, String, String) -> Unit = { _, _, _ -> },
    onCreateCreatorProject: (String, String, String, String, String) -> Unit = { _, _, _, _, _ -> },
    onAdvanceCreatorProject: (String) -> Unit = {},
    onToggleCreatorQuality: (String) -> Unit = {},
    onDeleteCreatorProject: (String) -> Unit = {},
    onUpdateMemory: (Long, String, String) -> Unit = { _, _, _ -> },
    onSetReplyLanguage: (String) -> Unit = {},
    onSetAdaptiveEmpathy: (Boolean) -> Unit = {},
    onAddBusinessClient: (String, String, Double, String) -> Unit = { _, _, _, _ -> },
    onAdvanceBusinessClient: (String) -> Unit = {},
    onDeleteBusinessClient: (String) -> Unit = {},
    onAddBusinessProduct: (String, String, String, Double) -> Unit = { _, _, _, _ -> },
    onRecordBusinessProductSale: (String, Double) -> Unit = { _, _ -> },
    onDeleteBusinessProduct: (String) -> Unit = {},
    onAddBusinessOpportunity: (String, String, String, Double, Double, String, String) -> Unit = { _, _, _, _, _, _, _ -> },
    onDeleteBusinessOpportunity: (String) -> Unit = {},
    onAddBusinessAffiliate: (String, String, Double, String) -> Unit = { _, _, _, _ -> },
    onDeleteBusinessAffiliate: (String) -> Unit = {},
    // Ecosystem Upgrade parameters (safe defaults)
    evaluatedRepos: List<EvaluatedRepository> = emptyList(),
    selfUpgradePlans: List<SelfUpgradePlan> = emptyList(),
    workspaceHealth: WorkspaceHealthSummary? = null,
    dailyReport: String = "",
    taskHistoryRecords: List<TaskHistoryRecord> = emptyList(),
    historyQueryReply: String? = null,
    githubSkillImportLog: String? = null,
    isImportingGitHubSkill: Boolean = false,
    onImportSkillFromGitHub: (String) -> Unit = {},
    onDeleteSkill: (String) -> Unit = {},
    onExportSkillsBackup: () -> Unit = {},
    onInspectRepoUrl: (String) -> Unit = {},
    onRequestRepoIntegration: (String) -> Unit = {},
    onToggleRepoDisabled: (String) -> Unit = {},
    onRemoveRepo: (String) -> Unit = {},
    onCreateSelfUpgradePlan: (String) -> Unit = {},
    onInitWorkspace: () -> Unit = {},
    onRefreshTodayReport: () -> Unit = {},
    onAskHistoryQuery: (String) -> Unit = {},
    onClearTaskHistory: () -> Unit = {},
    // Complete Ecosystem Rebuild parameters (safe defaults)
    terminalHistory: List<TerminalEntry> = emptyList(),
    terminalCwd: String = ".",
    localRuntimeSnapshot: LocalRuntimeSnapshot? = null,
    workspaceFiles: List<WorkspaceFileItem> = emptyList(),
    backgroundTasks: List<ManagedBackgroundTask> = emptyList(),
    autoSetupReport: AutoSetupReport? = null,
    isAutoSetupRunning: Boolean = false,
    onExecuteTerminalCommand: (String) -> Unit = {},
    onProbeLocalRuntime: () -> Unit = {},
    onScaffoldLocalProject: (String, String) -> Unit = { _, _ -> },
    onRefreshWorkspaceFiles: () -> Unit = {},
    onRunAutoSetup: () -> Unit = {},
    onCancelBackgroundTasks: () -> Unit = {},
    networkUsage: NetworkUsageSnapshot? = null,
    onSetProviderModelOverride: (AiProviderKind, String) -> Unit = { _, _ -> },
    onSaveYouTubeClientSecret: (String) -> Unit = {},
    ghSearchResults: List<GitHubSearchRepoItem> = emptyList(),
    ghDeepAnalysis: RepoDeepAnalysisReport? = null,
    ghWorkflows: List<GitHubWorkflowInfo> = emptyList(),
    ghWorkflowRuns: List<GitHubWorkflowRunInfo> = emptyList(),
    ghRunArtifacts: List<GitHubArtifactInfo> = emptyList(),
    onSearchGhRepos: (String) -> Unit = {},
    onDeepAnalyzeGhRepo: (String) -> Unit = {},
    onLoadGhActionsInfo: (String) -> Unit = {},
    onLoadGhRunArtifacts: (String, Long) -> Unit = { _, _ -> },
    onRerunGhFailedJobs: (String, Long) -> Unit = { _, _ -> },
    onAbsorbRepo: (String) -> Unit = {},
    ytServiceProbes: List<GoogleServiceProbeResult> = emptyList(),
    ytAnalyticsRows: List<YouTubeAnalyticsReportRow> = emptyList(),
    ytComments: List<YouTubeCommentItem> = emptyList(),
    ytPolicyAudit: PolicyAuditResult? = null,
    ytCalendarItems: List<YouTubeCalendarItem> = emptyList(),
    onProbeYtServices: () -> Unit = {},
    onFetchYtAnalytics28d: () -> Unit = {},
    onFetchYtComments: (String) -> Unit = {},
    onExportYtSheet: (String) -> Unit = {},
    onRunYtPolicyCheck: (String, String, String) -> Unit = { _, _, _ -> },
    onAddYtCalendarItem: (String, String) -> Unit = { _, _ -> },
    computerUseState: ComputerUseState = ComputerUseState(),
    onCuObserve: () -> Unit = {},
    onCuRunAction: (String, String, String) -> Unit = { _, _, _ -> },
    onCuClearLog: () -> Unit = {},
    isOfflineMode: Boolean = false,
    deviceResources: DeviceResourceSnapshot? = null,
    onToggleOfflineMode: (Boolean) -> Unit = {},
    onRefreshDeviceResources: () -> Unit = {},
    onResetUsageCounters: () -> Unit = {},
    selfDevAudit: SelfDevAuditSnapshot? = null,
    recoveryCheckpoints: List<RecoveryCheckpoint> = emptyList(),
    selfDevMessage: String = "",
    onRefreshSelfDevAudit: () -> Unit = {},
    onCreateCheckpoint: (String) -> Unit = {},
    onGenerateSandboxModule: (String, String) -> Unit = { _, _ -> },
    onRollbackCheckpoint: (String) -> Unit = {},
    // SD Card Permanent Conversation Memory parameters (safe defaults)
    sdStatus: SdCardStatus = SdCardStatus(),
    sdStats: SdMemoryStats = SdMemoryStats(),
    sdConversations: List<ConversationRecord> = emptyList(),
    sdSearchResult: MemorySearchResult? = null,
    sdBackups: List<SdBackupMetadata> = emptyList(),
    sdAlertBanner: String? = null,
    selectedSdConvId: String? = null,
    selectedSdConvMessages: List<StoredMessageRecord> = emptyList(),
    onPickSdFolder: () -> Unit = {},
    onRefreshSdStatus: () -> Unit = {},
    onSyncSdQueue: () -> Unit = {},
    onVerifySdIntegrity: () -> Unit = {},
    onCompressSdOld: () -> Unit = {},
    onBackupSdNow: () -> Unit = {},
    onRestoreSdBackup: () -> Unit = {},
    onExportSdJson: () -> Unit = {},
    onSearchSdOffline: (String, String?, String?, String?) -> Unit = { _, _, _, _ -> },
    onSelectSdConversation: (String) -> Unit = {},
    onDeleteSdConversation: (String) -> Unit = {}
) {
    BackHandler(onBack = onClose)
    val colors = MaterialTheme.colorScheme
    var selectedTab by remember { mutableStateOf(MayaHubTab.BRAIN) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Widgets, contentDescription = null, tint = colors.primary, modifier = Modifier.size(26.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text("Maya Hub", style = MaterialTheme.typography.headlineSmall, color = colors.onBackground, fontWeight = FontWeight.Bold)
                    Text("Brain • APIs • Perms • Business • Creator • Health", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                }
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceVariant)
                    .testTag("hub_close_button")
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "Close Hub", tint = colors.onSurface)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Horizontal tab strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 720.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MayaHubTab.entries.forEach { tab ->
                val active = tab == selectedTab
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (active) colors.primary.copy(alpha = 0.18f) else colors.surfaceVariant,
                    modifier = Modifier
                        .height(48.dp)
                        .border(1.dp, if (active) colors.primary else colors.outline.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                        .clickable { selectedTab = tab }
                        .testTag("hub_tab_${tab.name.lowercase()}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(tab.icon, contentDescription = null, tint = if (active) colors.primary else colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (active) colors.primary else colors.onSurfaceVariant,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }

        if (!statusBanner.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.primary.copy(alpha = 0.12f),
                modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(statusBanner, style = MaterialTheme.typography.labelMedium, color = colors.onSurface)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .widthIn(max = 720.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (selectedTab) {
                MayaHubTab.BRAIN -> MasterBrainTabContent(
                    activeRun = activeBrainRun,
                    agentStatuses = brainAgentStatuses,
                    runHistory = brainRunHistory,
                    isBusy = isBusy,
                    onSubmitGoal = onRunMasterBrainGoal,
                    onCancelAll = onStopAllTasks
                )
                MayaHubTab.DEV_TERM -> DevTerminalTabContent(
                    history = terminalHistory,
                    cwdRelative = terminalCwd,
                    runtimeSnapshot = localRuntimeSnapshot,
                    workspaceFiles = workspaceFiles,
                    backgroundTasks = backgroundTasks,
                    setupReport = autoSetupReport,
                    isSetupRunning = isAutoSetupRunning,
                    onExecuteCommand = onExecuteTerminalCommand,
                    onProbeRuntime = onProbeLocalRuntime,
                    onScaffoldProject = onScaffoldLocalProject,
                    onRefreshFiles = onRefreshWorkspaceFiles,
                    onRunAutoSetup = onRunAutoSetup,
                    onCancelTasks = onCancelBackgroundTasks
                )
                MayaHubTab.APIS -> ApiManagerTabContent(
                    integrations = managedIntegrations,
                    youtubeWizard = youtubeWizardState,
                    isBusy = isBusy,
                    onTestIntegration = onTestIntegration,
                    onToggleIntegration = onToggleIntegration,
                    onDisconnectIntegration = onDisconnectIntegration,
                    onRemoveOptional = onRemoveOptionalIntegration,
                    onRestoreRemoved = onRestoreOptionalIntegrations,
                    onOpenOfficialGoogleUrl = onOpenOfficialGoogleUrl,
                    onSaveYouTubeCredentials = onSaveYouTubeCredentials,
                    networkUsage = networkUsage,
                    onSetProviderModelOverride = onSetProviderModelOverride,
                    onSaveYouTubeClientSecret = onSaveYouTubeClientSecret
                )
                MayaHubTab.REPOS -> RepoHubTabContent(
                    repositories = evaluatedRepos,
                    upgradePlans = selfUpgradePlans,
                    isBusy = isBusy,
                    onInspectRepoUrl = onInspectRepoUrl,
                    onRequestIntegration = onRequestRepoIntegration,
                    onToggleDisable = onToggleRepoDisabled,
                    onRemoveRepo = onRemoveRepo,
                    onCreateSelfUpgradePlan = onCreateSelfUpgradePlan,
                    searchResults = ghSearchResults,
                    deepAnalysis = ghDeepAnalysis,
                    workflows = ghWorkflows,
                    workflowRuns = ghWorkflowRuns,
                    runArtifacts = ghRunArtifacts,
                    onSearchRepos = onSearchGhRepos,
                    onDeepAnalyzeRepo = onDeepAnalyzeGhRepo,
                    onLoadActionsInfo = onLoadGhActionsInfo,
                    onLoadRunArtifacts = onLoadGhRunArtifacts,
                    onRerunFailedJobs = onRerunGhFailedJobs,
                    onAbsorbRepo = onAbsorbRepo
                )
                MayaHubTab.YOUTUBE_DEPT -> YouTubeDepartmentTabContent(
                    serviceProbes = ytServiceProbes,
                    analyticsRows = ytAnalyticsRows,
                    comments = ytComments,
                    policyAudit = ytPolicyAudit,
                    calendarItems = ytCalendarItems,
                    isBusy = isBusy,
                    onProbeGoogleServices = onProbeYtServices,
                    onFetchAnalytics28d = onFetchYtAnalytics28d,
                    onFetchComments = onFetchYtComments,
                    onExportSheetReport = onExportYtSheet,
                    onRunPolicyCheck = onRunYtPolicyCheck,
                    onAddCalendarItem = onAddYtCalendarItem,
                    onOpenOAuthSetup = { selectedTab = MayaHubTab.APIS }
                )
                MayaHubTab.COMPUTER_USE -> ComputerUseTabContent(
                    state = computerUseState,
                    onObserve = onCuObserve,
                    onRunAction = onCuRunAction,
                    onClearLog = onCuClearLog
                )
                MayaHubTab.OFFLINE_DATA -> OfflineDataTabContent(
                    isOfflineMode = isOfflineMode,
                    networkUsage = networkUsage,
                    deviceResources = deviceResources,
                    onToggleOfflineMode = onToggleOfflineMode,
                    onRefreshResources = onRefreshDeviceResources,
                    onResetUsageCounters = onResetUsageCounters
                )
                MayaHubTab.SELF_DEV -> SelfDevTabContent(
                    audit = selfDevAudit,
                    checkpoints = recoveryCheckpoints,
                    lastMessage = selfDevMessage,
                    onRefreshAudit = onRefreshSelfDevAudit,
                    onCreateCheckpoint = onCreateCheckpoint,
                    onGenerateModule = onGenerateSandboxModule,
                    onRollbackCheckpoint = onRollbackCheckpoint
                )
                MayaHubTab.REPORTS -> TaskReportsTabContent(
                    workspaceHealth = workspaceHealth,
                    dailyReport = dailyReport,
                    historyRecords = taskHistoryRecords,
                    queryReply = historyQueryReply,
                    onInitWorkspace = onInitWorkspace,
                    onRefreshTodayReport = onRefreshTodayReport,
                    onAskHistoryQuery = onAskHistoryQuery,
                    onClearHistory = onClearTaskHistory
                )
                MayaHubTab.PERMS -> PermissionCenterTabContent(
                    requests = permissionRequests,
                    onApprove = onApprovePermission,
                    onDeny = onDenyPermission,
                    onStopAllTasks = onStopAllTasks,
                    onClearHistory = onClearResolvedPermissions
                )
                MayaHubTab.BUSINESS -> BusinessCommandTabContent(
                    ledger = moneyLedger,
                    clients = businessClients,
                    products = businessProducts,
                    opportunities = businessOpportunities,
                    affiliates = businessAffiliates,
                    onAddClient = onAddBusinessClient,
                    onAdvanceClient = onAdvanceBusinessClient,
                    onDeleteClient = onDeleteBusinessClient,
                    onAddProduct = onAddBusinessProduct,
                    onRecordProductSale = onRecordBusinessProductSale,
                    onDeleteProduct = onDeleteBusinessProduct,
                    onAddOpportunity = onAddBusinessOpportunity,
                    onDeleteOpportunity = onDeleteBusinessOpportunity,
                    onAddAffiliate = onAddBusinessAffiliate,
                    onDeleteAffiliate = onDeleteBusinessAffiliate
                )
                MayaHubTab.SKILLS -> SkillsTabContent(
                    skills = skills,
                    importLog = githubSkillImportLog,
                    isImporting = isImportingGitHubSkill,
                    onImportGitHubSkill = onImportSkillFromGitHub,
                    onDeleteSkill = onDeleteSkill,
                    onExportBackup = onExportSkillsBackup,
                    onToggleSkill = onToggleSkill
                )
                MayaHubTab.SD_MEMORY -> SdMemoryTabContent(
                    status = sdStatus,
                    stats = sdStats,
                    conversations = sdConversations,
                    searchResult = sdSearchResult,
                    backups = sdBackups,
                    alertBanner = sdAlertBanner,
                    selectedConvId = selectedSdConvId,
                    selectedConvMessages = selectedSdConvMessages,
                    onPickSdFolder = onPickSdFolder,
                    onRefreshStatus = onRefreshSdStatus,
                    onSyncQueue = onSyncSdQueue,
                    onVerifyIntegrity = onVerifySdIntegrity,
                    onCompressOld = onCompressSdOld,
                    onBackupNow = onBackupSdNow,
                    onRestoreBackup = onRestoreSdBackup,
                    onExportJson = onExportSdJson,
                    onSearchOffline = onSearchSdOffline,
                    onSelectConversation = onSelectSdConversation,
                    onDeleteConversation = onDeleteSdConversation
                )
                MayaHubTab.MEMORY -> MemoryTabContent(
                    settings = settings,
                    memories = memories,
                    preferredReplyLanguage = preferredReplyLanguage,
                    adaptiveEmpathyEnabled = adaptiveEmpathyEnabled,
                    onSearchMemories = onSearchMemories,
                    onDeleteMemory = onDeleteMemory,
                    onUpdateMemory = onUpdateMemory,
                    onSetReplyLanguage = onSetReplyLanguage,
                    onSetAdaptiveEmpathy = onSetAdaptiveEmpathy,
                    onPickSafBackupFolder = onPickSafBackupFolder,
                    onExportBackup = onExportBackup,
                    onRestoreBackup = onRestoreBackup,
                    onPickOfflineVrm = onPickOfflineVrm
                )
                MayaHubTab.CREATOR -> CreatorTabContent(
                    output = creatorOutput,
                    isBusy = isBusy,
                    projects = creatorProjects,
                    channels = creatorChannels,
                    onGenerate = onGenerateCreatorAsset,
                    onCreateProject = onCreateCreatorProject,
                    onAdvanceProject = onAdvanceCreatorProject,
                    onToggleQuality = onToggleCreatorQuality,
                    onDeleteProject = onDeleteCreatorProject,
                    onOpenYouTubeSetup = { selectedTab = MayaHubTab.APIS }
                )
                MayaHubTab.NOTIFS -> NotifsTabContent(
                    items = notificationHistory,
                    onClear = onClearNotifications
                )
                MayaHubTab.SCHEDULER -> SchedulerTabContent(
                    briefing = morningBriefing,
                    routines = routines,
                    onRefreshBriefing = onRefreshBriefing,
                    onAddRoutine = onAddRoutine,
                    onToggleRoutine = onToggleRoutine,
                    onDeleteRoutine = onDeleteRoutine
                )
                MayaHubTab.DOCS -> DocsTabContent(
                    docs = indexedDocs,
                    qaResult = docQaResult,
                    isBusy = isBusy,
                    onPickPdf = onPickPdfDocument,
                    onIndexUrl = onIndexArticleUrl,
                    onAsk = onAskDocuments,
                    onDelete = onDeleteDocument
                )
                MayaHubTab.APPS -> AppsTabContent(
                    apps = installedApps,
                    shortcuts = quickShortcuts,
                    onLaunchApp = onLaunchApp,
                    onOpenShortcut = onOpenShortcut
                )
                MayaHubTab.HEALTH -> HealthTabContent(
                    snapshot = healthSnapshot,
                    onRefresh = onRefreshHealth,
                    onClearCrashLog = onClearCrashLog
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun SkillsTabContent(
    skills: List<SkillLibraryEntity>,
    importLog: String? = null,
    isImporting: Boolean = false,
    onImportGitHubSkill: (String) -> Unit = {},
    onDeleteSkill: (String) -> Unit = {},
    onExportBackup: () -> Unit = {},
    onToggleSkill: (String, Boolean) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    var repoLink by remember { mutableStateOf("") }
    val statusById = remember(skills) { skills.associateBy { it.skillId } }
    val filtered = remember(query) { AgentSkillsRegistry.search(query) }
    val available = remember { AgentSkillsRegistry.defaultAvailableComponents() }
    val importedGitHubSkills = remember(skills, query) {
        val builtInIds = AgentSkillsRegistry.builtInSkills.map { it.skillId }.toSet()
        skills.filter { it.skillId !in builtInIds && (query.isBlank() || it.name.contains(query, true) || it.sourceRepoUrl.contains(query, true)) }
    }

    HubCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Add Skill from GitHub Link",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = onExportBackup,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("skills_backup_export_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Backup,
                    contentDescription = "Skill Backup / Export",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Export")
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = repoLink,
                onValueChange = { repoLink = it },
                label = { Text("Paste GitHub Repo Link") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("github_skill_repo_input")
            )
            Button(
                onClick = {
                    val trimmed = repoLink.trim()
                    if (trimmed.isNotEmpty()) {
                        onImportGitHubSkill(trimmed)
                    }
                },
                enabled = repoLink.isNotBlank() && !isImporting,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("github_skill_auto_import_button")
            ) {
                Text(if (isImporting) "Adding…" else "Add Skill")
            }
        }
        Text(
            text = "Enabled skills automatically apply to YouTube scripts, SEO, coding & automation. Backup saves JSON to Downloads/Maya.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )
        if (!importLog.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            val isSuccessLog = importLog.contains("add kar liya", ignoreCase = true) ||
                importLog.contains("save ho gaya", ignoreCase = true) ||
                importLog.contains("import ho gayi", ignoreCase = true) ||
                importLog.contains("✓")
            Text(
                text = importLog,
                style = MaterialTheme.typography.labelSmall,
                color = if (isSuccessLog) StatusGreen else StatusAmber
            )
        }
    }

    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        label = { Text("Search skills") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("skills_search_input")
    )

    if (importedGitHubSkills.isNotEmpty()) {
        Text("Saved GitHub Skills (${importedGitHubSkills.size})", style = MaterialTheme.typography.labelLarge, color = colors.primary, fontWeight = FontWeight.Bold)
        importedGitHubSkills.forEach { gh ->
            val enabled = gh.status == "INSTALLED"
            HubCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(gh.name, style = MaterialTheme.typography.titleSmall, color = colors.onSurface, fontWeight = FontWeight.Bold)
                        Text("${gh.sourceRepoUrl} • ${gh.version}", style = MaterialTheme.typography.labelSmall, color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = enabled,
                            onCheckedChange = { onToggleSkill(gh.skillId, it) },
                            modifier = Modifier.testTag("skill_toggle_${gh.skillId}")
                        )
                        IconButton(
                            onClick = { onDeleteSkill(gh.skillId) },
                            modifier = Modifier.testTag("skill_delete_${gh.skillId}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete ${gh.name}",
                                tint = StatusError
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(gh.description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (enabled) "ACTIVE in prompts • ${gh.testResult}" else "DISABLED • ${gh.testResult}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (enabled) StatusGreen else colors.onSurfaceVariant
                )
            }
        }
    }

    filtered.forEach { spec ->
        val dbEntry = statusById[spec.skillId]
        val enabled = (dbEntry?.status ?: if (spec.defaultEnabled) "INSTALLED" else "DISABLED") == "INSTALLED"
        val report = AgentSkillsRegistry.validateSkill(spec, available)
        HubCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(spec.name, style = MaterialTheme.typography.titleSmall, color = colors.onSurface, fontWeight = FontWeight.Bold)
                    Text("${spec.domain.label} • v${spec.version} • ${spec.apiRequirement}", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { onToggleSkill(spec.skillId, it) },
                    modifier = Modifier.testTag("skill_toggle_${spec.skillId}")
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(spec.description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (spec.requiredPermissions.isEmpty()) "Permissions: None • ${report.notes}" else "Permissions: ${spec.requiredPermissions.joinToString()} • ${report.notes}",
                style = MaterialTheme.typography.labelSmall,
                color = if (report.isValid) StatusGreen else StatusAmber
            )
        }
    }
}

@Composable
private fun MemoryTabContent(
    settings: MayaSettingsData,
    memories: List<MemoryEntity>,
    preferredReplyLanguage: String,
    adaptiveEmpathyEnabled: Boolean,
    onSearchMemories: (String) -> Unit,
    onDeleteMemory: (Long) -> Unit,
    onUpdateMemory: (Long, String, String) -> Unit,
    onSetReplyLanguage: (String) -> Unit,
    onSetAdaptiveEmpathy: (Boolean) -> Unit,
    onPickSafBackupFolder: () -> Unit,
    onExportBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onPickOfflineVrm: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var search by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<Long?>(null) }
    var editText by remember { mutableStateOf("") }
    var langState by remember(preferredReplyLanguage) { mutableStateOf(preferredReplyLanguage) }
    var empathyState by remember(adaptiveEmpathyEnabled) { mutableStateOf(adaptiveEmpathyEnabled) }

    HubCard {
        Text("Emotional & Language Preferences", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Text("Raw audio is never stored by default. Tone cues are treated as probable estimates, never certainty.", style = MaterialTheme.typography.labelSmall, color = StatusGreen)
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Adaptive empathetic tone", style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
            Switch(checked = empathyState, onCheckedChange = { empathyState = it; onSetAdaptiveEmpathy(it) })
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Hinglish", "Hindi", "English").forEach { lang ->
                val selected = langState == lang
                if (selected) {
                    Button(onClick = { langState = lang; onSetReplyLanguage(lang) }, modifier = Modifier.weight(1f).height(48.dp)) { Text(lang) }
                } else {
                    OutlinedButton(onClick = { langState = lang; onSetReplyLanguage(lang) }, modifier = Modifier.weight(1f).height(48.dp)) { Text(lang) }
                }
            }
        }
    }

    HubCard {
        Text("SD-Card / SAF Backup & 3D Avatar", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(4.dp))
        Text("Secrets & API keys are never exported into backups or stored in memories.", style = MaterialTheme.typography.labelSmall, color = StatusGreen)
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onPickSafBackupFolder, modifier = Modifier.weight(1f).height(48.dp)) {
                Icon(Icons.Rounded.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Folder")
            }
            Button(onClick = onExportBackup, modifier = Modifier.weight(1f).height(48.dp)) { Text("Export") }
            OutlinedButton(onClick = onRestoreBackup, modifier = Modifier.weight(1f).height(48.dp)) { Text("Restore") }
        }
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedButton(onClick = onPickOfflineVrm, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text(if (settings.offlineVrmUri.isBlank()) "Select Offline .vrm Avatar File" else "Change Offline .vrm Avatar File")
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            label = { Text("Semantic search memories") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("memory_search_input")
        )
        Button(onClick = { onSearchMemories(search) }, modifier = Modifier.height(48.dp)) { Text("Find") }
    }

    if (memories.isEmpty()) {
        HubCard { Text("No matching memories saved yet.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
    } else {
        memories.forEach { mem ->
            HubCard {
                if (editingId == mem.id) {
                    OutlinedTextField(value = editText, onValueChange = { editText = it }, label = { Text("Correct memory") }, modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onUpdateMemory(mem.id, editText, mem.tags); editingId = null }, modifier = Modifier.height(48.dp)) { Text("Save") }
                        OutlinedButton(onClick = { editingId = null }, modifier = Modifier.height(48.dp)) { Text("Cancel") }
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(mem.category.uppercase(), style = MaterialTheme.typography.labelSmall, color = colors.primary, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(mem.content, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
                        }
                        IconButton(onClick = { editingId = mem.id; editText = mem.content }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Edit memory", tint = colors.primary)
                        }
                        IconButton(onClick = { onDeleteMemory(mem.id) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete memory", tint = StatusError)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CreatorTabContent(
    output: CreatorOutput?,
    isBusy: Boolean,
    projects: List<CreatorProject>,
    channels: List<CreatorChannelProfile>,
    onGenerate: (String, CreatorDeliverableType) -> Unit,
    onCreateProject: (String, String, String, String, String) -> Unit,
    onAdvanceProject: (String) -> Unit,
    onToggleQuality: (String) -> Unit,
    onDeleteProject: (String) -> Unit,
    onOpenYouTubeSetup: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var topic by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf(CreatorDeliverableType.FULL_SCRIPT) }
    var newProjTitle by remember { mutableStateOf("") }
    var newProjHook by remember { mutableStateOf("") }
    var newProjThumb by remember { mutableStateOf("") }

    HubCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("YouTube & Creator Studio", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Text("Pipeline: Research → Topic → Script → Edit → Thumbnail → SEO → Check → Approval → Publish", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            OutlinedButton(onClick = onOpenYouTubeSetup, modifier = Modifier.height(48.dp)) { Text("YouTube API") }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = topic,
            onValueChange = { topic = it },
            label = { Text("Video topic (e.g. Android 15 tips)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("creator_topic_input")
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CreatorDeliverableType.entries.forEach { type ->
                val active = type == selectedType
                OutlinedButton(
                    onClick = { selectedType = type },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text(type.label, color = if (active) colors.primary else colors.onSurfaceVariant, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { onGenerate(topic, selectedType) },
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("creator_generate_button")
        ) {
            Text(if (isBusy) "Generating..." else "Generate ${selectedType.label}")
        }
    }

    if (output != null) {
        HubCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(output.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                    Text(output.sourceLabel, style = MaterialTheme.typography.labelSmall, color = colors.primary)
                }
                IconButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText(output.title, output.body))
                        Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy output", tint = colors.primary)
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(output.body, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
        }
    }

    HubCard {
        Text("Creator Project Pipeline (${projects.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(value = newProjTitle, onValueChange = { newProjTitle = it }, label = { Text("New project title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(value = newProjHook, onValueChange = { newProjHook = it }, label = { Text("Opening Hook") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = newProjThumb, onValueChange = { newProjThumb = it }, label = { Text("Thumbnail Concept") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = {
                onCreateProject(newProjTitle, channels.firstOrNull()?.name ?: "Main Channel", "General", newProjHook, newProjThumb)
                newProjTitle = ""; newProjHook = ""; newProjThumb = ""
            },
            enabled = newProjTitle.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) { Text("Add Project to Pipeline") }
    }

    projects.forEach { proj ->
        HubCard {
            Text("${proj.title} • ${proj.stage.label}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Text(
                "Channel: ${proj.channelName} • Quality: ${if (proj.qualityPassed) "Passed" else "Pending"} • Publish Approved: ${if (proj.publishApprovedByUser) "Yes" else "Required"}",
                style = MaterialTheme.typography.labelSmall,
                color = if (proj.publishApprovedByUser) StatusGreen else StatusAmber
            )
            if (proj.hookIdea.isNotBlank()) Text("Hook: ${proj.hookIdea}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { onAdvanceProject(proj.id) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Next Stage") }
                OutlinedButton(onClick = { onToggleQuality(proj.id) }, modifier = Modifier.height(48.dp)) { Text("QC") }
                OutlinedButton(onClick = { onDeleteProject(proj.id) }, modifier = Modifier.height(48.dp)) { Text("Del") }
            }
        }
    }
}

@Composable
private fun NotifsTabContent(
    items: List<NotificationHistoryEntity>,
    onClear: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("Smart Notification History (${items.size})", style = MaterialTheme.typography.titleSmall, color = colors.onSurface, fontWeight = FontWeight.Bold)
        OutlinedButton(onClick = onClear, modifier = Modifier.height(48.dp)) { Text("Clear") }
    }
    Text("OTP codes are automatically masked and excluded from auto-reply.", style = MaterialTheme.typography.labelSmall, color = StatusGreen)
    if (items.isEmpty()) {
        HubCard { Text("No notifications logged yet. Enable Notification Access in Settings.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
    } else {
        items.forEach { n ->
            val badgeColor = when (n.classification) {
                "IMPORTANT" -> StatusAmber
                "OTP_MASKED" -> StatusError
                "PROMOTIONAL" -> colors.onSurfaceVariant
                else -> colors.primary
            }
            HubCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${n.appName} • ${n.sender}", style = MaterialTheme.typography.labelLarge, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(n.classification, style = MaterialTheme.typography.labelSmall, color = badgeColor, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(n.safePreview, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SchedulerTabContent(
    briefing: String,
    routines: List<ScheduledRoutineEntity>,
    onRefreshBriefing: () -> Unit,
    onAddRoutine: (String, String) -> Unit,
    onToggleRoutine: (Long, Boolean) -> Unit,
    onDeleteRoutine: (Long) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var title by remember { mutableStateOf("") }
    var time by remember { mutableStateOf("08:00") }

    HubCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Morning Briefing", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            IconButton(onClick = onRefreshBriefing, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh briefing", tint = colors.primary)
            }
        }
        Text(briefing.ifBlank { "Tap refresh to generate your live calendar & routine briefing." }, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }

    HubCard {
        Text("Add Daily Routine", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Routine") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = time, onValueChange = { time = it.take(5) }, label = { Text("HH:MM") }, singleLine = true, modifier = Modifier.width(96.dp))
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = {
                if (title.isNotBlank()) {
                    onAddRoutine(title, time)
                    title = ""
                }
            },
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) { Text("Save Routine") }
    }

    routines.forEach { r ->
        HubCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${r.timeLabel} • ${r.title}", style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                    Text(r.kind, style = MaterialTheme.typography.labelSmall, color = colors.primary)
                }
                Switch(checked = r.enabled, onCheckedChange = { onToggleRoutine(r.id, it) })
                IconButton(onClick = { onDeleteRoutine(r.id) }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete routine", tint = StatusError)
                }
            }
        }
    }
}

@Composable
private fun DocsTabContent(
    docs: List<IndexedDocumentEntity>,
    qaResult: DocumentQaResult?,
    isBusy: Boolean,
    onPickPdf: () -> Unit,
    onIndexUrl: (String) -> Unit,
    onAsk: (String) -> Unit,
    onDelete: (Long) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var articleUrl by remember { mutableStateOf("") }
    var question by remember { mutableStateOf("") }

    HubCard {
        Text("Knowledge & Document Vault", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
        Spacer(modifier = Modifier.height(8.dp))
        Button(onClick = onPickPdf, modifier = Modifier.fillMaxWidth().height(48.dp).testTag("docs_import_pdf_button")) {
            Text("Import Local PDF")
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = articleUrl, onValueChange = { articleUrl = it }, label = { Text("HTTPS article URL") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { onIndexUrl(articleUrl); articleUrl = "" }, enabled = articleUrl.startsWith("https://") && !isBusy, modifier = Modifier.height(48.dp)) {
                Text("Index")
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = question, onValueChange = { question = it }, label = { Text("Ask indexed docs") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(onClick = { onAsk(question) }, enabled = question.isNotBlank() && !isBusy, modifier = Modifier.height(48.dp)) {
                Text("Ask")
            }
        }
    }

    if (qaResult != null) {
        HubCard {
            Text(if (qaResult.usedCloudAi) "AI-Synthesized Answer" else "Local Match Answer", style = MaterialTheme.typography.labelSmall, color = colors.primary, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(qaResult.answer, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
        }
    }

    docs.forEach { doc ->
        HubCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(doc.title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(doc.docType, style = MaterialTheme.typography.labelSmall, color = colors.primary)
                }
                IconButton(onClick = { onDelete(doc.id) }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete document", tint = StatusError)
                }
            }
            Text(doc.summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AppsTabContent(
    apps: List<InstalledAppEntry>,
    shortcuts: List<Pair<String, String>>,
    onLaunchApp: (String) -> Unit,
    onOpenShortcut: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    val filtered = remember(apps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) apps.take(40)
        else apps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }.take(40)
    }

    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        shortcuts.forEach { (label, action) ->
            OutlinedButton(onClick = { onOpenShortcut(action) }, modifier = Modifier.height(48.dp)) {
                Text(label)
            }
        }
    }

    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        label = { Text("Fuzzy search installed apps") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("apps_search_input")
    )

    filtered.forEach { app ->
        HubCard {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onLaunchApp(app.packageName) }.padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(app.label, style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                    Text(app.packageName, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(onClick = { onLaunchApp(app.packageName) }, modifier = Modifier.height(48.dp)) { Text("Open") }
            }
        }
    }
}

@Composable
private fun HealthTabContent(
    snapshot: DeviceHealthSnapshot?,
    onRefresh: () -> Unit,
    onClearCrashLog: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onRefresh, modifier = Modifier.weight(1f).height(48.dp)) { Text("Run Diagnostics") }
        OutlinedButton(onClick = onClearCrashLog, modifier = Modifier.weight(1f).height(48.dp)) { Text("Clear Log") }
    }
    if (snapshot != null) {
        HubCard {
            Text("Device Health", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Spacer(modifier = Modifier.height(6.dp))
            Text("Battery: ${snapshot.batteryPercent}% • ${String.format("%.1f°C", snapshot.batteryTempC)} (${snapshot.thermalStatusLabel})", style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
            Text("Network: ${snapshot.networkLabel}", style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
            Text("RAM: ${snapshot.ramUsedMb} / ${snapshot.ramTotalMb} MB", style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
            Text("Storage Free: ${String.format("%.1f / %.1f GB", snapshot.freeStorageGb, snapshot.totalStorageGb)}", style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
        }
        HubCard {
            Text("Services & Router Status", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Spacer(modifier = Modifier.height(4.dp))
            Text("Core Service: ${if (snapshot.assistantServiceRunning) "Running" else "Stopped"}", style = MaterialTheme.typography.bodySmall, color = if (snapshot.assistantServiceRunning) StatusGreen else StatusAmber)
            Text("Accessibility: ${if (snapshot.accessibilityActive) "Active" else "Off"}", style = MaterialTheme.typography.bodySmall, color = if (snapshot.accessibilityActive) StatusGreen else StatusAmber)
            Text("Notifications: ${if (snapshot.notificationListenerActive) "Active" else "Off"}", style = MaterialTheme.typography.bodySmall, color = if (snapshot.notificationListenerActive) StatusGreen else StatusAmber)
            Text("Device Admin: ${if (snapshot.deviceAdminActive) "Active" else "Off"}", style = MaterialTheme.typography.bodySmall, color = if (snapshot.deviceAdminActive) StatusGreen else colors.onSurfaceVariant)
            Spacer(modifier = Modifier.height(6.dp))
            Text("WS Status: ${snapshot.wsStatus} (Code: ${snapshot.wsCloseCode})", style = MaterialTheme.typography.bodySmall, color = if (snapshot.wsStatus.equals("Connected", true)) StatusGreen else StatusAmber)
            Text("WS Reason: ${snapshot.wsCloseReason}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            Text("Active Provider: ${snapshot.activeProvider}", style = MaterialTheme.typography.labelSmall, color = colors.primary)
            Text("Last Failed Code: ${snapshot.lastFailedHttpCode}", style = MaterialTheme.typography.labelSmall, color = if (snapshot.lastFailedHttpCode == "None") StatusGreen else StatusAmber)
            Spacer(modifier = Modifier.height(4.dp))
            Text(snapshot.providerSummary, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        HubCard {
            Text("Recent Crash Log", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Spacer(modifier = Modifier.height(4.dp))
            Text(snapshot.lastCrashSummary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    val report = com.example.engines.DiagnosticsRecoveryManager.formatShareableReport(snapshot)
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Maya Diagnostics", report))
                    Toast.makeText(context, "Report copied", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) { Text("Copy Diagnostic Report") }
        }
    }
}

@Composable
private fun HubCard(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, colors.outline.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            content()
        }
    }
}
