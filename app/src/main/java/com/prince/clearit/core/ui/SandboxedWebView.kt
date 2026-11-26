package com.prince.clearit.core.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.prince.clearit.core.office.Sandbox
import com.prince.clearit.core.office.SandboxSource
import java.io.ByteArrayInputStream

/**
 * A WebView that can show nothing except what [SandboxSource] hands it. Layers of protection:
 *  1. JavaScript is OFF (there are no bundled scripts at all, so none is ever needed).
 *  2. No file or content:// access, no storage, no geolocation, no popups, no mixed content, no safe-browsing lookups.
 *  3. Every request is intercepted: our fake origin gets only what the source provides, everything else gets a 403.
 *  4. Every response carries a Content-Security-Policy that denies scripts, frames, forms, plugins and the network.
 *  5. Navigation to anything outside the sandbox origin (web links, mailto:, intent:) is cancelled.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SandboxedWebView(
    source: SandboxSource,
    path: String,
    modifier: Modifier = Modifier,
    textZoom: Int = 100,
    onNavigated: (String) -> Unit = {},
    onReady: (WebView) -> Unit = {},
) {
    val currentSource by rememberUpdatedState(source)
    val navigated by rememberUpdatedState(onNavigated)
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                lockDown(this)
                setBackgroundColor(Color.TRANSPARENT)
                webViewClient = SandboxClient({ currentSource }, { navigated(it) })
                onReady(this)
            }
        },
        update = { wv ->
            wv.settings.textZoom = textZoom
            // tag = decoded path currently shown/requested; only reload when the wanted page really differs
            if (wv.tag != path) { wv.tag = path; wv.loadUrl(Sandbox.ORIGIN + Uri.encode(path, "/")) }
        },
        onRelease = { wv -> wv.stopLoading(); wv.webViewClient = WebViewClient(); wv.destroy() },
    )
}

@Suppress("DEPRECATION")
private fun lockDown(wv: WebView) {
    wv.settings.apply {
        javaScriptEnabled = false
        allowFileAccess = false
        allowContentAccess = false
        allowFileAccessFromFileURLs = false
        allowUniversalAccessFromFileURLs = false
        domStorageEnabled = false
        databaseEnabled = false
        setGeolocationEnabled(false)
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        cacheMode = WebSettings.LOAD_NO_CACHE
        saveFormData = false
        setSupportZoom(true); builtInZoomControls = true; displayZoomControls = false
        useWideViewPort = true; loadWithOverviewMode = true
        if (Build.VERSION.SDK_INT >= 26) safeBrowsingEnabled = false // no URL lookups with a third party
    }
    wv.setDownloadListener { _, _, _, _, _ -> } // nothing is ever downloaded from a document view
}

private class SandboxClient(
    private val source: () -> SandboxSource,
    private val navigated: (String) -> Unit,
) : WebViewClient() {
    private val headers = mapOf(
        "Content-Security-Policy" to Sandbox.CSP,
        "X-Content-Type-Options" to "nosniff",
        "Cache-Control" to "no-store",
    )

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
        val u = request.url
        if (request.method == "GET" && u.scheme == "https" && u.host == Sandbox.HOST) {
            val r = try { source().resolve(u.path ?: "/") } catch (_: Exception) { null }
            if (r != null) {
                val text = r.mime.startsWith("text/") || r.mime == "image/svg+xml"
                return WebResourceResponse(r.mime, if (text) "utf-8" else null, 200, "OK", headers, ByteArrayInputStream(r.bytes))
            }
        }
        return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", headers, ByteArrayInputStream(ByteArray(0)))
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        !(request.url.scheme == "https" && request.url.host == Sandbox.HOST)

    override fun onPageFinished(view: WebView, url: String?) {
        val p = url?.let { Uri.parse(it).path } ?: return
        view.tag = p
        navigated(p)
    }

    /** If the renderer process dies, keep the app alive instead of crashing it. */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean = true
}
