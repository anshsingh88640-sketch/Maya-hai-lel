package com.example.security

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.location.Location
import android.location.LocationManager
import android.media.ImageReader
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.telephony.SmsManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.SecurePreferencesRepository
import com.example.db.MayaMemoryRepository
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * JARVIS Autonomous Upgrade #4 — Anti-Theft Secret SMS / Command Shield (`AntiTheftShieldEngine`):
 * Triggered silently when an incoming SMS matches Ansh's encrypted recovery code:
 * 1. Immediately locks the device via `MayaDeviceAdminReceiver.lockScreenNow(context)`.
 * 2. Silently captures a front-camera photo using offscreen Camera2 `ImageReader` (no UI, no flash)
 *    saved into `filesDir/anti_theft/intruder_<timestamp>.jpg`.
 * 3. Grabs current GPS coordinates (FusedLocationProvider + LocationManager fallback).
 * 4. Sends an SMS reply back to the sender with the exact Google Maps link, battery level, lock status,
 *    and intruder photo capture confirmation.
 * 5. Records a timestamped forensic alert entry in `MayaMemoryDb`'s Important Vault.
 */
object AntiTheftShieldEngine {

    private const val TAG = "AntiTheftShield"

    suspend fun executeSilentRecoveryProtocol(
        context: Context,
        senderPhone: String
    ) = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        Log.w(TAG, "Anti-Theft Secret SMS matched from $senderPhone — executing silent recovery shield!")

        // 1. Lock the device immediately via DevicePolicyManager (or Accessibility fallback)
        val locked = MayaDeviceAdminReceiver.lockScreenNow(appCtx)

        // 2. Silently capture front-camera photo offscreen via Camera2
        val photoFile = captureSilentFrontCameraPhoto(appCtx)

        // 3. Grab latest GPS coordinates
        val location = fetchCurrentGpsLocation(appCtx)
        val batteryPct = readBatteryPercent(appCtx)

        val locationSummary = if (location != null) {
            val lat = String.format(Locale.US, "%.6f", location.latitude)
            val lng = String.format(Locale.US, "%.6f", location.longitude)
            "https://maps.google.com/?q=$lat,$lng (acc ${location.accuracy.toInt()}m)"
        } else {
            "GPS unavailable (enable Location)"
        }

        val photoSummary = if (photoFile != null) {
            "Front photo saved (${photoFile.name})"
        } else {
            "Front photo skipped (camera busy/permission)"
        }

        val replyBody = buildString {
            append("MAYA ANTI-THEFT SHIELD: ")
            append(if (locked) "Phone LOCKED. " else "Lock requested. ")
            append("Battery: $batteryPct%. ")
            append("Location: $locationSummary. ")
            append(photoSummary)
        }

        // 4. Reply via SMS to sender (and log forensic record in Important Vault)
        if (senderPhone.isNotBlank()) {
            sendSmsSilently(appCtx, senderPhone, replyBody)
        }

        runCatching {
            val prefs = SecurePreferencesRepository(appCtx)
            val memoryRepo = MayaMemoryRepository(appCtx)
            val ts = SimpleDateFormat("dd MMM yyyy, hh:mm:ss a", Locale.US).format(Date())
            memoryRepo.saveImportant(
                title = "Anti-Theft Alert ($ts)",
                content = "Triggered by SMS from $senderPhone | $replyBody | File: ${photoFile?.absolutePath ?: "none"} | Emergency Contact: ${prefs.readSync().emergencyContact}"
            )
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun captureSilentFrontCameraPhoto(context: Context): File? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }

        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
        val frontCameraId = runCatching {
            cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            } ?: cameraManager.cameraIdList.firstOrNull()
        }.getOrNull() ?: return null

        val thread = HandlerThread("MayaAntiTheftCam").apply { start() }
        val handler = Handler(thread.looper)
        val resultDeferred = CompletableDeferred<File?>()
        var openedCamera: CameraDevice? = null
        var activeSession: CameraCaptureSession? = null
        var imageReader: ImageReader? = null

        try {
            val reader = ImageReader.newInstance(640, 480, ImageFormat.JPEG, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ r ->
                val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val buf = image.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    val dir = File(context.filesDir, "anti_theft").apply { mkdirs() }
                    val outFile = File(dir, "intruder_${System.currentTimeMillis()}.jpg")
                    FileOutputStream(outFile).use { it.write(bytes) }
                    Log.w(TAG, "Silent front-camera photo captured: ${outFile.absolutePath}")
                    if (!resultDeferred.isCompleted) resultDeferred.complete(outFile)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed saving anti-theft photo: ${e.message}")
                    if (!resultDeferred.isCompleted) resultDeferred.complete(null)
                } finally {
                    image.close()
                }
            }, handler)

            cameraManager.openCamera(frontCameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    openedCamera = camera
                    runCatching {
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(reader.surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    activeSession = session
                                    runCatching {
                                        val captureReq = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                                            addTarget(reader.surface)
                                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                            set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                                        }.build()
                                        session.capture(captureReq, null, handler)
                                    }.onFailure {
                                        if (!resultDeferred.isCompleted) resultDeferred.complete(null)
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    if (!resultDeferred.isCompleted) resultDeferred.complete(null)
                                }
                            },
                            handler
                        )
                    }.onFailure {
                        if (!resultDeferred.isCompleted) resultDeferred.complete(null)
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    runCatching { camera.close() }
                    if (!resultDeferred.isCompleted) resultDeferred.complete(null)
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    runCatching { camera.close() }
                    if (!resultDeferred.isCompleted) resultDeferred.complete(null)
                }
            }, handler)

            return withTimeoutOrNull(4500L) { resultDeferred.await() }
        } catch (e: Exception) {
            Log.w(TAG, "Silent Camera2 capture unavailable: ${e.message}")
            return null
        } finally {
            runCatching { activeSession?.close() }
            runCatching { openedCamera?.close() }
            runCatching { imageReader?.close() }
            runCatching { thread.quitSafely() }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun fetchCurrentGpsLocation(context: Context): Location? {
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null

        val fused = LocationServices.getFusedLocationProviderClient(context)
        val freshDeferred = CompletableDeferred<Location?>()
        val cts = CancellationTokenSource()
        runCatching {
            fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                .addOnSuccessListener { loc -> if (!freshDeferred.isCompleted) freshDeferred.complete(loc) }
                .addOnFailureListener { if (!freshDeferred.isCompleted) freshDeferred.complete(null) }
        }.onFailure {
            if (!freshDeferred.isCompleted) freshDeferred.complete(null)
        }

        val fresh = withTimeoutOrNull(4500L) { freshDeferred.await() }
        if (fresh != null) return fresh

        val lastDeferred = CompletableDeferred<Location?>()
        runCatching {
            fused.lastLocation
                .addOnSuccessListener { loc -> if (!lastDeferred.isCompleted) lastDeferred.complete(loc) }
                .addOnFailureListener { if (!lastDeferred.isCompleted) lastDeferred.complete(null) }
        }.onFailure {
            if (!lastDeferred.isCompleted) lastDeferred.complete(null)
        }
        val last = withTimeoutOrNull(2000L) { lastDeferred.await() }
        if (last != null) return last

        return runCatching {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            lm?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }.getOrNull()
    }

    private fun sendSmsSilently(context: Context, destination: String, message: String) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "SEND_SMS not granted — cannot send Anti-Theft SMS reply.")
            return
        }
        runCatching {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            } ?: return
            val parts = smsManager.divideMessage(message)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(destination, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(destination, null, message, null, null)
            }
            Log.w(TAG, "Anti-Theft SMS location reply dispatched to $destination.")
        }.onFailure { err ->
            Log.e(TAG, "Anti-Theft SMS dispatch failed: ${err.message}")
        }
    }

    private fun readBatteryPercent(context: Context): Int {
        return runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) (level * 100) / scale else -1
        }.getOrDefault(-1)
    }
}
