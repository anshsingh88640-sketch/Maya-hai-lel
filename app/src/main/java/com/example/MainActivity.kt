package com.example

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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

    companion object {
        private const val YT_OAUTH_TAG = "MayaYouTubeOAuth"
    }

    private val viewModel: MayaViewModel by viewModels()
    private var resumeTickState = mutableIntStateOf(0)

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
                val githubTestStatus by viewModel.githubTestStatus.collectAsStateWithLifecycle()
                val isTestingGitHub by viewModel.isTestingGitHub.collectAsStateWithLifecycle()
                val githubRepos by viewModel.githubRepos.collectAsStateWithLifecycle()
                val isFetchingGitHubRepos by viewModel.isFetchingGitHubRepos.collectAsStateWithLifecycle()
                val youtubeTestStatus by viewModel.youtubeTestStatus.collectAsStateWithLifecycle()
                val isTestingYouTube by viewModel.isTestingYouTube.collectAsStateWithLifecycle()
                val githubSkillImportLog by viewModel.githubSkillImportLog.collectAsStateWithLifecycle()
                val isImportingGitHubSkill by viewModel.isImportingGitHubSkill.collectAsStateWithLifecycle()
                val evaluatedRepos by viewModel.evaluatedRepos.collectAsStateWithLifecycle()
                val selfUpgradePlans by viewModel.selfUpgradePlans.collectAsStateWithLifecycle()
                val workspaceHealth by viewModel.workspaceHealth.collectAsStateWithLifecycle()
                val latestDailyReport by viewModel.latestDailyReport.collectAsStateWithLifecycle()
                val taskHistoryRecords by viewModel.taskHistoryRecords.collectAsStateWithLifecycle()
                val historyQueryReply by viewModel.historyQueryReply.collectAsStateWithLifecycle()
                val terminalHistory by viewModel.terminalHistory.collectAsStateWithLifecycle()
                val terminalCwd by viewModel.terminalCwd.collectAsStateWithLifecycle()
                val localRuntimeSnapshot by viewModel.localRuntimeSnapshot.collectAsStateWithLifecycle()
                val workspaceFiles by viewModel.workspaceFiles.collectAsStateWithLifecycle()
                val backgroundTasks by viewModel.backgroundTasks.collectAsStateWithLifecycle()
                val autoSetupReport by viewModel.autoSetupReport.collectAsStateWithLifecycle()
                val isAutoSetupRunning by viewModel.isAutoSetupRunning.collectAsStateWithLifecycle()
                val networkUsageSnapshot by viewModel.networkUsageSnapshot.collectAsStateWithLifecycle()
                val isOfflineMode by viewModel.isOfflineMode.collectAsStateWithLifecycle()
                val deviceResources by viewModel.deviceResources.collectAsStateWithLifecycle()
                val computerUseState by viewModel.computerUseState.collectAsStateWithLifecycle()
                val selfDevAudit by viewModel.selfDevAudit.collectAsStateWithLifecycle()
                val recoveryCheckpoints by viewModel.recoveryCheckpoints.collectAsStateWithLifecycle()
                val selfDevMessage by viewModel.selfDevMessage.collectAsStateWithLifecycle()
                val ghSearchResults by viewModel.ghSearchResults.collectAsStateWithLifecycle()
                val ghDeepAnalysis by viewModel.ghDeepAnalysis.collectAsStateWithLifecycle()
                val ghWorkflows by viewModel.ghWorkflows.collectAsStateWithLifecycle()
                val ghWorkflowRuns by viewModel.ghWorkflowRuns.collectAsStateWithLifecycle()
                val ghRunArtifacts by viewModel.ghRunArtifacts.collectAsStateWithLifecycle()
                val ytServiceProbes by viewModel.ytServiceProbes.collectAsStateWithLifecycle()
                val ytAnalyticsRows by viewModel.ytAnalyticsRows.collectAsStateWithLifecycle()
                val ytComments by viewModel.ytComments.collectAsStateWithLifecycle()
                val ytPolicyAudit by viewModel.ytPolicyAudit.collectAsStateWithLifecycle()
                val ytCalendarItems by viewModel.ytCalendarItems.collectAsStateWithLifecycle()
                val sdStatus by viewModel.sdStatus.collectAsStateWithLifecycle()
                val sdStats by viewModel.sdStats.collectAsStateWithLifecycle()
                val sdConversations by viewModel.sdConversations.collectAsStateWithLifecycle()
                val sdSearchResult by viewModel.sdSearchResult.collectAsStateWithLifecycle()
                val sdBackups by viewModel.sdBackups.collectAsStateWithLifecycle()
                val sdAlertBanner by viewModel.sdAlertBanner.collectAsStateWithLifecycle()
                val selectedSdConvId by viewModel.selectedSdConvId.collectAsStateWithLifecycle()
                val selectedSdConvMessages by viewModel.selectedSdConvMessages.collectAsStateWithLifecycle()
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

                var autoContinueSpecialPerms by remember { mutableIntStateOf(0) }

                val settingsReturnLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) {
                    permRefreshTick++
                }

                val requestExactAlarmPermission = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        runCatching {
                            settingsReturnLauncher.launch(
                                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))
                            )
                        }
                    }
                    Unit
                }

                val requestIgnoreBatteryOpt = {
                    runCatching {
                        settingsReturnLauncher.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }.onFailure {
                        runCatching {
                            settingsReturnLauncher.launch(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                            )
                        }
                    }
                    Unit
                }

                val isDeviceAdminActive = remember(permRefreshTick, resumeTick, uiState.showSettings, uiState.showPermissionOnboarding) {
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

                val openNextSpecialPermission = {
                    when {
                        !Settings.canDrawOverlays(this@MainActivity) -> {
                            Toast.makeText(this@MainActivity, "Overlay permission ON kar do ✨", Toast.LENGTH_SHORT).show()
                            settingsReturnLauncher.launch(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                            )
                        }
                        !Settings.System.canWrite(this@MainActivity) -> {
                            Toast.makeText(this@MainActivity, "Modify System Settings ON kar do ✨", Toast.LENGTH_SHORT).show()
                            settingsReturnLauncher.launch(
                                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))
                            )
                        }
                        !hasExactAlarmPermission() -> {
                            Toast.makeText(this@MainActivity, "Exact Alarms permission ON kar do ✨", Toast.LENGTH_SHORT).show()
                            requestExactAlarmPermission()
                        }
                        !isBatteryOptimizationIgnored() -> {
                            Toast.makeText(this@MainActivity, "Battery Unrestricted allow kar do ✨", Toast.LENGTH_SHORT).show()
                            requestIgnoreBatteryOpt()
                        }
                        MayaAccessibilityService.instance == null -> {
                            Toast.makeText(this@MainActivity, "Maya Accessibility Service ON kar do ✨", Toast.LENGTH_SHORT).show()
                            runCatching { settingsReturnLauncher.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        }
                        MayaNotificationListener.instance == null -> {
                            Toast.makeText(this@MainActivity, "Maya Notification Access ON kar do ✨", Toast.LENGTH_SHORT).show()
                            runCatching { settingsReturnLauncher.launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                        }
                        !MayaDeviceAdminReceiver.isDeviceAdminActive(this@MainActivity) -> {
                            Toast.makeText(this@MainActivity, "Device Admin Lock enable kar do ✨", Toast.LENGTH_SHORT).show()
                            requestDeviceAdmin()
                        }
                        else -> {
                            Toast.makeText(this@MainActivity, "Saari A-to-Z permissions granted hain! 🎉", Toast.LENGTH_SHORT).show()
                        }
                    }
                    Unit
                }

                val runtimePermissionsLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    permRefreshTick++
                    if (hasMicPermission()) {
                        viewModel.startAssistantServiceSafe()
                        viewModel.wakeMicrophone()
                    }
                    if (autoContinueSpecialPerms > 0) {
                        autoContinueSpecialPerms = 0
                        openNextSpecialPermission()
                    }
                }

                val youtubeAuthLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartIntentSenderForResult()
                ) { activityResult ->
                    val resultCode = activityResult.resultCode
                    val data = activityResult.data
                    val extraKeys = data?.extras?.keySet()?.joinToString(",") ?: "none"
                    Log.i(
                        YT_OAUTH_TAG,
                        "Consent result: resultCode=$resultCode dataPresent=${data != null} extras=[$extraKeys]"
                    )
                    if (data == null) {
                        val codeText = if (resultCode == Activity.RESULT_CANCELED) "0 (RESULT_CANCELED)" else resultCode.toString()
                        val reason = "Google consent fail hua (resultCode=$codeText, data=null). " +
                            "Agar aapne khud cancel nahi kiya: OAuth consent screen me app Testing mode me ho to apna Google account 'Test users' me add karo, YouTube Data API v3 enable karo, aur Android OAuth client me package + SHA-1 match karo."
                        Log.e(YT_OAUTH_TAG, reason)
                        viewModel.onYouTubeOAuthError(reason)
                    } else {
                        val parsed = runCatching {
                            Identity.getAuthorizationClient(this@MainActivity)
                                .getAuthorizationResultFromIntent(data)
                        }
                        val authResult = parsed.getOrNull()
                        val token = authResult?.accessToken?.trim().orEmpty()
                        if (token.isNotEmpty()) {
                            Log.i(
                                YT_OAUTH_TAG,
                                "Access token mil gaya. grantedScopes=${authResult?.grantedScopes?.joinToString(" ") ?: "unknown"}"
                            )
                            viewModel.onYouTubeOAuthTokenReceived(token)
                        } else {
                            val parseError = parsed.exceptionOrNull()?.let {
                                "${it.javaClass.simpleName}: ${it.message ?: "no message"}"
                            } ?: "AuthorizationResult me accessToken empty tha (resultCode=$resultCode)"
                            Log.e(YT_OAUTH_TAG, "Token nahi mila: $parseError")
                            viewModel.onYouTubeOAuthError("Google ne access token nahi diya (resultCode=$resultCode): $parseError")
                        }
                    }
                }

                val connectYouTubeWithGoogle = {
                    val requestedScopes = listOf(
                        Scope("https://www.googleapis.com/auth/youtube"),
                        Scope("https://www.googleapis.com/auth/yt-analytics.readonly"),
                        Scope("https://www.googleapis.com/auth/drive.file"),
                        Scope("https://www.googleapis.com/auth/spreadsheets")
                    )
                    val gms = GoogleApiAvailability.getInstance()
                    val gmsStatus = gms.isGooglePlayServicesAvailable(this@MainActivity)
                    if (gmsStatus != ConnectionResult.SUCCESS) {
                        val msg = "Google Play Services unavailable (code=$gmsStatus: ${gms.getErrorString(gmsStatus)})."
                        Log.e(YT_OAUTH_TAG, msg)
                        viewModel.onYouTubeOAuthError(msg)
                    } else {
                        Log.i(
                            YT_OAUTH_TAG,
                            "Starting Google authorization. scopes=${requestedScopes.joinToString(" ") { it.toString() }}"
                        )
                        val request = AuthorizationRequest.builder()
                            .setRequestedScopes(requestedScopes)
                            .build()
                        Identity.getAuthorizationClient(this@MainActivity)
                            .authorize(request)
                            .addOnSuccessListener { result ->
                                Log.i(
                                    YT_OAUTH_TAG,
                                    "authorize() result: hasResolution=${result.hasResolution()} tokenPresent=${!result.accessToken.isNullOrBlank()} grantedScopes=${result.grantedScopes?.joinToString(" ") ?: "none"}"
                                )
                                if (result.hasResolution()) {
                                    val pi = result.pendingIntent
                                    if (pi != null) {
                                        runCatching {
                                            youtubeAuthLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                                        }.onFailure { err ->
                                            val msg = "Consent screen open nahi hua: ${err.javaClass.simpleName}: ${err.message ?: "unknown error"}"
                                            Log.e(YT_OAUTH_TAG, msg, err)
                                            viewModel.onYouTubeOAuthError(msg)
                                        }
                                    } else {
                                        val msg = "Google consent PendingIntent null aaya (hasResolution=true)."
                                        Log.e(YT_OAUTH_TAG, msg)
                                        viewModel.onYouTubeOAuthError(msg)
                                    }
                                } else {
                                    val token = result.accessToken
                                    if (!token.isNullOrBlank()) {
                                        viewModel.onYouTubeOAuthTokenReceived(token)
                                    } else {
                                        val msg = "Google authorize() ne empty token diya (hasResolution=false). grantedScopes=${result.grantedScopes?.joinToString(" ") ?: "none"}"
                                        Log.e(YT_OAUTH_TAG, msg)
                                        viewModel.onYouTubeOAuthError(msg)
                                    }
                                }
                            }
                            .addOnFailureListener { err ->
                                val statusCode = (err as? ApiException)?.statusCode
                                val msg = "Google OAuth fail hua (statusCode=${statusCode ?: "n/a"}, ${err.javaClass.simpleName}: ${err.message ?: "no message"}). Google Cloud me package + SHA-1 Android OAuth client aur OAuth consent screen check karo."
                                Log.e(YT_OAUTH_TAG, msg, err)
                                viewModel.onYouTubeOAuthError(msg)
                            }
                    }
                    Unit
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

                val pickSdMemoryFolderLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocumentTree()
                ) { treeUri ->
                    if (treeUri != null) viewModel.onSdMemoryFolderPicked(treeUri)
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
                        hasExactAlarms = hasExactAlarmPermission(),
                        hasBatteryUnrestricted = isBatteryOptimizationIgnored(),
                        hasAccessibility = MayaAccessibilityService.instance != null,
                        hasNotificationListener = MayaNotificationListener.instance != null,
                        hasDeviceAdmin = MayaDeviceAdminReceiver.isDeviceAdminActive(this@MainActivity),
                        hasCallScreeningRole = hasCallScreeningRoleGranted()
                    )
                }

                val allRuntimePermissionsArray = remember {
                    buildList {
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
                        add(Manifest.permission.ACCESS_COARSE_LOCATION)
                        add(Manifest.permission.READ_CALENDAR)
                        add(Manifest.permission.WRITE_CALENDAR)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }.toTypedArray()
                }

                val requestCorePermissions = {
                    autoContinueSpecialPerms = 0
                    runtimePermissionsLauncher.launch(allRuntimePermissionsArray)
                }

                val grantAllPermissions = {
                    if (!hasAllCoreRuntimePermissions()) {
                        autoContinueSpecialPerms = 1
                        runtimePermissionsLauncher.launch(allRuntimePermissionsArray)
                    } else {
                        openNextSpecialPermission()
                    }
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

                var hasAutoPromptedOnLaunch by rememberSaveable { mutableStateOf(false) }

                LaunchedEffect(Unit) {
                    permRefreshTick++
                    if (!hasAutoPromptedOnLaunch && !hasAllCoreRuntimePermissions()) {
                        hasAutoPromptedOnLaunch = true
                        autoContinueSpecialPerms = 0
                        runtimePermissionsLauncher.launch(allRuntimePermissionsArray)
                    }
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
                            evaluatedRepos = evaluatedRepos,
                            selfUpgradePlans = selfUpgradePlans,
                            workspaceHealth = workspaceHealth,
                            dailyReport = latestDailyReport,
                            taskHistoryRecords = taskHistoryRecords,
                            historyQueryReply = historyQueryReply,
                            githubSkillImportLog = githubSkillImportLog,
                            isImportingGitHubSkill = isImportingGitHubSkill,
                            onImportSkillFromGitHub = viewModel::importSkillFromGitHubRepo,
                            onAbsorbRepo = viewModel::absorbGitHubRepo,
                            onDeleteSkill = viewModel::deleteSkill,
                            onExportSkillsBackup = viewModel::exportSkillsLibraryBackup,
                            onInspectRepoUrl = viewModel::inspectGitHubRepo,
                            onRequestRepoIntegration = viewModel::requestRepoIntegration,
                            onToggleRepoDisabled = viewModel::toggleRepoDisabled,
                            onRemoveRepo = viewModel::removeRepo,
                            onCreateSelfUpgradePlan = viewModel::createSelfUpgradePlan,
                            onInitWorkspace = viewModel::initializeMayaWorkspace,
                            onRefreshTodayReport = viewModel::refreshTodayReport,
                            onAskHistoryQuery = viewModel::askHistoryQuery,
                            onClearTaskHistory = viewModel::clearTaskHistory,
                            terminalHistory = terminalHistory,
                            terminalCwd = terminalCwd,
                            localRuntimeSnapshot = localRuntimeSnapshot,
                            workspaceFiles = workspaceFiles,
                            backgroundTasks = backgroundTasks,
                            autoSetupReport = autoSetupReport,
                            isAutoSetupRunning = isAutoSetupRunning,
                            onExecuteTerminalCommand = viewModel::executeLocalTerminalCommand,
                            onProbeLocalRuntime = viewModel::probeLocalRuntime,
                            onScaffoldLocalProject = viewModel::scaffoldLocalProject,
                            onRefreshWorkspaceFiles = viewModel::refreshWorkspaceFiles,
                            onRunAutoSetup = viewModel::runSequentialAutoSetup,
                            onCancelBackgroundTasks = viewModel::cancelLocalBackgroundTasks,
                            networkUsage = networkUsageSnapshot,
                            onSetProviderModelOverride = viewModel::setProviderModelOverride,
                            onSaveYouTubeClientSecret = viewModel::saveYouTubeClientSecret,
                            ghSearchResults = ghSearchResults,
                            ghDeepAnalysis = ghDeepAnalysis,
                            ghWorkflows = ghWorkflows,
                            ghWorkflowRuns = ghWorkflowRuns,
                            ghRunArtifacts = ghRunArtifacts,
                            onSearchGhRepos = viewModel::searchGitHubRepositories,
                            onDeepAnalyzeGhRepo = viewModel::deepAnalyzeGitHubRepo,
                            onLoadGhActionsInfo = viewModel::loadGitHubActionsInfo,
                            onLoadGhRunArtifacts = viewModel::loadGitHubRunArtifacts,
                            onRerunGhFailedJobs = viewModel::rerunGitHubFailedJobs,
                            ytServiceProbes = ytServiceProbes,
                            ytAnalyticsRows = ytAnalyticsRows,
                            ytComments = ytComments,
                            ytPolicyAudit = ytPolicyAudit,
                            ytCalendarItems = ytCalendarItems,
                            onProbeYtServices = viewModel::probeYouTubeGoogleServices,
                            onFetchYtAnalytics28d = viewModel::fetchYouTubeAnalytics28d,
                            onFetchYtComments = viewModel::fetchYouTubeComments,
                            onExportYtSheet = viewModel::exportYouTubeSheetReport,
                            onRunYtPolicyCheck = viewModel::runYouTubePolicyCheck,
                            onAddYtCalendarItem = viewModel::addYouTubeCalendarItem,
                            computerUseState = computerUseState,
                            onCuObserve = viewModel::observeComputerUseScreen,
                            onCuRunAction = viewModel::runComputerUseAction,
                            onCuClearLog = viewModel::clearComputerUseLog,
                            isOfflineMode = isOfflineMode,
                            deviceResources = deviceResources,
                            onToggleOfflineMode = viewModel::setOfflineMode,
                            onRefreshDeviceResources = viewModel::refreshDeviceResources,
                            onResetUsageCounters = viewModel::resetDataUsageCounters,
                            selfDevAudit = selfDevAudit,
                            recoveryCheckpoints = recoveryCheckpoints,
                            selfDevMessage = selfDevMessage,
                            onRefreshSelfDevAudit = viewModel::refreshSelfDevAudit,
                            onCreateCheckpoint = viewModel::createSelfDevCheckpoint,
                            onGenerateSandboxModule = viewModel::generateSelfDevModule,
                            onRollbackCheckpoint = viewModel::rollbackSelfDevCheckpoint,
                            sdStatus = sdStatus,
                            sdStats = sdStats,
                            sdConversations = sdConversations,
                            sdSearchResult = sdSearchResult,
                            sdBackups = sdBackups,
                            sdAlertBanner = sdAlertBanner,
                            selectedSdConvId = selectedSdConvId,
                            selectedSdConvMessages = selectedSdConvMessages,
                            onPickSdFolder = { pickSdMemoryFolderLauncher.launch(null) },
                            onRefreshSdStatus = viewModel::refreshSdMemoryStatus,
                            onSyncSdQueue = viewModel::syncSdMemoryQueue,
                            onVerifySdIntegrity = viewModel::verifySdMemoryIntegrity,
                            onCompressSdOld = viewModel::compressSdMemoryArchives,
                            onBackupSdNow = viewModel::createSdMemoryBackup,
                            onRestoreSdBackup = viewModel::restoreSdMemoryBackup,
                            onExportSdJson = viewModel::exportSdMemoryJson,
                            onSearchSdOffline = viewModel::searchSdMemory,
                            onSelectSdConversation = viewModel::selectSdConversation,
                            onDeleteSdConversation = viewModel::deleteSdConversation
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
                            githubTestStatus = githubTestStatus,
                            isTestingGitHub = isTestingGitHub,
                            githubRepos = githubRepos,
                            isFetchingGitHubRepos = isFetchingGitHubRepos,
                            onSaveGitHubConfig = viewModel::saveGitHubConfig,
                            onTestGitHubConnection = viewModel::testGitHubConnection,
                            onFetchGitHubRepos = viewModel::fetchMyGitHubRepos,
                            onSelectGitHubRepo = viewModel::selectDefaultGitHubRepo,
                            youtubeApiKey = viewModel.youTubeApiClient.getSavedDataApiKey(),
                            youtubeClientId = viewModel.youTubeApiClient.getSavedOAuthClientId(),
                            youtubeAccessToken = viewModel.youTubeApiClient.getSavedOAuthAccessToken(),
                            youtubeStatus = youtubeTestStatus,
                            isTestingYouTube = isTestingYouTube,
                            onConnectYouTubeGoogle = connectYouTubeWithGoogle,
                            onSaveYouTubeApi = viewModel::saveYouTubeApiSettings,
                            onTestYouTubeConnection = viewModel::testYouTubeAndLearnAnalytics,
                            onGrantAllPermissions = grantAllPermissions,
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
                        val rtSnap by viewModel.runtimeBootstrapSnapshot.collectAsStateWithLifecycle()
                        MayaOnboardingGateScreen(
                            permissionStatus = permissionStatus,
                            enrolledSamplesCount = uiState.enrolledVoiceSamplesCount,
                            isAutoListeningVoice = uiState.isAutoListeningVoice,
                            onRequestPermissions = requestCorePermissions,
                            onRequestOverlay = requestOverlayPermission,
                            onRequestWriteSettings = requestWriteSettingsPermission,
                            onRequestExactAlarms = requestExactAlarmPermission,
                            onRequestBatteryUnrestricted = requestIgnoreBatteryOpt,
                            onRequestDeviceAdmin = requestDeviceAdmin,
                            onGrantAllPermissions = grantAllPermissions,
                            onOpenAccessibility = openAccessibilitySettings,
                            onOpenNotificationListener = openNotificationListenerSettings,
                            onStartAutoVadListening = viewModel::startAutoVadEnrollment,
                            onTestVoiceMatch = viewModel::testVoiceMatch,
                            onClearVoiceSamples = viewModel::clearVoiceEnrollment,
                            onCompleteOnboarding = viewModel::completePermissionOnboarding,
                            runtimeSnapshot = rtSnap,
                            onInstallInternalRuntime = viewModel::installInternalRuntimeWithConsent,
                            onRecoverInternalRuntime = viewModel::recoverInternalRuntime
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
            add(Manifest.permission.ANSWER_PHONE_CALLS)
            add(Manifest.permission.SEND_SMS)
            add(Manifest.permission.READ_SMS)
            add(Manifest.permission.RECEIVE_SMS)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.READ_CALENDAR)
            add(Manifest.permission.WRITE_CALENDAR)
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

    private fun hasExactAlarmPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = getSystemService(AlarmManager::class.java) ?: return true
        return am.canScheduleExactAlarms()
    }

    private fun isBatteryOptimizationIgnored(): Boolean {
        val pm = getSystemService(PowerManager::class.java) ?: return true
        return pm.isIgnoringBatteryOptimizations(packageName)
    }
}
