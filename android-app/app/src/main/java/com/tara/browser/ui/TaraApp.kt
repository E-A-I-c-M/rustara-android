package com.tara.browser.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.tara.browser.TaraViewModel
import uniffi.tara_core.SaveKind
import uniffi.tara_core.ZenSpace

private enum class Screen { Overview, Spaces, Browser }

private enum class Sheet { Settings, Archive }

@Composable
fun TaraApp(viewModel: TaraViewModel) {
    val context = LocalContext.current
    var themeMode by remember { mutableStateOf(ThemePrefs.read(context)) }
    val systemDark = isSystemInDarkTheme()
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    val amoled = themeMode == ThemeMode.AMOLED
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }
    // Android's "Install unknown apps" special access (no runtime dialog; the
    // OS asks through a Settings toggle scoped to Rustara).
    val lifecycleOwner = LocalLifecycleOwner.current
    var canInstallApps by remember { mutableStateOf(InstallAppsPermission.isAllowed(context)) }
    var showInstallAppsPrompt by remember { mutableStateOf(false) }
    var isDefaultBrowser by remember { mutableStateOf(DefaultBrowser.isDefault(context)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canInstallApps = InstallAppsPermission.isAllowed(context)
                isDefaultBrowser = DefaultBrowser.isDefault(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        canInstallApps = InstallAppsPermission.isAllowed(context)
        showInstallAppsPrompt = InstallAppsPermission.shouldPrompt(context)
    }
    val onOpenInstallAppsSettings = remember {
        { InstallAppsPermission.openSettings(context) }
    }
    val onSetDefaultBrowser = remember {
        { DefaultBrowser.request(context) }
    }
    val onThemeModeChange = remember {
        { mode: ThemeMode ->
            themeMode = mode
            ThemePrefs.write(context, mode)
        }
    }
    var searchSettings by remember { mutableStateOf(SearchPrefs.read(context)) }
    val onSearchSettingsChange = remember {
        { next: SearchSettings ->
            searchSettings = next
            SearchPrefs.write(context, next)
        }
    }
    ZenTheme(darkTheme = darkTheme, amoled = amoled) {
        val spaces by viewModel.spaces.collectAsState()
        val tabs by viewModel.tabs.collectAsState()
        val status by viewModel.syncStatus.collectAsState()
        val adblockCount by viewModel.adblockCount.collectAsState()
        val bookmarks by viewModel.bookmarks.collectAsState()
        val busy by viewModel.busy.collectAsState()
        val message by viewModel.message.collectAsState()
        val loginUrl by viewModel.loginUrl.collectAsState()

        var screen by rememberSaveable { mutableStateOf(Screen.Overview) }
        var returnScreen by remember { mutableStateOf(Screen.Overview) }
        var selectedSpaceId by rememberSaveable { mutableStateOf<String?>(null) }
        var sheet by remember { mutableStateOf<Sheet?>(null) }
        var showSaveDialog by remember { mutableStateOf(false) }
        val chrome = remember { BrowserChromeState() }
        val controller = remember { GeckoBrowserController() }
        val snackbarHostState = remember { SnackbarHostState() }
        val colors = zen

        val localRegular = remember(tabs) {
            tabs.filter { it.spaceId.isEmpty() && !it.isEssential && !it.isPinned }
                .sortedByDescending { it.lastAccessed }
        }
        val browserUrl = chrome.url.ifBlank { controller.url() }
        val isBookmarked = remember(bookmarks, browserUrl) {
            bookmarks.any { it.isLocal && it.url == browserUrl }
        }

        LaunchedEffect(message) {
            val text = message
            if (text != null) {
                snackbarHostState.showSnackbar(text)
                viewModel.dismissMessage()
            }
        }

        // Remembered callbacks keep every screen skippable: flow updates (tab
        // bookkeeping, busy toggles, snackbars) no longer recompose the WebView
        // screen or the overview deck with fresh lambda instances.
        val openInBrowser = remember<(String, Screen) -> Unit> {
            { url, from ->
                viewModel.clearPendingNewTabSpace()
                chrome.editing = false
                chrome.title = ""
                chrome.url = url
                controller.open(url)
                returnScreen = from
                screen = Screen.Browser
            }
        }
        val openNewPage = remember<(Screen) -> Unit> {
            { from ->
                chrome.editing = true
                chrome.editText = ""
                chrome.url = ""
                chrome.title = ""
                chrome.loading = false
                chrome.canGoBack = false
                chrome.canGoForward = false
                controller.open("about:blank")
                returnScreen = from
                screen = Screen.Browser
            }
        }

        val onOpenUrlFromOverview = remember { { url: String -> openInBrowser(url, Screen.Overview) } }
        val externalUrl by viewModel.externalUrl.collectAsState()
        LaunchedEffect(externalUrl) {
            val target = externalUrl
            if (target != null) {
                viewModel.consumeExternalUrl()
                openInBrowser(target, Screen.Overview)
            }
        }
        val onOpenUrlFromSpaces = remember { { url: String -> openInBrowser(url, Screen.Spaces) } }
        val onCloseRegular = remember { { id: String -> viewModel.closeRegularTab(id) } }
        val onNewPageFromOverview = remember {
            {
                viewModel.clearPendingNewTabSpace()
                openNewPage(Screen.Overview)
            }
        }
        val onNewPageInBrowser = remember {
            {
                viewModel.clearPendingNewTabSpace()
                openNewPage(returnScreen)
            }
        }
        val onNewTabInSpace = remember { { space: ZenSpace ->
            viewModel.armNewTabInSpace(space.id, space.name)
            openNewPage(Screen.Spaces)
        } }
        val onOpenSpaces = remember { { screen = Screen.Spaces } }
        val onOpenOverview = remember {
            {
                viewModel.clearPendingNewTabSpace()
                screen = Screen.Overview
            }
        }
        val onOpenSettings = remember { { sheet = Sheet.Settings } }
        val onOpenArchive = remember { { sheet = Sheet.Archive } }
        val onSaveTab = remember { { showSaveDialog = true } }
        val onSelectSpace = remember { { id: String? -> selectedSpaceId = id } }
        val onRemoveBookmark = remember { { id: String -> viewModel.removeBookmark(id) } }
        val onToggleBookmark = remember {
            {
                val url = chrome.url.ifBlank { controller.url() }
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    val title = chrome.title.ifBlank { displayHost(url).ifBlank { url } }
                    viewModel.toggleBookmark(url, title)
                }
            }
        }
        val onSignIn = remember { { viewModel.beginLogin() } }
        val onSyncNow = remember { { viewModel.syncNow() } }
        val onSignOut = remember { { viewModel.logout() } }
        val onAddFilters = remember { { text: String -> viewModel.addAdblockFilters(text) } }
        val onClearFilters = remember { { viewModel.clearAdblockFilters() } }
        val onDismissSheet = remember { { sheet = null } }
        val onArchiveOpen = remember {
            { url: String ->
                sheet = null
                openInBrowser(url, Screen.Overview)
            }
        }
        val onRedirectLogin = remember { { redirect: String -> viewModel.completeLogin(redirect) } }
        val onDismissLogin = remember { { viewModel.cancelLogin() } }
        val onDismissSave = remember { { showSaveDialog = false } }

        BackHandler(enabled = screen == Screen.Browser) {
            when {
                chrome.editing -> {
                    chrome.editing = false
                    if (!chrome.hasPage) {
                        viewModel.clearPendingNewTabSpace()
                        screen = returnScreen
                    }
                }
                controller.canGoBack() -> controller.goBack()
                else -> {
                    viewModel.clearPendingNewTabSpace()
                    screen = returnScreen
                }
            }
        }
        BackHandler(enabled = screen == Screen.Spaces) {
            screen = Screen.Overview
        }
        BackHandler(enabled = sheet != null) {
            sheet = null
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background),
        ) {
            when (screen) {
                Screen.Overview -> OverviewScreen(
                    localTabs = localRegular,
                    spaceCount = spaces.size,
                    signedIn = status?.isLoggedIn == true,
                    onOpenUrl = onOpenUrlFromOverview,
                    onCloseLocalTab = onCloseRegular,
                    onNewPage = onNewPageFromOverview,
                    onOpenSpaces = onOpenSpaces,
                    onOpenSettings = onOpenSettings,
                    onOpenArchive = onOpenArchive,
                )

                Screen.Spaces -> SpacesScreen(
                    spaces = spaces,
                    tabs = tabs,
                    bookmarks = bookmarks,
                    busy = busy,
                    signedIn = status?.isLoggedIn == true,
                    selectedSpaceId = selectedSpaceId,
                    onSelectSpace = onSelectSpace,
                    onOpenUrl = onOpenUrlFromSpaces,
                    onCloseRegular = onCloseRegular,
                    onRemoveBookmark = onRemoveBookmark,
                    onNewTabInSpace = onNewTabInSpace,
                    onOpenOverview = onOpenOverview,
                    onSignIn = onSignIn,
                    onSyncNow = onSyncNow,
                )

                Screen.Browser -> BrowserScreen(
                    viewModel = viewModel,
                    chrome = chrome,
                    controller = controller,
                    isBookmarked = isBookmarked,
                    onToggleBookmark = onToggleBookmark,
                    searchTemplate = searchSettings.template,
                    onOpenOverview = onOpenOverview,
                    onNewPage = onNewPageInBrowser,
                    onSave = onSaveTab,
                )
            }

            val activeSheet = sheet
            if (activeSheet != null) {
                when (activeSheet) {
                    Sheet.Settings -> SettingsSheet(
                        status = status,
                        adblockCount = adblockCount,
                        busy = busy,
                        themeMode = themeMode,
                        onThemeModeChange = onThemeModeChange,
                        searchSettings = searchSettings,
                        onSearchSettingsChange = onSearchSettingsChange,
                        canInstallApps = canInstallApps,
                        onOpenInstallAppsSettings = onOpenInstallAppsSettings,
                        isDefaultBrowser = isDefaultBrowser,
                        onSetDefaultBrowser = onSetDefaultBrowser,
                        onDismiss = onDismissSheet,
                        onSignIn = onSignIn,
                        onSignOut = onSignOut,
                        onSyncNow = onSyncNow,
                        onAddFilters = onAddFilters,
                        onClearFilters = onClearFilters,
                        onOpenAddonsSite = {
                            sheet = null
                            openInBrowser("https://addons.mozilla.org/en-US/android/", Screen.Overview)
                        },
                    )

                    Sheet.Archive -> ArchiveSheet(
                        localTabs = localRegular,
                        onOpenUrl = onArchiveOpen,
                        onCloseTab = onCloseRegular,
                        onDismiss = onDismissSheet,
                    )
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 96.dp),
            )
        }

        if (showSaveDialog) {
            SaveTabDialog(
                spaces = spaces,
                title = chrome.title,
                url = chrome.url.ifBlank { controller.url() },
                busy = busy,
                onDismiss = onDismissSave,
                onSave = { space, kind ->
                    showSaveDialog = false
                    val url = controller.url().takeIf { it.startsWith("http") } ?: chrome.url
                    val title = chrome.title.ifBlank { displayHost(url).ifBlank { url } }
                    viewModel.saveTabToSpace(url, title, space.id, space.name, kind)
                },
            )
        }

        val extensionRequest by ExtensionPermissionCenter.request.collectAsState()
        val pendingExtensionPrompt = extensionRequest
        if (pendingExtensionPrompt != null) {
            ExtensionPermissionDialog(
                request = pendingExtensionPrompt,
                onAllow = { ExtensionPermissionCenter.allow(pendingExtensionPrompt.id) },
                onDeny = { ExtensionPermissionCenter.deny(pendingExtensionPrompt.id) },
            )
        }

        if (showInstallAppsPrompt) {
            InstallAppsPermissionDialog(
                onOpenSettings = {
                    showInstallAppsPrompt = false
                    onOpenInstallAppsSettings()
                },
                onDismiss = { showInstallAppsPrompt = false },
            )
        }

        val siteRequest by SitePermissionCenter.request.collectAsState()
        val pendingSitePrompt = siteRequest
        if (pendingSitePrompt != null) {
            SitePermissionDialog(
                request = pendingSitePrompt,
                onAllow = { SitePermissionCenter.allow(pendingSitePrompt.id) },
                onDeny = { SitePermissionCenter.deny(pendingSitePrompt.id) },
            )
        }

        val pendingLoginUrl = loginUrl
        if (pendingLoginUrl != null) {
            FirefoxLoginDialog(
                url = pendingLoginUrl,
                busy = busy,
                onRedirect = onRedirectLogin,
                onDismiss = onDismissLogin,
            )
        }
    }
}

@Composable
private fun SaveTabDialog(
    spaces: List<ZenSpace>,
    title: String,
    url: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (ZenSpace, SaveKind) -> Unit,
) {
    val colors = zen
    val ordered = spaces.sortedWith(compareBy({ it.position }, { it.name.lowercase() }))
    var chosenId by remember { mutableStateOf(ordered.firstOrNull()?.id) }
    var kind by remember { mutableStateOf(SaveKind.PINNED) }
    val chosen = ordered.firstOrNull { it.id == chosenId }
    val canSave = chosen != null && !busy
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = colors.lift,
        labelColor = colors.ink,
        selectedContainerColor = colors.accent,
        selectedLabelColor = colors.paper,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.sheet,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(text = "Save to Space", style = ZenType.spaceTitle, color = colors.ink)
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title.ifBlank { displayHost(url).ifBlank { url } },
                    style = ZenType.body,
                    color = colors.ink60,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (ordered.isEmpty()) {
                    Text(
                        text = "No Zen Spaces yet. Sign in with Firefox and sync first.",
                        style = ZenType.body,
                        color = colors.ink60,
                    )
                } else {
                    Text("KIND", style = ZenType.deviceHeader, color = colors.ink45)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = kind == SaveKind.PINNED,
                            onClick = { kind = SaveKind.PINNED },
                            label = { Text("Pinned") },
                            colors = chipColors,
                        )
                        FilterChip(
                            selected = kind == SaveKind.NORMAL,
                            onClick = { kind = SaveKind.NORMAL },
                            label = { Text("Normal") },
                            colors = chipColors,
                        )
                    }
                    Text(
                        text = if (kind == SaveKind.NORMAL) {
                            "Written as a normal tab only if the synced desktop enables " +
                                "normal tabs; otherwise it is saved as pinned."
                        } else {
                            "Pinned tabs always sync and stay visible in the Space."
                        },
                        style = ZenType.body,
                        color = colors.ink45,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text("SPACE", style = ZenType.deviceHeader, color = colors.ink45)
                    ordered.forEach { space ->
                        FilterChip(
                            selected = chosenId == space.id,
                            onClick = { chosenId = space.id },
                            label = {
                                Text(
                                    text = space.name.ifBlank { "Unnamed space" },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            colors = chipColors,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (chosen != null) onSave(chosen, kind) },
                enabled = canSave,
            ) {
                Text(
                    text = "Save",
                    color = if (canSave) colors.ink else colors.ink35,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.ink60)
            }
        },
    )
}

@Composable
private fun ExtensionPermissionDialog(
    request: ExtensionPermissionRequest,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    val colors = zen
    val title = when (request.kind) {
        ExtensionPermissionRequest.Kind.INSTALL -> "Add ${request.extensionName}?"
        ExtensionPermissionRequest.Kind.UPDATE -> "Update ${request.extensionName}?"
        ExtensionPermissionRequest.Kind.OPTIONAL -> "Allow ${request.extensionName} more access?"
    }
    val required = request.required.map(::describeExtensionPermission).distinct()
    val optional = request.optional.map(::describeExtensionPermission).distinct()
    val dataCollection = request.dataCollection.filter { it.isNotBlank() }

    AlertDialog(
        onDismissRequest = onDeny,
        containerColor = colors.sheet,
        shape = RoundedCornerShape(24.dp),
        title = { Text(text = title, style = ZenType.spaceTitle, color = colors.ink) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (required.isNotEmpty()) {
                    Text("This extension wants to:", style = ZenType.body, color = colors.ink60)
                    required.forEach { permission ->
                        Text(
                            text = "• $permission",
                            style = ZenType.body,
                            color = colors.ink,
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                        )
                    }
                }
                if (optional.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("Optional permissions:", style = ZenType.body, color = colors.ink60)
                    optional.forEach { permission ->
                        Text(
                            text = "• $permission",
                            style = ZenType.body,
                            color = colors.ink60,
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                        )
                    }
                }
                if (dataCollection.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (dataCollection.any { it.equals("none", ignoreCase = true) }) {
                            "Data collection: none"
                        } else {
                            "Data collection: ${dataCollection.joinToString(", ")}"
                        },
                        style = ZenType.body,
                        color = colors.ink45,
                        fontSize = 13.sp,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "You can disable or remove this extension any time in Settings → Extensions.",
                    style = ZenType.body,
                    color = colors.ink45,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onAllow) {
                Text(
                    text = request.kind.confirmLabel,
                    color = colors.ink,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDeny) {
                Text("Cancel", color = colors.ink60)
            }
        },
    )
}

@Composable
private fun SitePermissionDialog(
    request: SitePermissionRequest,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    val colors = zen
    val explanation = when (request.kind) {
        SitePermissionRequest.Kind.LOCATION ->
            "${request.host} wants to use your location. Android will ask for the Location permission if you allow it."
        SitePermissionRequest.Kind.NOTIFICATIONS ->
            "${request.host} wants to send you notifications. Android will ask for the Notifications permission if you allow it."
        SitePermissionRequest.Kind.CAMERA ->
            "${request.host} wants to use your camera. Android will ask for the Camera permission if you allow it."
        SitePermissionRequest.Kind.MICROPHONE ->
            "${request.host} wants to use your microphone. Android will ask for the Microphone permission if you allow it."
        SitePermissionRequest.Kind.CAMERA_AND_MICROPHONE ->
            "${request.host} wants to use your camera and microphone. Android will ask for those permissions if you allow it."
    }
    AlertDialog(
        onDismissRequest = onDeny,
        containerColor = colors.sheet,
        shape = RoundedCornerShape(24.dp),
        title = { Text(text = request.question, style = ZenType.spaceTitle, color = colors.ink) },
        text = {
            Text(
                text = explanation,
                style = ZenType.body,
                color = colors.ink60,
                lineHeight = 21.sp,
            )
        },
        confirmButton = {
            TextButton(onClick = onAllow) {
                Text("Allow", color = colors.ink, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDeny) {
                Text("Don't allow", color = colors.ink60)
            }
        },
    )
}

@Composable
private fun InstallAppsPermissionDialog(
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = zen
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.sheet,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Allow rustara to install apps?",
                style = ZenType.spaceTitle,
                color = colors.ink,
            )
        },
        text = {
            Text(
                text = "To open apps you download (APK files), Android needs you to allow " +
                    "\"Install unknown apps\" from this source. Tap Open settings and turn on " +
                    "\"Allow from this source\" for rustara. Android has no popup for " +
                    "this permission — it is always a toggle in Settings, just like in Firefox.",
                style = ZenType.body,
                color = colors.ink60,
                lineHeight = 21.sp,
            )
        },
        confirmButton = {
            TextButton(onClick = onOpenSettings) {
                Text("Open settings", color = colors.ink, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Not now", color = colors.ink60)
            }
        },
    )
}
