package com.tara.browser.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tara.browser.TaraViewModel
import java.io.ByteArrayInputStream

/** OAuth redirect prefix registered for Tara's FxA client id. */
const val FXA_SUCCESS_PREFIX = "https://accounts.firefox.com/oauth/success/3c49430b43dfba77"

private val IMAGE_EXTENSIONS = listOf(".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".ico", ".bmp", ".avif")
private val FONT_EXTENSIONS = listOf(".woff", ".woff2", ".ttf", ".otf", ".eot")
private val MEDIA_EXTENSIONS = listOf(".mp4", ".webm", ".mp3", ".ogg", ".m4a", ".m3u8", ".ts")

/**
 * Configures the main browser WebView: JavaScript + DOM storage on, mixed
 * content blocked, and every http(s) request checked against the Rust
 * ad-block engine (`TaraEngine.shouldBlockUrl`).
 */
@SuppressLint("SetJavaScriptEnabled")
fun createBrowserWebView(
    context: Context,
    viewModel: TaraViewModel,
    onAddressChanged: (String) -> Unit,
    onTitleChanged: (String, String?) -> Unit,
    onCanGoBackChanged: (Boolean) -> Unit,
): WebView {
    val webView = WebView(context)
    with(webView.settings) {
        javaScriptEnabled = true
        domStorageEnabled = true
        loadWithOverviewMode = true
        useWideViewPort = true
        builtInZoomControls = true
        displayZoomControls = false
        mediaPlaybackRequiresUserGesture = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        cacheMode = WebSettings.LOAD_DEFAULT
        userAgentString = userAgentString.replace("; wv", "")
    }
    webView.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val target = request?.url?.toString() ?: return false
            return !(target.startsWith("http://") || target.startsWith("https://") || target.startsWith("about:"))
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            if (url != null && url.startsWith("http")) onAddressChanged(url)
            onCanGoBackChanged(view?.canGoBack() == true)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            if (url != null && url.startsWith("http")) {
                onAddressChanged(url)
                val title = view?.title
                onTitleChanged(url, title)
                viewModel.recordPage(url, title)
            }
            onCanGoBackChanged(view?.canGoBack() == true)
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            super.doUpdateVisitedHistory(view, url, isReload)
            onCanGoBackChanged(view?.canGoBack() == true)
        }

        override fun shouldInterceptRequest(
            view: WebView?,
            request: WebResourceRequest?,
        ): WebResourceResponse? {
            val target = request?.url?.toString() ?: return null
            if (!target.startsWith("http://") && !target.startsWith("https://")) return null
            val resourceType = if (request.isForMainFrame) "main_frame" else guessResourceType(request)
            val sourceUrl = if (request.isForMainFrame) "" else (view?.url ?: "")
            val blocked = viewModel.shouldBlockUrl(target, sourceUrl, resourceType)
            if (!blocked) return null
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                200,
                "Blocked by Tara",
                emptyMap(),
                ByteArrayInputStream(ByteArray(0)),
            )
        }
    }
    webView.webChromeClient = object : WebChromeClient() {
        override fun onReceivedTitle(view: WebView?, title: String?) {
            super.onReceivedTitle(view, title)
            val url = view?.url ?: return
            if (url.startsWith("http")) onTitleChanged(url, title)
        }
    }
    return webView
}

private fun guessResourceType(request: WebResourceRequest): String {
    val accept = request.requestHeaders
        ?.entries
        ?.firstOrNull { it.key.equals("Accept", ignoreCase = true) }
        ?.value
        ?.lowercase()
        .orEmpty()
    val path = request.url.path.orEmpty().lowercase()
    return when {
        accept.contains("text/css") || path.endsWith(".css") -> "stylesheet"
        accept.contains("javascript") || path.endsWith(".js") -> "script"
        accept.startsWith("image/") || IMAGE_EXTENSIONS.any { path.endsWith(it) } -> "image"
        accept.startsWith("font/") || FONT_EXTENSIONS.any { path.endsWith(it) } -> "font"
        accept.startsWith("video/") || accept.startsWith("audio/") ||
            MEDIA_EXTENSIONS.any { path.endsWith(it) } -> "media"
        accept.contains("text/html") -> "sub_frame"
        else -> "other"
    }
}

/** Turns address-bar text into a URL (or a DuckDuckGo search query). */
fun normalizeUrlInput(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    if (text.startsWith("http://") || text.startsWith("https://") || text.startsWith("about:")) {
        return text
    }
    if (!text.contains(' ') && (text.contains('.') || text.startsWith("localhost"))) {
        return "https://$text"
    }
    return "https://duckduckgo.com/?q=" + Uri.encode(text)
}

/**
 * In-app WebView for the Mozilla Account OAuth flow. It loads the
 * authorization URL built by Rust and intercepts the redirect to Tara's
 * `oauth/success` URL, handing it back to `completeFxaLogin`.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun FirefoxLoginDialog(
    url: String,
    busy: Boolean,
    onRedirect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Sign in with Firefox",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 8.dp),
                    )
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            webChromeClient = WebChromeClient()
                            webViewClient = object : WebViewClient() {
                                private fun intercept(target: String?): Boolean {
                                    if (target != null && target.startsWith(FXA_SUCCESS_PREFIX)) {
                                        onRedirect(target)
                                        return true
                                    }
                                    return false
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val target = request?.url?.toString()
                                    if (intercept(target)) return true
                                    return super.shouldOverrideUrlLoading(view, request)
                                }

                                override fun onPageStarted(view: WebView?, target: String?, favicon: Bitmap?) {
                                    if (intercept(target)) {
                                        view?.stopLoading()
                                    } else {
                                        super.onPageStarted(view, target, favicon)
                                    }
                                }
                            }
                            loadUrl(url)
                        }
                    },
                )
            }
        }
    }
}
