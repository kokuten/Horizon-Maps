package com.headunit.launcher

import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Runs Google's FTID URL in a real Chromium WebView. The hidden, 1px view is attached to the
 * Activity window so Chromium executes page JavaScript; no browser UI is shown to the driver.
 *
 * Only an explicit !3dLAT!4dLNG selected-place marker is accepted. Viewport coordinates,
 * map-centre values and arbitrary coordinates in page HTML are deliberately ignored.
 */
object GoogleMapsWebViewResolver {
    private val pinRegex = Regex("""!3d(-?\d+\.\d+)!4d(-?\d+\.\d+)""")

    suspend fun resolve(activity: Activity, ftid: String, onDiagnostic: (String) -> Unit): LL? =
        suspendCancellableCoroutine { continuation ->
            val main = Handler(Looper.getMainLooper())
            var webView: WebView? = null
            val finished = AtomicBoolean(false)
            val startedAt = System.currentTimeMillis()
            var lastUrl = ""
            var pageFinished = false
            var pollCount = 0
            var pollTask: Runnable? = null
            var timeoutTask: Runnable? = null

            fun cleanUrl(value: String): String = try { URLDecoder.decode(value, "UTF-8") } catch (_: Exception) { value }

            fun pointFrom(value: String): LL? {
                val match = pinRegex.find(cleanUrl(value)) ?: return null
                val lat = match.groupValues[1].toDoubleOrNull() ?: return null
                val lon = match.groupValues[2].toDoubleOrNull() ?: return null
                if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || (lat == 0.0 && lon == 0.0)) return null
                return LL(lat, lon)
            }

            fun finish(point: LL?, reason: String) {
                if (!finished.compareAndSet(false, true)) return
                pollTask?.let(main::removeCallbacks)
                timeoutTask?.let(main::removeCallbacks)
                val host = try { android.net.Uri.parse(lastUrl).host.orEmpty() } catch (_: Exception) { "" }
                onDiagnostic("ftidWebView result=${if (point != null) "pin" else "none"} reason=$reason host=$host elapsedMs=${System.currentTimeMillis() - startedAt} polls=$pollCount marker3d=${lastUrl.contains("!3d")} marker4d=${lastUrl.contains("!4d")}")
                try { webView?.stopLoading() } catch (_: Exception) { }
                try { (webView?.parent as? ViewGroup)?.removeView(webView) } catch (_: Exception) { }
                try { webView?.destroy() } catch (_: Exception) { }
                webView = null
                if (continuation.isActive) continuation.resume(point)
            }

            continuation.invokeOnCancellation {
                main.post {
                    if (finished.compareAndSet(false, true)) {
                        pollTask?.let(main::removeCallbacks)
                        timeoutTask?.let(main::removeCallbacks)
                        try { webView?.stopLoading() } catch (_: Exception) { }
                        try { (webView?.parent as? ViewGroup)?.removeView(webView) } catch (_: Exception) { }
                        try { webView?.destroy() } catch (_: Exception) { }
                        webView = null
                    }
                }
            }

            main.post {
                if (!continuation.isActive || activity.isFinishing || activity.isDestroyed) {
                    finish(null, "activityUnavailable")
                    return@post
                }
                try {
                    val decor = activity.window.decorView as? ViewGroup
                    if (decor == null) { finish(null, "noDecorView"); return@post }
                    val view = WebView(activity)
                    webView = view
                    view.setBackgroundColor(Color.TRANSPARENT)
                    view.alpha = 0.01f
                    view.isClickable = false
                    view.isFocusable = false
                    view.isFocusableInTouchMode = false
                    view.layoutParams = FrameLayout.LayoutParams(1, 1, Gravity.TOP or Gravity.END)
                    view.settings.javaScriptEnabled = true
                    view.settings.domStorageEnabled = true
                    view.settings.loadsImagesAutomatically = false
                    view.settings.blockNetworkImage = true
                    view.settings.javaScriptCanOpenWindowsAutomatically = false
                    view.webChromeClient = WebChromeClient()
                    view.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                            val target = request.url
                            val scheme = target.scheme.orEmpty().lowercase()
                            if (scheme != "http" && scheme != "https") {
                                onDiagnostic("ftidWebView blockedExternalScheme scheme=${scheme} host=${target.host.orEmpty()} path=${target.path.orEmpty().take(120)}")
                                return true
                            }
                            lastUrl = target.toString()
                            return false
                        }
                        override fun onPageFinished(v: WebView, url: String) {
                            lastUrl = url
                            pageFinished = true
                            val point = pointFrom(url)
                            if (point != null) finish(point, "pageFinishedUrl")
                        }
                        override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame) {
                                onDiagnostic("ftidWebView loadError code=${error.errorCode} description=${error.description} url=${request.url}")
                                // Unsupported external schemes are blocked above; keep watching the Maps page.
                                if (error.errorCode != WebViewClient.ERROR_UNSUPPORTED_SCHEME) {
                                    finish(null, "webError${error.errorCode}")
                                }
                            }
                        }
                    }
                    decor.addView(view)
                    view.loadUrl("https://www.google.com/maps?ftid=$ftid")
                    val poll = object : Runnable {
                        override fun run() {
                            if (finished.get()) return
                            pollCount++
                            val current = webView?.url.orEmpty()
                            if (current.isNotBlank()) {
                                lastUrl = current
                                val direct = pointFrom(current)
                                if (direct != null) { finish(direct, "webViewUrl"); return }
                            }
                            val v = webView
                            if (v == null || System.currentTimeMillis() - startedAt >= 18_000L || pollCount >= 36) {
                                finish(null, if (pageFinished) "timeoutAfterPage" else "timeoutLoading")
                                return
                            }
                            v.evaluateJavascript("location.href") { result ->
                                if (finished.get()) return@evaluateJavascript
                                val jsUrl = try {
                                    val parsed = org.json.JSONTokener(result ?: "null").nextValue()
                                    parsed as? String ?: ""
                                } catch (_: Exception) { "" }
                                if (jsUrl.isNotBlank()) {
                                    lastUrl = jsUrl
                                    val point = pointFrom(jsUrl)
                                    if (point != null) { finish(point, "javascriptLocation"); return@evaluateJavascript }
                                }
                                main.postDelayed(this, 500L)
                            }
                        }
                    }
                    pollTask = poll
                    timeoutTask = Runnable { finish(null, if (pageFinished) "timeoutAfterPage" else "timeoutLoading") }
                    main.postDelayed(timeoutTask!!, 20_000L)
                    main.postDelayed(poll, 700L)
                } catch (e: Throwable) {
                    finish(null, "exception${e.javaClass.simpleName}")
                }
            }
        }
}
