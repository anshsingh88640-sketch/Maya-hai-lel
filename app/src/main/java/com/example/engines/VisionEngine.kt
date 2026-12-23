package com.example.engines

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import com.example.ai.GeminiRestClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * ENGINE 4: On-Demand Screen & Camera Vision Suite (`VisionEngine`).
 * STRICT RULE: Never continuously records the screen. Captures ONE frame strictly on command,
 * analyzes via Gemini Multimodal Vision + Accessibility UI tree, executes screen action if requested,
 * or inspects clipboard links safely via Google Search grounding.
 */
class VisionEngine(
    private val context: Context,
    private val geminiRest: GeminiRestClient,
    val mlKitEngine: OnDeviceMlKitEngine = OnDeviceMlKitEngine()
) {
    companion object {
        @Volatile
        private var pendingCameraDeferred: CompletableDeferred<Pair<ByteArray?, String?>>? = null

        @Volatile
        private var pendingScreenDeferred: CompletableDeferred<Pair<ByteArray?, String?>>? = null

        fun completeCameraCapture(jpeg: ByteArray?, error: String?) {
            pendingCameraDeferred?.complete(jpeg to error)
            pendingCameraDeferred = null
        }

        fun completeScreenCapture(jpeg: ByteArray?, error: String?) {
            pendingScreenDeferred?.complete(jpeg to error)
            pendingScreenDeferred = null
        }

        /**
         * Captures ONE single screen frame via MediaProjection + ImageReader and IMMEDIATELY
         * releases VirtualDisplay & MediaProjection so screen recording NEVER stays running.
         */
        fun onMediaProjectionGranted(context: Context, resultCode: Int, data: Intent) {
            val handler = Handler(Looper.getMainLooper())
            val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = runCatching { mpm.getMediaProjection(resultCode, data) }.getOrNull()
            if (projection == null) {
                completeScreenCapture(null, "Failed to initialize MediaProjection.")
                return
            }

            val dm = context.resources.displayMetrics
            val width = (dm.widthPixels / 2).coerceAtLeast(360)
            val height = (dm.heightPixels / 2).coerceAtLeast(640)
            val density = dm.densityDpi

            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            var virtualDisplay: android.hardware.display.VirtualDisplay? = null
            var captured = false

            // Android 14/15 MANDATORY: register MediaProjection.Callback BEFORE createVirtualDisplay
            val projectionCallback = object : android.media.projection.MediaProjection.Callback() {
                override fun onStop() {
                    runCatching { virtualDisplay?.release() }
                    runCatching { reader.close() }
                }
            }
            projection.registerCallback(projectionCallback, handler)

            virtualDisplay = projection.createVirtualDisplay(
                "MayaSingleFrameVision",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )

            reader.setOnImageAvailableListener({ imgReader ->
                if (captured) return@setOnImageAvailableListener
                val image = runCatching { imgReader.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                captured = true
                try {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * width
                    val bmp = Bitmap.createBitmap(
                        width + rowPadding / pixelStride,
                        height,
                        Bitmap.Config.ARGB_8888
                    )
                    bmp.copyPixelsFromBuffer(buffer)
                    val cropped = Bitmap.createBitmap(bmp, 0, 0, width, height)
                    val out = ByteArrayOutputStream()
                    cropped.compress(Bitmap.CompressFormat.JPEG, 78, out)
                    bmp.recycle()
                    cropped.recycle()
                    completeScreenCapture(out.toByteArray(), null)
                } catch (e: Exception) {
                    completeScreenCapture(null, e.message)
                } finally {
                    image.close()
                    runCatching { virtualDisplay?.release() }
                    runCatching { reader.close() }
                    runCatching { projection.unregisterCallback(projectionCallback) }
                    runCatching { projection.stop() }
                }
            }, handler)

            // Safety timeout cleanup so MediaProjection NEVER lingers
            handler.postDelayed({
                if (!captured) {
                    captured = true
                    runCatching { virtualDisplay?.release() }
                    runCatching { reader.close() }
                    runCatching { projection.unregisterCallback(projectionCallback) }
                    runCatching { projection.stop() }
                    completeScreenCapture(null, "Screen frame capture timed out.")
                }
            }, 3500L)
        }
    }

    /**
     * On-Demand Screen Vision: captures 1 frame + runs bundled ML Kit OCR/QR/Object analysis +
     * Accessibility UI hierarchy, sends to Gemini Vision (or returns instant offline ML Kit analysis).
     */
    suspend fun analyzeCurrentScreen(
        apiKey: String,
        userRequest: String,
        executeRequestedAction: Boolean = false
    ): String {
        val uiTree = MayaAccessibilityService.instance?.getUiHierarchySummary() ?: "UI tree unavailable."

        // Trigger one-shot MediaProjection frame capture
        val deferred = CompletableDeferred<Pair<ByteArray?, String?>>()
        pendingScreenDeferred = deferred
        val intent = Intent(context, ScreenCapturePermissionActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }

        val result = withTimeoutOrNull(8000L) { deferred.await() }
        val jpegBytes = result?.first

        // Run bundled on-device ML Kit OCR (Latin + Devanagari), QR/Barcode, & Object Detection
        val mlKitSummary = if (jpegBytes != null) {
            runCatching { mlKitEngine.analyzeJpegBytes(jpegBytes).toCompactSummary() }.getOrDefault("")
        } else ""

        if (apiKey.isBlank()) {
            return buildString {
                appendLine("On-Device ML Kit Screen Analysis:")
                if (mlKitSummary.isNotBlank()) appendLine(mlKitSummary)
                appendLine("UI Elements:\n${uiTree.take(400)}")
            }.trim()
        }

        val actionPrompt = if (executeRequestedAction) {
            """
            User request: "$userRequest"
            On-Device ML Kit OCR/Objects/Barcodes:
            $mlKitSummary
            Live Accessibility UI Tree:
            $uiTree

            If the user wants to click or type on screen, return strict JSON ONLY:
            {"action":"click|type|none","target":"exact text or description","textToType":"","summary":"short Hinglish explanation for Ansh"}
            """.trimIndent()
        } else {
            """
            User request: "$userRequest"
            On-Device ML Kit OCR/Objects/Barcodes:
            $mlKitSummary
            Live Accessibility UI Tree:
            $uiTree

            Explain, summarize, or translate what is on screen in crisp, natural Hinglish for Ansh (max 4 short sentences).
            """.trimIndent()
        }

        val visionResult = if (jpegBytes != null) {
            geminiRest.analyzeImageMultimodal(apiKey, jpegBytes, actionPrompt)
        } else {
            geminiRest.generateText(apiKey, actionPrompt)
        }

        val reply = visionResult.getOrElse {
            if (mlKitSummary.isNotBlank()) return "Offline ML Kit Vision:\n$mlKitSummary"
            return "Screen vision error: ${it.message}"
        }
        if (!executeRequestedAction) return reply

        // Parse and execute requested screen action immediately
        return runCatching {
            val cleaned = reply.substringAfter("{").substringBeforeLast("}").let { "{$it}" }
            val json = JSONObject(cleaned)
            val action = json.optString("action", "none")
            val target = json.optString("target", "")
            val textToType = json.optString("textToType", "")
            val summary = json.optString("summary", "Done!")
            val acc = MayaAccessibilityService.instance
            val execLog = when (action.lowercase()) {
                "click" -> if (target.isNotBlank()) acc?.clickUiElement(target) ?: "" else ""
                "type" -> if (textToType.isNotBlank()) acc?.typeIntoField(textToType, target.ifBlank { null }, pressSend = true) ?: "" else ""
                else -> ""
            }
            if (execLog.isNotBlank()) "$summary ($execLog)" else summary
        }.getOrDefault(reply)
    }

    /**
     * On-Demand Floating Transparent CameraX 1-Shot Capture (<400ms) + Bundled ML Kit + Gemini Vision.
     */
    suspend fun captureCameraAndAnalyze(
        apiKey: String,
        userQuestion: String,
        useFrontCamera: Boolean = false
    ): String {
        val deferred = CompletableDeferred<Pair<ByteArray?, String?>>()
        pendingCameraDeferred = deferred
        val intent = Intent(context, CameraCaptureActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(CameraCaptureActivity.EXTRA_USE_FRONT, useFrontCamera)
        }
        runCatching { context.startActivity(intent) }

        val captured = withTimeoutOrNull(6000L) { deferred.await() }
        val jpeg = captured?.first
            ?: return "Camera capture failed: ${captured?.second ?: "Timed out or Camera permission missing."}"

        val mlReport = runCatching { mlKitEngine.analyzeJpegBytes(jpeg) }.getOrNull()
        val mlSummary = mlReport?.toCompactSummary().orEmpty()

        if (apiKey.isBlank()) {
            return if (mlSummary.isNotBlank()) {
                "Offline ML Kit Camera Scan:\n$mlSummary"
            } else {
                "Photo snapped successfully, no clear text/QR found offline. Add Gemini API Key in Settings for full scene AI."
            }
        }

        val prompt = """
            Ansh asked via Maya's camera: "$userQuestion"
            On-Device ML Kit Findings (Latin/Hindi OCR, QR/Barcodes, Objects):
            $mlSummary
            Inspect this photo carefully (books, bills, code errors, products, QR codes, text, or objects).
            Answer clearly in friendly Hinglish for Ansh.
        """.trimIndent()

        return geminiRest.analyzeImageMultimodal(apiKey, jpeg, prompt)
            .getOrElse {
                if (mlSummary.isNotBlank()) "Offline ML Kit Camera Scan:\n$mlSummary"
                else "Camera analysis failed: ${it.message}"
            }
    }

    /**
     * Clipboard & Link Safety Inspector — reads clipboard strictly on command and inspects URLs
     * via Gemini + Google Search grounding WITHOUT opening potentially unsafe links.
     */
    suspend fun inspectClipboardSafely(apiKey: String): String = withContext(Dispatchers.Main) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            return@withContext "Clipboard is currently empty."
        }
        if (apiKey.isBlank()) {
            val hindi = mlKitEngine.translateOffline(text.take(200), toHindi = true)
            return@withContext "Clipboard: \"$text\" (Offline Hindi: $hindi). Add Gemini API Key in Settings for link reputation checks."
        }

        val prompt = """
            Inspect this clipboard content WITHOUT opening it: "$text"
            1. If it contains URLs, check domain reputation, phishing/scam signals, or tracking parameters using Google Search grounding.
            2. Give a clear SAFE / CAUTION / UNSAFE verdict and short explanation in natural Hinglish for Ansh.
        """.trimIndent()

        geminiRest.generateText(apiKey, prompt, enableGoogleSearchGrounding = true)
            .getOrElse { "Clipboard text: \"$text\" (Safety check error: ${it.message})" }
    }

    /**
     * 100% OFFLINE ML Kit QR & Barcode Scanner (zero Gemini API quota).
     * Captures a 1-shot frame via CameraX, decodes QR/UPI/URL/Barcodes on-device,
     * copies the first decoded payload to clipboard, and returns a crisp Hinglish summary.
     */
    suspend fun scanBarcodeOrQrOffline(): String {
        val deferred = CompletableDeferred<Pair<ByteArray?, String?>>()
        pendingCameraDeferred = deferred
        val intent = Intent(context, CameraCaptureActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(CameraCaptureActivity.EXTRA_USE_FRONT, false)
        }
        runCatching { context.startActivity(intent) }

        val captured = withTimeoutOrNull(6500L) { deferred.await() }
        val jpeg = captured?.first
            ?: return "Camera capture failed: ${captured?.second ?: "Camera permission missing or timed out."}"

        val report = runCatching { mlKitEngine.analyzeJpegBytes(jpeg) }.getOrNull()
            ?: return "Offline QR scan failed while decoding the frame."

        if (report.barcodes.isEmpty()) {
            val fallbackText = report.latinText.ifBlank { report.devanagariText }
            return if (fallbackText.isNotBlank()) {
                copyToClipboard("Maya Offline OCR", fallbackText)
                "Koi QR/Barcode nahi mila, par offline OCR se text nikal ke clipboard par copy kar diya: ${fallbackText.take(220)}"
            } else {
                "Koi clear QR ya Barcode detect nahi hua Ansh — camera thoda aur paas laake dobara scan bolo."
            }
        }

        val firstCode = report.barcodes.first()
        copyToClipboard("Maya Offline QR Scan", firstCode)
        return if (report.barcodes.size == 1) {
            "Offline QR/Barcode scanned aur clipboard par copy kar diya: $firstCode"
        } else {
            "Offline ${report.barcodes.size} QR/Barcodes mile (pehla clipboard par copied): ${report.barcodes.joinToString(" | ")}"
        }
    }

    /**
     * 100% OFFLINE ML Kit Devanagari + Latin OCR (zero Gemini API quota).
     * Extracts Hindi & English text directly from a 1-shot screenshot or camera frame
     * and copies it to clipboard for instant pasting.
     */
    suspend fun extractTextOffline(fromScreen: Boolean): String {
        val jpeg: ByteArray? = if (fromScreen) {
            val deferred = CompletableDeferred<Pair<ByteArray?, String?>>()
            pendingScreenDeferred = deferred
            val intent = Intent(context, ScreenCapturePermissionActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
            withTimeoutOrNull(8000L) { deferred.await() }?.first
        } else {
            val deferred = CompletableDeferred<Pair<ByteArray?, String?>>()
            pendingCameraDeferred = deferred
            val intent = Intent(context, CameraCaptureActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(CameraCaptureActivity.EXTRA_USE_FRONT, false)
            }
            runCatching { context.startActivity(intent) }
            withTimeoutOrNull(6500L) { deferred.await() }?.first
        }

        if (jpeg == null) {
            return if (fromScreen) {
                "Offline screen OCR capture cancelled or timed out."
            } else {
                "Offline camera OCR capture failed — Camera permission check kar lo."
            }
        }

        val report = runCatching { mlKitEngine.analyzeJpegBytes(jpeg) }.getOrNull()
            ?: return "Offline ML Kit OCR analysis failed."

        val combined = buildString {
            if (report.latinText.isNotBlank()) appendLine(report.latinText.trim())
            if (report.devanagariText.isNotBlank() && report.devanagariText.trim() != report.latinText.trim()) {
                appendLine(report.devanagariText.trim())
            }
        }.trim()

        if (combined.isBlank()) {
            return "Offline OCR mein koi clear Hindi ya English text detect nahi hua Ansh."
        }
        copyToClipboard("Maya Offline OCR", combined)
        return "Offline OCR text nikal ke clipboard par copy kar diya hai Ansh:\n${combined.take(360)}"
    }

    private suspend fun copyToClipboard(label: String, text: String) = withContext(Dispatchers.Main) {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
        }
    }

    fun release() {
        mlKitEngine.close()
    }
}
