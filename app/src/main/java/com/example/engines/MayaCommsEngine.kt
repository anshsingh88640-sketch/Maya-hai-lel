package com.example.engines

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.SmsManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.net.URLEncoder
import java.util.Locale

/**
 * ENGINE 2: WhatsApp, Calls & SMS Communication Hub (`MayaCommsEngine`)
 * Handles incoming call actions (NEVER speaking into the call), outgoing calls,
 * SMS send/read, and WhatsApp automation (message, voice/video call, file/photo share).
 */
class MayaCommsEngine(
    private val context: Context,
    private val onMuteMayaBeforeCallAnswer: () -> Unit
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager

    private var savedRingVolume: Int? = null

    fun suppressRingtoneForAnnouncement() {
        runCatching {
            val cur = audioManager.getStreamVolume(AudioManager.STREAM_RING)
            if (cur > 0) {
                savedRingVolume = cur
                audioManager.setStreamVolume(AudioManager.STREAM_RING, 1, 0)
            }
        }
    }

    fun restoreRingtoneVolume() {
        savedRingVolume?.let { vol ->
            runCatching { audioManager.setStreamVolume(AudioManager.STREAM_RING, vol, 0) }
            savedRingVolume = null
        }
    }

    // ==================== INCOMING CALL CONTROLS (NEVER SPEAK INTO CALL) ====================

    @SuppressLint("MissingPermission")
    fun answerCall(): String {
        // CRITICAL: Immediately silence Maya so she NEVER speaks into the phone call
        onMuteMayaBeforeCallAnswer()
        restoreRingtoneVolume()
        if (!hasPermission(Manifest.permission.ANSWER_PHONE_CALLS)) {
            return "Answer Phone Calls permission required."
        }
        return runCatching {
            @Suppress("DEPRECATION")
            telecomManager.acceptRingingCall()
            "Call answered. Maya muted."
        }.getOrElse { "Could not answer call: ${it.message}" }
    }

    @SuppressLint("MissingPermission")
    fun answerOnSpeaker(): String {
        val result = answerCall()
        CoroutineScope(Dispatchers.Main).launch {
            delay(550)
            enableSpeakerphone(true)
        }
        return "$result Speakerphone enabled."
    }

    @SuppressLint("MissingPermission")
    fun silenceRinger(): String {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                telecomManager.silenceRinger()
            } else {
                audioManager.setStreamVolume(AudioManager.STREAM_RING, 0, 0)
            }
            "Call ringer silenced."
        }.getOrElse { "Could not silence ringer: ${it.message}" }
    }

    fun ignoreCall(): String {
        silenceRinger()
        return "Ignoring incoming call silently."
    }

    @SuppressLint("MissingPermission")
    fun endCall(): String {
        restoreRingtoneVolume()
        if (!hasPermission(Manifest.permission.ANSWER_PHONE_CALLS)) {
            return "Answer Phone Calls permission required to end call."
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                telecomManager.endCall()
                "Call declined/ended."
            } else {
                "End call requires Android 9+."
            }
        }.getOrElse { "Could not end call: ${it.message}" }
    }

    private fun enableSpeakerphone(enabled: Boolean) {
        runCatching {
            audioManager.mode = AudioManager.MODE_IN_CALL
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (enabled) {
                    val speaker = audioManager.availableCommunicationDevices
                        .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    if (speaker != null) {
                        audioManager.setCommunicationDevice(speaker)
                    }
                } else {
                    audioManager.clearCommunicationDevice()
                }
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = enabled
            }
        }
    }

    // ==================== CONTACTS LOOKUP ====================

    fun resolveContactPhone(contactNameOrNumber: String): Pair<String, String>? {
        val raw = contactNameOrNumber.trim()
        if (raw.isEmpty()) return null
        val digitsOnly = raw.replace(Regex("[^0-9+]"), "")
        if (digitsOnly.length >= 7 && raw.count { it.isDigit() } >= 7) {
            return raw to digitsOnly
        }

        if (!hasPermission(Manifest.permission.READ_CONTACTS)) return null

        val queryLower = raw.lowercase(Locale.ROOT)
        var bestMatch: Pair<String, String>? = null
        var bestScore = 0

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            null,
            null,
            null
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIdx)?.trim().orEmpty()
                val num = cursor.getString(numIdx)?.trim().orEmpty()
                if (name.isEmpty() || num.isEmpty()) continue
                val nLower = name.lowercase(Locale.ROOT)
                val score = when {
                    nLower == queryLower -> 100
                    nLower.startsWith(queryLower) -> 85
                    nLower.contains(queryLower) -> 70
                    else -> 0
                }
                if (score > bestScore) {
                    bestScore = score
                    bestMatch = name to num
                }
            }
        }
        return bestMatch
    }

    fun resolveContactNameByNumber(phoneNumber: String): String {
        if (phoneNumber.isBlank()) return "Unknown Caller"
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) return phoneNumber
        return runCatching {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phoneNumber)
            )
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else phoneNumber
            } ?: phoneNumber
        }.getOrDefault(phoneNumber)
    }

    // ==================== OUTGOING CALLS & SMS ====================

    @SuppressLint("MissingPermission")
    fun makePhoneCall(contactName: String): String {
        val resolved = resolveContactPhone(contactName)
            ?: return "Contact '$contactName' not found or Contacts permission missing."
        if (!hasPermission(Manifest.permission.CALL_PHONE)) {
            return "CALL_PHONE permission required to place calls directly."
        }
        onMuteMayaBeforeCallAnswer()
        val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:${Uri.encode(resolved.second)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            "Calling ${resolved.first} (${resolved.second})."
        }.getOrElse { "Call failed: ${it.message}" }
    }

    fun sendSms(contactName: String, message: String): String {
        if (!hasPermission(Manifest.permission.SEND_SMS)) {
            return "SEND_SMS permission required to send SMS."
        }
        val resolved = resolveContactPhone(contactName)
            ?: return "Contact '$contactName' not found."
        return runCatching {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val parts = smsManager.divideMessage(message)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(resolved.second, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(resolved.second, null, message, null, null)
            }
            "SMS sent to ${resolved.first}: \"$message\""
        }.getOrElse { "SMS failed: ${it.message}" }
    }

    fun readUnreadSms(limit: Int = 5): String {
        if (!hasPermission(Manifest.permission.READ_SMS)) {
            return "READ_SMS permission required to read unread SMS."
        }
        val results = mutableListOf<String>()
        runCatching {
            context.contentResolver.query(
                Uri.parse("content://sms/inbox"),
                arrayOf("address", "body", "date"),
                "read = 0",
                null,
                "date DESC"
            )?.use { cursor ->
                val addrIdx = cursor.getColumnIndex("address")
                val bodyIdx = cursor.getColumnIndex("body")
                while (cursor.moveToNext() && results.size < limit) {
                    val addr = cursor.getString(addrIdx).orEmpty()
                    val body = cursor.getString(bodyIdx).orEmpty().take(160)
                    val sender = resolveContactNameByNumber(addr)
                    results.add("• $sender: $body")
                }
            }
        }
        return if (results.isEmpty()) {
            "No unread SMS messages found."
        } else {
            "Unread SMS (${results.size}):\n${results.joinToString("\n")}"
        }
    }

    // ==================== WHATSAPP AUTOMATION ====================

    fun whatsappAction(
        contactName: String,
        actionType: String,
        payload: String = "",
        attachmentUri: Uri? = null
    ): String {
        val wpPkg = detectWhatsAppPackage()
            ?: return "WhatsApp is not installed on this device."
        val act = actionType.trim().lowercase(Locale.ROOT)

        // Share photo/file directly to WhatsApp
        if ((act.contains("share") || act.contains("file") || act.contains("photo")) && attachmentUri != null) {
            val mime = context.contentResolver.getType(attachmentUri) ?: "*/*"
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                `package` = wpPkg
                putExtra(Intent.EXTRA_STREAM, attachmentUri)
                if (payload.isNotBlank()) putExtra(Intent.EXTRA_TEXT, payload)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(shareIntent)
            if (contactName.isNotBlank()) {
                CoroutineScope(Dispatchers.Main).launch {
                    delay(1100)
                    MayaAccessibilityService.instance?.clickUiElement("search")
                    delay(350)
                    MayaAccessibilityService.instance?.typeIntoField(contactName, pressSend = false)
                    delay(600)
                    MayaAccessibilityService.instance?.clickUiElement(contactName)
                    delay(450)
                    MayaAccessibilityService.instance?.clickUiElement("send")
                }
            }
            return "Sharing attachment to $contactName on WhatsApp."
        }

        val resolved = resolveContactPhone(contactName)
        val digits = resolved?.second?.replace(Regex("[^0-9]"), "")?.let { num ->
            if (num.length == 10) "91$num" else num
        }

        if (digits != null) {
            val encodedMsg = if (act == "message" && payload.isNotBlank()) {
                "&text=${URLEncoder.encode(payload, "UTF-8")}"
            } else {
                ""
            }
            val url = "https://api.whatsapp.com/send?phone=$digits$encodedMsg"
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                `package` = wpPkg
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }

            CoroutineScope(Dispatchers.Main).launch {
                delay(1400)
                val acc = MayaAccessibilityService.instance ?: return@launch
                when {
                    act.contains("video") -> acc.clickUiElement("video call")
                    act.contains("voice") || act.contains("call") -> acc.clickUiElement("voice call")
                    act == "message" -> acc.clickUiElement("send")
                }
            }
            val label = resolved.first
            return when {
                act.contains("video") -> "Starting WhatsApp video call with $label."
                act.contains("voice") || act.contains("call") -> "Starting WhatsApp voice call with $label."
                else -> "Sending WhatsApp message to $label: \"$payload\""
            }
        }

        // Fallback: open WhatsApp & search contact by name via Accessibility
        val acc = MayaAccessibilityService.instance
            ?: return "Contact '$contactName' not found and Accessibility Agent is disabled."
        acc.openApp("whatsapp")
        CoroutineScope(Dispatchers.Main).launch {
            delay(1000)
            acc.clickUiElement("search")
            delay(400)
            acc.typeIntoField(contactName, pressSend = false)
            delay(750)
            acc.clickUiElement(contactName)
            delay(650)
            when {
                act.contains("video") -> acc.clickUiElement("video call")
                act.contains("voice") || act.contains("call") -> acc.clickUiElement("voice call")
                else -> if (payload.isNotBlank()) acc.typeIntoField(payload, pressSend = true)
            }
        }
        return "Automating WhatsApp $act for $contactName."
    }

    /**
     * WHATSAPP VOICE MESSAGE (AUDIO NOTE) SENDER
     * - Method A (Direct Audio Note Share): When [synthesizedAudioFile] exists (generated offline via
     *   Sherpa-ONNX HindiFemale TTS into `cacheDir/voice_notes/`), shares audio MIME type via FileProvider
     *   directly to `com.whatsapp` and automates selecting [contactName] and pressing Send.
     * - Method B (Live Mic Hold Fallback): When [preferLiveMicHold] is true or no audio file was
     *   synthesized, opens the contact's WhatsApp chat, locates the bottom-right Voice Message mic
     *   button, performs a `dispatchGesture` long-press-and-hold (4500ms+) while speaking [messageText]
     *   on speaker via [onSpeakForMicHoldFallback], and releases to send the native green voice note.
     */
    fun sendWhatsAppVoiceNote(
        contactName: String,
        messageText: String,
        synthesizedAudioFile: File? = null,
        preferLiveMicHold: Boolean = false,
        onSpeakForMicHoldFallback: ((String) -> Unit)? = null
    ): String {
        val wpPkg = detectWhatsAppPackage()
            ?: return "WhatsApp is not installed on this device."

        val resolved = resolveContactPhone(contactName)
        val displayTarget = resolved?.first ?: contactName.trim()

        // METHOD A: Direct Audio Note Share (Offline HindiFemale WAV/OGG -> WhatsApp ACTION_SEND)
        if (!preferLiveMicHold && synthesizedAudioFile != null && synthesizedAudioFile.exists() && synthesizedAudioFile.length() > 1024L) {
            val audioUri = runCatching {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    synthesizedAudioFile
                )
            }.getOrNull()

            if (audioUri != null) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "audio/*"
                    `package` = wpPkg
                    putExtra(Intent.EXTRA_STREAM, audioUri)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val launched = runCatching {
                    context.startActivity(shareIntent)
                    true
                }.getOrDefault(false)

                if (launched) {
                    CoroutineScope(Dispatchers.Main).launch {
                        val acc = MayaAccessibilityService.instance ?: return@launch
                        delay(1250L)
                        acc.clickUiElement("search")
                        delay(400L)
                        acc.typeIntoField(displayTarget, pressSend = false)
                        delay(750L)
                        acc.clickUiElement(displayTarget)
                        delay(500L)
                        // First send selects recipient; second send confirms forwarding the audio note
                        acc.clickUiElement("send")
                        delay(750L)
                        acc.clickUiElement("send")
                    }
                    return "Sending offline HindiFemale voice note to $displayTarget on WhatsApp: \"$messageText\""
                }
            }
        }

        // METHOD B: Live Mic Hold Fallback (Open chat -> Long-press bottom-right Voice Note Mic 4500ms+ -> Speak -> Release)
        val acc = MayaAccessibilityService.instance
            ?: return "Enable Maya Accessibility Agent in Launch Setup to record & send WhatsApp voice notes."

        val digits = resolved?.second?.replace(Regex("[^0-9]"), "")?.let { num ->
            if (num.length == 10) "91$num" else num
        }

        // Estimate duration dynamically (min 4500ms, max 9500ms based on word count)
        val wordCount = messageText.trim().split(Regex("\\s+")).size
        val holdDurationMs = (maxOf(4500L, wordCount * 520L + 1600L)).coerceAtMost(9500L)

        if (digits != null) {
            val chatIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$digits")).apply {
                `package` = wpPkg
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(chatIntent) }

            CoroutineScope(Dispatchers.Main).launch {
                delay(1650L)
                acc.holdWhatsAppVoiceNoteMic(durationMs = holdDurationMs) {
                    onSpeakForMicHoldFallback?.invoke(messageText)
                }
            }
        } else {
            acc.openApp("whatsapp")
            CoroutineScope(Dispatchers.Main).launch {
                delay(1100L)
                acc.clickUiElement("search")
                delay(400L)
                acc.typeIntoField(displayTarget, pressSend = false)
                delay(750L)
                acc.clickUiElement(displayTarget)
                delay(850L)
                acc.holdWhatsAppVoiceNoteMic(durationMs = holdDurationMs) {
                    onSpeakForMicHoldFallback?.invoke(messageText)
                }
            }
        }

        return "Opening $displayTarget's WhatsApp chat and recording live voice note (${holdDurationMs / 1000}s)!"
    }

    // ==================== TELEPHONY CALLBACK (INCOMING CALL FALLBACK + OFFHOOK MUTE) ====================

    private var telephonyCallbackApi31: Any? = null

    @Suppress("DEPRECATION")
    private var legacyPhoneListener: PhoneStateListener? = null

    @SuppressLint("MissingPermission")
    fun registerTelephonyCallback(
        onIncomingRinging: (callerLabel: String) -> Unit,
        onCallOffhook: () -> Unit,
        onCallIdle: () -> Unit
    ) {
        if (!hasPermission(Manifest.permission.READ_PHONE_STATE)) return
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (telephonyCallbackApi31 != null) return
            val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) {
                    when (state) {
                        TelephonyManager.CALL_STATE_RINGING -> onIncomingRinging("Incoming Caller")
                        TelephonyManager.CALL_STATE_OFFHOOK -> {
                            onMuteMayaBeforeCallAnswer()
                            onCallOffhook()
                        }
                        TelephonyManager.CALL_STATE_IDLE -> {
                            restoreRingtoneVolume()
                            onCallIdle()
                        }
                    }
                }
            }
            runCatching {
                tm.registerTelephonyCallback(ContextCompat.getMainExecutor(context), cb)
                telephonyCallbackApi31 = cb
            }
        } else {
            if (legacyPhoneListener != null) return
            @Suppress("DEPRECATION")
            val listener = object : PhoneStateListener() {
                @Deprecated("Deprecated in Java")
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    when (state) {
                        TelephonyManager.CALL_STATE_RINGING -> {
                            val label = if (!phoneNumber.isNullOrBlank()) {
                                resolveContactNameByNumber(phoneNumber)
                            } else "Incoming Caller"
                            onIncomingRinging(label)
                        }
                        TelephonyManager.CALL_STATE_OFFHOOK -> {
                            onMuteMayaBeforeCallAnswer()
                            onCallOffhook()
                        }
                        TelephonyManager.CALL_STATE_IDLE -> {
                            restoreRingtoneVolume()
                            onCallIdle()
                        }
                    }
                }
            }
            @Suppress("DEPRECATION")
            runCatching {
                tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                legacyPhoneListener = listener
            }
        }
    }

    fun unregisterTelephonyCallback() {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val cb = telephonyCallbackApi31 as? TelephonyCallback ?: return
            runCatching { tm.unregisterTelephonyCallback(cb) }
            telephonyCallbackApi31 = null
        } else {
            @Suppress("DEPRECATION")
            val listener = legacyPhoneListener ?: return
            @Suppress("DEPRECATION")
            runCatching { tm.listen(listener, PhoneStateListener.LISTEN_NONE) }
            legacyPhoneListener = null
        }
    }

    private fun detectWhatsAppPackage(): String? {
        val pm = context.packageManager
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            val found = runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
            if (found) return pkg
        }
        return null
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
