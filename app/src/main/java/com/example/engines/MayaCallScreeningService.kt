package com.example.engines

import android.content.Intent
import android.telecom.Call
import android.telecom.CallScreeningService
import androidx.core.content.ContextCompat
import com.example.service.MayaAssistantService

/**
 * ENGINE 2: Incoming Call Screening & Announcer Service (`MayaCallScreeningService`).
 * Notifies MayaAssistantService immediately when a call arrives so Maya suppresses the ringtone
 * temporarily and asks Ansh out loud whether to answer, speaker, silence, ignore, or decline —
 * while NEVER speaking into the phone call itself.
 */
class MayaCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        if (callDetails.callDirection == Call.Details.DIRECTION_INCOMING) {
            val rawNumber = callDetails.handle?.schemeSpecificPart.orEmpty()
            val intent = Intent(this, MayaAssistantService::class.java).apply {
                action = MayaAssistantService.ACTION_INCOMING_CALL
                putExtra(MayaAssistantService.EXTRA_TEXT, rawNumber)
            }
            runCatching { ContextCompat.startForegroundService(this, intent) }
        }

        // Allow the call normally without blocking
        val response = CallResponse.Builder()
            .setDisallowCall(false)
            .setRejectCall(false)
            .setSilenceCall(false)
            .setSkipCallLog(false)
            .setSkipNotification(false)
            .build()
        respondToCall(callDetails, response)
    }
}
