package com.example.engines

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * ENGINE 1: Universal Accessibility UI Agent (`MayaAccessibilityService`)
 * Works across ALL installed Android apps — not restricted to any single app.
 * Powers open_app, click_ui_element, type_into_field, scroll_screen (+ hands-free autoLoop),
 * launch_split_screen, app_auto_context, system_toggles, YouTube ad-skipper, and Focus Lock guard.
 */
class MayaAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "MayaAccessibilitySvc"

        @Volatile
        var instance: MayaAccessibilityService? = null
            private set

        private val _activePackage = MutableStateFlow("")
        val activePackageFlow: StateFlow<String> = _activePackage.asStateFlow()

        @Volatile
        var youtubeAutoSkipAdsEnabled: Boolean = true

        // Hook callbacks wired by MayaAssistantService
        @Volatile
        var onFocusLockViolation: ((blockedPackage: String, appLabel: String) -> Unit)? = null

        @Volatile
        var onYouTubeAdSkipped: (() -> Unit)? = null

        private val lastAdSkipMs = AtomicLong(0L)
        private val lastFocusScoldMs = AtomicLong(0L)

        private val appAliasMap = mapOf(
            "insta" to "instagram",
            "ig" to "instagram",
            "yt" to "youtube",
            "wp" to "whatsapp",
            "wa" to "whatsapp",
            "gpay" to "google pay",
            "maps" to "maps",
            "mail" to "gmail",
            "tg" to "telegram",
            "snap" to "snapchat",
            "fb" to "facebook",
            "spot" to "spotify"
        )

        private val hinglishElementSynonyms = mapOf(
            "bhejo" to listOf("send", "post", "share"),
            "send" to listOf("send", "bhejo", "submit"),
            "skip" to listOf("skip ad", "skip ads", "skip"),
            "chhodo" to listOf("skip", "dismiss", "cancel", "close"),
            "band" to listOf("close", "dismiss", "cancel", "back"),
            "hatao" to listOf("delete", "remove", "clear"),
            "delete" to listOf("delete", "remove", "trash", "bin"),
            "search" to listOf("search", "find", "khojo"),
            "call" to listOf("voice call", "audio call", "call", "dial"),
            "video" to listOf("video call", "video"),
            "like" to listOf("like", "heart"),
            "follow" to listOf("follow", "subscribe"),
            "play" to listOf("play", "resume"),
            "pause" to listOf("pause", "stop")
        )
    }

    private val svcScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var autoScrollJob: Job? = null
    private var youtubeAutoPlayJob: Job? = null
    private val isAutoScrolling = AtomicBoolean(false)
    private var torchEnabledState = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "MayaAccessibilityService connected and active.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isNotEmpty() && pkg != packageName && !pkg.startsWith("com.android.systemui")) {
            _activePackage.value = pkg
            checkFocusLockGuard(pkg)
        }

        // Engine 5: Automatic YouTube Ad-Skipper while YouTube is open
        if (youtubeAutoSkipAdsEnabled && pkg == "com.google.android.youtube") {
            trySkipYouTubeAdSilently()
        }
    }

    override fun onInterrupt() {
        stopAutoScroll()
    }

    override fun onDestroy() {
        stopAutoScroll()
        youtubeAutoPlayJob?.cancel()
        youtubeAutoPlayJob = null
        if (instance === this) instance = null
        svcScope.cancel()
        super.onDestroy()
    }

    // ==================== 1. OPEN ANY APP BY FUZZY NAME ====================

    fun openApp(appName: String): String {
        val rawQuery = appName.trim().lowercase(Locale.ROOT)
        if (rawQuery.isEmpty()) return "App name empty."
        val query = appAliasMap[rawQuery] ?: rawQuery

        val pm = packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        // Rank exact match -> startsWith -> contains -> fuzzy token overlap
        val best = resolveList
            .map { ri ->
                val label = ri.loadLabel(pm)?.toString()?.lowercase(Locale.ROOT).orEmpty()
                val pkg = ri.activityInfo.packageName.lowercase(Locale.ROOT)
                val score = when {
                    label == query || pkg == query -> 100
                    label.startsWith(query) -> 85
                    label.contains(query) -> 70
                    pkg.contains(query.replace(" ", "")) -> 60
                    query.split(" ").all { token -> token.isNotBlank() && label.contains(token) } -> 50
                    else -> 0
                }
                Triple(ri, label, score)
            }
            .filter { it.third > 0 }
            .maxByOrNull { it.third }

        if (best == null) {
            return "App '$appName' not found on device."
        }

        val targetPkg = best.first.activityInfo.packageName
        val launchIntent = pm.getLaunchIntentForPackage(targetPkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        } ?: return "Cannot launch $targetPkg."

        return runCatching {
            startActivity(launchIntent)
            _activePackage.value = targetPkg
            "Opened ${best.first.loadLabel(pm)} ($targetPkg)."
        }.getOrElse { "Failed to open $appName: ${it.message}" }
    }

    // ==================== 2. CLICK UI ELEMENT (TEXT / DESC / ID / GESTURE FALLBACK) ====================

    fun clickUiElement(targetTextOrDesc: String): String {
        val root = rootInActiveWindow ?: return "No active screen window available."
        val raw = targetTextOrDesc.trim().lowercase(Locale.ROOT)
        if (raw.isEmpty()) return "Empty target element."

        val searchTerms = buildList {
            add(raw)
            hinglishElementSynonyms[raw]?.let { addAll(it) }
            raw.split(" ").forEach { token ->
                hinglishElementSynonyms[token]?.let { addAll(it) }
            }
        }.distinct()

        val matched = findBestMatchingNode(root, searchTerms)
            ?: return "Element '$targetTextOrDesc' not visible on ${_activePackage.value.ifEmpty { "current screen" }}."

        // Walk up to find a clickable parent if the leaf node itself is not clickable
        var clickableNode: AccessibilityNodeInfo? = matched
        var depth = 0
        while (clickableNode != null && !clickableNode.isClickable && depth < 5) {
            clickableNode = clickableNode.parent
            depth++
        }

        if (clickableNode != null && clickableNode.isClickable) {
            val clicked = clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (clicked) {
                return "Clicked '$targetTextOrDesc' on screen."
            }
        }

        // Coordinate fallback via dispatchGesture at center of node bounds
        val rect = Rect()
        matched.getBoundsInScreen(rect)
        if (!rect.isEmpty) {
            tapAtCoordinates(rect.exactCenterX(), rect.exactCenterY())
            return "Tapped '$targetTextOrDesc' at (${rect.centerX()}, ${rect.centerY()})."
        }

        return "Found '$targetTextOrDesc' but could not tap it."
    }

    fun tapAtCoordinates(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun findBestMatchingNode(
        root: AccessibilityNodeInfo,
        terms: List<String>
    ): AccessibilityNodeInfo? {
        var bestNode: AccessibilityNodeInfo? = null
        var bestScore = 0

        fun dfs(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val text = node.text?.toString()?.lowercase(Locale.ROOT).orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase(Locale.ROOT).orEmpty()
            val viewId = node.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()

            for (term in terms) {
                val score = when {
                    text == term || desc == term -> 100
                    text.startsWith(term) || desc.startsWith(term) -> 85
                    text.contains(term) || desc.contains(term) -> 70
                    viewId.endsWith(term.replace(" ", "_")) || viewId.contains(term.replace(" ", "")) -> 55
                    else -> 0
                }
                val bonus = if (node.isClickable) 10 else 0
                if (score > 0 && score + bonus > bestScore) {
                    bestScore = score + bonus
                    bestNode = node
                }
            }

            for (i in 0 until node.childCount) {
                dfs(node.getChild(i))
            }
        }

        dfs(root)
        return bestNode
    }

    // ==================== 3. TYPE INTO FIELD + OPTIONAL SEND ====================

    fun typeIntoField(
        text: String,
        fieldHint: String? = null,
        pressSend: Boolean = false
    ): String {
        val root = rootInActiveWindow ?: return "No active window for typing."
        val targetField = findEditableNode(root, fieldHint?.lowercase(Locale.ROOT))
            ?: return "No editable text input field found on screen."

        targetField.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        targetField.performAction(AccessibilityNodeInfo.ACTION_CLICK)

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val typed = targetField.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

        if (typed && pressSend) {
            svcScope.launch {
                delay(220)
                val sendClicked = clickUiElement("send")
                if (sendClicked.startsWith("Element") && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    targetField.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }
            }
        }
        return if (typed) "Typed text into input field${if (pressSend) " and triggered send" else ""}." else "Failed to inject text."
    }

    private fun findEditableNode(
        root: AccessibilityNodeInfo,
        hintLower: String?
    ): AccessibilityNodeInfo? {
        val editables = mutableListOf<AccessibilityNodeInfo>()

        fun dfs(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val cls = node.className?.toString().orEmpty()
            if (node.isEditable || cls.contains("EditText", ignoreCase = true)) {
                editables.add(node)
            }
            for (i in 0 until node.childCount) {
                dfs(node.getChild(i))
            }
        }

        dfs(root)
        if (editables.isEmpty()) return null

        if (!hintLower.isNullOrBlank()) {
            editables.firstOrNull { n ->
                val hint = n.hintText?.toString()?.lowercase(Locale.ROOT).orEmpty()
                val desc = n.contentDescription?.toString()?.lowercase(Locale.ROOT).orEmpty()
                val txt = n.text?.toString()?.lowercase(Locale.ROOT).orEmpty()
                hint.contains(hintLower) || desc.contains(hintLower) || txt.contains(hintLower)
            }?.let { return it }
        }
        return editables.firstOrNull { it.isFocused } ?: editables.last()
    }

    // ==================== 4. SCROLL SCREEN + HANDS-FREE AUTO-LOOP ====================

    fun scrollScreen(
        direction: String,
        autoLoop: Boolean = false,
        intervalSec: Int = 7
    ): String {
        val dir = direction.trim().uppercase(Locale.ROOT)
        when (dir) {
            "STOP", "RUK", "CANCEL" -> {
                stopAutoScroll()
                return "Auto-scroll stopped."
            }
            "BACK" -> {
                stopAutoScroll()
                performGlobalAction(GLOBAL_ACTION_BACK)
                return "Navigated Back."
            }
            "HOME" -> {
                stopAutoScroll()
                performGlobalAction(GLOBAL_ACTION_HOME)
                return "Navigated to Home Screen."
            }
            "RECENTS", "RECENT" -> {
                stopAutoScroll()
                performGlobalAction(GLOBAL_ACTION_RECENTS)
                return "Opened Recent Apps."
            }
        }

        performSwipe(dir)

        if (autoLoop) {
            stopAutoScroll()
            isAutoScrolling.set(true)
            val safeIntervalMs = (intervalSec.coerceIn(6, 12)) * 1000L
            autoScrollJob = svcScope.launch {
                while (isActive && isAutoScrolling.get()) {
                    delay(safeIntervalMs)
                    if (isAutoScrolling.get()) {
                        performSwipe(dir)
                    }
                }
            }
            return "Hands-free auto-scroll ($dir) started every ${safeIntervalMs / 1000}s. Say 'ruk jao' anytime to stop."
        }

        return "Scrolled $dir."
    }

    fun stopAutoScroll() {
        isAutoScrolling.set(false)
        autoScrollJob?.cancel()
        autoScrollJob = null
    }

    private fun performSwipe(dir: String) {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()

        val (startX, startY, endX, endY) = when (dir) {
            "DOWN", "NEXT" -> Quad(w * 0.5f, h * 0.78f, w * 0.5f, h * 0.22f)
            "UP", "PREVIOUS" -> Quad(w * 0.5f, h * 0.24f, w * 0.5f, h * 0.78f)
            "LEFT" -> Quad(w * 0.85f, h * 0.5f, w * 0.15f, h * 0.5f)
            "RIGHT" -> Quad(w * 0.15f, h * 0.5f, w * 0.85f, h * 0.5f)
            else -> Quad(w * 0.5f, h * 0.76f, w * 0.5f, h * 0.24f)
        }

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 320L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    // ==================== 5. SPLIT SCREEN ====================

    fun launchSplitScreen(app1: String, app2: String): String {
        val r1 = openApp(app1)
        if (r1.contains("not found", ignoreCase = true)) return r1

        svcScope.launch {
            delay(500)
            performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
            delay(750)
            val pm = packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(mainIntent, 0)
            }
            val q2 = appAliasMap[app2.trim().lowercase(Locale.ROOT)] ?: app2.trim().lowercase(Locale.ROOT)
            val match2 = list.firstOrNull {
                it.loadLabel(pm).toString().lowercase(Locale.ROOT).contains(q2) ||
                    it.activityInfo.packageName.lowercase(Locale.ROOT).contains(q2)
            }
            if (match2 != null) {
                val intent2 = pm.getLaunchIntentForPackage(match2.activityInfo.packageName)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
                }
                if (intent2 != null) runCatching { startActivity(intent2) }
            }
        }
        return "Launching split-screen with $app1 and $app2."
    }

    // ==================== 6. APP AUTO-CONTEXT & UI TREE SNAPSHOT ====================

    fun getAppAutoContext(): String {
        val pkg = _activePackage.value.ifEmpty { "unknown" }
        val appLabel = runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg)
        return "Active App: $appLabel ($pkg)"
    }

    fun getUiHierarchySummary(maxNodes: Int = 45): String {
        val root = rootInActiveWindow ?: return "Accessibility tree unavailable."
        val lines = mutableListOf<String>()
        lines.add(getAppAutoContext())

        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || lines.size >= maxNodes) return
            val txt = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val id = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
            if (txt.isNotEmpty() || desc.isNotEmpty() || node.isEditable) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val flags = buildString {
                    if (node.isClickable) append("[CLICK]")
                    if (node.isEditable) append("[INPUT]")
                    if (node.isScrollable) append("[SCROLL]")
                }
                lines.add("• $flags text='$txt' desc='$desc' id='$id' center=(${rect.centerX()},${rect.centerY()})")
            }
            for (i in 0 until node.childCount) {
                traverse(node.getChild(i), depth + 1)
            }
        }
        traverse(root, 0)
        return lines.joinToString("\n")
    }

    // ==================== 7. SYSTEM TOGGLES ====================

    fun systemToggles(action: String, value: Int? = null): String {
        val act = action.trim().lowercase(Locale.ROOT)
        return when {
            act.contains("torch") || act.contains("flash") -> toggleTorch(act)
            act.contains("volume") || act.contains("mute") || act.contains("unmute") -> adjustVolume(act, value)
            act.contains("brightness") -> setScreenBrightness(act, value)
            act.contains("dnd") || act.contains("do_not_disturb") -> toggleDnd(act)
            act.contains("battery") || act.contains("temp") -> readBatteryTelemetry()
            act.contains("screenshot") -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
                    "Screenshot captured!"
                } else {
                    "Screenshot action requires Android 9+."
                }
            }
            else -> "Unknown system toggle action: $action"
        }
    }

    private fun toggleTorch(act: String): String {
        return runCatching {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "No camera flash hardware found."

            val next = when {
                act.contains("on") -> true
                act.contains("off") -> false
                else -> !torchEnabledState
            }
            cm.setTorchMode(cameraId, next)
            torchEnabledState = next
            "Flashlight turned ${if (next) "ON" else "OFF"}."
        }.getOrElse { "Torch toggle failed: ${it.message}" }
    }

    private fun adjustVolume(act: String, value: Int?): String {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = when {
            act.contains("ring") -> AudioManager.STREAM_RING
            act.contains("alarm") -> AudioManager.STREAM_ALARM
            else -> AudioManager.STREAM_MUSIC
        }
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        val current = am.getStreamVolume(stream)
        val target = when {
            act.contains("mute") && !act.contains("unmute") -> 0
            value != null -> ((value.coerceIn(0, 100) / 100f) * max).roundToInt()
            act.contains("up") || act.contains("increase") || act.contains("badha") -> (current + 2).coerceAtMost(max)
            act.contains("down") || act.contains("decrease") || act.contains("kam") -> (current - 2).coerceAtLeast(0)
            act.contains("max") || act.contains("full") -> max
            else -> (max * 0.6f).roundToInt()
        }
        am.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
        val pct = (target * 100) / max
        return "Volume set to $pct%."
    }

    private fun setScreenBrightness(act: String, value: Int?): String {
        if (!Settings.System.canWrite(this)) {
            return "Modify System Settings permission required for brightness control."
        }
        val pct = when {
            value != null -> value.coerceIn(0, 100)
            act.contains("min") || act.contains("zero") -> 0
            act.contains("max") || act.contains("full") -> 100
            act.contains("up") -> 80
            act.contains("down") -> 25
            else -> 50
        }
        val raw = (pct * 255) / 100
        Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, raw)
        return "Screen brightness set to $pct%."
    }

    private fun toggleDnd(act: String): String {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            return "Do Not Disturb access permission needed in Settings."
        }
        val enable = !act.contains("off")
        nm.setInterruptionFilter(
            if (enable) NotificationManager.INTERRUPTION_FILTER_PRIORITY
            else NotificationManager.INTERRUPTION_FILTER_ALL
        )
        return "Do Not Disturb turned ${if (enable) "ON" else "OFF"}."
    }

    fun readBatteryTelemetry(): String {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val tempC = tempTenths / 10.0f
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return "Battery: $pct% (${if (charging) "Charging" else "Discharging"}), Temperature: ${String.format(Locale.US, "%.1f", tempC)}°C."
    }

    // ==================== ENGINE 5 HOOK: SAFE YOUTUBE SKIP-AD ONLY ====================

    private val explicitSkipAdViewIds = listOf(
        "skip_ad_button",
        "skip_ad_button_text",
        "modern_skip_ad_button",
        "skip_ad_button_container"
    )

    private val skipFalsePositivePhrases = listOf(
        "skip to",
        "skip back",
        "skip forward",
        "skip ahead",
        "skip navigation",
        "skip intro",
        "skip recap",
        "skip trail"
    )

    private val adBodyKeywords = listOf(
        "sponsored",
        "youtube music",
        "install",
        "shop now",
        "visit site",
        "learn more",
        "download now",
        "sign up",
        "get app",
        "order now"
    )

    private fun trySkipYouTubeAdSilently() {
        val now = System.currentTimeMillis()
        if (now - lastAdSkipMs.get() < 2000L) return
        if (clickYouTubeSkipAdSafely(allowAdBodyClick = false)) {
            lastAdSkipMs.set(now)
            onYouTubeAdSkipped?.invoke()
        }
    }

    /**
     * Strict YouTube Skip-Ad clicker:
     * - Watches ONLY for explicit "Skip", "Skip ad", "Skip ads", "Skip video" buttons or known skip view IDs.
     * - Uses `performAction(ACTION_CLICK)` directly on the skip button node (no blind coordinate tap).
     * - Safety rule: `allowAdBodyClick = false` — NEVER clicks an ad banner body, CTA, or sponsored card.
     */
    fun clickYouTubeSkipAdSafely(allowAdBodyClick: Boolean = false): Boolean {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return false
        val rootPkg = root.packageName?.toString().orEmpty()
        if (rootPkg.isNotEmpty() && rootPkg != "com.google.android.youtube") return false

        val dm = resources.displayMetrics
        val maxBtnWidth = (dm.widthPixels * 0.60f).toInt()
        val maxBtnHeight = (dm.heightPixels * 0.25f).toInt()

        val skipCandidate = findExplicitSkipAdNode(root, depth = 0) ?: return false

        // Walk up at most 3 levels to find a small clickable button node (never a full ad banner)
        var clickable: AccessibilityNodeInfo? = skipCandidate
        var hops = 0
        while (clickable != null && !clickable.isClickable && hops < 3) {
            clickable = runCatching { clickable?.parent }.getOrNull()
            hops++
        }

        val target = clickable ?: return false
        if (!target.isClickable || target.isScrollable) return false

        if (!allowAdBodyClick) {
            val rect = Rect()
            runCatching { target.getBoundsInScreen(rect) }
            // Safety: refuse oversized containers or any node containing advertiser body/CTA labels
            if (!rect.isEmpty && (rect.width() > maxBtnWidth || rect.height() > maxBtnHeight)) {
                return false
            }
            if (isAdBodyOrCtaText(target)) {
                return false
            }
        }

        return runCatching { target.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
    }

    private fun findExplicitSkipAdNode(
        node: AccessibilityNodeInfo?,
        depth: Int
    ): AccessibilityNodeInfo? {
        if (node == null || depth > 14) return null

        val rawText = node.text?.toString()?.trim().orEmpty()
        val rawDesc = node.contentDescription?.toString()?.trim().orEmpty()
        val viewId = node.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()

        val hasSkipViewId = explicitSkipAdViewIds.any { id -> viewId.endsWith("/$id") || viewId.endsWith(":id/$id") }
        val textMatch = isExplicitSkipLabel(rawText)
        val descMatch = isExplicitSkipLabel(rawDesc)

        if (hasSkipViewId || textMatch || descMatch) {
            // Confirm it is not disabled or hidden
            if (node.isEnabled && node.isVisibleToUser) {
                return node
            }
        }

        for (i in 0 until node.childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            val found = findExplicitSkipAdNode(child, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun isExplicitSkipLabel(raw: String): Boolean {
        if (raw.isBlank()) return false
        val normalized = raw.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
        if (normalized.length > 18) return false
        if (skipFalsePositivePhrases.any { normalized.contains(it) }) return false
        return normalized == "skip" ||
            normalized == "skip ad" ||
            normalized == "skip ads" ||
            normalized == "skip video" ||
            normalized == "skip now" ||
            normalized.startsWith("skip ad ") ||
            normalized.startsWith("skip ads ")
    }

    private fun isAdBodyOrCtaText(node: AccessibilityNodeInfo): Boolean {
        val text = node.text?.toString()?.lowercase(Locale.ROOT).orEmpty()
        val desc = node.contentDescription?.toString()?.lowercase(Locale.ROOT).orEmpty()
        val combined = "$text $desc"
        return adBodyKeywords.any { kw -> combined.contains(kw) }
    }

    // ==================== YOUTUBE AD-FREE AUTO-PLAY FIRST ORGANIC VIDEO ====================

    /**
     * Polls the live YouTube Accessibility tree for up to [timeoutMs] after search results launch,
     * skips Sponsored / Ad / YouTube Music / Shorts cards (`allowAdBodyClick = false`), and triggers
     * `performAction(ACTION_CLICK)` directly on the first playable organic video node.
     * Avoids hardcoded screen coordinates that break across different DPIs.
     */
    fun waitAndAutoPlayFirstOrganicYouTubeVideo(
        timeoutMs: Long = 7000L,
        pollIntervalMs: Long = 350L,
        allowAdBodyClick: Boolean = false,
        onResult: ((String) -> Unit)? = null
    ) {
        youtubeAutoPlayJob?.cancel()
        youtubeAutoPlayJob = svcScope.launch {
            val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(1500L, 12000L)
            var lastMessage = "Timed out waiting for playable YouTube search results."

            while (isActive && System.currentTimeMillis() < deadline) {
                val root = runCatching { rootInActiveWindow }.getOrNull()
                val pkg = root?.packageName?.toString().orEmpty()
                if (root != null && pkg == "com.google.android.youtube") {
                    val result = tryClickFirstOrganicYouTubeVideoNode(root, allowAdBodyClick)
                    if (result.first) {
                        Log.i(TAG, "Auto-played YouTube video via ACTION_CLICK: ${result.second}")
                        onResult?.invoke(result.second)
                        return@launch
                    }
                    lastMessage = result.second
                }
                delay(pollIntervalMs.coerceIn(200L, 800L))
            }
            Log.w(TAG, lastMessage)
            onResult?.invoke(lastMessage)
        }
    }

    /**
     * Single-pass DPI-independent organic YouTube video clicker (uses `ACTION_CLICK` only,
     * never falls back to hardcoded screen coordinates and never clicks ad bodies).
     */
    fun autoPlayFirstOrganicYouTubeVideo(allowAdBodyClick: Boolean = false): String {
        val root = runCatching { rootInActiveWindow }.getOrNull()
            ?: return "YouTube window not active for auto-play."
        return tryClickFirstOrganicYouTubeVideoNode(root, allowAdBodyClick).second
    }

    private fun tryClickFirstOrganicYouTubeVideoNode(
        root: AccessibilityNodeInfo,
        allowAdBodyClick: Boolean
    ): Pair<Boolean, String> {
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val minCardWidthPx = (160f * density).toInt().coerceAtMost((screenW * 0.4f).toInt())
        val minCardHeightPx = (48f * density).toInt()
        val maxCardHeightPx = (screenH * 0.65f).toInt()

        val promoKeywords = listOf(
            "sponsored",
            "youtube music",
            "install",
            "shop now",
            "visit site",
            "learn more",
            "download now",
            "shorts",
            "people also watched",
            "channels new to you",
            "from your search"
        )

        fun subtreeContainsAdOrPromo(node: AccessibilityNodeInfo?, depth: Int = 0): Boolean {
            if (node == null || depth > 7) return false
            val text = node.text?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
            val id = node.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()

            if (text == "ad" || text.startsWith("ad ·") || text.startsWith("ad •") ||
                desc == "ad" || desc.startsWith("ad ·") || desc.startsWith("sponsored") ||
                id.contains("ad_badge") || id.contains("sponsored") ||
                id.contains("ad_attribution") || id.contains("promoted") ||
                id.contains("reel_shelf") || id.contains("shorts_shelf")
            ) {
                return true
            }
            if (promoKeywords.any { kw -> text.contains(kw) || desc.contains(kw) }) {
                return true
            }
            for (i in 0 until node.childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                if (subtreeContainsAdOrPromo(child, depth + 1)) return true
            }
            return false
        }

        fun resolveSafeClickableNode(start: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            var current: AccessibilityNodeInfo? = start
            var hops = 0
            while (current != null && hops < 4) {
                val rect = Rect()
                runCatching { current?.getBoundsInScreen(rect) }
                val tooLargeContainer = !rect.isEmpty && rect.height() > maxCardHeightPx
                if (current.isScrollable || tooLargeContainer) return null

                if (!allowAdBodyClick && subtreeContainsAdOrPromo(current, depth = 0)) {
                    return null
                }
                if (current.isClickable && current.isEnabled && current.isVisibleToUser) {
                    return current
                }
                current = runCatching { current?.parent }.getOrNull()
                hops++
            }
            return null
        }

        data class VideoCandidate(
            val node: AccessibilityNodeInfo,
            val top: Int,
            val score: Int
        )

        val candidates = mutableListOf<VideoCandidate>()

        fun scanForOrganicVideos(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 14) return
            if (!node.isVisibleToUser) return

            val rect = Rect()
            runCatching { node.getBoundsInScreen(rect) }
            val width = rect.width()
            val height = rect.height()

            val isReasonableCardSize = !rect.isEmpty &&
                width >= minCardWidthPx &&
                height in minCardHeightPx..maxCardHeightPx

            if (isReasonableCardSize && !node.isScrollable) {
                val desc = node.contentDescription?.toString().orEmpty()
                val text = node.text?.toString().orEmpty()
                val id = node.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()
                val combinedLower = "$desc $text".lowercase(Locale.ROOT).trim()

                val isHeaderOrChip = combinedLower.startsWith("search") ||
                    combinedLower.startsWith("filter") ||
                    combinedLower.startsWith("voice search") ||
                    combinedLower.startsWith("navigate up") ||
                    combinedLower == "all" ||
                    combinedLower == "videos" ||
                    combinedLower == "unwatched" ||
                    combinedLower == "recently uploaded" ||
                    combinedLower == "live" ||
                    combinedLower == "shorts" ||
                    id.contains("search_edit_text") ||
                    id.contains("chip_cloud")

                val looksLikePlayableVideo =
                    desc.contains("minute", ignoreCase = true) ||
                        desc.contains("second", ignoreCase = true) ||
                        desc.contains("hour", ignoreCase = true) ||
                        desc.contains("views", ignoreCase = true) ||
                        desc.contains("ago", ignoreCase = true) ||
                        desc.contains("play video", ignoreCase = true) ||
                        id.contains("video_info_view") ||
                        id.contains("thumbnail") ||
                        (node.isClickable && combinedLower.length >= 20 && !id.contains("channel"))

                if (looksLikePlayableVideo && !isHeaderOrChip) {
                    val parentNode = runCatching { node.parent }.getOrNull()
                    val isAd = !allowAdBodyClick &&
                        (subtreeContainsAdOrPromo(node) || subtreeContainsAdOrPromo(parentNode))
                    if (!isAd) {
                        val clickable = resolveSafeClickableNode(node)
                        if (clickable != null) {
                            val score = when {
                                desc.contains("views", ignoreCase = true) -> 100
                                id.contains("video_info_view") || id.contains("thumbnail") -> 90
                                desc.contains("minute", ignoreCase = true) || desc.contains("second", ignoreCase = true) -> 85
                                else -> 70
                            }
                            candidates.add(VideoCandidate(clickable, rect.top, score))
                            return // Don't recurse inside an already-matched organic video card
                        }
                    } else {
                        return // Strictly skip entire ad/sponsored subtree
                    }
                }
            }

            for (i in 0 until node.childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                scanForOrganicVideos(child, depth + 1)
            }
        }

        scanForOrganicVideos(root, 0)

        val ordered = candidates.sortedWith(
            compareBy<VideoCandidate> { it.top }.thenByDescending { it.score }
        )

        for (candidate in ordered) {
            val clicked = runCatching {
                candidate.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }.getOrDefault(false)
            if (clicked) {
                return true to "Clicked first organic YouTube video node (skipped ads/sponsored cards)."
            }
        }

        return false to "No playable organic YouTube video node ready yet (ads/sponsored cards ignored)."
    }

    // ==================== WHATSAPP VOICE NOTE LIVE MIC HOLD (METHOD B) ====================

    /**
     * Method B (Live Mic Hold Fallback): Finds the bottom-right WhatsApp Voice Message mic icon
     * (`contentDescription` containing "Voice message" or "Record", or viewId containing `voice_note_btn`),
     * performs a continuous `dispatchGesture` long-press-and-hold for [durationMs] ms while invoking
     * [onHoldStarted] so Maya speaks the voice note via speaker TTS, then releases to send the
     * native green WhatsApp voice note.
     */
    fun holdWhatsAppVoiceNoteMic(
        durationMs: Long = 4500L,
        onHoldStarted: () -> Unit
    ): String {
        val root = rootInActiveWindow ?: return "WhatsApp window not active for voice note hold."
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels

        var bestMicRect: Rect? = null
        var bestScore = 0

        fun dfsMic(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val desc = node.contentDescription?.toString()?.lowercase(Locale.ROOT).orEmpty()
            val id = node.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()
            val rect = Rect()
            node.getBoundsInScreen(rect)

            val isBottomRight = rect.centerX() > (screenW * 0.72f) && rect.centerY() > (screenH * 0.65f)
            val score = when {
                id.contains("voice_note_btn") -> 120
                desc.contains("voice message") && isBottomRight -> 110
                desc.contains("voice message") -> 95
                desc.contains("record") && isBottomRight -> 90
                desc.contains("audio") && isBottomRight -> 75
                else -> 0
            }
            if (score > bestScore && !rect.isEmpty) {
                bestScore = score
                bestMicRect = rect
            }
            for (i in 0 until node.childCount) {
                dfsMic(node.getChild(i))
            }
        }

        dfsMic(root)

        val targetRect = bestMicRect
        val holdX = targetRect?.exactCenterX() ?: (screenW * 0.91f)
        val holdY = targetRect?.exactCenterY() ?: (screenH * 0.91f)
        val clampedDuration = durationMs.coerceIn(2000L, 12000L)

        // Slight sub-pixel path holds the touch stationary at the mic button until release
        val holdPath = Path().apply {
            moveTo(holdX, holdY)
            lineTo(holdX + 1f, holdY)
        }
        val stroke = GestureDescription.StrokeDescription(holdPath, 0L, clampedDuration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Log.i(TAG, "WhatsApp voice note mic hold completed and released (${clampedDuration}ms).")
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(TAG, "WhatsApp voice note mic hold gesture was cancelled.")
            }
        }, null)

        if (dispatched) {
            svcScope.launch {
                delay(280L) // Wait for WhatsApp recording beep before speaking
                onHoldStarted()
            }
            return "Holding WhatsApp voice note mic for ${clampedDuration / 1000}s while recording audio..."
        }
        return "Could not dispatch long-press gesture on WhatsApp mic button."
    }

    // ==================== ENGINE 9 HOOK: FOCUS LOCK GUARD ====================

    private fun checkFocusLockGuard(pkg: String) {
        if (!SchedulerFocusEngine.isFocusLockActive()) return
        if (!SchedulerFocusEngine.isPackageBlockedDuringFocus(pkg)) return
        val now = System.currentTimeMillis()
        if (now - lastFocusScoldMs.get() < 7000L) return
        lastFocusScoldMs.set(now)

        val label = runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg)

        performGlobalAction(GLOBAL_ACTION_HOME)
        onFocusLockViolation?.invoke(pkg, label)
    }

    // ==================== VOICE GUARD LOCK SCREEN & OPTIONAL PIN AUTO-UNLOCK ====================

    /**
     * Fallback screen lock via Accessibility GLOBAL_ACTION_LOCK_SCREEN (Android 9+)
     * used when DevicePolicyManager Device Admin is not enabled yet.
     */
    fun lockDeviceScreen(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        } else {
            false
        }
    }

    /**
     * Optional user-configured Auto-Unlock PIN entry via Accessibility `dispatchGesture`:
     * 1. Swipes up on the lock screen to reveal the PIN keypad.
     * 2. Taps each digit (matching live lock-screen Accessibility node first, with standard keypad grid fallback).
     * 3. Taps Enter/OK if present.
     */
    fun autoUnlockWithPin(pin: String) {
        val digits = pin.filter { it.isDigit() }
        if (digits.length < 4) return

        svcScope.launch {
            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            if (!km.isKeyguardLocked) return@launch

            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat()
            val h = dm.heightPixels.toFloat()

            // Step 1: Swipe up from bottom-center to reveal PIN entry keypad
            val swipeUp = Path().apply {
                moveTo(w * 0.5f, h * 0.84f)
                lineTo(w * 0.5f, h * 0.24f)
            }
            dispatchGesture(
                GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(swipeUp, 0L, 260L))
                    .build(),
                null,
                null
            )
            delay(650L)

            if (!km.isKeyguardLocked) return@launch

            // Step 2: Enter each digit cleanly
            for (ch in digits) {
                if (!km.isKeyguardLocked) return@launch
                val clickedNode = clickPinDigitNode(ch.toString())
                if (!clickedNode) {
                    val (fx, fy) = fallbackPinDigitCoords(ch, w, h)
                    tapAtCoordinates(fx, fy)
                }
                delay(240L)
            }

            // Step 3: Tap OK / Enter button if lock screen requires confirmation
            delay(220L)
            if (km.isKeyguardLocked) {
                val enterClicked = clickPinConfirmNode()
                if (!enterClicked) {
                    tapAtCoordinates(w * 0.78f, h * 0.85f)
                }
            }
        }
    }

    private fun clickPinDigitNode(digit: String): Boolean {
        val roots = buildList {
            rootInActiveWindow?.let { add(it) }
            runCatching {
                windows?.forEach { win -> win.root?.let { add(it) } }
            }
        }
        for (root in roots) {
            val matched = findPinNodeDfs(root) { node ->
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val id = node.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()
                text == digit ||
                    desc == digit ||
                    desc.startsWith("$digit,") ||
                    desc.equals("digit $digit", ignoreCase = true) ||
                    id.endsWith("key$digit") ||
                    id.endsWith("key_$digit") ||
                    id.endsWith("pin_digit_$digit")
            }
            if (matched != null) {
                if (matched.isClickable && matched.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
                val rect = Rect()
                matched.getBoundsInScreen(rect)
                if (!rect.isEmpty) {
                    tapAtCoordinates(rect.exactCenterX(), rect.exactCenterY())
                    return true
                }
            }
        }
        return false
    }

    private fun clickPinConfirmNode(): Boolean {
        val roots = buildList {
            rootInActiveWindow?.let { add(it) }
            runCatching {
                windows?.forEach { win -> win.root?.let { add(it) } }
            }
        }
        for (root in roots) {
            val matched = findPinNodeDfs(root) { node ->
                val text = node.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                val desc = node.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                val id = node.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()
                id.contains("key_enter") ||
                    id.contains("enter_key") ||
                    desc == "enter" ||
                    desc == "ok" ||
                    desc == "done" ||
                    desc == "confirm" ||
                    text == "ok"
            }
            if (matched != null) {
                if (matched.isClickable && matched.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
                val rect = Rect()
                matched.getBoundsInScreen(rect)
                if (!rect.isEmpty) {
                    tapAtCoordinates(rect.exactCenterX(), rect.exactCenterY())
                    return true
                }
            }
        }
        return false
    }

    private fun findPinNodeDfs(
        node: AccessibilityNodeInfo?,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        if (predicate(node)) return node
        for (i in 0 until node.childCount) {
            val found = findPinNodeDfs(node.getChild(i), predicate)
            if (found != null) return found
        }
        return null
    }

    private fun fallbackPinDigitCoords(digit: Char, w: Float, h: Float): Pair<Float, Float> {
        val col1 = w * 0.22f
        val col2 = w * 0.50f
        val col3 = w * 0.78f
        val row1 = h * 0.55f
        val row2 = h * 0.65f
        val row3 = h * 0.75f
        val row4 = h * 0.85f
        return when (digit) {
            '1' -> col1 to row1
            '2' -> col2 to row1
            '3' -> col3 to row1
            '4' -> col1 to row2
            '5' -> col2 to row2
            '6' -> col3 to row2
            '7' -> col1 to row3
            '8' -> col2 to row3
            '9' -> col3 to row3
            else -> col2 to row4
        }
    }

    fun inspectCurrentScreenText(maxChars: Int = 1800): String {
        val root = rootInActiveWindow ?: return "No active window available to inspect."
        val out = StringBuilder()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 14 || out.length >= maxChars) return
            val label = node.text?.toString()?.trim().takeIf { !it.isNullOrBlank() }
                ?: node.contentDescription?.toString()?.trim().takeIf { !it.isNullOrBlank() }
            if (label != null && label.length <= 140) {
                out.append(label).append(" • ")
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
                if (out.length >= maxChars) break
            }
        }
        walk(root, 0)
        return out.toString().trim(' ', '•').ifBlank { "Active screen had no readable text elements." }
    }

    private fun Float.roundToInt(): Int = kotlin.math.round(this).toInt()

    private data class Quad(val a: Float, val b: Float, val c: Float, val d: Float)
}
