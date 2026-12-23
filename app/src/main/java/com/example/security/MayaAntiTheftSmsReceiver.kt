package com.example.security

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import com.example.data.SecurePreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * JARVIS Autonomous Upgrade #4 — Anti-Theft Secret SMS Receiver (`MayaAntiTheftSmsReceiver`):
 * Listens for incoming SMS messages and checks if the body matches Ansh's encrypted recovery code
 * stored in `SecurePreferencesRepository`. Only activates when a recovery code (>= 4 chars) is set.
 * Runs silently in the background even if Maya is in Gaming Mode / killed so phone theft protection
 * remains resilient.
 */
class MayaAntiTheftSmsReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "MayaAntiTheftSms"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val prefs = SecurePreferencesRepository(context.applicationContext)
        val secretCode = prefs.getAntiTheftSecretCode()
        if (secretCode.length < 4) return

        val messages = runCatching {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        }.getOrNull() ?: return
        if (messages.isEmpty()) return

        val sender = messages.firstOrNull()?.originatingAddress.orEmpty().trim()
        val fullBody = messages.joinToString("") { it.messageBody.orEmpty() }.trim()
        if (fullBody.isBlank()) return

        val matched = fullBody.equals(secretCode, ignoreCase = true) ||
            fullBody.contains(secretCode, ignoreCase = true)
        if (!matched) return

        Log.w(TAG, "Matched encrypted Anti-Theft secret SMS from $sender!")
        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                AntiTheftShieldEngine.executeSilentRecoveryProtocol(
                    context = context.applicationContext,
                    senderPhone = sender
                )
            } catch (e: Exception) {
                Log.e(TAG, "Anti-Theft recovery execution error: ${e.message}")
            } finally {
                runCatching { pendingResult.finish() }
            }
        }
    }
}
