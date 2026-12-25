package com.tara.browser.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * Holds the live browser WebView so the page survives moving between the
 * spaces overview and the browser, and drives its navigation from Compose.
 */
class BrowserController {
    private var webView: WebView? = null
    var pendingUrl: String? = null
        private set

    fun attach(view: WebView) {
        if (webView !== view) webView = view
    }

    /** Called when Compose releases the WebView; the next open queues a URL. */
    fun detach(view: WebView) {
        if (webView === view) webView = null
    }

    val current: WebView? get() = webView

    /** Loads [url] now or as soon as the WebView is created. */
    fun open(url: String) {
        val view = webView
        if (view != null) view.loadUrl(url) else pendingUrl = url
    }

    /** Called by the WebView factory after creating a fresh view. */
    fun consumePendingUrl(): String? {
        val url = pendingUrl
        pendingUrl = null
        return url
    }

    fun goBack() {
        webView?.goBack()
    }

    fun goForward() {
        webView?.goForward()
    }

    fun reload() {
        webView?.reload()
    }

    fun stop() {
        webView?.stopLoading()
    }

    fun canGoBack(): Boolean = webView?.canGoBack() == true
    fun canGoForward(): Boolean = webView?.canGoForward() == true
    fun url(): String = webView?.url.orEmpty()
    fun title(): String = webView?.title.orEmpty()
}

/** Compose-observable browser chrome state fed by the WebView callbacks. */
class BrowserChromeState {
    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var editing by mutableStateOf(false)
    var editText by mutableStateOf("")

    val hasPage: Boolean get() = url.startsWith("http://") || url.startsWith("https://")
}

/**
 * Creates and configures the browser WebView: JavaScript + DOM storage on,
 * mixed content blocked, and every http(s) request checked against the Rust
 * ad-block engine (`TaraEngine.shouldBlockUrl`).
 *
 * Must be called from inside an `AndroidView` factory (creating the view there
 * keeps Compose's interop layout correct on all OEM WebView builds).
 */
@SuppressLint("SetJavaScriptEnabled")
fun createBrowserWebView(
    context: Context,
    viewModel: TaraViewModel,
    chrome: BrowserChromeState,
): WebView {
    val webView = WebView(context)
    webView.layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    with(webView.settings) {
        javaScriptEnabled = true
        domStorageEnabled = true
        loadWithOverviewMode = true
        useWideViewPort = true
        builtInZoomControls = true
        displayZoomControls = false
        mediaPlaybackRequiresUserGesture = false
        // Keep target="_blank" / window.open links inside this WebView so a
        // page can never hand off to the system browser.
        setSupportMultipleWindows(false)
        javaScriptCanOpenWindowsAutomatically = false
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
            if (url != null && url.startsWith("http")) {
                chrome.url = url
                chrome.loading = true
                if (!chrome.editing) chrome.editText = url
            }
            chrome.canGoBack = view?.canGoBack() == true
            chrome.canGoForward = view?.canGoForward() == true
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            if (url != null && url.startsWith("http")) {
                chrome.url = url
                chrome.title = view?.title.orEmpty()
                viewModel.recordPage(url, view?.title)
            }
            chrome.loading = false
            chrome.canGoBack = view?.canGoBack() == true
            chrome.canGoForward = view?.canGoForward() == true
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            super.doUpdateVisitedHistory(view, url, isReload)
            chrome.canGoBack = view?.canGoBack() == true
            chrome.canGoForward = view?.canGoForward() == true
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
            if (url.startsWith("http")) {
                chrome.title = title.orEmpty()
            }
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

/** Turns address-bar text into a URL (or a search with [searchTemplate]). */
fun normalizeUrlInput(
    raw: String,
    searchTemplate: String = SearchEngines.default.template,
): String? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    if (text.startsWith("http://") || text.startsWith("https://") || text.startsWith("about:")) {
        return text
    }
    if (!text.contains(' ') && (text.contains('.') || text.startsWith("localhost"))) {
        return "https://$text"
    }
    return SearchEngines.searchUrl(searchTemplate, text)
}

/** Short host label shown in the browser address capsule. */
fun displayHost(url: String): String {
    if (url.isBlank()) return ""
    return runCatching {
        val parsed = Uri.parse(url)
        val host = parsed.host.orEmpty().removePrefix("www.")
        if (host.isNotEmpty()) host else url
    }.getOrDefault(url)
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
    val colors = zen
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = colors.sheet,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ZenMark(size = 28.dp)
                    Spacer(Modifier.width(10.dp))
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = colors.ink60,
                        modifier = Modifier.width(14.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Sign in with Firefox",
                        style = ZenType.tabTitle,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", color = colors.ink60, fontSize = 15.sp)
                    }
                }
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(colors.sheet),
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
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
}
