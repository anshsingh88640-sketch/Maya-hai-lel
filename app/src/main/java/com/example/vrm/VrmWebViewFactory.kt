package com.example.vrm

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.model.MayaMood
import java.io.IOException
import java.util.Locale

/**
 * Factory & controller for Maya's transparent hardware-accelerated 3D VRM WebView.
 * Uses virtual origin https://appassets.androidplatform.net/assets/ to stream maya.vrm
 * directly from app/src/main/assets/ with full CORS support and zero external dependencies.
 */
object VrmWebViewFactory {

    private const val ASSET_HOST = "appassets.androidplatform.net"
    private const val ASSET_PREFIX = "/assets/"

    fun hasBundledVrmAsset(context: Context): Boolean {
        return runCatching {
            val files = context.assets.list("") ?: emptyArray()
            files.any { it.equals("maya.vrm", ignoreCase = true) }
        }.getOrDefault(false)
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun createVrmWebView(
        context: Context,
        overlayMode: Boolean,
        onModelReady: (Boolean) -> Unit = {},
        onFpsChanged: (Int) -> Unit = {},
        onAutonomousAction: (String) -> Unit = {}
    ): WebView {
        val hasCustomVrm = hasBundledVrmAsset(context)

        return WebView(context).apply {
            runCatching {
                setBackgroundColor(Color.TRANSPARENT)
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER

                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    mediaPlaybackRequiresUserGesture = false
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        safeBrowsingEnabled = false
                    }
                }

                addJavascriptInterface(
                    MayaJsBridge(onModelReady, onFpsChanged, onAutonomousAction),
                    "MayaAndroidBridge"
                )

                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: android.webkit.RenderProcessGoneDetail?
                    ): Boolean {
                        // Swallow WebGL renderer crash gracefully instead of terminating the app process
                        return true
                    }

                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest
                    ): WebResourceResponse? {
                        val uri: Uri = request.url
                        if (uri.host != ASSET_HOST) return null
                        val path = uri.path ?: return null
                        if (!path.startsWith(ASSET_PREFIX)) return null

                        val assetPath = path.removePrefix(ASSET_PREFIX).trimStart('/')
                        if (assetPath.contains("..")) return null

                        return try {
                            val stream = context.assets.open(assetPath)
                            val mime = guessMimeType(assetPath)
                            WebResourceResponse(
                                mime,
                                if (mime.startsWith("text/") || mime.contains("javascript")) "UTF-8" else null,
                                200,
                                "OK",
                                mapOf(
                                    "Access-Control-Allow-Origin" to "*",
                                    "Cache-Control" to "no-cache"
                                ),
                                stream
                            )
                        } catch (_: IOException) {
                            WebResourceResponse(
                                "text/plain",
                                "UTF-8",
                                404,
                                "Not Found",
                                mapOf("Access-Control-Allow-Origin" to "*"),
                                "".byteInputStream()
                            )
                        }
                    }
                }

                val modeParam = if (overlayMode) "overlay" else "inapp"
                val vrmParam = if (hasCustomVrm) "1" else "0"
                loadUrl("https://$ASSET_HOST${ASSET_PREFIX}vrm_viewer.html?mode=$modeParam&hasVrm=$vrmParam")
            }
        }
    }

    fun pushStateToWebView(
        webView: WebView?,
        mood: MayaMood,
        lipSync: Float,
        isSpeaking: Boolean,
        isSleeping: Boolean,
        isBatteryLow: Boolean,
        emotionProfile: com.example.offline.VrmEmotionProfile = com.example.offline.VrmEmotionProfile()
    ) {
        val wv = webView ?: return
        val clampedLip = lipSync.coerceIn(0f, 1f)
        val js = buildString {
            append("window.setMayaMood && window.setMayaMood('").append(mood.name).append("');")
            append("window.setMayaEmotionProfile && window.setMayaEmotionProfile(")
            append(String.format(Locale.US, "%.2f,%.2f,%.2f,%.2f,%.2f,%.1f,%.2f",
                emotionProfile.joy,
                emotionProfile.sorrow,
                emotionProfile.angry,
                emotionProfile.funWeight,
                emotionProfile.blush,
                emotionProfile.headTiltDeg,
                emotionProfile.puppyEye
            ))
            append(");")
            append("window.setMayaLipSync && window.setMayaLipSync(")
            append(String.format(Locale.US, "%.3f", clampedLip))
            append(",").append(isSpeaking).append(");")
            append("window.setMayaSleeping && window.setMayaSleeping(").append(isSleeping).append(");")
            append("window.setMayaBatteryLow && window.setMayaBatteryLow(").append(isBatteryLow).append(");")
        }
        wv.post {
            runCatching { wv.evaluateJavascript(js, null) }
        }
    }

    fun triggerAction(webView: WebView?, action: String) {
        val wv = webView ?: return
        val safeAction = action.replace(Regex("[^a-zA-Z0-9_]"), "")
        wv.post {
            runCatching {
                wv.evaluateJavascript("window.triggerMayaAction && window.triggerMayaAction('$safeAction');", null)
            }
        }
    }

    private fun guessMimeType(filePath: String): String {
        val lower = filePath.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".html") -> "text/html"
            lower.endsWith(".js") || lower.endsWith(".mjs") -> "application/javascript"
            lower.endsWith(".css") -> "text/css"
            lower.endsWith(".json") -> "application/json"
            lower.endsWith(".vrm") || lower.endsWith(".glb") -> "model/gltf-binary"
            lower.endsWith(".hdr") -> "image/vnd.radiance"
            lower.endsWith(".wasm") -> "application/wasm"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            else -> "application/octet-stream"
        }
    }

    private class MayaJsBridge(
        private val onModelReady: (Boolean) -> Unit,
        private val onFpsChanged: (Int) -> Unit,
        private val onAutonomousAction: (String) -> Unit
    ) {
        @JavascriptInterface
        fun onModelReady(loadedCustom: Boolean) = onModelReady.invoke(loadedCustom)

        @JavascriptInterface
        fun onFpsChanged(fps: Int) = onFpsChanged.invoke(fps)

        @JavascriptInterface
        fun onAutonomousAction(action: String) = onAutonomousAction.invoke(action)
    }
}
