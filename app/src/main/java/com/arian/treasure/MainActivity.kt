package com.arian.treasure

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader

/**
 * A thin shell around one page.
 *
 * Everything the person sees -- the chibi, the dialogue, the music, the
 * mirror -- is drawn by the WebView. This class exists to do the four
 * things a web page cannot do for itself: serve the assets over https so
 * that ES modules work, hand the page the camera, let it update itself,
 * and close when the story is over.
 */
class MainActivity : Activity() {

    private lateinit var web: WebView

    private var started = false

    private companion object {
        /** Everything, asked for at the door. */
        const val REQ_ALL = 7001
        /** The camera again, if it was refused at the door. */
        const val REQ_CAMERA = 7002
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        Updater.ensureChannel(this)

        // The story should own the whole screen; no status bar over the sky.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }

        WebView.setWebContentsDebuggingEnabled(true)

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        web = WebView(this).apply {
            setBackgroundColor(0xFFFDEEF4.toInt())
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mediaPlaybackRequiresUserGesture = false
                cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
            }
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? = loader.shouldInterceptRequest(request.url)
            }
            webChromeClient = object : android.webkit.WebChromeClient() {
                /**
                 * getUserMedia asks twice: once of Android, and once of the
                 * WebView. The Android grant is handled by [askCamera]; this
                 * is the WebView's own ask, and it is only ever granted for
                 * the camera, only when Android has already said yes, and
                 * never for the microphone, which this app has no use for.
                 */
                override fun onPermissionRequest(req: PermissionRequest) {
                    val wanted = req.resources.filter {
                        it == PermissionRequest.RESOURCE_VIDEO_CAPTURE
                    }
                    if (wanted.isNotEmpty() && hasCameraGrant()) {
                        req.grant(wanted.toTypedArray())
                    } else {
                        req.deny()
                    }
                }

                override fun onConsoleMessage(
                    m: android.webkit.ConsoleMessage
                ): Boolean {
                    android.util.Log.d(
                        "Treasure",
                        "${m.message()} (${m.sourceId()}:${m.lineNumber()})"
                    )
                    return true
                }
            }
            addJavascriptInterface(Bridge(this@MainActivity), "Android")
        }
        setContentView(web)

        val wanted = ArrayList<String>(2)
        if (!hasCameraGrant()) wanted.add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (wanted.isEmpty()) startStory()
        else requestPermissions(wanted.toTypedArray(), REQ_ALL)
    }

    /**
     * Opens the story. Guarded, because the permission callback can arrive
     * more than once on some devices and loading twice would restart the
     * music over itself.
     */
    private fun startStory() {
        if (started) return
        started = true
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    fun hasCameraGrant(): Boolean =
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun askForCamera() {
        if (hasCameraGrant()) {
            web.evaluateJavascript("window.__onCamera && window.__onCamera(true);", null)
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            // Whatever was decided at the door, the story opens either way.
            REQ_ALL -> startStory()
            REQ_CAMERA -> {
                val ok = grantResults.isNotEmpty() &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED
                web.evaluateJavascript(
                    "window.__onCamera && window.__onCamera($ok);", null
                )
            }
        }
    }

    /**
     * Leaving the app stops the music. It deliberately does not call
     * WebView.onPause(): doing that freezes the thread that fills the audio
     * buffer while the device goes on draining it, and a starved output
     * stream repeats its last buffer as a hard buzz. That lesson was paid
     * for once already, in a different app.
     */
    override fun onPause() {
        if (::web.isInitialized) {
            web.evaluateJavascript("window.__onNativePause && window.__onNativePause();", null)
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::web.isInitialized) {
            web.evaluateJavascript("window.__onNativeResume && window.__onNativeResume();", null)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            WindowInsetsControllerCompat(window, window.decorView).apply {
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

/** The small surface the page talks to. */
class Bridge(private val act: MainActivity) {

    // --- the mirror ------------------------------------------------------

    @JavascriptInterface
    fun hasCamera(): Boolean = act.hasCameraGrant()

    /** Ask Android for the camera. The answer arrives at window.__onCamera. */
    @JavascriptInterface
    fun requestCamera() {
        act.runOnUiThread { act.askForCamera() }
    }

    // --- ending ----------------------------------------------------------

    /** The story is over. Close properly, not just back to the launcher. */
    @JavascriptInterface
    fun closeApp() {
        act.runOnUiThread { act.finishAndRemoveTask() }
    }

    @JavascriptInterface
    fun vibrate(ms: Int) {
        try {
            val v = act.getSystemService(android.os.Vibrator::class.java)
            if (v != null && v.hasVibrator()) {
                v.vibrate(
                    android.os.VibrationEffect.createOneShot(
                        ms.toLong().coerceIn(5, 200),
                        android.os.VibrationEffect.DEFAULT_AMPLITUDE
                    )
                )
            }
        } catch (_: Throwable) {
        }
    }

    // --- updates ---------------------------------------------------------

    @JavascriptInterface
    fun getUpdate(): String = Updater.toJson(act)

    @JavascriptInterface
    fun setUpdateUrl(url: String): String {
        Updater.setManifestUrl(act, url)
        return Updater.toJson(act)
    }

    @JavascriptInterface
    fun setUpdateAuto(on: Boolean): String {
        Updater.setAutoCheck(act, on)
        return Updater.toJson(act)
    }

    /**
     * Returns at once and fetches on its own thread: this call arrives on
     * the bridge thread, which the page is blocked on until it returns, so
     * it must never wait on a socket.
     */
    @JavascriptInterface
    fun checkUpdate(): String {
        Updater.checkInBackground(act)
        return Updater.toJson(act)
    }

    @JavascriptInterface
    fun downloadUpdate(): String {
        Updater.startDownload(act)
        return Updater.toJson(act)
    }

    @JavascriptInterface
    fun installUpdate(): String {
        Updater.install(act)
        return Updater.toJson(act)
    }

    @JavascriptInterface
    fun allowInstalls() {
        Updater.requestInstallPermission(act)
    }

    @JavascriptInterface
    fun ackVersion() {
        Updater.ackVersion(act)
    }
}
