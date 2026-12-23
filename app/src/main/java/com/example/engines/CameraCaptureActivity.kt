package com.example.engines

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * ENGINE 4: Floating Transparent Borderless CameraX Activity (`CameraCaptureActivity`).
 * Works even while Maya is floating over other apps — snaps ONE high-res frame in <400ms
 * and finishes immediately without showing a bulky camera UI.
 */
class CameraCaptureActivity : ComponentActivity() {

    companion object {
        private const val TAG = "CameraCaptureActivity"
        const val EXTRA_USE_FRONT = "extra_use_front"
    }

    private val cameraExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            VisionEngine.completeCameraCapture(null, "Camera permission not granted.")
            finish()
            return
        }

        val useFront = intent.getBooleanExtra(EXTRA_USE_FRONT, false)
        startQuickCapture(useFront)
    }

    private fun startQuickCapture(useFront: Boolean) {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val cameraProvider = providerFuture.get()
                val imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setJpegQuality(82)
                    .build()

                val selector = if (useFront) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }

                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(this, selector, imageCapture)

                imageCapture.takePicture(
                    cameraExecutor,
                    object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            val jpegBytes = imageProxyToJpeg(image)
                            image.close()
                            runOnUiThread {
                                runCatching { cameraProvider.unbindAll() }
                                VisionEngine.completeCameraCapture(jpegBytes, null)
                                finish()
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            Log.e(TAG, "Quick capture error: ${exception.message}")
                            runOnUiThread {
                                runCatching { cameraProvider.unbindAll() }
                                VisionEngine.completeCameraCapture(null, exception.message)
                                finish()
                            }
                        }
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "CameraX bind failed: ${e.message}")
                VisionEngine.completeCameraCapture(null, e.message)
                finish()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun imageProxyToJpeg(image: ImageProxy): ByteArray {
        val buffer = image.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val rotation = image.imageInfo.rotationDegrees
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return bytes
        val scaled = scaleDownBitmap(decoded, 1280)
        val rotated = if (rotation != 0) {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            Bitmap.createBitmap(scaled, 0, 0, scaled.width, scaled.height, matrix, true)
        } else {
            scaled
        }
        val out = ByteArrayOutputStream()
        rotated.compress(Bitmap.CompressFormat.JPEG, 82, out)
        return out.toByteArray()
    }

    private fun scaleDownBitmap(src: Bitmap, maxDim: Int): Bitmap {
        val maxSide = maxOf(src.width, src.height)
        if (maxSide <= maxDim) return src
        val ratio = maxDim.toFloat() / maxSide.toFloat()
        return Bitmap.createScaledBitmap(
            src,
            (src.width * ratio).toInt().coerceAtLeast(1),
            (src.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    override fun onDestroy() {
        cameraExecutor.shutdown()
        super.onDestroy()
    }
}
