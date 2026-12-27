package com.example.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.example.MainActivity
import com.example.data.MayaSettingsData
import com.example.data.SecurePreferencesRepository
import com.example.db.MayaMemoryRepository
import com.example.engines.CreatorFocusRoutineEngine
import com.example.engines.CreatorMediaEngine
import com.example.engines.DocsAndFilesEngine
import com.example.engines.FreePublicApisClient
import com.example.engines.MayaAccessibilityService
import com.example.engines.MayaCommsEngine
import com.example.engines.MayaNotificationListener
import com.example.engines.OnDeviceMlKitEngine
import com.example.engines.SchedulerFocusEngine
import com.example.engines.UtilityEngine
import com.example.engines.VisionEngine
import com.example.model.MayaRuntimeBus
import com.example.model.WhiteboardDrawCommand
import com.example.data.MayaWorkspaceManager
import com.example.github.GitHubSkillManager
import com.example.service.MayaAssistantService
import com.example.youtube.YouTubeApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class HybridRouteResult(
    val replyText: String,
    val usedOnlineCloud: Boolean
)

/**
 * Master Offline-First Hybrid Action Router executing all 10 real Android Engines +
 * Real 100% Offline FFmpeg YouTube Roast Studio + ML Kit Offline Translator:
 * - 100% OFFLINE: Device controls, WhatsApp Text & Voice Notes (Method A + Method B),
 *   YouTube Ad-Free Auto-Play, Calls, SMS, Notifications, Alarms, Vault, Expenses, Mobile Notes,
 *   .docx/.xlsx/.pdf creation, Auto-Scroll (7s), Brightness, Torch, Volume, FFmpeg Roast Studio, ML Kit Translate.
 * - ONLINE: Live Web Search (News/Weather/Cricket/Trends), Screen/Camera Vision, Dynamic Whiteboard,
 *   Roast Scripts, YouTube Viral Metadata, Background GitHub/Vercel Coder, and Gemini Aoede Conversations.
 */
class MayaToolRouter(
    private val context: Context,
    private val scope: CoroutineScope,
    private val memoryRepo: MayaMemoryRepository,
    private val geminiRest: GeminiRestClient,
    private val commsEngine: MayaCommsEngine,
    private val visionEngine: VisionEngine,
    private val creatorMediaEngine: CreatorMediaEngine,
    private val docsEngine: DocsAndFilesEngine,
    private val schedulerFocusEngine: SchedulerFocusEngine,
    private val utilityEngine: UtilityEngine,
    private val mlKitEngine: OnDeviceMlKitEngine = OnDeviceMlKitEngine(),
    private val getSettings: () -> MayaSettingsData,
    private val onSpeakOutLoud: (String) -> Unit,
    private val onStopMayaNow: () -> Unit,
    private val onSynthesizeVoiceNote: suspend (String, File) -> Boolean = { _, _ -> false },
    private val onSpeakOnSpeaker: (String) -> Unit = { _ -> }
) {
    private val chainAbortFlag = AtomicBoolean(false)
    private val prefsRepo by lazy { SecurePreferencesRepository(context.applicationContext) }
    private val creatorFocusRoutine by lazy {
        CreatorFocusRoutineEngine(context.applicationContext, prefsRepo)
    }
    private val gitHubSkillManager by lazy {
        GitHubSkillManager(
            prefsRepo = prefsRepo,
            memoryRepo = memoryRepo,
            workspace = MayaWorkspaceManager(context.applicationContext)
        )
    }
    private val youTubeApiClient by lazy { YouTubeApiClient(prefsRepo) }
    private val freePublicApis by lazy { FreePublicApisClient() }
    private val apiIntelligence by lazy {
        com.example.ai.intelligence.ApiIntelligenceManager(context.applicationContext)
    }

    fun abortAllRunningActions(): String {
        chainAbortFlag.set(true)
        MayaAccessibilityService.instance?.stopAutoScroll()
        onStopMayaNow()
        return "Sab kuch rok diya gaya hai Ansh! Auto-scroll, macro chains, aur speech stopped."
    }

    /**
     * Executes a Gemini Live `toolCall` and returns a concise result string for `toolResponse`.
     */
    suspend fun executeToolCall(name: String, args: JSONObject): String {
        val settings = getSettings()
        val snap = MayaRuntimeBus.snapshot.value
        val stayInApp = args.optBoolean("stayInApp", false)
        var usedExternalApp = false

        val result: String = when (name) {
            // ==================== ENGINE 1: ACCESSIBILITY UI AGENT ====================
            "open_app" -> {
                usedExternalApp = false // User asked to open an app; honor stayInApp
                val appName = args.optString("appName")
                MayaAccessibilityService.instance?.openApp(appName)
                    ?: "Please enable Maya AI Universal Agent in Android Accessibility Settings first."
            }
            "click_ui_element" -> {
                usedExternalApp = !stayInApp
                val target = args.optString("targetTextOrDesc")
                MayaAccessibilityService.instance?.clickUiElement(target)
                    ?: "Accessibility Agent is disabled. Enable it in Settings."
            }
            "type_into_field" -> {
                usedExternalApp = !stayInApp
                val text = args.optString("text")
                val hint = args.optString("fieldHint").ifBlank { null }
                val pressSend = args.optBoolean("pressSend", false)
                MayaAccessibilityService.instance?.typeIntoField(text, hint, pressSend)
                    ?: "Accessibility Agent is disabled."
            }
            "scroll_screen" -> {
                val dir = args.optString("direction", "DOWN")
                val autoLoop = args.optBoolean("autoLoop", false)
                val interval = args.optInt("intervalSec", 8)
                MayaAccessibilityService.instance?.scrollScreen(dir, autoLoop, interval)
                    ?: "Accessibility Agent is disabled."
            }
            "launch_split_screen" -> {
                val app1 = args.optString("app1")
                val app2 = args.optString("app2")
                MayaAccessibilityService.instance?.launchSplitScreen(app1, app2)
                    ?: "Accessibility Agent is disabled."
            }
            "app_auto_context" -> {
                MayaAccessibilityService.instance?.getUiHierarchySummary(30)
                    ?: "Accessibility Agent is disabled."
            }
            "system_toggles", "control_device" -> {
                val action = args.optString("action")
                val value = if (args.has("value") && !args.isNull("value")) args.optInt("value") else null
                MayaAccessibilityService.instance?.systemToggles(action, value)
                    ?: executeFallbackSystemToggle(action)
            }

            // ==================== ENGINE 2: WHATSAPP, CALLS & NOTIFICATIONS ====================
            "incoming_call_action" -> {
                when (args.optString("action").lowercase(Locale.ROOT)) {
                    "answer", "uthao", "pick" -> commsEngine.answerCall()
                    "speaker" -> commsEngine.answerOnSpeaker()
                    "silence", "silent" -> commsEngine.silenceRinger()
                    "ignore" -> commsEngine.ignoreCall()
                    "end", "cut", "reject", "decline" -> commsEngine.endCall()
                    else -> "Unknown call action."
                }
            }
            "make_phone_call", "make_call" -> {
                commsEngine.makePhoneCall(args.optString("contactName"))
            }
            "send_sms" -> {
                commsEngine.sendSms(args.optString("contactName"), args.optString("message"))
            }
            "read_unread_sms" -> {
                commsEngine.readUnreadSms(args.optInt("limit", 5))
            }
            "whatsapp_action", "send_whatsapp" -> {
                usedExternalApp = !stayInApp
                val contact = args.optString("contactName")
                val actType = args.optString("actionType", "message")
                val payload = args.optString("payload")
                if (actType.contains("voice_note", ignoreCase = true) || actType.contains("audio", ignoreCase = true)) {
                    val voiceDir = File(context.cacheDir, "voice_notes").apply { mkdirs() }
                    val outAudio = File(voiceDir, "maya_vn_${System.currentTimeMillis()}.wav")
                    val synthesized = onSynthesizeVoiceNote(payload, outAudio)
                    commsEngine.sendWhatsAppVoiceNote(
                        contactName = contact,
                        messageText = payload,
                        synthesizedAudioFile = if (synthesized) outAudio else null,
                        preferLiveMicHold = !synthesized,
                        onSpeakForMicHoldFallback = onSpeakOnSpeaker
                    )
                } else {
                    val photoUri = if (actType.contains("photo", ignoreCase = true)) {
                        docsEngine.getLatestGalleryPhotoUri()
                    } else null
                    commsEngine.whatsappAction(contact, actType, payload, photoUri)
                }
            }
            "whatsapp_voice_note" -> {
                usedExternalApp = !stayInApp
                val contact = args.optString("contactName")
                val message = args.optString("message")
                val preferMicHold = args.optBoolean("preferLiveMicHold", false)
                val voiceDir = File(context.cacheDir, "voice_notes").apply { mkdirs() }
                val outAudio = File(voiceDir, "maya_vn_${System.currentTimeMillis()}.wav")
                val synthesized = if (!preferMicHold) {
                    onSynthesizeVoiceNote(message, outAudio)
                } else false
                commsEngine.sendWhatsAppVoiceNote(
                    contactName = contact,
                    messageText = message,
                    synthesizedAudioFile = if (synthesized) outAudio else null,
                    preferLiveMicHold = preferMicHold || !synthesized,
                    onSpeakForMicHoldFallback = onSpeakOnSpeaker
                )
            }
            "youtube_play_adfree", "play_youtube" -> {
                usedExternalApp = false // Stay in YouTube so the video keeps playing
                creatorMediaEngine.playYouTubeVideoAdFree(args.optString("query"))
            }
            "mobile_notes_app" -> {
                usedExternalApp = !stayInApp
                docsEngine.sendToMobileNotesApp(
                    title = args.optString("title", "Maya AI Note"),
                    body = args.optString("body")
                )
            }
            "notification_hub" -> {
                when (args.optString("action").lowercase(Locale.ROOT)) {
                    "read_recent" -> {
                        val msgs = MayaNotificationListener.getRecentMessages(6)
                        if (msgs.isEmpty()) "No recent WhatsApp/Instagram/Telegram/Gmail notifications."
                        else msgs.joinToString("\n") { "[${it.appName}] ${it.sender}: ${it.text}" }
                    }
                    "reply" -> MayaNotificationListener.replyToSender(
                        args.optString("senderName"),
                        args.optString("replyText")
                    )
                    "away_on" -> {
                        val r = MayaNotificationListener.setAwayMode(
                            enabled = true,
                            durationMinutes = args.optInt("durationMinutes", 180),
                            reason = args.optString("reason", "busy")
                        )
                        com.example.data.SecurePreferencesRepository(context).setBusyModeEnabled(true)
                        MayaRuntimeBus.update { it.copy(isAwayModeActive = true) }
                        r
                    }
                    "away_off" -> {
                        val r = MayaNotificationListener.setAwayMode(enabled = false)
                        com.example.data.SecurePreferencesRepository(context).setBusyModeEnabled(false)
                        MayaRuntimeBus.update { it.copy(isAwayModeActive = false) }
                        r
                    }
                    "away_summary" -> MayaNotificationListener.buildSpokenBusySummary()
                    else -> "Unknown notification action."
                }
            }

            // ==================== ENGINE 3: DYNAMIC INTERACTIVE WHITEBOARD ====================
            "whiteboard_control", "open_study_mode" -> {
                val act = args.optString("action").ifBlank { "open_study_photos" }
                val topic = args.optString("topic")
                if (act.equals("open_study_photos", ignoreCase = true) && topic.isBlank()) {
                    MayaRuntimeBus.requestOpenStudyTeacher()
                    "15-Photo Study Teacher & Whiteboard opened!"
                } else {
                    handleWhiteboardTool(
                        action = act,
                        topic = topic,
                        commandsJson = args.optString("commandsJson"),
                        apiKey = settings.geminiApiKey
                    )
                }
            }

            // ==================== ENGINE 4: ON-DEMAND SCREEN & CAMERA VISION ====================
            "analyze_screen" -> {
                val req = args.optString("request", "Explain what is on screen in Hinglish")
                val exec = args.optBoolean("executeAction", false)
                usedExternalApp = exec && !stayInApp
                visionEngine.analyzeCurrentScreen(settings.geminiApiKey, req, exec)
            }
            "capture_camera_vision" -> {
                val question = args.optString("question", "What do you see in front of the camera?")
                val front = args.optBoolean("useFrontCamera", false)
                visionEngine.captureCameraAndAnalyze(settings.geminiApiKey, question, front)
            }
            "inspect_clipboard" -> {
                visionEngine.inspectClipboardSafely(settings.geminiApiKey)
            }

            // ==================== ENGINE 5: YOUTUBE CREATOR & MUSIC ====================
            "launch_roast_studio" -> {
                "Offline FFmpeg Video Editor was removed in Stage 4 to keep Maya light and fast. You can still generate scripts with YouTube Creator mode!"
            }
            "youtube_roast_studio" -> {
                creatorMediaEngine.generateRoastScriptAndExport(
                    apiKey = settings.geminiApiKey,
                    topicOrAutoTrending = args.optString("topic"),
                    exportFormat = args.optString("exportFormat", "docx")
                )
            }
            "youtube_automation" -> {
                when (args.optString("action").lowercase(Locale.ROOT)) {
                    "skip_ad" -> creatorMediaEngine.skipYouTubeAdNow()
                    "clean_downloads" -> {
                        usedExternalApp = !stayInApp
                        creatorMediaEngine.cleanYouTubeDownloads(args.optInt("count", 1))
                    }
                    else -> creatorMediaEngine.skipYouTubeAdNow()
                }
            }
            "mood_music_and_playback" -> {
                when (args.optString("action").lowercase(Locale.ROOT)) {
                    "control_playback" -> creatorMediaEngine.controlPlayback(args.optString("playbackCommand", "toggle"))
                    else -> {
                        usedExternalApp = !stayInApp
                        creatorMediaEngine.playMoodMusic(
                            mood = snap.mood,
                            customQuery = args.optString("query"),
                            platform = args.optString("platform", "spotify")
                        )
                    }
                }
            }

            // ==================== ENGINE 6: GITHUB ACTIONS BRIDGE (IN SKILL ACADEMY) ====================
            "build_web_app_github_vercel" -> {
                "Old AutoCoder push was replaced in Stage 4. Open Settings -> Skill Academy -> GitHub Build to approve diffs and trigger GitHub Actions safely on a feature branch."
            }

            // ==================== ENGINE 7: REAL OFFICE FILES, GMAIL & GALLERY ====================
            "create_office_file" -> {
                val format = args.optString("format", "docx").lowercase(Locale.ROOT)
                val fileName = args.optString("fileName", "Maya_Doc")
                val title = args.optString("title", fileName)
                val content = args.optString("content")
                val shareContact = args.optString("shareWhatsAppContact")

                val file = when (format) {
                    "xlsx" -> {
                        val lines = content.lines().filter { it.isNotBlank() }
                        val parsed = lines.map { line ->
                            val sep = if (line.contains("|")) "|" else ","
                            line.split(sep).map { it.trim() }
                        }
                        val headers = parsed.firstOrNull() ?: listOf("Item", "Value")
                        val rows = if (parsed.size > 1) parsed.drop(1) else emptyList()
                        docsEngine.createXlsxFile(fileName, title, headers, rows)
                    }
                    "pdf" -> docsEngine.createPdfFile(fileName, title, content)
                    "md" -> docsEngine.createTextFile(fileName, content, isMarkdown = true)
                    "txt" -> docsEngine.createTextFile(fileName, content, isMarkdown = false)
                    else -> docsEngine.createDocxFile(fileName, title, content)
                }

                if (shareContact.isNotBlank()) {
                    usedExternalApp = !stayInApp
                    val uri = docsEngine.getShareUriForFile(file)
                    commsEngine.whatsappAction(shareContact, "share_file", title, uri)
                }
                "Created ${file.name} in Downloads/MayaAI/ (${file.length()} bytes)."
            }
            "compose_gmail" -> {
                docsEngine.composeGmail(
                    recipientEmail = args.optString("recipientEmail"),
                    subject = args.optString("subject"),
                    body = args.optString("body")
                )
            }
            "gallery_manager" -> {
                when (args.optString("action").lowercase(Locale.ROOT)) {
                    "share_latest_photo" -> {
                        val uri = docsEngine.getLatestGalleryPhotoUri()
                            ?: return "No gallery photos found (or Photos permission needed)."
                        usedExternalApp = !stayInApp
                        commsEngine.whatsappAction(args.optString("contactName"), "share_photo", "", uri)
                    }
                    "delete_screenshots" -> {
                        docsEngine.deleteLatestScreenshots(args.optInt("count", 5))
                    }
                    else -> "Unknown gallery action."
                }
            }

            // ==================== ENGINE 8: ROOM MEMORY, VAULT, EXPENSES & MACROS ====================
            "memory_and_vault" -> {
                when (args.optString("action").lowercase(Locale.ROOT)) {
                    "save_memory" -> {
                        memoryRepo.saveMemory(
                            category = args.optString("categoryOrTitle", "general"),
                            content = args.optString("contentOrQuery")
                        )
                        "Saved to Maya's permanent memory!"
                    }
                    "recall_memory" -> {
                        val list = memoryRepo.recallMemories(args.optString("contentOrQuery"))
                        if (list.isEmpty()) "No matching memories found yet."
                        else list.joinToString("\n") { "[${it.category}] ${it.content}" }
                    }
                    "save_important" -> {
                        memoryRepo.saveImportant(
                            title = args.optString("categoryOrTitle", "Important"),
                            content = args.optString("contentOrQuery")
                        )
                        "Locked safely into Ansh's Important Vault!"
                    }
                    "list_important" -> {
                        val items = memoryRepo.getAllImportant()
                        if (items.isEmpty()) "Your Important Vault is empty right now, Ansh."
                        else items.joinToString("\n") { "• ${it.title}: ${it.content}" }
                    }
                    else -> "Unknown memory action."
                }
            }
            "expense_tracker" -> {
                when (args.optString("action").lowercase(Locale.ROOT)) {
                    "log" -> {
                        val amt = args.optDouble("amount", 0.0)
                        val cat = args.optString("category", "General")
                        val note = args.optString("note", cat)
                        val saved = memoryRepo.logExpense(amt, cat, note)
                        val total = memoryRepo.getMonthlyTotal(saved.yearMonth)
                        "Logged ₹${saved.amount} for ${saved.category} (${saved.note}). This month's total: ₹$total."
                    }
                    "export_xlsx" -> {
                        val (ym, list) = memoryRepo.getExpensesForCurrentMonth()
                        val rows = list.map {
                            listOf(it.dateIso, it.category, it.note, String.format(Locale.US, "%.2f", it.amount))
                        }
                        val total = list.sumOf { it.amount }
                        val allRows = rows + listOf(listOf("", "TOTAL", "", String.format(Locale.US, "%.2f", total)))
                        val file = docsEngine.createXlsxFile(
                            fileName = "Ansh_Expenses_$ym",
                            sheetName = "Expenses $ym",
                            headers = listOf("Date", "Category", "Note", "Amount (INR)"),
                            rows = allRows
                        )
                        "Exported ${list.size} expenses (Total ₹$total) to ${file.absolutePath}!"
                    }
                    else -> {
                        val (ym, list) = memoryRepo.getExpensesForCurrentMonth()
                        val total = list.sumOf { it.amount }
                        "Expenses for $ym: ${list.size} entries totaling ₹$total."
                    }
                }
            }
            "macro_chain_runner" -> {
                when (args.optString("action").lowercase(Locale.ROOT)) {
                    "abort_all" -> abortAllRunningActions()
                    "save_macro" -> {
                        val nameM = args.optString("macroName", "My Routine")
                        val steps = args.optString("stepsCsv").split(";").map { it.trim() }.filter { it.isNotEmpty() }
                        memoryRepo.saveMacro(nameM, steps)
                        "Saved macro '$nameM' with ${steps.size} steps!"
                    }
                    "run_macro" -> {
                        val found = memoryRepo.findMacroSteps(args.optString("macroName"))
                            ?: return "Macro '${args.optString("macroName")}' not found."
                        runSequentialCommandChain(found.second)
                    }
                    "run_chain" -> {
                        val steps = args.optString("stepsCsv").split(";").map { it.trim() }.filter { it.isNotEmpty() }
                        runSequentialCommandChain(steps)
                    }
                    else -> "Unknown macro action."
                }
            }

            // ==================== ENGINE 9: FOCUS LOCK, ALARMS, REMINDERS & CALENDAR ====================
            "scheduler_and_calendar" -> {
                when (args.optString("action").lowercase(Locale.ROOT)) {
                    "set_alarm" -> schedulerFocusEngine.setAlarm(
                        args.optInt("hour", 7),
                        args.optInt("minute", 0),
                        args.optString("label", "Maya Alarm")
                    )
                    "set_timer" -> schedulerFocusEngine.setCountdownTimer(
                        args.optInt("delaySeconds", 60),
                        args.optString("label", "Maya Timer")
                    )
                    "voice_reminder" -> schedulerFocusEngine.scheduleExactVoiceReminder(
                        args.optInt("delaySeconds", 60),
                        args.optString("label", "Ansh reminder time!")
                    )
                    "calendar_event" -> {
                        val startMs = System.currentTimeMillis() + args.optInt("delaySeconds", 3600) * 1000L
                        schedulerFocusEngine.createCalendarEvent(
                            title = args.optString("label", "Ansh Event"),
                            startMillis = startMs,
                            durationMinutes = args.optInt("durationMinutes", 60)
                        )
                    }
                    else -> "Unknown scheduler action."
                }
            }
            "focus_lock" -> {
                val enable = args.optBoolean("enable", true)
                val res = if (enable) {
                    schedulerFocusEngine.enableFocusLock(args.optInt("minutes", 45))
                } else {
                    schedulerFocusEngine.disableFocusLock()
                }
                MayaRuntimeBus.update { it.copy(isFocusLockActive = SchedulerFocusEngine.isFocusLockActive()) }
                res
            }

            // ==================== ENGINE 10: MAPS, GPS, UPI, LIVE INFO & CODE RED ====================
            "maps_and_location" -> {
                when (args.optString("action").lowercase(Locale.ROOT)) {
                    "navigate" -> utilityEngine.startMapsNavigation(args.optString("queryOrDestination"))
                    "nearby" -> utilityEngine.findNearbyPlaces(args.optString("queryOrDestination"))
                    "share_live_location" -> {
                        usedExternalApp = !stayInApp
                        utilityEngine.shareLiveLocation(
                            contactName = args.optString("contactName"),
                            viaWhatsApp = args.optBoolean("viaWhatsApp", true)
                        )
                    }
                    else -> "Unknown maps action."
                }
            }
            "upi_payment_helper" -> {
                // Always stay on UPI PIN screen for manual PIN entry!
                utilityEngine.initiateUpiPayment(
                    receiverNameOrVpa = args.optString("receiver"),
                    amountInr = args.optDouble("amount", 0.0),
                    note = args.optString("note", "Payment"),
                    preferredApp = args.optString("preferredApp")
                )
            }
            "live_info_search" -> {
                utilityEngine.fetchLiveInfo(args.optString("query"), settings.geminiApiKey)
            }
            "code_red_emergency", "trigger_sos" -> {
                utilityEngine.executeCodeRed(settings.emergencyContact)
            }
            "activate_creator_focus_mode" -> {
                val enable = args.optBoolean("enable", true)
                if (enable) creatorFocusRoutine.activateEditingMode()
                else creatorFocusRoutine.deactivateEditingMode()
            }
            "second_brain_recall" -> {
                val query = args.optString("query").trim()
                recallFromSecondBrain(query)
            }
            "github_trigger_workflow" -> {
                val repoArg = args.optString("repo").trim()
                val workflowArg = args.optString("workflowFile").trim()
                val inputsArg = args.optString("inputsJson").ifBlank { "{}" }
                val res = gitHubSkillManager.triggerWorkflow(
                    repo = repoArg,
                    workflowFile = workflowArg,
                    inputsJson = inputsArg
                )
                res.message
            }
            "youtube_automation_workflow" -> {
                val topic = args.optString("topic").trim().ifBlank { "Trending AI Tech Short" }
                val format = args.optString("format", "shorts").trim()
                val mode = args.optString("mode", "generate").trim()
                val privacyStatus = args.optString("privacyStatus", "private").trim()
                val workflowFile = args.optString("workflowFile", "youtube-automation.yml").trim()
                val res = gitHubSkillManager.triggerYouTubeAutomation(
                    topic = topic,
                    format = format,
                    mode = mode,
                    privacyStatus = privacyStatus,
                    workflowFile = workflowFile
                )
                if (res.success) {
                    scope.launch(Dispatchers.IO) {
                        var polls = 0
                        while (polls < 12) {
                            delay(25_000L)
                            polls++
                            val st = gitHubSkillManager.checkLatestWorkflowRunStatus(
                                repo = res.repoFullName,
                                workflowFile = res.workflowFile
                            )
                            if (st.success && st.status == "completed") {
                                MayaRuntimeBus.update {
                                    it.copy(liveSubtitle = st.message, lastAutonomousAction = "youtube_workflow_done")
                                }
                                onSpeakOutLoud(st.message)
                                break
                            }
                        }
                    }
                    "${res.message} Jaise hi '$topic' ($format) ready hoga, main bol ke bata dungi!"
                } else {
                    res.message
                }
            }
            "youtube_workflow_status" -> {
                gitHubSkillManager.checkLatestWorkflowRunStatus(
                    repo = args.optString("repo"),
                    workflowFile = args.optString("workflowFile")
                ).message
            }
            "youtube_channel_analytics" -> {
                youTubeApiClient.fetchChannelAnalytics(
                    channelId = args.optString("channelId")
                ).summaryMessage
            }
            "github_list_repos" -> {
                val limit = args.optInt("limit", 8)
                gitHubSkillManager.listUserRepos(limit).fold(
                    onSuccess = { repos ->
                        if (repos.isEmpty()) "Tumhare GitHub account mein koi repo nahi mila."
                        else "Tumhare recent GitHub repos:\n" + repos.joinToString("\n") { r ->
                            "• ${r.fullName} (${if (r.isPrivate) "Private" else "Public"}, ${r.defaultBranch})"
                        }
                    },
                    onFailure = { err -> err.message ?: "GitHub repos fetch fail hua." }
                )
            }
            "social_smart_reply" -> {
                val sendNow = args.optBoolean("sendNow", false)
                val userHint = args.optString("userHint").trim()
                val recent = MayaNotificationListener.getRecentMessages(5)
                val target = recent.firstOrNull {
                    it.packageName.contains("whatsapp", true) || it.packageName.contains("instagram", true)
                } ?: recent.firstOrNull()
                if (target == null) {
                    "Abhi koi WhatsApp ya Instagram message notification nahi mila. Notification Access Settings mein check kar lo."
                } else {
                    val history = MayaNotificationListener.getConversationHistory(target.packageName, target.sender)
                        .takeLast(5)
                        .joinToString("\n")
                    val draftedReply = if (settings.geminiApiKey.isNotBlank()) {
                        val prompt = """
                            You are drafting a short, natural human reply on ${target.appName} to "${target.sender}".
                            Recent chat context:
                            $history
                            Latest message: "${target.text}"
                            User instruction: ${userHint.ifBlank { "Reply warmly, naturally, and concisely in Hinglish matching their tone." }}
                            Rules (humanizer): No robotic phrases, no hashtags, no quotation marks, max 1-2 short natural sentences. Return ONLY the reply text.
                        """.trimIndent()
                        geminiRest.generateText(settings.geminiApiKey, prompt, expectJson = false)
                            .getOrNull()
                            ?.trim()
                            ?.removeSurrounding("\"")
                            ?.take(220)
                            ?.takeIf { it.isNotBlank() }
                    } else null
                    val finalReply = draftedReply ?: "Haan bhai, message mil gaya — thodi der mein detail mein baat karta hoon."
                    if (sendNow && target.supportsInlineReply) {
                        MayaNotificationListener.replyToRecord(target, finalReply)
                    } else if (!target.supportsInlineReply) {
                        "[${target.appName}] ${target.sender} ka message: \"${target.text}\". Draft reply: \"$finalReply\" (inline reply unavailable)."
                    } else {
                        "[${target.appName}] ${target.sender} bola: \"${target.text}\". Draft reply ready: \"$finalReply\". Bhejne ke liye bolo 'haan bhej do'."
                    }
                }
            }
            "free_api_weather" -> freePublicApis.getWeather(args.optString("city", "Patna"))
            "free_api_currency" -> freePublicApis.convertCurrency(
                amount = args.optDouble("amount", 1.0),
                from = args.optString("from", "USD"),
                to = args.optString("to", "INR")
            )
            "free_api_dictionary" -> freePublicApis.defineWord(args.optString("word"))
            "free_api_wiki" -> freePublicApis.getWikiSummary(args.optString("topic"))
            "free_api_country" -> freePublicApis.getCountryInfo(args.optString("country"))
            "free_api_crypto" -> freePublicApis.getCryptoPrice(args.optString("coin", "bitcoin"))
            "free_api_joke" -> freePublicApis.getRandomJoke()
            "free_api_tech_news" -> freePublicApis.getTopTechNews(args.optInt("limit", 5))
            "free_api_advice" -> freePublicApis.getRandomAdvice()
            "free_api_fact" -> freePublicApis.getFunFact()
            "api_intelligence_stats" -> apiIntelligence.formatStatsSummary()
            "api_intelligence_search" -> {
                val q = args.optString("query", "")
                val cat = args.optString("category", "")
                val matches = apiIntelligence.findBestApisForIntent(q, categoryHint = cat, limit = 5)
                if (matches.isEmpty()) {
                    "Koi matching keyless HTTPS API nahi mili for '$q'."
                } else {
                    matches.joinToString("\n") { m ->
                        "• [${m.status.name}] ${m.name} (${m.category}, ${m.latencyMs}ms): ${m.url} — ${m.description}"
                    }
                }
            }
            "api_intelligence_call" -> {
                val target = args.optString("api_id_or_url", "")
                val res = apiIntelligence.executeSafeGet(target)
                if (res.success) {
                    "${res.apiName.ifBlank { res.url }} (HTTP ${res.httpCode}, ${res.latencyMs}ms${if (res.fromCache) ", cached" else ""}): ${res.bodySnippet.take(500)}"
                } else {
                    "API call failed: ${res.error}"
                }
            }
            "api_intelligence_probe" -> {
                val id = args.optString("api_id", "")
                val res = apiIntelligence.probeApiHealth(id)
                if (res.success) {
                    "Probe OK ✓ ${res.apiName} (HTTP ${res.httpCode}, ${res.latencyMs}ms, json=${res.isJson})"
                } else {
                    "Probe FAILED: ${res.error}"
                }
            }

            else -> "Unknown tool: $name"
        }

        // AUTO-RETURN TO MAYA FOCUS RULE:
        // After completing an external-app task, automatically bring Maya or floating overlay back
        // unless the user explicitly asked to stay inside that app.
        if (usedExternalApp && !stayInApp) {
            scope.launch(Dispatchers.Main) {
                delay(2200)
                restoreMayaFocus()
            }
        }

        return result
    }

    private suspend fun recallFromSecondBrain(query: String): String {
        val matches = memoryRepo.querySecondBrainNatural(query)
        if (matches.isEmpty()) {
            return "Babu, Second Brain mein abhi tak is query se milta koi copied link ya screenshot save nahi hai. Jaise hi kuch copy ya screenshot karoge main automatically yaad rakh lungi!"
        }
        val top = matches.first()
        // If top match has a URL or text, copy it back to clipboard and optionally open link if asked
        val lower = query.lowercase(Locale.ROOT)
        if (top.entryType == "CLIPBOARD") {
            runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val textToCopy = top.uriString.ifBlank { top.content }
                cm?.setPrimaryClip(ClipData.newPlainText("Maya Second Brain", textToCopy))
            }
            if (top.uriString.startsWith("http", ignoreCase = true) &&
                (lower.contains("khol") || lower.contains("open") || lower.contains("dikha") || lower.contains("show"))
            ) {
                runCatching {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(top.uriString)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                }
            }
        } else if (top.entryType == "SCREENSHOT" && top.uriString.isNotBlank() &&
            (lower.contains("khol") || lower.contains("open") || lower.contains("dikha") || lower.contains("show"))
        ) {
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(top.uriString), "image/*")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(intent)
            }
        }

        val summaryLines = matches.take(3).mapIndexed { idx, item ->
            "${idx + 1}. [${item.entryType} • ${item.dateLabel}] ${item.content.take(120)}"
        }.joinToString("\n")
        return "Mil gaya babu! (${top.dateLabel}): ${top.content.take(140)}\n$summaryLines"
    }

    /**
     * Backward-compatible wrapper returning plain text for macro chains.
     */
    suspend fun tryHandleDirectCommand(userText: String): String? =
        routeHybridCommand(userText)?.replyText

    /**
     * OFFLINE-FIRST HYBRID INTENT ROUTER:
     * - Routes ALL device controls, WhatsApp Text + Voice Notes (Method A + Method B),
     *   YouTube Ad-Free Auto-Play, Calls, SMS, Notifications, Brightness, Auto-Scroll (7s),
     *   Alarms, Vault, Expenses, Mobile Notes, and Office Files 100% OFFLINE (zero API quota).
     * - Routes ONLY Live Web Info (google_search), Screen/Camera Vision, Dynamic Whiteboard,
     *   YouTube Roast Studio, and Background GitHub/Vercel Coder to the single Gemini v1beta REST key.
     * - Returns null for regular daily conversations so Qwen3-1.7B handles them 100% OFFLINE!
     */
    suspend fun routeHybridCommand(userText: String): HybridRouteResult? {
        val raw = userText.trim()
        if (raw.isEmpty()) return null
        val lower = raw.lowercase(Locale.ROOT)

        // ==================== 100% OFFLINE CRITICAL CONTROLS ====================

        // Emergency Abort ("Sab kuch ruk jao" / Hindi Devanagari)
        if (lower.contains("sab kuch ruk") || lower == "ruk jao" || lower == "abort all" ||
            lower == "stop scrolling" || raw.contains("सब कुछ रुक") || raw.contains("रुक जाओ")
        ) {
            return HybridRouteResult(abortAllRunningActions(), usedOnlineCloud = false)
        }

        // Secret Code Red Macro (English + Hindi)
        if (lower.contains("code red") || raw.contains("कोड रेड")) {
            return HybridRouteResult(executeToolCall("code_red_emergency", JSONObject()), usedOnlineCloud = false)
        }

        // JARVIS Autonomous #1 — Creator Focus Routine ("Maya editing mode" / "editing mode off")
        if (lower.contains("editing mode") || lower.contains("creator mode") || lower.contains("creator focus") ||
            raw.contains("एडिटिंग मोड")
        ) {
            val disable = lower.contains("off") || lower.contains("band") || lower.contains("stop") || lower.contains("khatam")
            return HybridRouteResult(
                executeToolCall("activate_creator_focus_mode", JSONObject().put("enable", !disable)),
                usedOnlineCloud = false
            )
        }

        // JARVIS Autonomous #3 — Clipboard & Screenshot Second Brain Recall ("parso raat jo link copy kiya tha wo dikha")
        val isSecondBrainRecall = (lower.contains("copy kiya") || lower.contains("copied") || lower.contains("clipboard") ||
            lower.contains("second brain") ||
            ((lower.contains("parso") || lower.contains("kal") || lower.contains("last night") || lower.contains("pichla")) &&
                (lower.contains("link") || lower.contains("screenshot") || lower.contains("url"))) ||
            (lower.contains("screenshot") && (lower.contains("dikha") || lower.contains("bata") || lower.contains("find") || lower.contains("show"))))
        if (isSecondBrainRecall && !lower.contains("delete") && !lower.contains("clean")) {
            return HybridRouteResult(
                executeToolCall("second_brain_recall", JSONObject().put("query", raw)),
                usedOnlineCloud = false
            )
        }

        // Incoming Call Voice Controls (uthao / speaker / silent / ignore / cut)
        if (lower.contains("call utha") || lower == "uthao" || lower == "pick up" || lower.contains("answer call")) {
            val action = if (lower.contains("speaker")) "speaker" else "answer"
            return HybridRouteResult(executeToolCall("incoming_call_action", JSONObject().put("action", action)), false)
        }
        if (lower.contains("speaker par") || lower.contains("speaker on")) {
            return HybridRouteResult(executeToolCall("incoming_call_action", JSONObject().put("action", "speaker")), false)
        }
        if (lower.contains("call cut") || lower.contains("cut kar do") || lower.contains("reject call") || lower.contains("end call")) {
            return HybridRouteResult(executeToolCall("incoming_call_action", JSONObject().put("action", "end")), false)
        }
        if (lower.contains("ignore call") || lower.contains("call ignore")) {
            return HybridRouteResult(executeToolCall("incoming_call_action", JSONObject().put("action", "ignore")), false)
        }

        // ==================== 100% OFFLINE WHATSAPP VOICE MESSAGE (AUDIO NOTE) ====================
        val isWhatsApp = lower.contains("whatsapp") || lower.contains("whats app") || raw.contains("व्हाट्सएप") || raw.contains("वाट्सएप")
        val isVoiceNoteReq = lower.contains("voice message") || lower.contains("audio note") ||
            lower.contains("voice note") || lower.contains("bol ke bhej") || lower.contains("bolke bhej") ||
            lower.contains("awaz bhej") || lower.contains("aawaz bhej") ||
            raw.contains("वॉइस मैसेज") || raw.contains("ऑडियो नोट") || raw.contains("बोल के भेज")

        if (isVoiceNoteReq) {
            val (contact, msg) = extractWhatsAppContactAndMessage(raw)
            if (contact.isNotBlank() && msg.isNotBlank()) {
                val preferMic = lower.contains("mic hold") || lower.contains("live record") || lower.contains("green voice")
                val res = executeToolCall(
                    "whatsapp_voice_note",
                    JSONObject()
                        .put("contactName", contact)
                        .put("message", msg)
                        .put("preferLiveMicHold", preferMic)
                )
                return HybridRouteResult(res, usedOnlineCloud = false)
            }
        }

        // 100% OFFLINE WHATSAPP TEXT / CALL
        if (isWhatsApp) {
            if (lower.contains("video call")) {
                val contact = extractSimpleContactAfter(raw, listOf("par", "pe", "to", "ko"))
                if (contact.isNotBlank()) {
                    return HybridRouteResult(
                        executeToolCall("whatsapp_action", JSONObject().put("contactName", contact).put("actionType", "video_call")),
                        usedOnlineCloud = false
                    )
                }
            }
            if (lower.contains("voice call") || lower.contains("call")) {
                val contact = extractSimpleContactAfter(raw, listOf("par", "pe", "to", "ko"))
                if (contact.isNotBlank()) {
                    return HybridRouteResult(
                        executeToolCall("whatsapp_action", JSONObject().put("contactName", contact).put("actionType", "voice_call")),
                        usedOnlineCloud = false
                    )
                }
            }
            val (contact, msg) = extractWhatsAppContactAndMessage(raw)
            if (contact.isNotBlank() && msg.isNotBlank()) {
                return HybridRouteResult(
                    executeToolCall(
                        "whatsapp_action",
                        JSONObject().put("contactName", contact).put("actionType", "message").put("payload", msg)
                    ),
                    usedOnlineCloud = false
                )
            }
        }

        // ==================== 100% OFFLINE YOUTUBE AD-FREE AUTO-PLAY FIRST VIDEO ====================
        val isYouTube = lower.contains("youtube") || lower.contains("yt ") || raw.contains("यूट्यूब")
        val isPlayCmd = lower.contains("bajao") || lower.contains("play") || lower.contains("chalao") ||
            lower.contains("sunao") || lower.contains("lagao") || raw.contains("बजाओ") || raw.contains("चलाओ") || raw.contains("सुनाओ")
        if (isYouTube && lower.contains("skip ad")) {
            return HybridRouteResult(executeToolCall("youtube_automation", JSONObject().put("action", "skip_ad")), false)
        }
        if (isYouTube && (lower.contains("download") && (lower.contains("delete") || lower.contains("clean") || lower.contains("hatao")))) {
            return HybridRouteResult(executeToolCall("youtube_automation", JSONObject().put("action", "clean_downloads").put("count", 1)), false)
        }
        if (isYouTube && isPlayCmd && !lower.contains("roast")) {
            val songQuery = extractYouTubePlayQuery(raw)
            return HybridRouteResult(
                executeToolCall("youtube_play_adfree", JSONObject().put("query", songQuery)),
                usedOnlineCloud = false
            )
        }
        if (!isYouTube && (lower.contains("gaana bajao") || lower.contains("song play") || lower.contains("spotify par") || lower.contains("music chalao"))) {
            val songQuery = extractYouTubePlayQuery(raw)
            val platform = if (lower.contains("spotify")) "spotify" else "youtube"
            return HybridRouteResult(
                executeToolCall(
                    "mood_music_and_playback",
                    JSONObject().put("action", "play_mood_music").put("query", songQuery).put("platform", platform)
                ),
                usedOnlineCloud = false
            )
        }
        if (lower == "next song" || lower == "agla gaana" || lower == "pause music" || lower == "resume music") {
            val cmd = when {
                lower.contains("next") || lower.contains("agla") -> "next"
                lower.contains("pause") -> "pause"
                else -> "play"
            }
            return HybridRouteResult(
                executeToolCall("mood_music_and_playback", JSONObject().put("action", "control_playback").put("playbackCommand", cmd)),
                usedOnlineCloud = false
            )
        }

        // ==================== 100% OFFLINE DEVICE CONTROLS ====================

        // Auto-Scroll (7s hands-free reels/shorts loop) & Single Scrolls
        if (lower.contains("auto scroll") || lower.contains("reels scroll") || lower.contains("apne aap scroll")) {
            return HybridRouteResult(
                executeToolCall("scroll_screen", JSONObject().put("direction", "DOWN").put("autoLoop", true).put("intervalSec", 7)),
                usedOnlineCloud = false
            )
        }
        if (lower == "scroll down" || lower == "niche scroll karo" || lower == "neeche scroll") {
            return HybridRouteResult(executeToolCall("scroll_screen", JSONObject().put("direction", "DOWN")), false)
        }
        if (lower == "scroll up" || lower == "upar scroll karo") {
            return HybridRouteResult(executeToolCall("scroll_screen", JSONObject().put("direction", "UP")), false)
        }
        if (lower == "go back" || lower == "back jao" || lower == "piche jao") {
            return HybridRouteResult(executeToolCall("scroll_screen", JSONObject().put("direction", "BACK")), false)
        }
        if (lower == "go home" || lower == "home screen" || lower == "home jao") {
            return HybridRouteResult(executeToolCall("scroll_screen", JSONObject().put("direction", "HOME")), false)
        }

        // Offline Brightness Control
        if (lower.contains("brightness") || raw.contains("ब्राइटनेस")) {
            val pct = Regex("(\\d{1,3})").find(raw)?.groupValues?.get(1)?.toIntOrNull()
            val act = when {
                lower.contains("full") || lower.contains("max") -> "brightness_max"
                lower.contains("min") || lower.contains("zero") || lower.contains("low") -> "brightness_down"
                lower.contains("badha") || lower.contains("up") || lower.contains("high") -> "brightness_up"
                lower.contains("kam") || lower.contains("down") -> "brightness_down"
                else -> "brightness"
            }
            val obj = JSONObject().put("action", act)
            if (pct != null) obj.put("value", pct.coerceIn(0, 100))
            return HybridRouteResult(executeToolCall("system_toggles", obj), false)
        }

        // Offline Torch / Flashlight (English + Hindi)
        if (lower.contains("torch on") || lower.contains("flash on") || lower.contains("flashlight on") ||
            raw.contains("टॉर्च ऑन") || raw.contains("टॉर्च चालू") || raw.contains("फ्लैश ऑन")
        ) {
            return HybridRouteResult(executeToolCall("system_toggles", JSONObject().put("action", "torch_on")), false)
        }
        if (lower.contains("torch off") || lower.contains("flash off") || lower.contains("flashlight off") ||
            raw.contains("टॉर्च ऑफ") || raw.contains("टॉर्च बंद") || raw.contains("फ्लैश बंद")
        ) {
            return HybridRouteResult(executeToolCall("system_toggles", JSONObject().put("action", "torch_off")), false)
        }

        // Offline Volume Controls (English + Hindi)
        if (lower.contains("volume up") || lower.contains("awaz badha") ||
            raw.contains("वॉल्यूम बढ़ा") || raw.contains("आवाज बढ़ा")
        ) {
            return HybridRouteResult(executeToolCall("system_toggles", JSONObject().put("action", "volume_up")), false)
        }
        if (lower.contains("volume down") || lower.contains("awaz kam") ||
            raw.contains("वॉल्यूम कम") || raw.contains("आवाज कम")
        ) {
            return HybridRouteResult(executeToolCall("system_toggles", JSONObject().put("action", "volume_down")), false)
        }
        if (lower.contains("volume full") || lower.contains("volume max")) {
            return HybridRouteResult(executeToolCall("system_toggles", JSONObject().put("action", "volume_max")), false)
        }
        if (lower.contains("mute") || lower.contains("silent kar") || raw.contains("साइलेंट")) {
            return HybridRouteResult(executeToolCall("system_toggles", JSONObject().put("action", "volume_mute")), false)
        }

        // Offline Screenshot & Battery
        if (lower.contains("screenshot") || raw.contains("स्क्रीनशॉट")) {
            if (lower.contains("delete") || lower.contains("clean") || lower.contains("hatao")) {
                return HybridRouteResult(executeToolCall("gallery_manager", JSONObject().put("action", "delete_screenshots").put("count", 5)), false)
            }
            return HybridRouteResult(executeToolCall("system_toggles", JSONObject().put("action", "screenshot")), false)
        }
        if (lower.contains("battery temp") || lower.contains("battery kitni") || raw.contains("बैटरी")) {
            return HybridRouteResult(executeToolCall("system_toggles", JSONObject().put("action", "battery_check")), false)
        }

        // Offline Notification Reader & Omnichannel Busy/Away Mode
        if (lower.contains("busy mode on") || lower.contains("away mode on") || lower.contains("main busy hoon")) {
            return HybridRouteResult(executeToolCall("notification_hub", JSONObject().put("action", "away_on").put("durationMinutes", 180)), false)
        }
        if (lower.contains("busy mode off") || lower.contains("away mode off") || lower.contains("main free ho gaya")) {
            val summary = executeToolCall("notification_hub", JSONObject().put("action", "away_off"))
            return HybridRouteResult(summary, false)
        }
        if (lower.contains("notification") && (lower.contains("padho") || lower.contains("read") || lower.contains("batao"))) {
            return HybridRouteResult(executeToolCall("notification_hub", JSONObject().put("action", "read_recent")), false)
        }

        // Offline Unread SMS & Send SMS
        if (lower.contains("unread sms") || lower.contains("sms padho") || lower.contains("messages padho")) {
            return HybridRouteResult(executeToolCall("read_unread_sms", JSONObject().put("limit", 5)), false)
        }
        if (lower.contains("sms bhej") || lower.startsWith("send sms")) {
            val (contact, msg) = extractWhatsAppContactAndMessage(raw)
            if (contact.isNotBlank() && msg.isNotBlank()) {
                return HybridRouteResult(executeToolCall("send_sms", JSONObject().put("contactName", contact).put("message", msg)), false)
            }
        }

        // Offline Alarm / Timer / Focus Lock
        if (lower.contains("alarm") || raw.contains("अलार्म")) {
            val timeMatch = Regex("(\\d{1,2})(?::(\\d{2}))?").find(raw)
            if (timeMatch != null) {
                val hr = timeMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 23) ?: 7
                val min = timeMatch.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: 0
                return HybridRouteResult(
                    executeToolCall(
                        "scheduler_and_calendar",
                        JSONObject().put("action", "set_alarm").put("hour", hr).put("minute", min).put("label", "Maya Offline Alarm")
                    ),
                    false
                )
            }
        }
        if (lower.contains("focus lock") || lower.contains("padhai mode")) {
            val enable = !lower.contains("off") && !lower.contains("band")
            val mins = Regex("(\\d{1,3})").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 45
            return HybridRouteResult(
                executeToolCall("focus_lock", JSONObject().put("enable", enable).put("minutes", mins)),
                false
            )
        }

        // Offline Direct Phone Call ("call mummy" / "mummy ko call karo" / "कॉल करो")
        if (!isWhatsApp && (lower.startsWith("call ") || lower.contains("ko call") || raw.contains("कॉल करो") || raw.contains("फ़ोन लगा"))) {
            val cleanedContact = raw
                .replace(Regex("(?i)\\b(call|ko|karo|laga|do|please|maya)\\b"), "")
                .replace("कॉल करो", "")
                .replace("को कॉल", "")
                .replace("फ़ोन लगाओ", "")
                .trim()
            if (cleanedContact.isNotBlank()) {
                return HybridRouteResult(executeToolCall("make_phone_call", JSONObject().put("contactName", cleanedContact)), false)
            }
        }

        // Offline Mobile Notes App (`ACTION_SEND` -> Google Keep / Notes)
        if (lower.contains("notes mein likho") || lower.contains("note banao") || lower.contains("keep mein save") || lower.startsWith("save note")) {
            val noteBody = raw
                .replace(Regex("(?i)(notes mein likho|note banao|keep mein save karo|save note|ki)"), "")
                .trim()
                .ifEmpty { raw }
            return HybridRouteResult(
                executeToolCall("mobile_notes_app", JSONObject().put("title", "Ansh Note").put("body", noteBody)),
                false
            )
        }

        // Offline Word (.docx) / Excel (.xlsx) / PDF (.pdf) creation
        if ((lower.contains("docx") || lower.contains("word file") || lower.contains("pdf") || lower.contains("excel")) &&
            (lower.contains("banao") || lower.contains("create") || lower.contains("export")) &&
            !lower.contains("expense")
        ) {
            val fmt = when {
                lower.contains("pdf") -> "pdf"
                lower.contains("excel") || lower.contains("xlsx") -> "xlsx"
                else -> "docx"
            }
            val title = raw.replace(Regex("(?i)(docx|word file|pdf|excel|banao|create|export|file)"), "").trim().ifEmpty { "Maya_Document" }
            return HybridRouteResult(
                executeToolCall(
                    "create_office_file",
                    JSONObject().put("format", fmt).put("fileName", title.take(28)).put("title", title).put("content", raw)
                ),
                false
            )
        }

        // Offline Important Vault Save ("Ye important hai ...") & Recall
        if (lower.startsWith("ye important hai") || (lower.contains("important vault") && !lower.contains("kya"))) {
            val content = raw.replace(Regex("(?i)ye important hai[:,-]?"), "").trim().ifEmpty { raw }
            return HybridRouteResult(
                executeToolCall(
                    "memory_and_vault",
                    JSONObject().put("action", "save_important").put("categoryOrTitle", "Ansh Note").put("contentOrQuery", content)
                ),
                false
            )
        }
        if (lower.contains("kya important") || lower.contains("important bataya")) {
            return HybridRouteResult(executeToolCall("memory_and_vault", JSONObject().put("action", "list_important")), false)
        }

        // Offline Expense Logger ("250 ka petrol", "120 ka khana") & Excel Export
        if (lower.contains("expense") && (lower.contains("excel") || lower.contains("xlsx") || lower.contains("export"))) {
            return HybridRouteResult(executeToolCall("expense_tracker", JSONObject().put("action", "export_xlsx")), false)
        }
        val expenseRegex = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:rs|rupaye|rupees|ka|ki)?\\s+([a-zA-Z\\s]{2,25})")
        if (lower.contains(" ka ") && expenseRegex.containsMatchIn(lower) &&
            !lower.contains("call") && !lower.contains("baje")
        ) {
            val match = expenseRegex.find(lower)
            if (match != null) {
                val amt = match.groupValues[1].toDoubleOrNull() ?: 0.0
                val cat = match.groupValues[2].trim().replaceFirstChar { it.uppercase() }
                if (amt > 0) {
                    return HybridRouteResult(
                        executeToolCall(
                            "expense_tracker",
                            JSONObject().put("action", "log").put("amount", amt).put("category", cat).put("note", raw)
                        ),
                        false
                    )
                }
            }
        }

        // Offline Maps Navigation
        if (lower.contains("navigate to") || lower.contains("rasta dikhao") || lower.contains("maps par le chalo")) {
            val dest = raw.replace(Regex("(?i)(navigate to|rasta dikhao|maps par le chalo|ka|ke liye)"), "").trim()
            if (dest.isNotBlank()) {
                return HybridRouteResult(
                    executeToolCall("maps_and_location", JSONObject().put("action", "navigate").put("queryOrDestination", dest)),
                    false
                )
            }
        }

        // Offline Quick Open App (English + Hindi "खोलो")
        if ((lower.startsWith("open ") && lower.split(" ").size <= 3) || raw.contains("खोलो")) {
            val app = if (raw.contains("खोलो")) {
                raw.replace("खोलो", "").replace("ऐप", "").trim()
            } else {
                raw.substringAfter(" ").trim()
            }
            if (app.isNotBlank()) {
                return HybridRouteResult(
                    executeToolCall("open_app", JSONObject().put("appName", app).put("stayInApp", true)),
                    false
                )
            }
        }

        // Offline FFmpeg Video Editor was removed in Stage 4 cleanup to shrink APK size & speed up builds.

        // 3B. 15-Photo Interactive Study Teacher ("Padhai karni hai" / "Photo se padhao" / "Study teacher")
        if (lower.contains("padhai karni") ||
            lower.contains("padhai karna") ||
            lower.contains("study teacher") ||
            lower.contains("photo se padha") ||
            lower.contains("notes padha") ||
            lower.contains("study photos") ||
            raw.contains("पढ़ाई करनी")
        ) {
            MayaRuntimeBus.requestOpenStudyTeacher()
            bringMainActivityToFront()
            return HybridRouteResult(
                replyText = "Chalo padhai karte hain Ansh! Study Teacher Whiteboard khol diya hai — 1 se 15 tak apni book ya notes ki photos select karo, main ek-ek page aasan Hinglish mein samjhaungi aur phir voice Q&A revision bhi lungi!",
                usedOnlineCloud = false
            )
        }

        // 4. Offline ML Kit Hindi <-> English Translation (ZERO API quota)
        if ((lower.contains("translate") || lower.contains("anuvad")) && !lower.contains("screen")) {
            val toHindi = lower.contains("hindi") || lower.contains("हिंदी")
            val textToTranslate = raw
                .replace(Regex("(?i)\\b(translate|anuvad|karo|into|to|in|hindi|english|mein|ko|please|maya)\\b"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (textToTranslate.isNotBlank()) {
                val translated = mlKitEngine.translateOffline(textToTranslate, toHindi = toHindi)
                return HybridRouteResult(
                    replyText = "Offline Translation: $translated",
                    usedOnlineCloud = false
                )
            }
        }

        // 5. Offline ML Kit QR & Barcode Scanner (ZERO API quota)
        if (lower.contains("qr scan") || lower.contains("scan qr") || lower.contains("qr code") ||
            lower.contains("barcode scan") || lower.contains("scan barcode") || raw.contains("क्यूआर")
        ) {
            return HybridRouteResult(
                replyText = visionEngine.scanBarcodeOrQrOffline(),
                usedOnlineCloud = false
            )
        }

        // 6. Offline ML Kit Devanagari + Latin OCR (Screen or Photo -> Clipboard, ZERO API quota)
        if (lower.contains("offline ocr") || lower.contains("text nikalo") || lower.contains("extract text") ||
            lower.contains("screenshot se text") || lower.contains("photo se text") ||
            lower.contains("ocr karo") || raw.contains("टेक्स्ट निकालो")
        ) {
            val fromScreen = lower.contains("screen") || lower.contains("screenshot") || raw.contains("स्क्रीन")
            return HybridRouteResult(
                replyText = visionEngine.extractTextOffline(fromScreen = fromScreen),
                usedOnlineCloud = false
            )
        }

        // ==================== ONLINE-ONLY TRIGGERS (SINGLE GEMINI v1beta REST KEY) ====================

        // Whiteboard Voice Close (offline) vs Open & Explain (online Gemini dynamic diagrams)
        if (lower.contains("samajh gaya") && (lower.contains("band") || lower.contains("close"))) {
            return HybridRouteResult(executeToolCall("whiteboard_control", JSONObject().put("action", "close")), false)
        }
        if (lower.contains("whiteboard") && (lower.contains("samjha") || lower.contains("explain") || lower.contains("draw") || lower.contains("diagram"))) {
            return HybridRouteResult(
                executeToolCall("whiteboard_control", JSONObject().put("action", "open_and_explain").put("topic", raw)),
                usedOnlineCloud = true
            )
        }

        // On-Demand Screen Vision (Android 15 MediaProjection + ML Kit + Gemini v1beta)
        if (lower.contains("screen dekh") || lower.contains("screen par kya") || lower.contains("read screen") ||
            lower.contains("screen summarize") || lower.contains("screen translate")
        ) {
            return HybridRouteResult(
                executeToolCall("analyze_screen", JSONObject().put("request", raw).put("executeAction", lower.contains("click") || lower.contains("tap"))),
                usedOnlineCloud = true
            )
        }

        // On-Demand Camera Vision (CameraX + ML Kit + Gemini v1beta)
        if (lower.contains("camera se dekh") || lower.contains("camera khol") || lower.contains("ye kya hai dekh") ||
            lower.contains("scan this") || lower.contains("photo dekh")
        ) {
            val front = lower.contains("front") || lower.contains("selfie")
            return HybridRouteResult(
                executeToolCall("capture_camera_vision", JSONObject().put("question", raw).put("useFrontCamera", front)),
                usedOnlineCloud = true
            )
        }

        // Clipboard Link Safety Inspector
        if (lower.contains("clipboard") && (lower.contains("check") || lower.contains("safe") || lower.contains("inspect") || lower.contains("padho"))) {
            return HybridRouteResult(executeToolCall("inspect_clipboard", JSONObject()), usedOnlineCloud = true)
        }

        // Background GitHub & Vercel Auto-Coder (Locked until optional GitHub PAT)
        if (lower.contains("website banao") || lower.contains("web app banao") || lower.contains("github par") || lower.contains("vercel deploy")) {
            return HybridRouteResult(
                executeToolCall("build_web_app_github_vercel", JSONObject().put("projectIdea", raw)),
                usedOnlineCloud = true
            )
        }

        // YouTube Roast Script Writer (Live Viral India Trends via google_search)
        if (lower.contains("roast script") || lower.contains("roast banao") || lower.contains("trending roast")) {
            return HybridRouteResult(
                executeToolCall("youtube_roast_studio", JSONObject().put("topic", raw)),
                usedOnlineCloud = true
            )
        }

        // ==================== FREE NO-KEY PUBLIC APIS (from public-apis/public-apis) ====================
        // Zero AI quota & instant live JSON over HTTPS!

        // 1. Open-Meteo Weather (defaults to Patna, works for any city)
        if (lower.contains("weather") || lower.contains("mausam") || raw.contains("मौसम")) {
            val cityMatch = Regex("(?i)(?:in|of|at|ka|ki|mein)\\s+([A-Za-z][A-Za-z\\s]{2,28})$").find(raw)
                ?.groupValues?.get(1)
                ?.replace(Regex("(?i)\\b(weather|mausam|today|aaj|kaisa|hai|batao|live|now|please)\\b"), "")
                ?.trim()
                ?.takeIf { it.length >= 3 }
                ?: "Patna"
            return HybridRouteResult(
                executeToolCall("free_api_weather", JSONObject().put("city", cityMatch)),
                usedOnlineCloud = true
            )
        }

        // 2. Frankfurter Currency Conversion (e.g., "10 USD to INR", "dollar rate")
        val fxRegex = Regex("(?i)(\\d+(?:\\.\\d+)?)?\\s*\\b(usd|eur|gbp|jpy|inr|cad|aud|sgd|aed)\\b\\s*(?:to|in|mein|=|se)\\s*\\b(usd|eur|gbp|jpy|inr|cad|aud|sgd|aed)\\b")
        fxRegex.find(raw)?.let { m ->
            val amt = m.groupValues[1].toDoubleOrNull() ?: 1.0
            val from = m.groupValues[2].uppercase(Locale.ROOT)
            val to = m.groupValues[3].uppercase(Locale.ROOT)
            return HybridRouteResult(
                executeToolCall("free_api_currency", JSONObject().put("amount", amt).put("from", from).put("to", to)),
                usedOnlineCloud = true
            )
        }
        if (lower.contains("dollar rate") || lower.contains("usd rate") || lower.contains("dollar ka rate")) {
            return HybridRouteResult(
                executeToolCall("free_api_currency", JSONObject().put("amount", 1.0).put("from", "USD").put("to", "INR")),
                usedOnlineCloud = true
            )
        }

        // 3. CoinGecko Live Crypto Price
        if (lower.contains("bitcoin") || lower.contains("btc") || lower.contains("ethereum") ||
            lower.contains("solana") || lower.contains("dogecoin") || lower.contains("crypto price")
        ) {
            return HybridRouteResult(
                executeToolCall("free_api_crypto", JSONObject().put("coin", raw)),
                usedOnlineCloud = true
            )
        }

        // 4. Free Dictionary API
        if (lower.contains("meaning of") || lower.contains("define ") || lower.contains("ka meaning")) {
            val word = Regex("(?i)(?:meaning of|define)\\s+([A-Za-z\\-']+)").find(raw)?.groupValues?.get(1)
                ?: Regex("(?i)\\b([A-Za-z\\-']+)\\s+ka\\s+meaning").find(raw)?.groupValues?.get(1)
                ?: ""
            if (word.isNotBlank()) {
                return HybridRouteResult(
                    executeToolCall("free_api_dictionary", JSONObject().put("word", word)),
                    usedOnlineCloud = true
                )
            }
        }

        // 5. Wikipedia Summary
        if (lower.startsWith("wiki ") || lower.contains("wikipedia ")) {
            val topic = raw.replace(Regex("(?i)^(?:wiki(?:pedia)?\\s+)"), "").replace(Regex("(?i)\\bwikipedia\\b"), "").trim()
            if (topic.isNotBlank()) {
                return HybridRouteResult(
                    executeToolCall("free_api_wiki", JSONObject().put("topic", topic)),
                    usedOnlineCloud = true
                )
            }
        }

        // 6. REST Countries
        if (lower.contains("capital of") || lower.contains("country info")) {
            val country = Regex("(?i)(?:capital of|country info)\\s+([A-Za-z\\s]{2,40})").find(raw)?.groupValues?.get(1)?.trim().orEmpty()
            if (country.isNotBlank()) {
                return HybridRouteResult(
                    executeToolCall("free_api_country", JSONObject().put("country", country)),
                    usedOnlineCloud = true
                )
            }
        }

        // 7. JokeAPI (Safe-mode)
        if (lower.contains("joke sunao") || lower.contains("tell me a joke") || lower == "joke" || lower.contains("ek joke")) {
            return HybridRouteResult(
                executeToolCall("free_api_joke", JSONObject()),
                usedOnlineCloud = true
            )
        }

        // 8. Hacker News Top Tech Headlines
        if (lower.contains("tech news") || lower.contains("hacker news") || lower.contains("top tech")) {
            return HybridRouteResult(
                executeToolCall("free_api_tech_news", JSONObject().put("limit", 5)),
                usedOnlineCloud = true
            )
        }

        // 9. Advice Slip
        if (lower.contains("give me advice") || lower.contains("random advice") || lower.contains("aaj ki advice")) {
            return HybridRouteResult(
                executeToolCall("free_api_advice", JSONObject()),
                usedOnlineCloud = true
            )
        }

        // 10. Useless Facts (Trivia / Shorts hooks)
        if (lower.contains("fun fact") || lower.contains("random fact") || lower.contains("ek fact batao")) {
            return HybridRouteResult(
                executeToolCall("free_api_fact", JSONObject()),
                usedOnlineCloud = true
            )
        }

        // Live Web Info (google_search: cricket score, news, prices, search)
        val needsLiveWebSearch = lower.contains("cricket") ||
            lower.contains("score") || lower.contains("news") || lower.contains("khabar") ||
            lower.contains("trending") || lower.contains("live rate") || lower.contains("gold price") ||
            lower.contains("petrol price") || lower.contains("google search") || lower.contains("internet se batao") ||
            lower.contains("search karo") || raw.contains("मौसम") || raw.contains("समाचार") || raw.contains("क्रिकेट")
        if (needsLiveWebSearch) {
            return HybridRouteResult(
                executeToolCall("live_info_search", JSONObject().put("query", raw)),
                usedOnlineCloud = true
            )
        }

        // YouTube Automation Workflow ("video bana lo [topic]", "shorts banao [topic]")
        val asksMakeVideo = lower.contains("video bana lo") || lower.contains("video banao") ||
            lower.contains("shorts banao") || lower.contains("short banao") ||
            lower.contains("youtube video bana") || raw.contains("वीडियो बना")
        if (asksMakeVideo) {
            val isLong = lower.contains("long video") || lower.contains("full video") || lower.contains("10 min")
            val format = if (isLong) "long" else "shorts"
            val mode = if (lower.contains("publish") || lower.contains("upload bhi")) "publish" else "generate"
            val cleanedTopic = raw.replace(
                Regex("(?i)(?:maya\\s+|please\\s+|bhai\\s+|ek\\s+)?(?:youtube\\s+)?(?:long\\s+|full\\s+|short[s]?\\s+)?(?:video|short[s]?)\\s+(?:bana\\s*lo|banao|bana\\s*do|make)(?:\\s+(?:on|about|par|pe|ka|ki|ke))?"),
                ""
            ).trim().ifBlank { raw }
            return HybridRouteResult(
                replyText = executeToolCall(
                    "youtube_automation_workflow",
                    JSONObject()
                        .put("topic", cleanedTopic)
                        .put("format", format)
                        .put("mode", mode)
                        .put("privacyStatus", "private")
                ),
                usedOnlineCloud = true
            )
        }

        // Check YouTube cloud video workflow status
        if (lower.contains("video status") || lower.contains("video bana kya") || lower.contains("workflow status") ||
            lower.contains("video ready hua")
        ) {
            return HybridRouteResult(
                replyText = executeToolCall("youtube_workflow_status", JSONObject()),
                usedOnlineCloud = true
            )
        }

        // Real YouTube Channel Analytics ("youtube analytics", "mere channel stats", "channel views")
        if (lower.contains("youtube analytics") || lower.contains("mere channel") ||
            lower.contains("channel stats") || lower.contains("channel views") || lower.contains("subscribers batao")
        ) {
            return HybridRouteResult(
                replyText = executeToolCall("youtube_channel_analytics", JSONObject()),
                usedOnlineCloud = true
            )
        }

        // List Authenticated User GitHub Repositories
        if (lower.contains("github repos") || lower.contains("mere repo dikhao") ||
            lower.contains("github repository list") || lower.contains("mere github repo")
        ) {
            return HybridRouteResult(
                replyText = executeToolCall("github_list_repos", JSONObject().put("limit", 8)),
                usedOnlineCloud = true
            )
        }

        // Smart WhatsApp & Instagram Conversational Reply
        val asksSocialSmartReply = lower.contains("whatsapp reply") || lower.contains("insta reply") ||
            lower.contains("instagram reply") || lower.contains("smart reply") ||
            (lower.contains("usko reply") || lower.contains("message ka reply"))
        if (asksSocialSmartReply) {
            val sendNow = lower.contains("bhej do") || lower.contains("send") || lower.contains("kar do")
            return HybridRouteResult(
                replyText = executeToolCall(
                    "social_smart_reply",
                    JSONObject().put("sendNow", sendNow).put("userHint", raw)
                ),
                usedOnlineCloud = true
            )
        }

        // Hidden GitHub Actions Cloud Workflow Trigger (Heavy Python / FFmpeg / YouTube automation / script / thumbnail / video processing)
        val asksCloudWorkflow = (lower.contains("cloud workflow") || lower.contains("github action") || lower.contains("workflow run") ||
            lower.contains("workflow trigger") || lower.contains("cloud par") || lower.contains("cloud mein")) ||
            ((lower.contains("youtube automation") || lower.contains("video process") || lower.contains("video render") ||
                lower.contains("thumbnail bana") || lower.contains("script bana") || lower.contains("ffmpeg") || lower.contains("python")) &&
                (lower.contains("cloud") || lower.contains("github") || lower.contains("workflow") || lower.contains("action") ||
                    lower.contains("automate") || lower.contains("automation") || lower.contains("pipeline") || lower.contains("heavy")))
        if (asksCloudWorkflow) {
            val inputs = JSONObject().put("prompt", raw).toString()
            return HybridRouteResult(
                replyText = executeToolCall(
                    "github_trigger_workflow",
                    JSONObject().put("inputsJson", inputs)
                ),
                usedOnlineCloud = true
            )
        }

        // Everything else (daily Dost/GF/Biwi chat, roasting, emotional talks) returns null -> Gemini Sentient Soul + Aoede Voice!
        return null
    }

    private fun bringMainActivityToFront() {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        runCatching { context.startActivity(intent) }
    }

    private fun extractWhatsAppContactAndMessage(raw: String): Pair<String, String> {
        // Pattern 1: "WhatsApp par [Contact] ko voice message / message bhej do ki [Message]"
        val hinglishPattern = Regex(
            "(?i)(?:whatsapp|whats app|sms)?\\s*(?:par|pe|mein|on|to)?\\s*([a-zA-Z0-9\\u0900-\\u097F\\s]{1,26}?)\\s+(?:ko|to)\\s+(?:voice message|audio note|voice note|bol ke|bolke|message|msg|sms|text)?\\s*(?:bhej\\s*do|bhejo|send\\s*karo|send)?\\s*(?:ki|that|:|-)?\\s+(.+)"
        )
        hinglishPattern.find(raw)?.let { m ->
            val contact = m.groupValues[1]
                .replace(Regex("(?i)\\b(whatsapp|par|pe|maya|please|ek)\\b"), "")
                .trim()
            val message = m.groupValues[2]
                .replace(Regex("(?i)^(ki|that|bhej do|bhejo|send karo|send)\\s+"), "")
                .trim()
            if (contact.isNotBlank() && message.isNotBlank()) return contact to message
        }

        // Pattern 2: "Send voice message to [Contact] saying [Message]"
        val englishPattern = Regex(
            "(?i)(?:send|bhejo)\\s+(?:a\\s+)?(?:whatsapp\\s+)?(?:voice message|audio note|voice note|message|sms)\\s+to\\s+([a-zA-Z0-9\\s]{1,24}?)\\s+(?:saying|that|:|ki)\\s+(.+)"
        )
        englishPattern.find(raw)?.let { m ->
            val contact = m.groupValues[1].trim()
            val message = m.groupValues[2].trim()
            if (contact.isNotBlank() && message.isNotBlank()) return contact to message
        }

        return "" to ""
    }

    private fun extractSimpleContactAfter(raw: String, preps: List<String>): String {
        val cleaned = raw
            .replace(Regex("(?i)\\b(whatsapp|whats app|video|voice|call|karo|laga|do|lagao|please|maya)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        for (p in preps) {
            val regex = Regex("(?i)\\b$p\\s+([a-zA-Z0-9\\u0900-\\u097F]+(?:\\s+[a-zA-Z0-9\\u0900-\\u097F]+)?)")
            regex.find(cleaned)?.let { return it.groupValues[1].trim() }
        }
        return cleaned.split(" ").firstOrNull { it.length >= 2 }.orEmpty()
    }

    private fun extractYouTubePlayQuery(raw: String): String {
        return raw
            .replace(Regex("(?i)\\b(youtube|yt|spotify|par|pe|mein|on|bajao|play|karo|chalao|sunao|lagao|gaana|song|video|music|please|maya)\\b"), " ")
            .replace("यूट्यूब", "")
            .replace("पर", "")
            .replace("बजाओ", "")
            .replace("चलाओ", "")
            .replace("सुनाओ", "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { raw }
    }

    // ==================== ENGINE 3: DYNAMIC WHITEBOARD COMMAND SYNTHESIS ====================

    suspend fun handleWhiteboardTool(
        action: String,
        topic: String,
        commandsJson: String,
        apiKey: String
    ): String {
        val act = action.trim().lowercase(Locale.ROOT)
        when (act) {
            "close", "hide" -> {
                MayaRuntimeBus.setWhiteboardVisibility(false)
                return "Whiteboard closed!"
            }
            "clear" -> {
                MayaRuntimeBus.emitWhiteboardCommand(WhiteboardDrawCommand.ClearBoard())
                return "Whiteboard cleared."
            }
        }

        MayaRuntimeBus.setWhiteboardVisibility(true)

        // If Gemini Live already passed structured commandsJson directly, animate them step-by-step!
        if (commandsJson.isNotBlank()) {
            val parsed = parseWhiteboardCommands(commandsJson)
            if (parsed.isNotEmpty()) {
                streamWhiteboardCommands(parsed, topic.ifBlank { "Whiteboard Diagram" })
                return "Drew ${parsed.size} live elements on Maya Whiteboard."
            }
        }

        // Otherwise synthesize dynamic structured drawing commands for ANY topic via Gemini!
        if (apiKey.isBlank()) {
            val fallbackCmds = listOf(
                WhiteboardDrawCommand.ClearBoard(),
                WhiteboardDrawCommand.DrawDiagram(shape = "rect", label = topic.take(26).ifBlank { "Concept" }, xNorm = 0.25f, yNorm = 0.14f, widthNorm = 0.50f, heightNorm = 0.16f, colorHex = "#00E5FF"),
                WhiteboardDrawCommand.DrawArrow(fromX = 0.50f, fromY = 0.30f, toX = 0.50f, toY = 0.44f, label = "Key Idea", colorHex = "#7C4DFF"),
                WhiteboardDrawCommand.HighlightBox(xNorm = 0.15f, yNorm = 0.46f, widthNorm = 0.70f, heightNorm = 0.22f, label = "Add Gemini API Key in Settings for full live AI diagrams", colorHex = "#FFB300"),
                WhiteboardDrawCommand.DrawStep(stepNumber = 1, title = topic.ifBlank { "Whiteboard Ready" }, detail = "Configure Gemini API Key in Settings for real-time dynamic diagrams & formulas.")
            )
            streamWhiteboardCommands(fallbackCmds, topic.ifBlank { "Whiteboard" })
            return "Whiteboard opened for '$topic'. Add Gemini API key in Settings for full dynamic AI diagrams."
        }

        val synthPrompt = """
            Generate dynamic interactive whiteboard drawing commands to teach Ansh this topic: "$topic"
            NEVER hardcode Pythagoras theorem unless Ansh specifically asked for Pythagoras theorem!
            Coordinates xNorm, yNorm, widthNorm, heightNorm MUST be normalized floats between 0.08 and 0.90 (keep bottom 0.76..1.0 clear for notes).
            Return STRICT JSON ONLY:
            {
              "summary": "2-sentence Hinglish voice summary for Ansh",
              "commands": [
                {"type":"clear_board"},
                {"type":"draw_diagram","shape":"rect|circle|triangle|diamond|cylinder|node","label":"...","xNorm":0.15,"yNorm":0.12,"widthNorm":0.28,"heightNorm":0.14,"colorHex":"#00E5FF"},
                {"type":"draw_arrow","fromX":0.43,"fromY":0.19,"toX":0.56,"toY":0.19,"label":"flow","colorHex":"#7C4DFF"},
                {"type":"draw_formula","formulaText":"E = mc^2","xNorm":0.50,"yNorm":0.48,"colorHex":"#00E676"},
                {"type":"highlight_box","xNorm":0.14,"yNorm":0.56,"widthNorm":0.72,"heightNorm":0.14,"label":"Key Takeaway","colorHex":"#FFB300"},
                {"type":"draw_step","stepNumber":1,"title":"Step 1","detail":"Clear Hinglish explanation..."}
              ]
            }
        """.trimIndent()

        val raw = geminiRest.generateText(apiKey, synthPrompt, expectJson = true)
            .getOrElse { return "Whiteboard synthesis failed: ${it.message}" }

        return runCatching {
            val jsonStr = raw.substringAfter("{").substringBeforeLast("}").let { "{$it}" }
            val obj = JSONObject(jsonStr)
            val arr = obj.optJSONArray("commands") ?: JSONArray()
            val cmds = parseWhiteboardCommands(arr.toString())
            streamWhiteboardCommands(cmds, topic.ifBlank { "Maya Lesson" })
            obj.optString("summary", "Whiteboard par '$topic' draw kar diya hai Ansh!")
        }.getOrElse { "Whiteboard opened for '$topic'." }
    }

    private fun parseWhiteboardCommands(jsonArrayStr: String): List<WhiteboardDrawCommand> {
        val cleaned = jsonArrayStr.trim().let {
            if (it.startsWith("[")) it else "[${it.substringAfter("[").substringBeforeLast("]")}]"
        }
        val arr = runCatching { JSONArray(cleaned) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                when (o.optString("type").lowercase(Locale.ROOT)) {
                    "clear_board" -> add(WhiteboardDrawCommand.ClearBoard())
                    "draw_step" -> add(
                        WhiteboardDrawCommand.DrawStep(
                            stepNumber = o.optInt("stepNumber", i + 1),
                            title = o.optString("title", "Step ${i + 1}"),
                            detail = o.optString("detail")
                        )
                    )
                    "draw_diagram" -> add(
                        WhiteboardDrawCommand.DrawDiagram(
                            shape = o.optString("shape", "rect"),
                            label = o.optString("label"),
                            xNorm = o.optDouble("xNorm", 0.2).toFloat().coerceIn(0.05f, 0.85f),
                            yNorm = o.optDouble("yNorm", 0.15).toFloat().coerceIn(0.05f, 0.72f),
                            widthNorm = o.optDouble("widthNorm", 0.28).toFloat().coerceIn(0.10f, 0.75f),
                            heightNorm = o.optDouble("heightNorm", 0.14).toFloat().coerceIn(0.08f, 0.35f),
                            colorHex = o.optString("colorHex", "#00E5FF")
                        )
                    )
                    "draw_arrow" -> add(
                        WhiteboardDrawCommand.DrawArrow(
                            fromX = o.optDouble("fromX", 0.2).toFloat().coerceIn(0.05f, 0.95f),
                            fromY = o.optDouble("fromY", 0.2).toFloat().coerceIn(0.05f, 0.75f),
                            toX = o.optDouble("toX", 0.7).toFloat().coerceIn(0.05f, 0.95f),
                            toY = o.optDouble("toY", 0.2).toFloat().coerceIn(0.05f, 0.75f),
                            label = o.optString("label"),
                            colorHex = o.optString("colorHex", "#7C4DFF")
                        )
                    )
                    "draw_formula" -> add(
                        WhiteboardDrawCommand.DrawFormula(
                            formulaText = o.optString("formulaText"),
                            xNorm = o.optDouble("xNorm", 0.5).toFloat().coerceIn(0.1f, 0.9f),
                            yNorm = o.optDouble("yNorm", 0.45).toFloat().coerceIn(0.1f, 0.72f),
                            colorHex = o.optString("colorHex", "#00E676")
                        )
                    )
                    "highlight_box" -> add(
                        WhiteboardDrawCommand.HighlightBox(
                            xNorm = o.optDouble("xNorm", 0.15).toFloat().coerceIn(0.05f, 0.85f),
                            yNorm = o.optDouble("yNorm", 0.52).toFloat().coerceIn(0.05f, 0.72f),
                            widthNorm = o.optDouble("widthNorm", 0.70).toFloat().coerceIn(0.15f, 0.88f),
                            heightNorm = o.optDouble("heightNorm", 0.15).toFloat().coerceIn(0.08f, 0.32f),
                            label = o.optString("label"),
                            colorHex = o.optString("colorHex", "#FFB300")
                        )
                    )
                }
            }
        }
    }

    private fun streamWhiteboardCommands(commands: List<WhiteboardDrawCommand>, topicTitle: String) {
        scope.launch(Dispatchers.Main) {
            val timeLabel = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
            for (cmd in commands) {
                MayaRuntimeBus.emitWhiteboardCommand(cmd)
                if (cmd is WhiteboardDrawCommand.DrawStep) {
                    MayaRuntimeBus.addWhiteboardNote(
                        title = "Step ${cmd.stepNumber}: ${cmd.title}",
                        body = cmd.detail,
                        timestamp = timeLabel
                    )
                }
                delay(420)
            }
            if (commands.none { it is WhiteboardDrawCommand.DrawStep }) {
                MayaRuntimeBus.addWhiteboardNote(topicTitle, "Interactive diagram drawn live by Maya.", timeLabel)
            }
        }
    }

    // ==================== ENGINE 8: SEQUENTIAL COMMAND CHAIN RUNNER ====================

    private suspend fun runSequentialCommandChain(steps: List<String>): String {
        if (steps.isEmpty()) return "No steps provided for macro chain."
        chainAbortFlag.set(false)
        val logs = mutableListOf<String>()

        for ((idx, step) in steps.withIndex()) {
            if (chainAbortFlag.get()) {
                logs.add("Aborted at step ${idx + 1} by user command.")
                break
            }
            val direct = tryHandleDirectCommand(step)
            if (direct != null) {
                logs.add("${idx + 1}. $direct")
            } else {
                // Route step semantically to matching engine
                val stepLower = step.lowercase(Locale.ROOT)
                val out = when {
                    stepLower.contains("whatsapp") || stepLower.contains("message") -> {
                        val words = step.split(" ")
                        val contact = words.getOrNull(1).orEmpty()
                        val msg = words.drop(2).joinToString(" ").ifBlank { "Hey!" }
                        commsEngine.whatsappAction(contact, "message", msg)
                    }
                    stepLower.contains("youtube") && stepLower.contains("download") ->
                        creatorMediaEngine.cleanYouTubeDownloads(1)
                    stepLower.contains("spotify") || stepLower.contains("song") || stepLower.contains("gaana") ->
                        creatorMediaEngine.playMoodMusic(MayaRuntimeBus.snapshot.value.mood, step, "spotify")
                    stepLower.contains("torch") ->
                        MayaAccessibilityService.instance?.systemToggles(stepLower) ?: "Accessibility disabled"
                    else -> MayaAccessibilityService.instance?.openApp(step) ?: "Step executed: $step"
                }
                logs.add("${idx + 1}. $out")
            }
            delay(1400)
        }
        return "Macro Chain Results:\n${logs.joinToString("\n")}"
    }

    private fun executeFallbackSystemToggle(action: String): String {
        val act = action.lowercase(Locale.ROOT)
        if (act.contains("battery")) {
            val intent = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = intent?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
            val temp = (intent?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
            val pct = if (lvl >= 0 && scale > 0) (lvl * 100) / scale else -1
            return "Battery: $pct%, Temperature: ${String.format(Locale.US, "%.1f", temp)}°C."
        }
        return "Enable Maya AI Accessibility Agent for full system toggle control ($action)."
    }

    private fun restoreMayaFocus() {
        if (Settings.canDrawOverlays(context)) {
            MayaAssistantService.dispatchAction(context, MayaAssistantService.ACTION_SHOW_OVERLAY)
        } else {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            runCatching { context.startActivity(intent) }
        }
    }
}
