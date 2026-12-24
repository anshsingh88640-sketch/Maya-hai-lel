package com.example

import android.Manifest
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.engines.MayaAccessibilityService
import com.example.engines.MayaNotificationListener
import com.example.engines.StudyTeacherEngine
import com.example.security.MayaDeviceAdminReceiver
import com.example.service.MayaAssistantService
import com.example.service.MayaEdgeOverlayService
import com.example.ui.MayaViewModel
import com.example.ui.screens.MayaHubScreen
import com.example.ui.screens.MayaMainScreen
import com.example.ui.screens.MayaOnboardingGateScreen
import com.example.ui.screens.PermissionStatusSnapshot
import com.example.ui.screens.SettingsModalScreen
import com.example.ui.screens.WhiteboardOverlayScreen
import com.example.ui.theme.MayaAiTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MayaViewModel by viewModels()
    private var resumeTickState = mutableIntStateOf(0)
    private var packageInstallReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        viewModel.bootAssistantFromUserLaunch()
        registerTermuxInstallReceiver()

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            MayaAiTheme(darkTheme = settings.darkThemeEnabled) {
                val snapshot by viewModel.liveSnapshot.collectAsStateWithLifecycle()
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                val studyTeacherState by viewModel.studyTeacherState.collectAsStateWithLifecycle()
                val whiteboardNotes by viewModel.whiteboardNotes.collectAsStateWithLifecycle()
                val whiteboardCommands by viewModel.whiteboardCommands.collectAsStateWithLifecycle()
                val whiteboardVisibleReq by viewModel.whiteboardVisibleRequest.collectAsStateWithLifecycle()
                val installedSkills by viewModel.installedSkills.collectAsStateWithLifecycle()
                val recentMemories by viewModel.recentMemories.collectAsStateWithLifecycle()
                val notificationHistory by viewModel.notificationHistory.collectAsStateWithLifecycle()
                val indexedDocs by viewModel.indexedDocuments.collectAsStateWithLifecycle()
                val scheduledRoutines by viewModel.scheduledRoutines.collectAsStateWithLifecycle()
                val recentExpenses by viewModel.recentExpenses.collectAsStateWithLifecycle()
                val activeBrainRun by viewModel.activeBrainRun.collectAsStateWithLifecycle()
                val brainAgentStatuses by viewModel.brainAgentStatuses.collectAsStateWithLifecycle()
                val brainRunHistory by viewModel.brainRunHistory.collectAsStateWithLifecycle()
                val managedIntegrations by viewModel.managedIntegrations.collectAsStateWithLifecycle()
                val youtubeWizardState by viewModel.youtubeWizardState.collectAsStateWithLifecycle()
                val permissionRequests by viewModel.permissionRequests.collectAsStateWithLifecycle()
                val creatorChannels by viewModel.creatorChannels.collectAsStateWithLifecycle()
                val creatorProjects by viewModel.creatorProjects.collectAsStateWithLifecycle()
                val businessClients by viewModel.businessClients.collectAsStateWithLifecycle()
                val businessProducts by viewModel.businessProducts.collectAsStateWithLifecycle()
                val businessOpportunities by viewModel.businessOpportunities.collectAsStateWithLifecycle()
                val businessAffiliates by viewModel.businessAffiliates.collectAsStateWithLifecycle()
                val moneyLedger = remember(recentExpenses, businessClients, businessProducts, businessOpportunities, businessAffiliates) {
                    viewModel.buildCurrentMoneyLedger(recentExpenses)
                }
                val termuxStatus by viewModel.termuxStatus.collectAsStateWithLifecycle()
                val termuxHistory by viewModel.termuxHistory.collectAsStateWithLifecycle()
                val termuxAutoSetupState by viewModel.termuxAutoSetupState.collectAsStateWithLifecycle()
                val termuxDependencies by viewModel.termuxDependencies.collectAsStateWithLifecycle()
                val evaluatedRepos by viewModel.evaluatedRepos.collectAsStateWithLifecycle()
                val selfUpgradePlans by viewModel.selfUpgradePlans.collectAsStateWithLifecycle()
                val workspaceHealth by viewModel.workspaceHealth.collectAsStateWithLifecycle()
                val latestDailyReport by viewModel.latestDailyReport.collectAsStateWithLifecycle()
                val taskHistoryRecords by viewModel.taskHistoryRecords.collectAsStateWithLifecycle()
                val historyQueryReply by viewModel.historyQueryReply.collectAsStateWithLifecycle()
                LaunchedEffect(uiState.showMayaHub) {
                    if (uiState.showMayaHub && workspaceHealth == null) {
                        viewModel.initializeMayaWorkspace()
                    }
                }

                var permRefreshTick by remember { mutableIntStateOf(0) }
                val resumeTick by resumeTickState

                val totalShutdownRequested by com.example.model.MayaRuntimeBus.totalShutdownRequested.collectAsStateWithLifecycle()

                LaunchedEffect(whiteboardVisibleReq) {
                    whiteboardVisibleReq?.let { visible ->
                        viewModel.setWhiteboardVisibleFromVoice(visible)
                    }
                }

                LaunchedEffect(totalShutdownRequested) {
                    if (totalShutdownRequested) {
                        kotlinx.coroutines.delay(4700L)
                        if (com.example.data.SecurePreferencesRepository(applicationContext).isManuallyKilledSync()) {
                            runCatching { finishAndRemoveTask() }
                                .onFailure { finish() }
                        }
                    }
                }

                val runtimePermissionsLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    permRefreshTick++
                    if (hasMicPermission()) {
                        viewModel.startAssistantServiceSafe()
                        viewModel.wakeMicrophone()
                    }
                }

                val settingsReturnLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) {
                    permRefreshTick++
                    viewModel.onTermuxPackageChanged()
                }

                val runCommandPermLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) {
                    permRefreshTick++
                    viewModel.refreshTermuxStatus()
                    viewModel.onTermuxPackageChanged()
                }

                val pickStudyPhotosLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickMultipleVisualMedia(StudyTeacherEngine.MAX_STUDY_PHOTOS)
                ) { uris ->
                    if (uris.isNotEmpty()) viewModel.addStudyPhotos(uris)
                }

                val pickSafBackupFolderLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocumentTree()
                ) { treeUri ->
                    if (treeUri != null) viewModel.onSafBackupFolderPicked(treeUri)
                }

                val pickOfflineVrmLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { docUri ->
                    if (docUri != null) viewModel.onOfflineVrmFilePicked(docUri)
                }

                val pickPdfDocumentLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { docUri ->
                    if (docUri != null) viewModel.indexPdfFromUri(docUri)
                }

                val permissionStatus = remember(permRefreshTick, resumeTick, uiState.showPermissionOnboarding) {
                    PermissionStatusSnapshot(
                        hasCoreRuntime = hasAllCoreRuntimePermissions(),
                        hasMicrophone = hasMicPermission(),
                        hasNotifications = hasNotificationPermission(),
                        hasOverlay = Settings.canDrawOverlays(this@MainActivity),
                        hasWriteSettings = Settings.System.canWrite(this@MainActivity),
                        hasAccessibility = MayaAccessibilityService.instance != null,
                        hasNotificationListener = MayaNotificationListener.instance != null,
                        hasCallScreeningRole = hasCallScreeningRoleGranted()
                    )
                }

                val requestCorePermissions = {
                    val toRequest = buildList {
                        add(Manifest.permission.RECORD_AUDIO)
                        add(Manifest.permission.CAMERA)
                        add(Manifest.permission.READ_CONTACTS)
                        add(Manifest.permission.CALL_PHONE)
                        add(Manifest.permission.READ_PHONE_STATE)
                        add(Manifest.permission.READ_CALL_LOG)
                        add(Manifest.permission.ANSWER_PHONE_CALLS)
                        add(Manifest.permission.SEND_SMS)
                        add(Manifest.permission.READ_SMS)
                        add(Manifest.permission.RECEIVE_SMS)
                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                        add(Manifest.permission.READ_CALENDAR)
                        add(Manifest.permission.WRITE_CALENDAR)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }.toTypedArray()
                    runtimePermissionsLauncher.launch(toRequest)
                }

                val requestOverlayPermission = {
                    settingsReturnLauncher.launch(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                    )
                }

                val requestWriteSettingsPermission = {
                    settingsReturnLauncher.launch(
                        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))
                    )
                }

                val openAccessibilitySettings = {
                    runCatching { settingsReturnLauncher.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    Unit
                }

                val openNotificationListenerSettings = {
                    runCatching { settingsReturnLauncher.launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    Unit
                }

                val isDeviceAdminActive = remember(permRefreshTick, resumeTick, uiState.showSettings) {
                    MayaDeviceAdminReceiver.isDeviceAdminActive(this@MainActivity)
                }

                val requestDeviceAdmin = {
                    runCatching {
                        settingsReturnLauncher.launch(
                            MayaDeviceAdminReceiver.createEnableDeviceAdminIntent(this@MainActivity)
                        )
                    }
                    Unit
                }

                LaunchedEffect(Unit) {
                    permRefreshTick++
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    MayaMainScreen(
                        snapshot = snapshot,
                        uiState = uiState,
                        onToggleWhiteboard = viewModel::toggleWhiteboard,
                        onToggleHub = viewModel::openMayaHub,
                        onToggleSettings = viewModel::toggleSettings,
                        onTogglePersonaQuickBar = viewModel::togglePersonaQuickBar,
                        onSelectLockedPersona = viewModel::selectLockedPersona,
                        onToggleKeyboard = viewModel::toggleKeyboardInput,
                        onTypedMessageChange = viewModel::updateTypedMessage,
                        onSendTypedMessage = viewModel::sendTypedMessage,
                        onToggleMic = {
                            if (hasMicPermission()) viewModel.toggleMicrophone() else requestCorePermissions()
                        },
                        onWakeMic = {
                            if (hasMicPermission()) viewModel.wakeMicrophone() else requestCorePermissions()
                        },
                        onStopSpeaking = viewModel::stopMayaSpeaking,
                        onLaunchOverlayAndMinimize = {
                            if (Settings.canDrawOverlays(this@MainActivity)) {
                                viewModel.launchFloatingOverlay()
                                moveTaskToBack(true)
                            } else {
                                requestOverlayPermission()
                            }
                        }
                    )

                    AnimatedVisibility(
                        visible = uiState.showWhiteboard,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        WhiteboardOverlayScreen(
                            uiState = uiState,
                            studyState = studyTeacherState,
                            notes = whiteboardNotes,
                            drawCommands = whiteboardCommands,
                            onAddStudyPhotos = {
                                if (!studyTeacherState.maxReached) {
                                    pickStudyPhotosLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                            },
                            onRemoveStudyPhoto = viewModel::removeStudyPhoto,
                            onClearStudyPhotos = viewModel::clearStudyPhotos,
                            onTeachSelectedPhotos = viewModel::teachSelectedStudyPhotos,
                            onSkipRevisionQuestion = viewModel::skipStudyRevisionQuestion,
                            onEndRevisionMode = viewModel::endStudyRevisionMode,
                            onAddStroke = viewModel::addWhiteboardStroke,
                            onSelectInk = viewModel::selectWhiteboardInk,
                            onToggleEraser = viewModel::toggleWhiteboardEraser,
                            onCycleStrokeWidth = viewModel::cycleStrokeWidth,
                            onUndo = viewModel::undoWhiteboardStroke,
                            onClear = viewModel::clearWhiteboard,
                            onQueryChange = viewModel::updateWhiteboardQuery,
                            onAskMaya = viewModel::askMayaOnWhiteboard,
                            onClose = viewModel::closeWhiteboard
                        )
                    }

                    AnimatedVisibility(
                        visible = uiState.showMayaHub,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        MayaHubScreen(
                            settings = settings,
                            skills = installedSkills,
                            memories = uiState.filteredMemories ?: recentMemories,
                            notificationHistory = notificationHistory,
                            indexedDocs = indexedDocs,
                            routines = scheduledRoutines,
                            installedApps = uiState.installedApps,
                            quickShortcuts = viewModel.phoneAutomation.quickSystemShortcuts(),
                            healthSnapshot = uiState.healthSnapshot,
                            morningBriefing = uiState.morningBriefing,
                            creatorOutput = uiState.creatorOutput,
                            docQaResult = uiState.docQaResult,
                            statusBanner = uiState.hubStatusBanner ?: uiState.backupStatusMessage,
                            isBusy = uiState.isHubBusy || uiState.isBackupBusy,
                            onToggleSkill = viewModel::toggleBuiltInSkill,
                            onSearchMemories = viewModel::searchMemoriesSemantic,
                            onDeleteMemory = viewModel::deleteMemory,
                            onPickSafBackupFolder = { pickSafBackupFolderLauncher.launch(null) },
                            onExportBackup = viewModel::exportBackupToSaf,
                            onRestoreBackup = viewModel::restoreBackupFromSaf,
                            onPickOfflineVrm = { pickOfflineVrmLauncher.launch(arrayOf("*/*")) },
                            onGenerateCreatorAsset = viewModel::generateCreatorAsset,
                            onClearNotifications = viewModel::clearNotificationHistory,
                            onRefreshBriefing = viewModel::refreshMorningBriefing,
                            onAddRoutine = viewModel::addRoutine,
                            onToggleRoutine = viewModel::toggleRoutine,
                            onDeleteRoutine = viewModel::deleteRoutine,
                            onPickPdfDocument = { pickPdfDocumentLauncher.launch(arrayOf("application/pdf")) },
                            onIndexArticleUrl = viewModel::indexArticleUrl,
                            onAskDocuments = viewModel::askDocuments,
                            onDeleteDocument = viewModel::deleteIndexedDocument,
                            onLaunchApp = viewModel::launchInstalledApp,
                            onOpenShortcut = viewModel::openSystemShortcut,
                            onRefreshHealth = viewModel::refreshHealthDiagnostics,
                            onClearCrashLog = viewModel::clearCrashLog,
                            onClose = viewModel::closeMayaHub,
                            activeBrainRun = activeBrainRun,
                            brainAgentStatuses = brainAgentStatuses,
                            brainRunHistory = brainRunHistory,
                            managedIntegrations = managedIntegrations,
                            youtubeWizardState = youtubeWizardState,
                            permissionRequests = permissionRequests,
                            creatorChannels = creatorChannels,
                            creatorProjects = creatorProjects,
                            moneyLedger = moneyLedger,
                            businessClients = businessClients,
                            businessProducts = businessProducts,
                            businessOpportunities = businessOpportunities,
                            businessAffiliates = businessAffiliates,
                            preferredReplyLanguage = viewModel.preferredReplyLanguage(),
                            adaptiveEmpathyEnabled = viewModel.isAdaptiveEmpathyEnabled(),
                            onRunMasterBrainGoal = viewModel::runMasterBrainGoal,
                            onStopAllTasks = viewModel::stopAllAutonomousTasks,
                            onApprovePermission = viewModel::approvePermissionRequest,
                            onDenyPermission = viewModel::denyPermissionRequest,
                            onClearResolvedPermissions = viewModel::clearResolvedPermissions,
                            onTestIntegration = viewModel::testManagedIntegration,
                            onToggleIntegration = viewModel::toggleManagedIntegration,
                            onDisconnectIntegration = viewModel::disconnectManagedIntegration,
                            onRemoveOptionalIntegration = viewModel::removeOptionalIntegration,
                            onRestoreOptionalIntegrations = viewModel::restoreOptionalIntegrations,
                            onOpenOfficialGoogleUrl = viewModel::openOfficialGoogleUrl,
                            onSaveYouTubeCredentials = viewModel::saveYouTubeCredentials,
                            onCreateCreatorProject = viewModel::createCreatorProject,
                            onAdvanceCreatorProject = viewModel::advanceCreatorProject,
                            onToggleCreatorQuality = viewModel::toggleCreatorQualityCheck,
                            onDeleteCreatorProject = viewModel::deleteCreatorProject,
                            onUpdateMemory = viewModel::updateMemoryEntry,
                            onSetReplyLanguage = viewModel::setPreferredReplyLanguage,
                            onSetAdaptiveEmpathy = viewModel::setAdaptiveEmpathyEnabled,
                            onAddBusinessClient = viewModel::addBusinessClient,
                            onAdvanceBusinessClient = viewModel::advanceBusinessClient,
                            onDeleteBusinessClient = viewModel::deleteBusinessClient,
                            onAddBusinessProduct = viewModel::addBusinessProduct,
                            onRecordBusinessProductSale = viewModel::recordBusinessProductSale,
                            onDeleteBusinessProduct = viewModel::deleteBusinessProduct,
                            onAddBusinessOpportunity = viewModel::addBusinessOpportunity,
                            onDeleteBusinessOpportunity = viewModel::deleteBusinessOpportunity,
                            onAddBusinessAffiliate = viewModel::addBusinessAffiliate,
                            onDeleteBusinessAffiliate = viewModel::deleteBusinessAffiliate,
                            termuxStatus = termuxStatus,
                            termuxHistory = termuxHistory,
                            termuxAutoSetupState = termuxAutoSetupState,
                            termuxDependencies = termuxDependencies,
                            evaluatedRepos = evaluatedRepos,
                            selfUpgradePlans = selfUpgradePlans,
                            workspaceHealth = workspaceHealth,
                            dailyReport = latestDailyReport,
                            taskHistoryRecords = taskHistoryRecords,
                            historyQueryReply = historyQueryReply,
                            onRefreshTermux = viewModel::refreshTermuxStatus,
                            onInstallTermuxOfficial = viewModel::openTermuxInstall,
                            onGenerateTermuxScript = viewModel::generateTermuxSetupScript,
                            onRunTermuxCommand = viewModel::runTermuxCommand,
                            onRunTermuxAutoSetup = viewModel::runOneClickTermuxSetup,
                            onResetTermuxAutoSetup = viewModel::resetTermuxAutoSetup,
                            onOpenUnknownAppsSettings = viewModel::openInstallUnknownAppsSettings,
                            onRequestRunCommandPermission = {
                                runCatching {
                                    runCommandPermLauncher.launch(com.example.termux.TermuxBridge.PERM_RUN_COMMAND)
                                }.onFailure {
                                    viewModel.copyTermuxExternalAppsSnippet()
                                }
                            },
                            onLaunchTermuxApp = viewModel::launchTermuxApp,
                            onCopyExternalAppsSnippet = viewModel::copyTermuxExternalAppsSnippet,
                            onUpdateGitIdentity = viewModel::updateTermuxGitIdentity,
                            onToggleIncludeApiAddon = viewModel::setIncludeTermuxApiAddon,
                            onRequestInstallDependency = viewModel::requestInstallTermuxDependency,
                            onResetDependencyRetries = viewModel::resetTermuxDependencyRetries,
                            onInspectRepoUrl = viewModel::inspectGitHubRepo,
                            onRequestRepoIntegration = viewModel::requestRepoIntegration,
                            onToggleRepoDisabled = viewModel::toggleRepoDisabled,
                            onRemoveRepo = viewModel::removeRepo,
                            onCreateSelfUpgradePlan = viewModel::createSelfUpgradePlan,
                            onInitWorkspace = viewModel::initializeMayaWorkspace,
                            onRefreshTodayReport = viewModel::refreshTodayReport,
                            onAskHistoryQuery = viewModel::askHistoryQuery,
                            onClearTaskHistory = viewModel::clearTaskHistory
                        )
                    }

                    AnimatedVisibility(
                        visible = uiState.showSettings,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        SettingsModalScreen(
                            settings = settings,
                            snapshot = snapshot,
                            uiState = uiState,
                            isDeviceAdminActive = isDeviceAdminActive,
                            onSetDarkTheme = viewModel::setDarkThemeEnabled,
                            onSelectLockedPersona = viewModel::selectLockedPersona,
                            onSetAutoOverlay = viewModel::setAutoOverlayOnBackground,
                            onLaunchFloatingOverlay = {
                                if (Settings.canDrawOverlays(this@MainActivity)) {
                                    viewModel.closeSettings()
                                    viewModel.launchFloatingOverlay()
                                    moveTaskToBack(true)
                                } else {
                                    requestOverlayPermission()
                                }
                            },
                            onSetPermanentRainbowEdgeGlow = { enabled ->
                                if (enabled && !Settings.canDrawOverlays(this@MainActivity)) {
                                    viewModel.setPermanentRainbowEdgeGlow(true)
                                    requestOverlayPermission()
                                } else {
                                    viewModel.setPermanentRainbowEdgeGlow(enabled)
                                }
                            },
                            onSetOfflineWakeWord = { enabled ->
                                if (enabled && !hasMicPermission()) {
                                    viewModel.setOfflineWakeWordEnabled(true)
                                    requestCorePermissions()
                                } else {
                                    viewModel.setOfflineWakeWordEnabled(enabled)
                                }
                            },
                            onSetBusyMode = { enabled ->
                                if (enabled && MayaNotificationListener.instance == null) {
                                    viewModel.setBusyModeEnabled(true)
                                    openNotificationListenerSettings()
                                } else {
                                    viewModel.setBusyModeEnabled(enabled)
                                }
                            },
                            onSetStrictVoiceLock = viewModel::setStrictVoiceLockEnabled,
                            onSetAwayGuardMode = viewModel::setAwayGuardModeEnabled,
                            onSetVoiceGuardSensitivity = viewModel::setVoiceGuardSensitivity,
                            onVerifyVoiceLockPinFallback = viewModel::verifyVoiceLockPinFallback,
                            onSaveAutoUnlockPin = viewModel::saveAutoUnlockPin,
                            onClearAutoUnlockPin = viewModel::clearAutoUnlockPin,
                            onSaveEmergencyContact = viewModel::saveEmergencyContact,
                            onSaveApiKeySlots = viewModel::saveApiKeySlots,
                            onRequestDeviceAdmin = requestDeviceAdmin,
                            onOpenAccessibilitySettings = openAccessibilitySettings,
                            onOpenNotificationListenerSettings = openNotificationListenerSettings,
                            onOpenLaunchSetup = viewModel::openPermissionOnboarding,
                            onOpenHub = viewModel::openMayaHub,
                            onTotalShutdownGamingMode = viewModel::triggerTotalShutdownGamingMode,
                            onClose = viewModel::closeSettings
                        )
                    }

                    AnimatedVisibility(
                        visible = uiState.showPermissionOnboarding,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        MayaOnboardingGateScreen(
                            permissionStatus = permissionStatus,
                            enrolledSamplesCount = uiState.enrolledVoiceSamplesCount,
                            isAutoListeningVoice = uiState.isAutoListeningVoice,
                            onRequestPermissions = requestCorePermissions,
                            onRequestOverlay = requestOverlayPermission,
                            onRequestWriteSettings = requestWriteSettingsPermission,
                            onOpenAccessibility = openAccessibilitySettings,
                            onOpenNotificationListener = openNotificationListenerSettings,
                            onStartAutoVadListening = viewModel::startAutoVadEnrollment,
                            onTestVoiceMatch = viewModel::testVoiceMatch,
                            onClearVoiceSamples = viewModel::clearVoiceEnrollment,
                            onCompleteOnboarding = viewModel::completePermissionOnboarding
                        )
                    }

                    // Explicit confirmation gate for sensitive actions
                    uiState.pendingSensitiveAction?.let { pending ->
                        AlertDialog(
                            onDismissRequest = viewModel::cancelPendingAction,
                            title = { Text(pending.title) },
                            text = { Text(pending.detail) },
                            confirmButton = {
                                Button(onClick = viewModel::confirmPendingAction) { Text("Confirm") }
                            },
                            dismissButton = {
                                OutlinedButton(onClick = viewModel::cancelPendingAction) { Text("Cancel") }
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.bootAssistantFromUserLaunch()
    }

    override fun onResume() {
        super.onResume()
        resumeTickState.intValue++
        viewModel.onTermuxPackageChanged()
        if (!com.example.data.SecurePreferencesRepository(applicationContext).isManuallyKilledSync()) {
            viewModel.hideFloatingOverlay()
            MayaAssistantService.dispatchAction(
                this,
                MayaAssistantService.ACTION_APP_FOREGROUND_CHANGED,
                "foreground"
            )
            MayaEdgeOverlayService.startIfEnabled(this)
        }
    }

    override fun onDestroy() {
        packageInstallReceiver?.let {
            runCatching { unregisterReceiver(it) }
            packageInstallReceiver = null
        }
        super.onDestroy()
    }

    private fun registerTermuxInstallReceiver() {
        if (packageInstallReceiver != null) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val pkg = intent?.data?.schemeSpecificPart ?: return
                if (pkg == com.example.termux.TermuxBridge.TERMUX_PACKAGE ||
                    pkg == com.example.termux.TermuxBridge.TERMUX_API_PACKAGE
                ) {
                    viewModel.onTermuxPackageChanged(pkg)
                }
            }
        }
        packageInstallReceiver = receiver
        runCatching {
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    override fun onStop() {
        super.onStop()
        if (!com.example.data.SecurePreferencesRepository(applicationContext).isManuallyKilledSync()) {
            MayaAssistantService.dispatchAction(
                this,
                MayaAssistantService.ACTION_APP_FOREGROUND_CHANGED,
                "background"
            )
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!com.example.data.SecurePreferencesRepository(applicationContext).isManuallyKilledSync() &&
            viewModel.settings.value.autoOverlayOnBackground &&
            Settings.canDrawOverlays(this) &&
            !isFinishing
        ) {
            MayaAssistantService.dispatchAction(this, MayaAssistantService.ACTION_SHOW_OVERLAY)
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasNotificationPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun hasAllCoreRuntimePermissions(): Boolean {
        val essential = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.READ_PHONE_STATE)
            add(Manifest.permission.READ_CALL_LOG)
            add(Manifest.permission.SEND_SMS)
            add(Manifest.permission.READ_SMS)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        return essential.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasCallScreeningRoleGranted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        val rm = getSystemService(RoleManager::class.java) ?: return false
        return !rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) ||
            rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
    }
}
