package com.tara.browser

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.tara_core.AddTabOutcome
import uniffi.tara_core.BookmarkItem
import uniffi.tara_core.SaveKind
import uniffi.tara_core.SyncStatus
import uniffi.tara_core.TabItem
import uniffi.tara_core.TaraEngine
import uniffi.tara_core.TaraException
import com.tara.browser.ui.BookmarkFavicons
import uniffi.tara_core.ZenSpace
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thin Kotlin state holder around the Rust `TaraEngine`.
 *
 * All storage, ad-blocking, FxA auth and Firefox Sync logic lives in
 * `tara-core`; this class only moves calls off the main thread and exposes
 * observable state to Compose.
 */
class TaraViewModel(app: Application) : AndroidViewModel(app) {

    private val engine: TaraEngine = TaraEngine(File(app.filesDir, "tara.db").absolutePath)

    private val _spaces = MutableStateFlow<List<ZenSpace>>(emptyList())
    val spaces: StateFlow<List<ZenSpace>> = _spaces.asStateFlow()

    private val _tabs = MutableStateFlow<List<TabItem>>(emptyList())
    val tabs: StateFlow<List<TabItem>> = _tabs.asStateFlow()

    private val _syncStatus = MutableStateFlow<SyncStatus?>(null)
    val syncStatus: StateFlow<SyncStatus?> = _syncStatus.asStateFlow()

    private val _adblockCount = MutableStateFlow(0u)
    val adblockCount: StateFlow<UInt> = _adblockCount.asStateFlow()

    private val _bookmarks = MutableStateFlow<List<BookmarkItem>>(emptyList())
    val bookmarks: StateFlow<List<BookmarkItem>> = _bookmarks.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** URL to load in the in-app Firefox sign-in WebView, or `null`. */
    private val _loginUrl = MutableStateFlow<String?>(null)
    val loginUrl: StateFlow<String?> = _loginUrl.asStateFlow()

    /** URL handed to rustara from another app (VIEW intent), or `null`. */
    private val _externalUrl = MutableStateFlow<String?>(null)
    val externalUrl: StateFlow<String?> = _externalUrl.asStateFlow()

    /** Fast path for the WebView request interceptor: no filters, no FFI hop. */
    private val hasAdblockFilters = AtomicBoolean(false)

    init {
        refresh()
    }

    // ------------------------------------------------------------- helpers

    private fun tell(text: String) {
        _message.value = text
    }

    fun dismissMessage() {
        _message.value = null
    }

    private suspend fun reloadFromEngine() {
        val snapshot = withContext(Dispatchers.IO) {
            EngineSnapshot(
                spaces = engine.listSpaces(),
                tabs = engine.listTabs(),
                status = engine.syncStatus(),
                adblockCount = engine.adblockListCount(),
                bookmarks = engine.listBookmarks(),
            )
        }
        _spaces.value = snapshot.spaces
        _tabs.value = snapshot.tabs
        _syncStatus.value = snapshot.status
        _adblockCount.value = snapshot.adblockCount
        _bookmarks.value = snapshot.bookmarks
        hasAdblockFilters.set(snapshot.adblockCount > 0u)
        prefetchBookmarkFavicons(snapshot.bookmarks)
    }

    private suspend fun reloadBookmarksOnly() {
        val fresh = withContext(Dispatchers.IO) { engine.listBookmarks() }
        _bookmarks.value = fresh
        prefetchBookmarkFavicons(fresh)
    }

    /** Warms the favicon cache for every bookmark, so icons are there before
     *  the user opens the Bookmarks / Zen Bookmarks pages (no tab needed). */
    private fun prefetchBookmarkFavicons(bookmarks: List<BookmarkItem>) {
        if (bookmarks.isEmpty()) return
        val urls = bookmarks.map { it.url }
        viewModelScope.launch {
            runCatching { BookmarkFavicons.prefetch(getApplication(), urls) }
        }
    }

    /** Refreshes only the tab list so background page bookkeeping never
     *  recomposes the screens that depend on sync/spaces/ad-block state. */
    private suspend fun reloadTabsOnly() {
        val fresh = withContext(Dispatchers.IO) { engine.listTabs() }
        _tabs.value = fresh
    }

    private data class EngineSnapshot(
        val spaces: List<ZenSpace>,
        val tabs: List<TabItem>,
        val status: SyncStatus,
        val adblockCount: UInt,
        val bookmarks: List<BookmarkItem>,
    )

    private fun friendly(t: Throwable): String = when (t) {
        is TaraException.Auth -> "Mozilla account: ${t.v1}"
        is TaraException.SessionInvalid ->
            "Your Mozilla session expired (${t.v1}). Sign in again."
        is TaraException.TotpRequired ->
            "Mozilla account: two-step authentication is required."
        is TaraException.Network -> "Network: ${t.v1}"
        is TaraException.Crypto -> "Sync encryption: ${t.v1}"
        is TaraException.InvalidInput -> t.v1
        is TaraException.NotFound -> t.v1
        is TaraException.Database -> "Database: ${t.v1}"
        is TaraException.Internal -> t.v1
        else -> t.message ?: t.javaClass.simpleName
    }

    // --------------------------------------------------------------- state

    fun refresh() {
        viewModelScope.launch {
            runCatching { reloadFromEngine() }
                .onFailure { tell(friendly(it)) }
        }
    }

    /** Called by MainActivity for VIEW intents (rustara set as default browser). */
    fun openExternalUrl(url: String?) {
        val target = url?.trim().orEmpty()
        if (target.startsWith("http://") || target.startsWith("https://")) {
            _externalUrl.value = target
        }
    }

    fun consumeExternalUrl() {
        _externalUrl.value = null
    }

    // ------------------------------------------------------ Mozilla sign-in

    fun beginLogin() {
        viewModelScope.launch {
            _busy.value = true
            runCatching {
                withContext(Dispatchers.IO) { engine.beginFxaLogin() }
            }.onSuccess { url ->
                _loginUrl.value = url
            }.onFailure { tell(friendly(it)) }
            _busy.value = false
        }
    }

    fun cancelLogin() {
        _loginUrl.value = null
    }

    /** Called once the sign-in WebView hits the OAuth success redirect URL. */
    fun completeLogin(redirectUrl: String) {
        viewModelScope.launch {
            _busy.value = true
            runCatching {
                withContext(Dispatchers.IO) { engine.completeFxaLogin(redirectUrl) }
            }.onSuccess { status ->
                _loginUrl.value = null
                reloadFromEngine()
                tell("Signed in as ${status.accountEmail ?: "Mozilla account"}")
            }.onFailure {
                _loginUrl.value = null
                tell(friendly(it))
            }
            _busy.value = false
        }
    }

    fun logout() {
        viewModelScope.launch {
            _busy.value = true
            runCatching {
                withContext(Dispatchers.IO) { engine.fxaLogout() }
            }.onSuccess {
                reloadFromEngine()
                tell("Signed out of Mozilla Account")
            }.onFailure { tell(friendly(it)) }
            _busy.value = false
        }
    }

    // ----------------------------------------------------------------- sync

    fun syncNow() {
        viewModelScope.launch {
            _busy.value = true
            runCatching {
                withContext(Dispatchers.IO) { engine.syncNow() }
            }.onSuccess { summary ->
                reloadFromEngine()
                tell(
                    "Synced ${summary.spaces} spaces, ${summary.pinnedTabs} pinned, " +
                        "${summary.normalTabs} normal, ${summary.essentials} essentials; " +
                        "published ${summary.regularTabsPushed} open tabs"
                )
            }.onFailure {
                // A failed sync still records sync.last_error in SQLite.
                runCatching { reloadFromEngine() }
                tell(friendly(it))
            }
            _busy.value = false
        }
    }

    // ----------------------------------------------------------- save to space

    fun saveTabToSpace(
        url: String,
        title: String,
        spaceId: String,
        spaceName: String,
        kind: SaveKind,
    ) {
        viewModelScope.launch {
            _busy.value = true
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.saveTabToSpace(url, title, spaceId, null, kind)
                }
            }.onSuccess { outcome: AddTabOutcome ->
                runCatching { reloadTabsOnly() }
                val target = spaceName.ifBlank { "space" }
                tell(
                    when {
                        outcome.fellBackToPinned ->
                            "Saved as a pinned tab in \"$target\" — normal tabs are not " +
                                "enabled on the synced desktop"
                        outcome.kind == SaveKind.PINNED ->
                            "Saved as a pinned tab in \"$target\""
                        else ->
                            "Saved as a normal tab in \"$target\""
                    }
                )
            }.onFailure {
                runCatching { reloadTabsOnly() }
                tell(friendly(it))
            }
            _busy.value = false
        }
    }

    // ---------------------------------------------------- local open tabs

    /** Space waiting for the next page loaded in a new tab from its Space page. */
    private var pendingNewTabSpace: Pair<String, String>? = null

    /** Marks that the next new tab belongs to a Zen Space. */
    fun armNewTabInSpace(spaceId: String, spaceName: String) {
        pendingNewTabSpace = spaceId to spaceName
    }

    /** Cancels a pending Space new-tab (user navigated somewhere else). */
    fun clearPendingNewTabSpace() {
        pendingNewTabSpace = null
    }

    /**
     * Records a page visited in the in-app browser. A page opened from a
     * Space's "New tab" button is saved straight into that Zen Space (normal
     * tab, falling back to pinned when the desktop does not support normal
     * tabs), so it is both open on the phone and synced to Zen. Everything
     * else becomes a local regular tab (`spaceId = ""`, unpinned,
     * non-essential) that the next sync publishes to Firefox's `tabs`
     * collection.
     */
    fun recordPage(url: String, title: String?) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        val pending = pendingNewTabSpace
        if (pending != null) {
            pendingNewTabSpace = null
            val pageTitle = title?.takeIf { it.isNotBlank() } ?: url
            val (spaceId, spaceName) = pending
            viewModelScope.launch {
                _busy.value = true
                runCatching {
                    withContext(Dispatchers.IO) {
                        engine.saveTabToSpace(url, pageTitle, spaceId, null, SaveKind.NORMAL)
                    }
                }.onSuccess { outcome: AddTabOutcome ->
                    runCatching { reloadTabsOnly() }
                    val name = spaceName.ifBlank { "space" }
                    tell(
                        when {
                            outcome.fellBackToPinned ->
                                "Opened in \"$name\" — saved as pinned (normal tabs are not " +
                                    "enabled on the synced desktop)"
                            outcome.kind == SaveKind.NORMAL ->
                                "Opened in \"$name\" and synced as a normal tab"
                            else -> "Opened in \"$name\""
                        }
                    )
                }.onFailure { error ->
                    // Offline or signed out: keep the page as a local tab instead.
                    runCatching {
                        withContext(Dispatchers.IO) { saveRegularTabOnIo(url, title) }
                        reloadTabsOnly()
                    }
                    tell(friendly(error))
                }
                _busy.value = false
            }
            return
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { saveRegularTabOnIo(url, title) }
            }.onSuccess {
                runCatching { reloadTabsOnly() }
            }
        }
    }

    /** Upserts a local regular tab for [url]; call on an IO dispatcher. */
    private fun saveRegularTabOnIo(url: String, title: String?) {
        val regular = engine.listTabs().filter {
            it.spaceId.isEmpty() && !it.isEssential && !it.isPinned
        }
        val existing = regular.firstOrNull { it.url == url }
        val now = System.currentTimeMillis() / 1000
        val tab = if (existing != null) {
            val nextTitle = title?.takeIf { it.isNotBlank() } ?: existing.title
            if (existing.title == nextTitle && existing.lastAccessed == now) {
                null
            } else {
                existing.copy(title = nextTitle, lastAccessed = now)
            }
        } else {
            TabItem(
                id = "local-${UUID.randomUUID()}",
                spaceId = "",
                url = url,
                title = title?.takeIf { it.isNotBlank() } ?: url,
                faviconUrl = "",
                isPinned = false,
                isEssential = false,
                position = (regular.maxOfOrNull { it.position } ?: -1) + 1,
                lastAccessed = now,
            )
        }
        if (tab != null) engine.upsertTab(tab)
    }

    fun closeRegularTab(id: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { engine.deleteTab(id) }
            }.onSuccess {
                reloadTabsOnly()
            }.onFailure { tell(friendly(it)) }
        }
    }

    // ------------------------------------------------------------- bookmarks

    /** Adds or removes the local bookmark for the current page. */
    fun toggleBookmark(url: String, title: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val existing = engine.listBookmarks().firstOrNull { it.isLocal && it.url == url }
                    if (existing != null) {
                        engine.removeLocalBookmark(existing.id)
                        false
                    } else {
                        engine.addLocalBookmark(url, title)
                        true
                    }
                }
            }.onSuccess { added ->
                runCatching { reloadBookmarksOnly() }
                tell(if (added) "Bookmark added" else "Bookmark removed")
            }.onFailure { tell(friendly(it)) }
        }
    }

    fun removeBookmark(id: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { engine.removeLocalBookmark(id) }
            }.onSuccess {
                reloadBookmarksOnly()
                tell("Bookmark removed")
            }.onFailure { tell(friendly(it)) }
        }
    }

    // -------------------------------------------------------------- ad-block

    fun addAdblockFilters(listText: String) {
        if (listText.isBlank()) {
            tell("Paste an Adblock/uBlock filter list first")
            return
        }
        viewModelScope.launch {
            _busy.value = true
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.addAdblockFilterList(listText)
                    engine.adblockListCount()
                }
            }.onSuccess { count ->
                _adblockCount.value = count
                hasAdblockFilters.set(count > 0u)
                tell("Filter list added — $count list(s) active")
            }.onFailure { tell(friendly(it)) }
            _busy.value = false
        }
    }

    fun clearAdblockFilters() {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.clearAdblockFilters()
                    engine.adblockListCount()
                }
            }.onSuccess { count ->
                _adblockCount.value = count
                hasAdblockFilters.set(count > 0u)
                tell("Ad-block filters cleared")
            }.onFailure { tell(friendly(it)) }
        }
    }

    /** Called synchronously from `WebViewClient.shouldInterceptRequest`. */
    fun shouldBlockUrl(url: String, sourceUrl: String, resourceType: String): Boolean {
        if (!hasAdblockFilters.get()) return false
        return try {
            engine.shouldBlockUrl(url, sourceUrl, resourceType)
        } catch (_: Exception) {
            false
        }
    }
}
