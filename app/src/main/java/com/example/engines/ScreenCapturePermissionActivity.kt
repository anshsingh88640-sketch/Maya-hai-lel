package com.example.engines

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/**
 * ENGINE 4: Strictly On-Demand One-Shot MediaProjection Consent Activity.
 * Invoked ONLY when Ansh explicitly asks Maya to look at the screen ("Screen dekh",
 * "Short me samjha", "Translate kar", "Ispe click kar"). Captures 1 single frame and closes.
 */
class ScreenCapturePermissionActivity : ComponentActivity() {

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            VisionEngine.onMediaProjectionGranted(this, result.resultCode, result.data!!)
        } else {
            VisionEngine.completeScreenCapture(null, "Screen capture consent declined.")
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }
}
