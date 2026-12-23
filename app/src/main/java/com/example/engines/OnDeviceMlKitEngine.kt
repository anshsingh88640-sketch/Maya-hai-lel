package com.example.engines

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OnDeviceVisionReport(
    val latinText: String,
    val devanagariText: String,
    val barcodes: List<String>,
    val detectedObjects: List<String>,
    val faceCount: Int = 0
) {
    fun toCompactSummary(): String = buildString {
        if (faceCount > 0) appendLine("Faces Detected: $faceCount")
        if (barcodes.isNotEmpty()) appendLine("QR/Barcodes: ${barcodes.joinToString(" | ")}")
        if (detectedObjects.isNotEmpty()) appendLine("Objects: ${detectedObjects.joinToString(", ")}")
        val combinedText = listOf(latinText, devanagariText)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString("\n")
        if (combinedText.isNotEmpty()) {
            appendLine("Extracted Text:\n${combinedText.take(600)}")
        }
    }.trim()
}

/**
 * Full Bundled On-Device Google ML Kit Offline AI Suite:
 * - Latin OCR (`text-recognition:16.0.1`)
 * - Hindi/Devanagari OCR (`text-recognition-devanagari:16.0.1`)
 * - Smart Face Detection (`face-detection:16.1.7`) for YouTube Thumbnail Auto-Framing
 * - Multi-Object Detection (`object-detection:17.0.2`)
 * - QR / Barcode / UPI Scanner (`barcode-scanning:17.3.0`)
 * - On-Device English <-> Hindi Translator (`translate:17.0.3`)
 */
class OnDeviceMlKitEngine {

    private val latinOcr by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val devanagariOcr by lazy {
        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    }

    private val faceDetector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .build()
        FaceDetection.getClient(options)
    }

    private val objectDetector by lazy {
        val options = ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
        ObjectDetection.getClient(options)
    }

    private val barcodeScanner by lazy {
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
            .build()
        BarcodeScanning.getClient(options)
    }

    private val enToHiTranslator by lazy {
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.HINDI)
            .build()
        Translation.getClient(options)
    }

    private val hiToEnTranslator by lazy {
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.HINDI)
            .setTargetLanguage(TranslateLanguage.ENGLISH)
            .build()
        Translation.getClient(options)
    }

    suspend fun analyzeJpegBytes(jpegBytes: ByteArray): OnDeviceVisionReport = withContext(Dispatchers.Default) {
        val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
            ?: return@withContext OnDeviceVisionReport("", "", emptyList(), emptyList(), 0)
        try {
            analyzeBitmap(bmp)
        } finally {
            bmp.recycle()
        }
    }

    suspend fun analyzeBitmap(bitmap: Bitmap): OnDeviceVisionReport = withContext(Dispatchers.Default) {
        val image = InputImage.fromBitmap(bitmap, 0)

        val latinText = runCatching { latinOcr.process(image).awaitResult().text.trim() }.getOrDefault("")
        val devText = runCatching { devanagariOcr.process(image).awaitResult().text.trim() }.getOrDefault("")

        val barcodes = runCatching {
            barcodeScanner.process(image).awaitResult().mapNotNull { bc ->
                bc.rawValue?.takeIf { it.isNotBlank() }
            }.distinct()
        }.getOrDefault(emptyList())

        val objects = runCatching {
            objectDetector.process(image).awaitResult().flatMap { obj ->
                obj.labels.map { "${it.text} (${(it.confidence * 100).toInt()}%)" }
            }.distinct().take(6)
        }.getOrDefault(emptyList())

        val faceCount = runCatching {
            faceDetector.process(image).awaitResult().size
        }.getOrDefault(0)

        OnDeviceVisionReport(
            latinText = latinText,
            devanagariText = devText,
            barcodes = barcodes,
            detectedObjects = objects,
            faceCount = faceCount
        )
    }

    /**
     * Detects the largest primary face bounding box using ML Kit Face Detection (`16.1.7`).
     */
    suspend fun detectPrimaryFaceBounds(bitmap: Bitmap): Rect? = withContext(Dispatchers.Default) {
        runCatching {
            val faces = faceDetector.process(InputImage.fromBitmap(bitmap, 0)).awaitResult()
            faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }?.boundingBox
        }.getOrNull()
    }

    /**
     * Generates a 1280x720 YouTube Roast Thumbnail:
     * 1. Runs ML Kit Face Detection on the hero frame to center/frame Ansh's face crisply.
     * 2. Adds cinematic dark gradient vignette + bold viral Hinglish headline Canvas typography.
     * 3. Writes high-quality JPEG to `outputFile`.
     */
    suspend fun generateFaceFramedThumbnail(
        sourceFrame: Bitmap,
        headlineText: String,
        subBadgeText: String = "MAYA ROAST CUT 🔥",
        outputFile: File
    ): Boolean = withContext(Dispatchers.Default) {
        val targetW = 1280
        val targetH = 720
        val faceBox = detectPrimaryFaceBounds(sourceFrame)

        val outBmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBmp)

        // Compute smart 16:9 crop centered on detected face (or center-top if no face found)
        val srcW = sourceFrame.width.toFloat()
        val srcH = sourceFrame.height.toFloat()
        val targetAspect = targetW.toFloat() / targetH.toFloat()
        val cropW: Float
        val cropH: Float
        if (srcW / srcH > targetAspect) {
            cropH = srcH
            cropW = cropH * targetAspect
        } else {
            cropW = srcW
            cropH = cropW / targetAspect
        }

        val focusCenterX = faceBox?.exactCenterX() ?: (srcW * 0.5f)
        val focusCenterY = faceBox?.let { it.exactCenterY() + it.height() * 0.12f } ?: (srcH * 0.42f)

        val left = (focusCenterX - cropW * 0.5f).coerceIn(0f, (srcW - cropW).coerceAtLeast(0f))
        val top = (focusCenterY - cropH * 0.44f).coerceIn(0f, (srcH - cropH).coerceAtLeast(0f))
        val srcRect = Rect(
            left.toInt(),
            top.toInt(),
            (left + cropW).toInt().coerceAtMost(sourceFrame.width),
            (top + cropH).toInt().coerceAtMost(sourceFrame.height)
        )
        val dstRect = Rect(0, 0, targetW, targetH)
        canvas.drawBitmap(sourceFrame, srcRect, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))

        // Dramatic bottom-to-top contrast vignette for crisp thumbnail text readability
        val scrimPaint = Paint().apply {
            shader = LinearGradient(
                0f, targetH * 0.35f, 0f, targetH.toFloat(),
                intArrayOf(0x00090B1A, 0xCC090B1A.toInt(), 0xF5090B1A.toInt()),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, targetW.toFloat(), targetH.toFloat(), scrimPaint)

        // Neon frame accent border
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 10f
            color = 0xFF00E5FF.toInt()
        }
        canvas.drawRect(8f, 8f, targetW - 8f, targetH - 8f, framePaint)

        // Top-left viral pill badge
        val badgeRect = RectF(42f, 38f, 430f, 102f)
        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEEFF1744.toInt() }
        canvas.drawRoundRect(badgeRect, 22f, 22f, badgeBg)
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 32f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(subBadgeText.take(22), badgeRect.centerX(), badgeRect.centerY() + 11f, badgeTextPaint)

        // Face-tracked indicator tag when ML Kit detected Ansh's face
        if (faceBox != null) {
            val tagRect = RectF(targetW - 320f, 38f, targetW - 40f, 94f)
            val tagBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC090B1A.toInt() }
            canvas.drawRoundRect(tagRect, 18f, 18f, tagBg)
            val tagText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF00E5FF.toInt()
                textSize = 24f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("ML KIT FACE FRAMED", tagRect.centerX(), tagRect.centerY() + 8f, tagText)
        }

        // Bold viral Hinglish headline (auto-wrapped up to 2 punchy lines)
        val cleanHeadline = headlineText.uppercase().replace(Regex("\\s+"), " ").trim().take(52)
        val words = cleanHeadline.split(" ")
        val line1 = StringBuilder()
        val line2 = StringBuilder()
        for (w in words) {
            if (line1.length + w.length < 22) {
                if (line1.isNotEmpty()) line1.append(" ")
                line1.append(w)
            } else {
                if (line2.isNotEmpty()) line2.append(" ")
                line2.append(w)
            }
        }

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 18f
            textSize = 86f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFEA00.toInt() // High-CTR YouTube Yellow
            style = Paint.Style.FILL
            textSize = 86f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            setShadowLayer(16f, 0f, 6f, Color.BLACK)
        }

        val l1 = line1.toString().ifBlank { "ULTIMATE ROAST!!" }
        val l2 = line2.toString()
        if (l2.isBlank()) {
            canvas.drawText(l1, targetW / 2f, targetH - 76f, strokePaint)
            canvas.drawText(l1, targetW / 2f, targetH - 76f, fillPaint)
        } else {
            canvas.drawText(l1, targetW / 2f, targetH - 148f, strokePaint)
            canvas.drawText(l1, targetW / 2f, targetH - 148f, fillPaint)
            fillPaint.color = Color.WHITE
            canvas.drawText(l2, targetW / 2f, targetH - 54f, strokePaint)
            canvas.drawText(l2, targetW / 2f, targetH - 54f, fillPaint)
        }

        outputFile.parentFile?.mkdirs()
        val saved = runCatching {
            FileOutputStream(outputFile).use { fos ->
                outBmp.compress(Bitmap.CompressFormat.JPEG, 92, fos)
            }
        }.getOrDefault(false)
        outBmp.recycle()
        saved
    }

    suspend fun translateOffline(text: String, toHindi: Boolean): String = withContext(Dispatchers.IO) {
        if (text.isBlank()) return@withContext ""
        val translator = if (toHindi) enToHiTranslator else hiToEnTranslator
        runCatching {
            val conditions = DownloadConditions.Builder().build()
            translator.downloadModelIfNeeded(conditions).awaitResult()
            translator.translate(text).awaitResult()
        }.getOrElse { text }
    }

    fun close() {
        runCatching { latinOcr.close() }
        runCatching { devanagariOcr.close() }
        runCatching { faceDetector.close() }
        runCatching { objectDetector.close() }
        runCatching { barcodeScanner.close() }
        runCatching { enToHiTranslator.close() }
        runCatching { hiToEnTranslator.close() }
    }

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result -> if (cont.isActive) cont.resume(result) }
        addOnFailureListener { exc -> if (cont.isActive) cont.resumeWithException(exc) }
        addOnCanceledListener { if (cont.isActive) cont.cancel() }
    }
}
