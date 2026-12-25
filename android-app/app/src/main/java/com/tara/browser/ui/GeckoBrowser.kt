package com.tara.browser.ui

import android.content.Context
import com.tara.browser.TaraViewModel
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/**
 * One app-wide [GeckoRuntime]. Also installs the WebExtension prompt delegate:
 * Rustara auto-grants requested extension permissions when the user taps
 * Install (the AMO listing is the consent surface, like a store install).
 */
object GeckoRuntimeHolder {
    @Volatile
    private var runtime: GeckoRuntime? = null

    fun runtime(context: Context): GeckoRuntime {
        runtime?.let { return it }
        return synchronized(this) {
            runtime ?: run {
                val settings = GeckoRuntimeSettings.Builder()
                    .aboutConfigEnabled(false)
                    .javaScriptEnabled(true)
                    .remoteDebuggingEnabled(false)
                    .build()
                val created = GeckoRuntime.create(context.applicationContext, settings)
                created.webExtensionController.promptDelegate =
                    object : WebExtensionController.PromptDelegate {
                        override fun onInstallPromptRequest(
                            extension: WebExtension,
                            permissions: Array<String>,
                            optionalPermissions: Array<String>,
                            dataCollectionPermissions: Array<String>,
                        ): GeckoResult<WebExtension.PermissionPromptResponse> =
                            GeckoResult.fromValue(
                                WebExtension.PermissionPromptResponse(true, true, true),
                            )

                        override fun onUpdatePrompt(
                            extension: WebExtension,
                            permissions: Array<String>,
                            optionalPermissions: Array<String>,
                            dataCollectionPermissions: Array<String>,
                        ): GeckoResult<org.mozilla.geckoview.AllowOrDeny> =
                            GeckoResult.fromValue(org.mozilla.geckoview.AllowOrDeny.ALLOW)

                        override fun onOptionalPrompt(
                            extension: WebExtension,
                            permissions: Array<String>,
                            optionalPermissions: Array<String>,
                            dataCollectionPermissions: Array<String>,
                        ): GeckoResult<org.mozilla.geckoview.AllowOrDeny> =
                            GeckoResult.fromValue(org.mozilla.geckoview.AllowOrDeny.ALLOW)
                    }
                runtime = created
                created
            }
        }
    }
}

/**
 * The browser page host on Mozilla's Gecko engine: one [GeckoSession] whose
 * navigation / progress / content delegates feed the same
 * [BrowserChromeState] the Compose chrome already uses.
 */
class GeckoBrowser(
    context: Context,
    private val chrome: BrowserChromeState,
    private val viewModel: TaraViewModel,
) {
    private val runtime = GeckoRuntimeHolder.runtime(context)
    val session = GeckoSession()
    private var currentUrl: String = ""
    private var currentTitle: String = ""
    private var backAvailable = false
    private var forwardAvailable = false
    private var view: GeckoView? = null

    init {
        session.open(runtime)

        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                permissions: List<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                if (url == null) return
                currentUrl = url
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    chrome.url = url
                    if (!chrome.editing) chrome.editText = url
                }
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                backAvailable = canGoBack
                chrome.canGoBack = canGoBack
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                forwardAvailable = canGoForward
                chrome.canGoForward = canGoForward
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                // Keep target="_blank" / window.open links in the same session
                // so a page never hands off to the system browser.
                session.loadUri(uri)
                return null
            }
        }

        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                chrome.loading = true
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                chrome.loading = progress in 1..99
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                chrome.loading = false
                val url = currentUrl
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    chrome.url = url
                    chrome.title = currentTitle
                    viewModel.recordPage(url, currentTitle.ifBlank { null })
                }
            }
        }

        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                currentTitle = title.orEmpty()
                chrome.title = currentTitle
            }
        }
    }

    fun load(url: String) {
        session.loadUri(url)
    }

    fun goBack() {
        session.goBack()
    }

    fun goForward() {
        session.goForward()
    }

    fun reload() {
        session.reload()
    }

    fun stop() {
        session.stop()
    }

    fun canGoBack(): Boolean = backAvailable
    fun canGoForward(): Boolean = forwardAvailable
    fun url(): String = currentUrl
    fun title(): String = currentTitle

    /** Builds the Android view for the Compose `AndroidView` factory. */
    fun createView(ctx: Context): GeckoView {
        val geckoView = GeckoView(ctx)
        geckoView.setSession(session)
        view = geckoView
        return geckoView
    }

    fun close() {
        view?.releaseSession()
        view = null
        session.close()
    }
}

/** Navigation commands and the pending URL for the current Gecko session. */
class GeckoBrowserController {
    private var browser: GeckoBrowser? = null
    var pendingUrl: String? = null
        private set

    fun attach(host: GeckoBrowser) {
        browser = host
    }

    val current: GeckoBrowser? get() = browser

    /** Loads [url] now, or queues it for the next Gecko session to be built. */
    fun open(url: String) {
        val host = browser
        if (host != null) host.load(url) else pendingUrl = url
    }

    fun consumePendingUrl(): String? {
        val url = pendingUrl
        pendingUrl = null
        return url
    }

    fun goBack() {
        browser?.goBack()
    }

    fun goForward() {
        browser?.goForward()
    }

    fun reload() {
        browser?.reload()
    }

    fun stop() {
        browser?.stop()
    }

    fun canGoBack(): Boolean = browser?.canGoBack() == true
    fun canGoForward(): Boolean = browser?.canGoForward() == true
    fun url(): String = browser?.url().orEmpty()
    fun title(): String = browser?.title().orEmpty()

    /** Stops and closes the Gecko session when the browser leaves composition. */
    fun release() {
        val host = browser
        browser = null
        if (host != null) {
            host.stop()
            host.close()
        }
    }
}
