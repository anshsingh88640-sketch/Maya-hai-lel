package com.example.engines

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.db.MayaMemoryRepository
import com.example.db.NotificationHistoryEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class IncomingMessageRecord(
    val id: String,
    val appName: String,
    val packageName: String,
    val sender: String,
    val text: String,
    val subject: String = "",
    val isGroupChat: Boolean = false,
    val isUrgent: Boolean = false,
    val timestampLabel: String,
    val replyIntent: PendingIntent?,
    val remoteInput: RemoteInput?,
    val autoReplied: Boolean = false
) {
    val supportsInlineReply: Boolean
        get() = replyIntent != null && remoteInput != null
}

data class BusyHandledEntry(
    val appName: String,
    val sender: String,
    val incomingText: String,
    val mayaReply: String,
    val wasSentDirectly: Boolean,
    val timestampLabel: String
)

/**
 * ENGINE 2: Omnichannel Smart Auto-Reply & Interactive Voice Notification Hub (`MayaNotificationListener`)
 * - Handles `com.whatsapp`, `com.whatsapp.w4b`, `com.instagram.android`, `com.google.android.gm`,
 *   and `org.telegram.messenger`.
 * - Extracts `RemoteInput` from both standard notification actions and `WearableExtender` actions
 *   (essential for Gmail & Instagram inline replies).
 * - Maintains rolling per-sender conversation context for Gemini (`gemini-2.5-flash`) smart auto-replies.
 * - Busy Mode ON: Delegates 1-on-1 messages (and replyable personal emails) to Gemini to craft a natural,
 *   sender-tailored Hinglish/English reply sent silently via `RemoteInput` without waking the screen.
 *   Urgent messages ("urgent", "emergency", "call me", "jaldi", etc.) bypass silent mode and softly alert Ansh.
 * - Busy Mode OFF: Announces messages interactively so Ansh can speak a reply (optionally polished by Gemini)
 *   and dispatch it immediately via `RemoteInput`.
 */
class MayaNotificationListener : NotificationListenerService() {

    companion object {
        private const val TAG = "MayaNotifListener"

        @Volatile
        var instance: MayaNotificationListener? = null
            private set

        private val supportedApps = mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Business",
            "com.instagram.android" to "Instagram",
            "com.google.android.gm" to "Gmail",
            "org.telegram.messenger" to "Telegram"
        )

        private val urgentKeywords = listOf(
            "urgent", "emergency", "call me", "call kar", "jaldi", "turant",
            "help", "accident", "hospital", "asap", "pick up", "phone utha",
            "bahut zaroori", "zaroori hai", "please call", "immediately", "sos"
        )

        private val automatedEmailSkipHints = listOf(
            "no-reply", "noreply", "newsletter", "promo", "offer", "sale", "unsubscribe",
            "otp", "verification code", "security alert", "statement", "invoice", "automated",
            "google play", "youtube", "instagram", "facebook", "amazon", "flipkart", "swiggy", "zomato"
        )

        private val latestReplyBySender = ConcurrentHashMap<String, IncomingMessageRecord>()
        private val conversationHistoryByKey = ConcurrentHashMap<String, CopyOnWriteArrayList<String>>()
        private val lastDedupeTimestampBySig = ConcurrentHashMap<String, Long>()
        private val recentInbox = CopyOnWriteArrayList<IncomingMessageRecord>()
        private val busyHandledEntries = CopyOnWriteArrayList<BusyHandledEntry>()
        private val awayHandledLog = CopyOnWriteArrayList<String>()

        private val awayModeEnabled = AtomicBoolean(false)
        private val awayEndTimeMs = AtomicLong(0L)
        @Volatile
        private var awayReason: String = "busy"

        @Volatile
        var filterMutedGroupSpam: Boolean = true

        /**
         * Callback invoked when Busy Mode is OFF (interactive voice reply prompt).
         */
        @Volatile
        var onIncomingMessageAnnounce: ((IncomingMessageRecord) -> Unit)? = null

        /**
         * Callback invoked when Busy Mode is ON for non-urgent 1-on-1 messages or personal emails
         * so `MayaAssistantService` can craft a contextual Gemini 2.5 Flash reply and dispatch silently.
         */
        @Volatile
        var onBusyModeAutoReplyNeeded: ((record: IncomingMessageRecord, history: List<String>, reason: String) -> Unit)? = null

        /**
         * Callback invoked when an urgent message arrives while Busy Mode is ON — bypasses silent mode
         * and softly alerts Ansh via Google Aoede voice.
         */
        @Volatile
        var onUrgentMessageBypass: ((IncomingMessageRecord) -> Unit)? = null

        fun isAwayModeActive(): Boolean {
            if (!awayModeEnabled.get()) return false
            val end = awayEndTimeMs.get()
            if (end > 0 && System.currentTimeMillis() > end) {
                awayModeEnabled.set(false)
                return false
            }
            return true
        }

        fun getBusyReason(): String = awayReason

        fun setAwayMode(enabled: Boolean, durationMinutes: Int = 180, reason: String = "busy"): String {
            if (enabled) {
                awayModeEnabled.set(true)
                awayReason = reason.ifBlank { "busy" }
                awayEndTimeMs.set(System.currentTimeMillis() + durationMinutes.coerceIn(5, 720) * 60_000L)
                busyHandledEntries.clear()
                awayHandledLog.clear()
                return "Theek hai babu, Busy Mode ON kar diya! Main WhatsApp, Instagram aur Gmail ke messages silently sambhal loongi, aur koi urgent baat hui toh softly bata doongi."
            } else {
                awayModeEnabled.set(false)
                val summary = buildSpokenBusySummary()
                busyHandledEntries.clear()
                awayHandledLog.clear()
                return summary
            }
        }

        fun recordBusyAutoReply(record: IncomingMessageRecord, replyText: String) {
            val entry = BusyHandledEntry(
                appName = record.appName,
                sender = record.sender,
                incomingText = record.text,
                mayaReply = replyText,
                wasSentDirectly = true,
                timestampLabel = record.timestampLabel
            )
            busyHandledEntries.add(entry)
            awayHandledLog.add("• [${record.appName}] ${record.sender}: \"${record.text}\" -> Auto-replied: \"$replyText\"")
            appendConversationHistory(record.packageName, record.sender, "Maya (for Ansh): $replyText")
        }

        fun recordBusyEmailDraft(record: IncomingMessageRecord, draftText: String) {
            val entry = BusyHandledEntry(
                appName = record.appName,
                sender = record.sender,
                incomingText = if (record.subject.isNotBlank()) "${record.subject} — ${record.text}" else record.text,
                mayaReply = draftText,
                wasSentDirectly = false,
                timestampLabel = record.timestampLabel
            )
            busyHandledEntries.add(entry)
            awayHandledLog.add("• [${record.appName}] ${record.sender}: Draft ready -> \"$draftText\"")
        }

        fun getBusyHandledEntries(): List<BusyHandledEntry> = busyHandledEntries.toList()

        fun buildSpokenBusySummary(): String {
            if (busyHandledEntries.isEmpty()) {
                return "Welcome back babu! Busy Mode OFF kar diya — jab tak tum busy the, koi naya message nahi aaya."
            }
            val directCount = busyHandledEntries.count { it.wasSentDirectly }
            val draftCount = busyHandledEntries.size - directCount
            val details = busyHandledEntries.take(6).joinToString(". ") { item ->
                if (item.wasSentDirectly) {
                    "${item.appName} pe ${item.sender} ko maine reply kiya ki ${item.mayaReply.take(75)}"
                } else {
                    "${item.appName} pe ${item.sender} ka email aaya tha, uska reply draft ready hai"
                }
            }
            val head = buildString {
                append("Welcome back babu! Busy Mode OFF kar diya. ")
                if (directCount > 0) append("Maine $directCount messages ka reply khud sambhal liya")
                if (draftCount > 0) {
                    if (directCount > 0) append(" aur ")
                    append("$draftCount email drafts ready rakhe hain")
                }
                append(". ")
            }
            return "$head$details."
        }

        fun getAwaySummaryReport(): String {
            return if (awayHandledLog.isEmpty()) {
                "Busy Mode OFF. No new messages arrived while you were busy, babu!"
            } else {
                "Welcome back babu! While you were busy, I handled ${awayHandledLog.size} messages:\n" +
                    awayHandledLog.joinToString("\n")
            }
        }

        fun getRecentMessages(limit: Int = 6): List<IncomingMessageRecord> =
            recentInbox.take(limit)

        fun getConversationHistory(packageName: String, sender: String): List<String> {
            val key = "${packageName}_${sender.lowercase(Locale.ROOT)}"
            return conversationHistoryByKey[key]?.toList() ?: emptyList()
        }

        private fun appendConversationHistory(packageName: String, sender: String, line: String) {
            val key = "${packageName}_${sender.lowercase(Locale.ROOT)}"
            val list = conversationHistoryByKey.getOrPut(key) { CopyOnWriteArrayList() }
            list.add(line)
            while (list.size > 8) list.removeAt(0)
        }

        fun isUrgentMessage(text: String, subject: String = ""): Boolean {
            val combined = "$subject $text".lowercase(Locale.ROOT)
            return urgentKeywords.any { combined.contains(it) }
        }

        /**
         * Dispatches an inline reply directly to a specific `IncomingMessageRecord` via `RemoteInput`
         * silently in the background without opening the app or turning on the screen.
         */
        fun replyToRecord(record: IncomingMessageRecord, replyText: String): String {
            val svc = instance ?: return "Notification Access is not enabled yet in Settings."
            val pi = record.replyIntent ?: return "Message from ${record.sender} does not support inline reply."
            val ri = record.remoteInput ?: return "Message from ${record.sender} has no RemoteInput field."
            val cleanReply = replyText.trim()
            if (cleanReply.isEmpty()) return "Reply text cannot be empty."

            return runCatching {
                val intent = Intent()
                val bundle = Bundle().apply { putCharSequence(ri.resultKey, cleanReply) }
                RemoteInput.addResultsToIntent(arrayOf(ri), intent, bundle)
                pi.send(svc, 0, intent)
                appendConversationHistory(record.packageName, record.sender, "Ansh: $cleanReply")
                "Replied to ${record.sender} on ${record.appName}: \"$cleanReply\""
            }.getOrElse { err ->
                Log.w(TAG, "RemoteInput reply failed for ${record.sender}: ${err.message}")
                "Inline reply failed: ${err.message}"
            }
        }

        /**
         * Instant inline RemoteInput reply by sender query without opening the messaging app.
         */
        fun replyToSender(senderQuery: String, replyText: String): String {
            val q = senderQuery.trim().lowercase(Locale.ROOT)
            val record = latestReplyBySender.entries
                .firstOrNull { (k, _) -> k == q || k.contains(q) || q.contains(k) }
                ?.value
                ?: recentInbox.firstOrNull { it.supportsInlineReply }
                ?: return "No active replyable notification found for '$senderQuery'."
            return replyToRecord(record, replyText)
        }

        fun buildLocalFallbackAwayReply(sender: String, incomingText: String, reason: String): String {
            val lowerSender = sender.lowercase(Locale.ROOT)
            val lowerText = incomingText.lowercase(Locale.ROOT)
            if (lowerSender.contains("mummy") || lowerSender.contains("mom") || lowerSender.contains("maa") ||
                lowerSender.contains("papa") || lowerSender.contains("dad")
            ) {
                return "Namaste ji, Ansh abhi thoda $reason hai, free hote hi aapko turant call ya message karega. Sab theek hai!"
            }
            if (lowerSender.contains("sir") || lowerSender.contains("ma'am") || lowerSender.contains("mam") ||
                lowerSender.contains("boss") || lowerSender.contains("client")
            ) {
                return "Hello, Ansh is currently $reason and will get back to you shortly as soon as he is free. Thank you!"
            }
            if (isUrgentMessage(lowerText)) {
                return "Hey, Ansh abhi $reason hai — agar urgent hai toh call kar lo, warna free hote hi turant reply karta hoon!"
            }
            return "Hey! Abhi thoda $reason hoon, free hote hi aaram se baat karta hoon."
        }

        private val otpRegex = Regex("(?i)(otp|verification code|one[\\s-]?time|passcode|pin|login code)")
        private val digitCodeRegex = Regex("\\b\\d{4,8}\\b")
        private val promoKeywords = listOf(
            "offer", "sale", "discount", "cashback", "coupon", "newsletter", "subscribe", "win ", "limited time", "%"
        )

        fun containsOtpSensitiveData(text: String, subject: String = ""): Boolean {
            val combined = "$subject $text"
            return otpRegex.containsMatchIn(combined) && digitCodeRegex.containsMatchIn(combined)
        }

        fun maskOtpText(text: String): String =
            if (containsOtpSensitiveData(text)) {
                text.replace(digitCodeRegex, "••••••")
            } else {
                text
            }

        fun classifyNotification(sender: String, subject: String, text: String, isUrgent: Boolean): String {
            if (containsOtpSensitiveData(text, subject)) return "OTP_MASKED"
            val combined = "$sender $subject $text".lowercase(Locale.ROOT)
            if (isUrgent || combined.contains("mummy") || combined.contains("mom") || combined.contains("papa") ||
                combined.contains("boss") || combined.contains("deadline") || combined.contains("meeting")
            ) {
                return "IMPORTANT"
            }
            if (promoKeywords.any { combined.contains(it) }) return "PROMOTIONAL"
            return "GENERAL"
        }

        fun suggestQuickReplies(text: String, classification: String): List<String> {
            if (classification == "OTP_MASKED" || classification == "PROMOTIONAL") return emptyList()
            val lower = text.lowercase(Locale.ROOT)
            return when {
                lower.contains("?") || lower.contains("kaha") || lower.contains("where") ->
                    listOf("Abhi free hoke batata hoon", "On the way!", "Call karta hoon")
                lower.contains("call") || lower.contains("urgent") ->
                    listOf("2 minute mein call kar raha hoon", "Busy hoon, abhi text karo")
                else ->
                    listOf("Haan, dekha!", "Thodi der mein reply karta hoon", "Sounds good!")
            }
        }
    }

    private val listenerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        Log.i(TAG, "MayaNotificationListener connected (Omnichannel WhatsApp/Instagram/Gmail ready).")
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        val appName = supportedApps[pkg] ?: return
        if (sbn.isOngoing) return

        val notif = sbn.notification ?: return
        val extras = notif.extras ?: return

        val isGroupSummary = (notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        if (isGroupSummary) return

        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val shortText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
        val convTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim().orEmpty()
        val isGroupExtra = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)

        // Extract latest message text cleanly from MessagingStyle bundles if available
        val latestMessagingText = extractLatestMessagingStyleText(extras)
        val rawText = when {
            pkg == "com.google.android.gm" && bigText.isNotBlank() -> bigText
            latestMessagingText.isNotBlank() -> latestMessagingText
            bigText.length > shortText.length && bigText.length <= 420 -> bigText
            else -> shortText
        }.trim()

        if (rawTitle.isEmpty() || rawText.isEmpty()) return
        if (rawText.equals("Checking for new messages", ignoreCase = true) ||
            rawText.contains("messages from", ignoreCase = true) ||
            rawText.contains("new messages", ignoreCase = true) && rawText.length < 24
        ) return

        if (filterMutedGroupSpam && rawTitle.contains("(") && rawTitle.contains("messages", ignoreCase = true)) {
            return
        }

        // Deduplicate rapid notification badge re-posts (15s window)
        val dedupeSig = "$pkg|${rawTitle.lowercase(Locale.ROOT)}|${rawText.lowercase(Locale.ROOT)}"
        val now = System.currentTimeMillis()
        val prevMs = lastDedupeTimestampBySig[dedupeSig] ?: 0L
        if (now - prevMs < 15_000L) return
        lastDedupeTimestampBySig[dedupeSig] = now
        if (lastDedupeTimestampBySig.size > 120) {
            lastDedupeTimestampBySig.entries.removeIf { now - it.value > 60_000L }
        }

        val isEmail = pkg == "com.google.android.gm"
        val emailSubject = if (isEmail) shortText.takeIf { it != rawText } ?: subText else ""
        if (isEmail && isAutomatedPromotionalEmail(rawTitle, emailSubject, rawText)) {
            return
        }

        val isGroupChat = isGroupExtra ||
            (convTitle.isNotBlank() && !convTitle.equals(rawTitle, ignoreCase = true)) ||
            (!isEmail && rawTitle.contains(":"))

        val (replyIntent, remoteInput) = extractReplyAction(notif)
        val isUrgent = isUrgentMessage(rawText, emailSubject)
        val timeLabel = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())

        val isOtpSensitive = containsOtpSensitiveData(rawText, emailSubject)
        val safePreview = maskOtpText(rawText)
        val classification = classifyNotification(rawTitle, emailSubject, rawText, isUrgent)
        val suggestedReplies = suggestQuickReplies(safePreview, classification)

        val record = IncomingMessageRecord(
            id = "${pkg}_${sbn.id}_${sbn.postTime}",
            appName = appName,
            packageName = pkg,
            sender = rawTitle,
            text = safePreview,
            subject = emailSubject,
            isGroupChat = isGroupChat,
            isUrgent = isUrgent && !isOtpSensitive,
            timestampLabel = timeLabel,
            replyIntent = if (isOtpSensitive) null else replyIntent,
            remoteInput = if (isOtpSensitive) null else remoteInput
        )

        listenerScope.launch {
            runCatching {
                MayaMemoryRepository(applicationContext).logNotificationHistory(
                    NotificationHistoryEntity(
                        appName = appName,
                        packageName = pkg,
                        sender = rawTitle,
                        safePreview = safePreview.take(280),
                        classification = classification,
                        suggestedRepliesCsv = suggestedReplies.joinToString("|")
                    )
                )
            }
        }

        if (isOtpSensitive) {
            // Never auto-reply to or leak OTP/verification notifications
            recentInbox.add(0, record)
            while (recentInbox.size > 30) recentInbox.removeAt(recentInbox.lastIndex)
            return
        }

        appendConversationHistory(pkg, rawTitle, "$rawTitle: $rawText")
        latestReplyBySender[rawTitle.lowercase(Locale.ROOT)] = record
        recentInbox.add(0, record)
        while (recentInbox.size > 30) recentInbox.removeAt(recentInbox.lastIndex)

        // ==================== BUSY MODE ON ====================
        if (isAwayModeActive()) {
            // 1. Urgent message ALWAYS bypasses silent mode and alerts Ansh softly via Aoede voice
            if (isUrgent) {
                Log.i(TAG, "Urgent message detected from ${record.sender} (${record.appName}) — bypassing Busy Mode silence.")
                onUrgentMessageBypass?.invoke(record)
                return
            }

            // 2. Skip group chat noise during Busy Mode
            if (isGroupChat) return

            // 3. Delegate 1-on-1 message (or personal email) to MayaAssistantService -> Gemini 2.5 Flash
            val history = getConversationHistory(pkg, rawTitle)
            val callback = onBusyModeAutoReplyNeeded
            if (callback != null) {
                callback.invoke(record, history, awayReason)
            } else if (record.supportsInlineReply) {
                // Local fallback only if AssistantService is not yet attached
                val fallback = buildLocalFallbackAwayReply(rawTitle, rawText, awayReason)
                val sent = replyToRecord(record, fallback)
                if (sent.startsWith("Replied")) {
                    recordBusyAutoReply(record, fallback)
                }
            }
            return
        }

        // ==================== BUSY MODE OFF (Interactive Voice Reply) ====================
        onIncomingMessageAnnounce?.invoke(record)
    }

    private fun extractReplyAction(notif: Notification): Pair<PendingIntent?, RemoteInput?> {
        // 1. Check standard notification actions
        notif.actions?.let { actions ->
            findRemoteInputInActions(actions)?.let { return it }
        }
        // 2. Check WearableExtender actions (used by Gmail & some Instagram/WhatsApp notifications)
        runCatching {
            val wearable = Notification.WearableExtender(notif)
            findRemoteInputInActions(wearable.actions.toTypedArray())?.let { return it }
        }
        return null to null
    }

    private fun findRemoteInputInActions(actions: Array<Notification.Action>): Pair<PendingIntent, RemoteInput>? {
        for (action in actions) {
            val inputs = action.remoteInputs ?: continue
            val ri = inputs.firstOrNull { it.allowFreeFormInput } ?: inputs.firstOrNull()
            val pi = action.actionIntent
            if (ri != null && pi != null) {
                return pi to ri
            }
        }
        return null
    }

    private fun extractLatestMessagingStyleText(extras: Bundle): String {
        return runCatching {
            @Suppress("DEPRECATION")
            val parcelables = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelableArray(Notification.EXTRA_MESSAGES, Bundle::class.java)
            } else {
                extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.mapNotNull { it as? Bundle }?.toTypedArray()
            }
            val lastBundle = parcelables?.lastOrNull() ?: return ""
            lastBundle.getCharSequence("text")?.toString()?.trim().orEmpty()
        }.getOrDefault("")
    }

    private fun isAutomatedPromotionalEmail(sender: String, subject: String, body: String): Boolean {
        val combined = "$sender $subject ${body.take(120)}".lowercase(Locale.ROOT)
        return automatedEmailSkipHints.any { combined.contains(it) }
    }
}
