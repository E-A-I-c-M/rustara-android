package com.tara.browser.ui

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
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
                            ExtensionPermissionCenter.askInstall(
                                extension,
                                permissions,
                                optionalPermissions,
                                dataCollectionPermissions,
                            )

                        override fun onUpdatePrompt(
                            extension: WebExtension,
                            permissions: Array<String>,
                            optionalPermissions: Array<String>,
                            dataCollectionPermissions: Array<String>,
                        ): GeckoResult<org.mozilla.geckoview.AllowOrDeny> =
                            ExtensionPermissionCenter.askUpdate(
                                extension,
                                permissions,
                                optionalPermissions,
                                dataCollectionPermissions,
                            )

                        override fun onOptionalPrompt(
                            extension: WebExtension,
                            permissions: Array<String>,
                            optionalPermissions: Array<String>,
                            dataCollectionPermissions: Array<String>,
                        ): GeckoResult<org.mozilla.geckoview.AllowOrDeny> =
                            ExtensionPermissionCenter.askOptional(
                                extension,
                                permissions,
                                optionalPermissions,
                                dataCollectionPermissions,
                            )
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
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var previewRunnable: Runnable? = null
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
                    if (success) schedulePreviewCapture(url)
                }
            }
        }

        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                currentTitle = title.orEmpty()
                chrome.title = currentTitle
            }

            override fun onFirstContentfulPaint(session: GeckoSession) {
                // First paint is the earliest point a screenshot has real pixels.
                val url = currentUrl
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    schedulePreviewCapture(url, delayMs = 550)
                }
            }
        }

        // Firefox-style site permissions: ask in-app, then for the matching
        // Android runtime permission, and hand the answer back to Gecko.
        session.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onAndroidPermissionsRequest(
                session: GeckoSession,
                permissions: Array<String>?,
                callback: GeckoSession.PermissionDelegate.Callback,
            ) {
                val wanted = permissions?.toList().orEmpty()
                if (wanted.isEmpty()) {
                    callback.reject()
                    return
                }
                RuntimePermissions.request(wanted) { granted ->
                    if (granted) callback.grant() else callback.reject()
                }
            }

            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission,
            ): GeckoResult<Int> {
                val host = siteHost(perm.uri)
                return when (perm.permission) {
                    GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION -> {
                        val result = GeckoResult<Int>()
                        SitePermissionCenter.ask(host, SitePermissionRequest.Kind.LOCATION) { allow ->
                            if (!allow) {
                                result.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
                                return@ask
                            }
                            RuntimePermissions.request(
                                listOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                )
                            ) { granted ->
                                result.complete(
                                    if (granted) {
                                        GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                                    } else {
                                        GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                                    }
                                )
                            }
                        }
                        result
                    }

                    GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION -> {
                        val result = GeckoResult<Int>()
                        SitePermissionCenter.ask(host, SitePermissionRequest.Kind.NOTIFICATIONS) { allow ->
                            if (!allow) {
                                result.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
                                return@ask
                            }
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                result.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW)
                            } else {
                                RuntimePermissions.request(
                                    listOf(Manifest.permission.POST_NOTIFICATIONS)
                                ) { granted ->
                                    result.complete(
                                        if (granted) {
                                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                                        } else {
                                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                                        }
                                    )
                                }
                            }
                        }
                        result
                    }

                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE,
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                    GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE,
                    GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS,
                    -> GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW)

                    else -> GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
                }
            }

            override fun onMediaPermissionRequest(
                session: GeckoSession,
                uri: String,
                video: Array<GeckoSession.PermissionDelegate.MediaSource>?,
                audio: Array<GeckoSession.PermissionDelegate.MediaSource>?,
                callback: GeckoSession.PermissionDelegate.MediaCallback,
            ) {
                val host = siteHost(uri)
                val wantsVideo = !video.isNullOrEmpty()
                val wantsAudio = !audio.isNullOrEmpty()
                if (!wantsVideo && !wantsAudio) {
                    callback.reject()
                    return
                }
                val kind = when {
                    wantsVideo && wantsAudio -> SitePermissionRequest.Kind.CAMERA_AND_MICROPHONE
                    wantsVideo -> SitePermissionRequest.Kind.CAMERA
                    else -> SitePermissionRequest.Kind.MICROPHONE
                }
                SitePermissionCenter.ask(host, kind) { allow ->
                    if (!allow) {
                        callback.reject()
                        return@ask
                    }
                    val androidPermissions = buildList {
                        if (wantsVideo) add(Manifest.permission.CAMERA)
                        if (wantsAudio) add(Manifest.permission.RECORD_AUDIO)
                    }
                    RuntimePermissions.request(androidPermissions) { granted ->
                        if (granted) {
                            callback.grant(video?.firstOrNull(), audio?.firstOrNull())
                        } else {
                            callback.reject()
                        }
                    }
                }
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

    /** Grabs a small page screenshot shortly after load for the tab deck. */
    private fun schedulePreviewCapture(url: String, delayMs: Long = 700) {
        previewRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            val geckoView = view
            if (geckoView == null) {
                Log.d("rustara_preview", "no view for $url")
                return@Runnable
            }
            if (geckoView.width <= 0 || geckoView.height <= 0) {
                Log.d("rustara_preview", "view not laid out for $url")
                return@Runnable
            }
            runCatching {
                geckoView.capturePixels().accept(
                    { bitmap ->
                        Log.d("rustara_preview", "captured ${bitmap?.width}x${bitmap?.height} for $url")
                        if (bitmap != null) {
                            Thread {
                                val saved = TabPreviewStore.save(appContext, url, bitmap)
                                Log.d("rustara_preview", "saved=$saved $url -> ${TabPreviewStore.previewFile(appContext, url)}")
                                bitmap.recycle()
                            }.start()
                        }
                    },
                    { error -> Log.d("rustara_preview", "capture failed: $error for $url") },
                )
            }.onFailure { Log.d("rustara_preview", "capture threw: $it for $url") }
        }
        previewRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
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
        previewRunnable?.let { mainHandler.removeCallbacks(it) }
        previewRunnable = null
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

private fun siteHost(url: String?): String = runCatching {
    android.net.Uri.parse(url.orEmpty()).host.orEmpty().removePrefix("www.")
}.getOrDefault("")
