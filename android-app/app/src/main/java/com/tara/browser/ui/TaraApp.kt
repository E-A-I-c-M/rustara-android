package com.tara.browser.ui

import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.tara.browser.TaraViewModel
import uniffi.tara_core.SaveKind
import uniffi.tara_core.SyncStatus
import uniffi.tara_core.TabItem
import uniffi.tara_core.ZenSpace
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class Section(val title: String, val glyph: String) {
    Browser("Tara Browser", "🌐"),
    Spaces("Zen Spaces", "🗂️"),
    Tabs("Tabs", "📑"),
    Sync("Sync & Settings", "🔄"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaraApp(viewModel: TaraViewModel) {
    val spaces by viewModel.spaces.collectAsState()
    val tabs by viewModel.tabs.collectAsState()
    val status by viewModel.syncStatus.collectAsState()
    val adblockCount by viewModel.adblockCount.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val message by viewModel.message.collectAsState()
    val loginUrl by viewModel.loginUrl.collectAsState()

    var section by rememberSaveable { mutableStateOf(Section.Browser) }
    var selectedSpaceId by rememberSaveable { mutableStateOf<String?>(null) }
    var addressText by rememberSaveable { mutableStateOf("") }
    var pageTitle by remember { mutableStateOf("") }
    var canGoBack by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val webView: WebView = remember {
        createBrowserWebView(
            context = context,
            viewModel = viewModel,
            onAddressChanged = { url -> addressText = url },
            onTitleChanged = { url, title ->
                if (section == Section.Browser) addressText = url
                pageTitle = title.orEmpty()
            },
            onCanGoBackChanged = { back -> canGoBack = back },
        )
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        val text = message
        if (text != null) {
            snackbarHostState.showSnackbar(text)
            viewModel.dismissMessage()
        }
    }

    val currentUrl: String = webView.url?.takeIf { it.startsWith("http") }
        ?: addressText.takeIf { it.startsWith("http") }
        ?: ""

    val openInBrowser: (String) -> Unit = { url ->
        addressText = url
        webView.loadUrl(url)
        section = Section.Browser
    }

    BackHandler(enabled = section == Section.Browser && canGoBack) { webView.goBack() }
    BackHandler(enabled = section != Section.Browser) { section = Section.Browser }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(section.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                    if (section == Section.Browser && addressText.startsWith("http")) {
                        TextButton(
                            onClick = { showSaveDialog = true },
                            enabled = !busy,
                        ) { Text("Save") }
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        bottomBar = {
            NavigationBar {
                Section.entries.forEach { item ->
                    NavigationBarItem(
                        selected = section == item,
                        onClick = { section = item },
                        icon = { Text(item.glyph, fontSize = 18.sp) },
                        label = { Text(item.name) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Box(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            when (section) {
                Section.Browser -> BrowserSection(
                    webView = webView,
                    addressText = addressText,
                    pageTitle = pageTitle,
                    canGoBack = canGoBack,
                    onAddressChange = { addressText = it },
                    onBack = { webView.goBack() },
                    onGo = {
                        normalizeUrlInput(addressText)?.let { target ->
                            addressText = target
                            webView.loadUrl(target)
                        }
                    },
                )

                Section.Spaces -> SpacesSection(
                    spaces = spaces,
                    tabs = tabs,
                    onOpenSpace = { space ->
                        selectedSpaceId = space.id
                        section = Section.Tabs
                    },
                    onOpenUrl = openInBrowser,
                )

                Section.Tabs -> TabsSection(
                    spaces = spaces,
                    tabs = tabs,
                    selectedSpaceId = selectedSpaceId,
                    onSelectSpace = { selectedSpaceId = it },
                    onOpenUrl = openInBrowser,
                    onCloseRegular = { id -> viewModel.closeRegularTab(id) },
                )

                Section.Sync -> SyncSection(
                    status = status,
                    adblockCount = adblockCount,
                    busy = busy,
                    onSignIn = { viewModel.beginLogin() },
                    onSignOut = { viewModel.logout() },
                    onSyncNow = { viewModel.syncNow() },
                    onAddFilters = { text -> viewModel.addAdblockFilters(text) },
                    onClearFilters = { viewModel.clearAdblockFilters() },
                )
            }
        }
    }

    if (showSaveDialog) {
        SaveTabDialog(
            spaces = spaces,
            initialSpaceId = selectedSpaceId,
            busy = busy,
            onDismiss = { showSaveDialog = false },
            onSave = { space, kind ->
                showSaveDialog = false
                selectedSpaceId = space.id
                val url = currentUrl
                if (url.isNotEmpty()) {
                    viewModel.saveTabToSpace(
                        url = url,
                        title = pageTitle.ifBlank { url },
                        spaceId = space.id,
                        spaceName = space.name,
                        kind = kind,
                    )
                }
            },
        )
    }

    val pendingLoginUrl = loginUrl
    if (pendingLoginUrl != null) {
        FirefoxLoginDialog(
            url = pendingLoginUrl,
            busy = busy,
            onRedirect = { redirect -> viewModel.completeLogin(redirect) },
            onDismiss = { viewModel.cancelLogin() },
        )
    }
}

// ------------------------------------------------------------------ Browser

@Composable
private fun BrowserSection(
    webView: WebView,
    addressText: String,
    pageTitle: String,
    canGoBack: Boolean,
    onAddressChange: (String) -> Unit,
    onBack: () -> Unit,
    onGo: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canGoBack) {
                TextButton(onClick = onBack) { Text("◀") }
            }
            OutlinedTextField(
                value = addressText,
                onValueChange = onAddressChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                placeholder = { Text("Search or enter address") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { onGo() }),
            )
            TextButton(onClick = onGo) { Text("Go") }
        }
        if (pageTitle.isNotBlank()) {
            Text(
                text = pageTitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.White),
        ) {
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxSize(),
                onRelease = { view -> (view.parent as? ViewGroup)?.removeView(view) },
            )
        }
    }
}

// ------------------------------------------------------------------- Spaces

@Composable
private fun SpacesSection(
    spaces: List<ZenSpace>,
    tabs: List<TabItem>,
    onOpenSpace: (ZenSpace) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val essentials = tabs.filter { it.isEssential }
    val orderedSpaces = spaces.sortedWith(compareBy({ it.position }, { it.name.lowercase() }))

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp),
    ) {
        if (essentials.isNotEmpty()) {
            item {
                Text(
                    text = "Essentials",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            item {
                LazyRow(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(essentials, key = { it.id }) { tab ->
                        AssistChip(
                            onClick = { onOpenUrl(tab.url) },
                            label = {
                                Text(
                                    text = tab.title.ifBlank { tab.url },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }

        if (orderedSpaces.isEmpty()) {
            item {
                EmptyHint(
                    "No Zen Spaces yet.\n\nOpen the Sync tab, sign in with Firefox and " +
                        "tap \"Sync now\" to pull your Spaces, Essentials and pinned tabs " +
                        "from Zen Browser."
                )
            }
        } else {
            items(orderedSpaces, key = { it.id }) { space ->
                val spaceTabs = tabs.filter { it.spaceId == space.id && !it.isEssential }
                val pinned = spaceTabs.count { it.isPinned }
                val normal = spaceTabs.count { !it.isPinned }
                SpaceCard(
                    space = space,
                    pinnedCount = pinned,
                    normalCount = normal,
                    onClick = { onOpenSpace(space) },
                )
            }
        }
    }
}

@Composable
private fun SpaceCard(
    space: ZenSpace,
    pinnedCount: Int,
    normalCount: Int,
    onClick: () -> Unit,
) {
    val fallback = MaterialTheme.colorScheme.primary
    val accent = parseColorOrNull(space.themeColors.firstOrNull()) ?: fallback
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = space.name.ifBlank { "Unnamed space" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (space.isDefault) {
                    Text(
                        text = "Default",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "$pinnedCount pinned · $normalCount normal",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val swatches = space.themeColors.take(8).mapNotNull { parseColorOrNull(it) }
            if (swatches.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    swatches.forEach { color ->
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(color),
                        )
                    }
                }
            }
        }
    }
}

// --------------------------------------------------------------------- Tabs

@Composable
private fun TabsSection(
    spaces: List<ZenSpace>,
    tabs: List<TabItem>,
    selectedSpaceId: String?,
    onSelectSpace: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onCloseRegular: (String) -> Unit,
) {
    val orderedSpaces = spaces.sortedWith(compareBy({ it.position }, { it.name.lowercase() }))
    val activeSpace = orderedSpaces.firstOrNull { it.id == selectedSpaceId } ?: orderedSpaces.firstOrNull()
    val essentials = tabs.filter { it.isEssential }
    val regular = tabs
        .filter { it.spaceId.isEmpty() && !it.isEssential && !it.isPinned }
        .sortedBy { it.position }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp),
    ) {
        item {
            SectionHeader("Spaces")
            if (orderedSpaces.isEmpty()) {
                EmptyHint("No Spaces yet — sync from the Sync tab first.")
            } else {
                LazyRow(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(orderedSpaces, key = { it.id }) { space ->
                        FilterChip(
                            selected = activeSpace?.id == space.id,
                            onClick = { onSelectSpace(space.id) },
                            label = { Text(space.name.ifBlank { "Unnamed" }) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }

        if (essentials.isNotEmpty()) {
            item {
                SectionHeader("Essentials (${essentials.size})")
                LazyRow(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(essentials, key = { it.id }) { tab ->
                        AssistChip(
                            onClick = { onOpenUrl(tab.url) },
                            label = {
                                Text(
                                    text = tab.title.ifBlank { tab.url },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }
        }

        if (activeSpace != null) {
            val spaceTabs = tabs.filter { it.spaceId == activeSpace.id && !it.isEssential }
            val pinned = spaceTabs.filter { it.isPinned }.sortedBy { it.position }
            val normal = spaceTabs.filter { !it.isPinned }.sortedBy { it.position }

            val heading = activeSpace.name.ifBlank { "Space" }
            item { SectionHeader("$heading · Pinned (${pinned.size})") }
            if (pinned.isEmpty()) {
                item {
                    EmptyHint("No pinned tabs here yet. Open a page in the Browser tab and tap Save.")
                }
            } else {
                items(pinned, key = { it.id }) { tab ->
                    TabRowItem(tab = tab, onOpen = { onOpenUrl(tab.url) })
                }
            }

            item { SectionHeader("$heading · Normal tabs (${normal.size})") }
            if (normal.isEmpty()) {
                item {
                    EmptyHint(
                        "No normal tabs. They only sync when \"Include unpinned tabs\" " +
                            "is enabled on the desktop."
                    )
                }
            } else {
                items(normal, key = { it.id }) { tab ->
                    TabRowItem(tab = tab, onOpen = { onOpenUrl(tab.url) })
                }
            }
        }

        item {
            val count = regular.size
            SectionHeader("Open on this device ($count)")
            if (count == 0) {
                EmptyHint(
                    "Pages you visit in the Browser tab show up here and are published " +
                        "to Firefox Sync's tabs collection on the next sync."
                )
            }
        }
        items(regular, key = { it.id }) { tab ->
            TabRowItem(
                tab = tab,
                onOpen = { onOpenUrl(tab.url) },
                onClose = { onCloseRegular(tab.id) },
            )
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun TabRowItem(
    tab: TabItem,
    onOpen: () -> Unit,
    onClose: (() -> Unit)? = null,
) {
    Card(
        onClick = onOpen,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tab.title.ifBlank { tab.url },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = tab.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onClose != null) {
                TextButton(onClick = onClose) { Text("Close") }
            }
        }
    }
}

// --------------------------------------------------------------------- Sync

@Composable
private fun SyncSection(
    status: SyncStatus?,
    adblockCount: UInt,
    busy: Boolean,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSyncNow: () -> Unit,
    onAddFilters: (String) -> Unit,
    onClearFilters: () -> Unit,
) {
    var filterText by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Mozilla Account", style = MaterialTheme.typography.titleMedium)
                val current = status
                if (current?.isLoggedIn == true) {
                    Text(
                        text = current.accountEmail?.takeIf { it.isNotBlank() } ?: "Signed in",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = "Last synced: ${formatTimestamp(current.lastSyncedAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!current.errorMessage.isNullOrBlank()) {
                        Text(
                            text = "Last sync failed: ${current.errorMessage}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onSyncNow, enabled = !busy) { Text("Sync now") }
                        OutlinedButton(onClick = onSignOut, enabled = !busy) { Text("Sign out") }
                    }
                } else {
                    Text(
                        text = "Sign in with your Mozilla account to sync Zen Spaces, " +
                            "Essentials, pinned tabs and open tabs with Firefox Sync.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = onSignIn, enabled = !busy) { Text("Sign in with Firefox") }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Ad blocking", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Filter lists loaded: $adblockCount",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = filterText,
                    onValueChange = { filterText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Paste an Adblock / uBlock filter list") },
                    minLines = 3,
                    maxLines = 6,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onAddFilters(filterText)
                            if (filterText.isNotBlank()) filterText = ""
                        },
                        enabled = !busy,
                    ) { Text("Add list") }
                    OutlinedButton(onClick = onClearFilters, enabled = !busy) {
                        Text("Clear all")
                    }
                }
                Text(
                    text = "Requests made by the in-app browser are checked against these " +
                        "lists in Rust before WebView loads them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("How sync works", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "• Pull: Zen Spaces, Essentials, pinned and normal tabs from " +
                        "the encrypted Firefox Sync \"spaces\" collection.\n" +
                        "• Push: tabs saved with Save → a Space go to the matching Zen " +
                        "Space. Normal tabs fall back to pinned when the desktop does " +
                        "not support them.\n" +
                        "• Open tabs on this device are published to the standard " +
                        "Firefox \"tabs\" collection so they appear on your other devices.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SaveTabDialog(
    spaces: List<ZenSpace>,
    initialSpaceId: String?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (ZenSpace, SaveKind) -> Unit,
) {
    val orderedSpaces = spaces.sortedWith(compareBy({ it.position }, { it.name.lowercase() }))
    var chosenId by remember {
        mutableStateOf(
            orderedSpaces.firstOrNull { it.id == initialSpaceId }?.id
                ?: orderedSpaces.firstOrNull()?.id,
        )
    }
    var kind by remember { mutableStateOf(SaveKind.PINNED) }
    val chosen = orderedSpaces.firstOrNull { it.id == chosenId }
    val canSave = chosen != null && !busy

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save to Space") },
        text = {
            if (orderedSpaces.isEmpty()) {
                Text("No Zen Spaces are available yet. Sign in and sync from the Sync tab first.")
            } else {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Kind", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = kind == SaveKind.PINNED,
                            onClick = { kind = SaveKind.PINNED },
                            label = { Text("Pinned") },
                        )
                        FilterChip(
                            selected = kind == SaveKind.NORMAL,
                            onClick = { kind = SaveKind.NORMAL },
                            label = { Text("Normal") },
                        )
                    }
                    Text(
                        text = if (kind == SaveKind.NORMAL) {
                            "Written as a normal tab only if the synced desktop enables " +
                                "normal tabs; otherwise it is saved as pinned."
                        } else {
                            "Pinned tabs always sync and stay visible in the Space."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("Space", style = MaterialTheme.typography.labelLarge)
                    orderedSpaces.forEach { space ->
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
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (chosen != null) onSave(chosen, kind) },
                enabled = canSave,
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

// ------------------------------------------------------------------ helpers

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
    )
}

@Composable
private fun EmptyHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

private fun parseColorOrNull(hex: String?): Color? {
    if (hex.isNullOrBlank()) return null
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()
}

private fun formatTimestamp(seconds: Long?): String {
    if (seconds == null || seconds <= 0L) return "never"
    val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    return format.format(Date(seconds * 1000L))
}
