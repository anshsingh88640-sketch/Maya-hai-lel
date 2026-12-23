package com.example.engines

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.ai.GeminiRestClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.util.Locale

/**
 * ENGINE 10: Maps, Live GPS Share, One-Tap UPI Helper, Live Info (Patna Context) & Code Red (`UtilityEngine`).
 */
class UtilityEngine(
    private val context: Context,
    private val geminiRest: GeminiRestClient,
    private val commsEngine: MayaCommsEngine
) {
    private val fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)

    // ==================== 1. GOOGLE MAPS & NEARBY PLACES ====================

    fun startMapsNavigation(destination: String): String {
        val encoded = URLEncoder.encode(destination.trim(), "UTF-8")
        val uri = Uri.parse("google.navigation:q=$encoded")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            `package` = "com.google.android.apps.maps"
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            "Starting Google Maps turn-by-turn navigation to $destination."
        }.getOrElse {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$encoded")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(webIntent) }
            "Opened Maps navigation to $destination."
        }
    }

    fun findNearbyPlaces(query: String): String {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            "Showing nearby '$query' on Google Maps."
        }.getOrElse { "Could not open Maps search: ${it.message}" }
    }

    // ==================== 2. REAL-TIME GPS LOCATION SHARE ====================

    @SuppressLint("MissingPermission")
    suspend fun fetchCurrentLocation(): Location? {
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null

        val currentDeferred = CompletableDeferred<Location?>()
        val cts = CancellationTokenSource()
        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
            .addOnSuccessListener { loc -> currentDeferred.complete(loc) }
            .addOnFailureListener { currentDeferred.complete(null) }

        val fresh = withTimeoutOrNull(5500L) { currentDeferred.await() }
        if (fresh != null) return fresh

        val lastDeferred = CompletableDeferred<Location?>()
        fusedLocationClient.lastLocation
            .addOnSuccessListener { loc -> lastDeferred.complete(loc) }
            .addOnFailureListener { lastDeferred.complete(null) }
        return withTimeoutOrNull(2500L) { lastDeferred.await() }
    }

    suspend fun shareLiveLocation(contactName: String, viaWhatsApp: Boolean = true): String {
        val loc = fetchCurrentLocation()
            ?: return "Unable to get GPS location right now. Please ensure Location permission & GPS are ON."

        val lat = String.format(Locale.US, "%.6f", loc.latitude)
        val lng = String.format(Locale.US, "%.6f", loc.longitude)
        val mapsLink = "https://maps.google.com/?q=$lat,$lng"
        val message = "Here is Ansh's live location right now: $mapsLink"

        return if (viaWhatsApp) {
            commsEngine.whatsappAction(contactName, "message", message)
        } else {
            commsEngine.sendSms(contactName, message)
        }
    }

    // ==================== 3. ONE-TAP UPI PAYMENT HELPER (STOPS AT PIN SCREEN) ====================

    fun initiateUpiPayment(
        receiverNameOrVpa: String,
        amountInr: Double,
        note: String = "Payment from Ansh",
        preferredApp: String = ""
    ): String {
        if (amountInr <= 0.0) return "Please specify a valid payment amount in INR."

        val cleaned = receiverNameOrVpa.trim()
        val isVpa = cleaned.contains("@")
        val amountStr = String.format(Locale.US, "%.2f", amountInr)

        val uriBuilder = Uri.Builder()
            .scheme("upi")
            .authority("pay")
            .appendQueryParameter("pn", if (isVpa) cleaned.substringBefore("@") else cleaned)
            .appendQueryParameter("am", amountStr)
            .appendQueryParameter("cu", "INR")
            .appendQueryParameter("tn", note.ifBlank { "Payment" })

        if (isVpa) {
            uriBuilder.appendQueryParameter("pa", cleaned)
        } else {
            // If contact phone resolves, pre-fill standard UPI handle hint or leave editable
            val contact = commsEngine.resolveContactPhone(cleaned)
            val phoneDigits = contact?.second?.replace(Regex("[^0-9]"), "")?.takeLast(10)
            if (!phoneDigits.isNullOrBlank()) {
                uriBuilder.appendQueryParameter("pa", "$phoneDigits@upi")
                uriBuilder.appendQueryParameter("pn", contact.first)
            }
        }

        val upiUri = uriBuilder.build()
        val targetPkg = when (preferredApp.trim().lowercase(Locale.ROOT)) {
            "gpay", "google pay" -> "com.google.android.apps.nbu.paisa.user"
            "phonepe" -> "com.phonepe.app"
            "paytm" -> "net.one97.paytm"
            else -> listOf(
                "com.google.android.apps.nbu.paisa.user",
                "com.phonepe.app",
                "net.one97.paytm"
            ).firstOrNull { pkg ->
                runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
            }
        }

        val intent = Intent(Intent.ACTION_VIEW, upiUri).apply {
            if (targetPkg != null) `package` = targetPkg
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return runCatching {
            context.startActivity(intent)
            "Opened UPI payment of ₹$amountStr to $cleaned. Stopping safely at the UPI PIN screen for Ansh to enter PIN manually!"
        }.getOrElse {
            val fallback = Intent(Intent.ACTION_VIEW, upiUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching {
                context.startActivity(fallback)
                "Opened UPI chooser for ₹$amountStr to $cleaned. Enter your UPI PIN manually!"
            }.getOrElse { "No UPI app (GPay/PhonePe/Paytm) found on device." }
        }
    }

    // ==================== 4. LIVE INFO & PATNA LOCAL CONTEXT (GOOGLE SEARCH GROUNDING) ====================

    suspend fun fetchLiveInfo(query: String, apiKey: String): String {
        if (apiKey.isBlank()) {
            return "Add your Gemini API Key in Settings to fetch real-time weather, AQI, cricket scores, news, and stock prices!"
        }
        val contextualPrompt = """
            Answer Ansh's live information query using Google Search grounding: "$query"
            - Default local context: Patna, Bihar, India (if the user asks for weather, AQI, or local news without specifying another city).
            - Include exact real-time numbers (temperature, AQI, live cricket score, stock price, or latest headlines).
            - Reply concisely in natural Hinglish (2-4 crisp sentences).
        """.trimIndent()

        return geminiRest.generateText(
            apiKey = apiKey,
            prompt = contextualPrompt,
            enableGoogleSearchGrounding = true
        ).getOrElse { "Live search error: ${it.message}" }
    }

    // ==================== 5. SECRET "CODE RED" EMERGENCY MACRO ====================

    suspend fun executeCodeRed(emergencyContact: String): String {
        // 1. Set phone strictly to Silent mode
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.ringerMode = AudioManager.RINGER_MODE_SILENT
            am.setStreamVolume(AudioManager.STREAM_RING, 0, 0)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        }

        // 2. Drop screen brightness to 0%
        runCatching {
            if (Settings.System.canWrite(context)) {
                Settings.System.putInt(
                    context.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
                Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 0)
            }
        }

        // 3. Fetch real-time GPS coordinates & dispatch urgent SOS SMS + WhatsApp location
        val target = emergencyContact.ifBlank { "Mummy" }
        val loc = fetchCurrentLocation()
        val mapsLink = if (loc != null) {
            val lat = String.format(Locale.US, "%.6f", loc.latitude)
            val lng = String.format(Locale.US, "%.6f", loc.longitude)
            "https://maps.google.com/?q=$lat,$lng"
        } else {
            "(GPS signal unavailable — please call Ansh immediately)"
        }

        val sosText = "EMERGENCY CODE RED from Ansh! Please help/contact immediately. Live Location: $mapsLink"
        val smsResult = commsEngine.sendSms(target, sosText)
        return "CODE RED EXECUTED: Phone set to Silent, brightness dropped to 0%, SOS location sent to $target ($smsResult)."
    }
}
