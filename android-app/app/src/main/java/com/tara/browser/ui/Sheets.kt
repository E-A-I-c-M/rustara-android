package com.tara.browser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import uniffi.tara_core.SyncStatus
import uniffi.tara_core.TabItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The official Tara style bottom sheet: a dark scrim, a rounded sheet rising
 * to most of the screen height, a grab handle at the top and a large quiet
 * title with an X on the right.
 */
@Composable
private fun ModalSheet(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = zen
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.93f)
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)),
            color = colors.sheet,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 38.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(colors.ink.copy(alpha = 0.28f)),
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    content = content,
                )
            }
        }
    }
}

private enum class SettingsPage { Root, ZenSync, Appearance, SearchEngine, Extensions, AdBlocking, About }

@Composable
fun SettingsSheet(
    status: SyncStatus?,
    adblockCount: UInt,
    busy: Boolean,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    searchSettings: SearchSettings,
    onSearchSettingsChange: (SearchSettings) -> Unit,
    canInstallApps: Boolean,
    onOpenInstallAppsSettings: () -> Unit,
    isDefaultBrowser: Boolean,
    onSetDefaultBrowser: () -> Unit,
    onDismiss: () -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSyncNow: () -> Unit,
    onAddFilters: (String) -> Unit,
    onClearFilters: () -> Unit,
    onOpenAddonsSite: () -> Unit,
) {
    var page by remember { mutableStateOf(SettingsPage.Root) }
    ModalSheet(onDismiss = onDismiss) {
        when (page) {
            SettingsPage.Root -> SettingsRoot(
                status = status,
                adblockCount = adblockCount,
                themeMode = themeMode,
                searchSettings = searchSettings,
                canInstallApps = canInstallApps,
                onOpenInstallAppsSettings = onOpenInstallAppsSettings,
                isDefaultBrowser = isDefaultBrowser,
                onSetDefaultBrowser = onSetDefaultBrowser,
                onOpen = { page = it },
                onDismiss = onDismiss,
            )
            SettingsPage.ZenSync -> SettingsSubPage(
                title = "Zen Sync",
                onBack = { page = SettingsPage.Root },
            ) {
                ZenSyncContent(
                    status = status,
                    busy = busy,
                    onSignIn = onSignIn,
                    onSignOut = onSignOut,
                    onSyncNow = onSyncNow,
                )
            }
            SettingsPage.Appearance -> SettingsSubPage(
                title = "Appearance",
                onBack = { page = SettingsPage.Root },
            ) {
                AppearanceContent(
                    themeMode = themeMode,
                    onThemeModeChange = onThemeModeChange,
                )
            }
            SettingsPage.SearchEngine -> SettingsSubPage(
                title = "Search engine",
                onBack = { page = SettingsPage.Root },
            ) {
                SearchEngineContent(
                    settings = searchSettings,
                    onChange = onSearchSettingsChange,
                )
            }
            SettingsPage.Extensions -> SettingsSubPage(
                title = "Extensions",
                onBack = { page = SettingsPage.Root },
            ) {
                ExtensionsContent(onOpenAddonsSite = onOpenAddonsSite)
            }
            SettingsPage.AdBlocking -> SettingsSubPage(
                title = "Ad blocking",
                onBack = { page = SettingsPage.Root },
            ) {
                AdBlockingContent(
                    adblockCount = adblockCount,
                    busy = busy,
                    onAddFilters = onAddFilters,
                    onClearFilters = onClearFilters,
                )
            }
            SettingsPage.About -> SettingsSubPage(
                title = "About",
                onBack = { page = SettingsPage.Root },
            ) {
                AboutContent()
            }
        }
    }
}

@Composable
private fun SettingsRoot(
    status: SyncStatus?,
    adblockCount: UInt,
    themeMode: ThemeMode,
    searchSettings: SearchSettings,
    canInstallApps: Boolean,
    onOpenInstallAppsSettings: () -> Unit,
    isDefaultBrowser: Boolean,
    onSetDefaultBrowser: () -> Unit,
    onOpen: (SettingsPage) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = zen
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Settings",
                fontSize = 30.sp,
                fontWeight = FontWeight.Normal,
                color = colors.ink,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Close settings",
                    tint = colors.ink60,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SettingsGroup {
                SettingRow(
                    icon = Icons.Outlined.Person,
                    title = "Zen Sync",
                    subtitle = status?.takeIf { it.isLoggedIn }?.accountEmail
                        ?.takeIf { it.isNotBlank() }
                        ?: "Sync with Zen over Firefox Sync.",
                    onClick = { onOpen(SettingsPage.ZenSync) },
                )
            }
            SectionLabel("Appearance")
            SettingsGroup {
                SettingRow(
                    icon = TaraIcons.Appearance,
                    title = "Theme",
                    subtitle = themeMode.label,
                    onClick = { onOpen(SettingsPage.Appearance) },
                )
            }
            SectionLabel("Search")
            SettingsGroup {
                SettingRow(
                    icon = Icons.Outlined.Search,
                    title = "Search engine",
                    subtitle = searchSettings.label,
                    onClick = { onOpen(SettingsPage.SearchEngine) },
                )
            }
            SectionLabel("Extensions")
            SettingsGroup {
                SettingRow(
                    icon = TaraIcons.Puzzle,
                    title = "Extensions",
                    subtitle = "Firefox add-ons from addons.mozilla.org",
                    onClick = { onOpen(SettingsPage.Extensions) },
                )
            }
            SectionLabel("Permissions")
            SettingsGroup {
                SettingRow(
                    icon = TaraIcons.Globe,
                    title = "Default browser",
                    subtitle = if (isDefaultBrowser) {
                        "rustara is your default browser"
                    } else {
                        "Not set — tap to choose rustara"
                    },
                    onClick = onSetDefaultBrowser,
                )
                Box(
                    modifier = Modifier
                        .padding(start = 57.dp)
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(colors.separator),
                )
                SettingRow(
                    icon = TaraIcons.Download,
                    title = "Install apps",
                    subtitle = if (canInstallApps) {
                        "Allowed from this source"
                    } else {
                        "Not allowed — tap to allow"
                    },
                    onClick = onOpenInstallAppsSettings,
                )
            }
            SectionLabel("Saved")
            SettingsGroup {
                SettingRow(
                    icon = TaraIcons.Shield,
                    title = "Ad blocking",
                    subtitle = "$adblockCount filter list(s) active",
                    onClick = { onOpen(SettingsPage.AdBlocking) },
                )
            }
            SectionLabel("About")
            SettingsGroup {
                SettingRow(
                    icon = Icons.Outlined.Info,
                    title = "About",
                    subtitle = "Version 1.0.0 · GeckoView engine",
                    onClick = { onOpen(SettingsPage.About) },
                )
            }
        }
    }
}

@Composable
private fun SearchEngineContent(
    settings: SearchSettings,
    onChange: (SearchSettings) -> Unit,
) {
    val colors = zen
    var customText by remember { mutableStateOf(settings.customTemplate) }

    SettingsCard {
        SearchEngines.presets.forEach { option ->
            val selected = settings.engineId == option.id
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        val next = if (option.id == SearchEngines.CUSTOM.id) {
                            settings.copy(engineId = option.id, customTemplate = customText)
                        } else {
                            settings.copy(engineId = option.id)
                        }
                        onChange(next)
                    }
                    .padding(vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = option.label,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = "Selected",
                        tint = colors.ink,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }

    if (settings.engineId == SearchEngines.CUSTOM.id) {
        SettingsCard(title = "Custom search URL") {
            Text(
                text = "Put %s where the search terms go, for example " +
                    "https://search.example.com/?q=%s. Searches use your template as-is.",
                style = ZenType.body,
                color = colors.ink45,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
            OutlinedTextField(
                value = customText,
                onValueChange = { customText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("URL template with %s") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
            Button(
                onClick = {
                    onChange(
                        settings.copy(
                            engineId = SearchEngines.CUSTOM.id,
                            customTemplate = customText.trim().ifBlank { SearchEngines.CUSTOM.template },
                        )
                    )
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.paper,
                ),
            ) {
                Text("Save template", fontWeight = FontWeight.SemiBold)
            }
        }
    }

    SettingsCard {
        Text(
            text = "Typed words that are not a web address are searched with " +
                "${settings.label}. Typing a domain like example.com still opens " +
                "the site directly.",
            style = ZenType.body,
            color = colors.ink60,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
    }
}

@Composable
private fun ExtensionsContent(onOpenAddonsSite: () -> Unit) {
    val colors = zen
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf<List<GeckoExtensions.Installed>>(emptyList()) }
    var installedLoaded by remember { mutableStateOf(false) }
    var store by remember { mutableStateOf<List<GeckoExtensions.StoreAddon>>(emptyList()) }
    var storeLoading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var manualUrl by remember { mutableStateOf("") }

    fun refreshInstalled() {
        GeckoExtensions.list(context) { items, error ->
            scope.launch {
                installedLoaded = true
                if (items != null) installed = items
                if (error != null) status = error
            }
        }
    }

    fun install(url: String, label: String? = null) {
        if (busy) return
        busy = true
        status = "Installing ${label ?: "extension"}…"
        GeckoExtensions.install(context, url) { name, error ->
            scope.launch {
                busy = false
                status = when (error) {
                    null -> "Installed $name"
                    "cancelled" -> "Install cancelled"
                    else -> "Install failed: $error"
                }
                refreshInstalled()
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshInstalled()
        val fetched = runCatching { GeckoExtensions.fetchStore() }
        fetched.onSuccess {
            store = it
            storeLoading = false
        }
        fetched.onFailure {
            storeLoading = false
            status = "Could not load Firefox Add-ons: ${it.message}"
        }
    }

    SettingsCard(title = "Installed extensions") {
        if (!installedLoaded) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.ink60)
                Spacer(Modifier.width(10.dp))
                Text("Checking installed add-ons…", style = ZenType.body, color = colors.ink60, fontSize = 14.sp)
            }
        } else if (installed.isEmpty()) {
            Text(
                text = "No extensions installed yet. Install one from Firefox Add-ons below.",
                style = ZenType.body,
                color = colors.ink60,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        } else {
            installed.forEach { extension ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = extension.name,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (extension.version.isNotBlank()) "v${extension.version}" else "Firefox add-on",
                            fontSize = 13.sp,
                            color = colors.ink45,
                        )
                        if (extension.permissions.isNotEmpty()) {
                            Text(
                                text = "Permissions: ${summarizeExtensionPermissions(extension.permissions)}",
                                fontSize = 12.sp,
                                color = colors.ink45,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                lineHeight = 16.sp,
                            )
                        }
                    }
                    Switch(
                        checked = extension.enabled,
                        enabled = !busy,
                        onCheckedChange = { checked ->
                            busy = true
                            GeckoExtensions.setEnabled(context, extension.id, checked) { _, error ->
                                scope.launch {
                                    busy = false
                                    status = error?.let { "Could not update: $it" }
                                        ?: if (checked) "${extension.name} enabled" else "${extension.name} disabled"
                                    refreshInstalled()
                                }
                            }
                        },
                    )
                    TextButton(
                        onClick = {
                            busy = true
                            GeckoExtensions.uninstall(context, extension.id) { _, error ->
                                scope.launch {
                                    busy = false
                                    status = error?.let { "Could not remove: $it" }
                                        ?: "Removed ${extension.name}"
                                    refreshInstalled()
                                }
                            }
                        },
                        enabled = !busy,
                    ) {
                        Text("Remove", color = colors.ink60, fontSize = 13.sp)
                    }
                }
            }
        }
        if (!status.isNullOrBlank()) {
            Text(
                text = status.orEmpty(),
                style = ZenType.body,
                color = colors.ink60,
                fontSize = 13.sp,
            )
        }
    }

    SettingsCard(title = "Firefox Add-ons") {
        Text(
            text = "Popular Android-compatible extensions from addons.mozilla.org. " +
                "Installing grants the permissions listed on the add-on's store page.",
            style = ZenType.body,
            color = colors.ink45,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        if (storeLoading) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.ink60)
                Spacer(Modifier.width(10.dp))
                Text("Loading Firefox Add-ons…", style = ZenType.body, color = colors.ink60, fontSize = 14.sp)
            }
        } else if (store.isEmpty()) {
            Text(
                text = "The store list could not be loaded. Check your connection or install by slug below.",
                style = ZenType.body,
                color = colors.ink60,
                fontSize = 14.sp,
            )
        } else {
            store.forEach { addon ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = addon.name,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (addon.summary.isNotBlank()) {
                            Text(
                                text = addon.summary,
                                fontSize = 13.sp,
                                color = colors.ink60,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                lineHeight = 17.sp,
                            )
                        }
                        Text(
                            text = "★ ${"%.1f".format(addon.rating)} · ${compactUsers(addon.users)} users",
                            fontSize = 12.sp,
                            color = colors.ink45,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { install(addon.installUrl, addon.name) },
                        enabled = !busy,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = colors.paper,
                        ),
                    ) {
                        Text("Install", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
            }
        }
    }

    SettingsCard(title = "Install from URL or slug") {
        Text(
            text = "Paste an add-on slug (e.g. ublock-origin) or a direct .xpi URL. " +
                "An addons.mozilla.org add-on page link is converted automatically.",
            style = ZenType.body,
            color = colors.ink45,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        OutlinedTextField(
            value = manualUrl,
            onValueChange = { manualUrl = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Add-on slug or .xpi URL") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = {
                    val url = GeckoExtensions.installUrlFor(manualUrl)
                    if (url == null) {
                        status = "Enter an add-on slug or .xpi URL"
                    } else {
                        install(url, manualUrl.trim())
                        manualUrl = ""
                    }
                },
                enabled = !busy && manualUrl.isNotBlank(),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.paper,
                ),
            ) {
                Text("Install", fontWeight = FontWeight.SemiBold)
            }
            TextButton(onClick = onOpenAddonsSite) {
                Text("Browse addons.mozilla.org", color = colors.ink60, fontSize = 13.sp)
            }
        }
    }
}

private fun compactUsers(users: Int): String = when {
    users >= 1_000_000 -> "%.1fM".format(users / 1_000_000.0)
    users >= 1_000 -> "%.0fk".format(users / 1_000.0)
    else -> users.toString()
}

@Composable
private fun AppearanceContent(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
) {
    val colors = zen
    SettingsCard {
        ThemeMode.entries.forEach { mode ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onThemeModeChange(mode) }
                    .padding(vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = mode.label,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                if (mode == themeMode) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = "Selected",
                        tint = colors.ink,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
    SettingsCard {
        Text(
            text = "System follows your phone's dark mode. AMOLED black paints every " +
                "ground pure #000000 with near-black cards, saving power on OLED " +
                "screens and keeping the Nebelwald fog as a faint glow.",
            style = ZenType.body,
            color = colors.ink60,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
    }
}

@Composable
private fun SettingsSubPage(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = zen
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Back",
                    tint = colors.ink,
                )
            }
            Text(
                text = title,
                fontSize = 26.sp,
                fontWeight = FontWeight.Normal,
                color = colors.ink,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    val colors = zen
    Text(
        text = text,
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
        color = colors.ink60,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp),
    )
}

@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    val colors = zen
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = colors.cell,
    ) {
        Column(content = content)
    }
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
) {
    val colors = zen
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.ink60,
            modifier = Modifier.size(23.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 19.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 15.sp,
                    color = colors.ink60,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = TaraIcons.ChevronRight,
            contentDescription = null,
            tint = colors.ink45,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SettingsCard(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = zen
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = colors.cell,
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (title != null) {
                Text(
                    text = title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
            }
            content()
        }
    }
}

@Composable
private fun ZenSyncContent(
    status: SyncStatus?,
    busy: Boolean,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSyncNow: () -> Unit,
) {
    val colors = zen
    val current = status
    if (current?.isLoggedIn == true) {
        val email = current.accountEmail?.takeIf { it.isNotBlank() } ?: "Signed in"
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(colors.lift),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = email.firstOrNull()?.uppercaseChar()?.toString() ?: "M",
                        style = ZenType.tabTitle,
                        color = colors.ink,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = email,
                        style = ZenType.tabTitle,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Connected to Firefox Sync",
                        fontSize = 14.sp,
                        color = colors.ink60,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(colors.separator),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Last synced", fontSize = 13.sp, color = colors.ink60)
                    Text(
                        text = formatSyncTimestamp(current.lastSyncedAt),
                        style = ZenType.tabTitle,
                        color = colors.ink,
                    )
                }
                Button(
                    onClick = onSyncNow,
                    enabled = !busy,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.paper,
                    ),
                ) {
                    Text("Sync now", fontWeight = FontWeight.SemiBold)
                }
            }
            if (!current.errorMessage.isNullOrBlank()) {
                Text(
                    text = "Last sync failed: ${current.errorMessage}",
                    fontSize = 13.sp,
                    color = if (colors.isDark) Color(0xFFFFB4AB) else Color(0xFFBA1A1A),
                )
            }
            TextButton(
                onClick = onSignOut,
                enabled = !busy,
                modifier = Modifier.align(Alignment.Start),
            ) {
                Text("Sign out", color = colors.ink60)
            }
        }
    } else {
        SettingsCard {
            Text(
                text = "Sync with Zen over Firefox Sync.",
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
            )
            Text(
                text = "Sign in with your Mozilla account to bring your Spaces, " +
                    "Essentials and pinned tabs to your phone and to publish the tabs " +
                    "you open here. Everything is end-to-end encrypted — no server in " +
                    "between.",
                style = ZenType.body,
                color = colors.ink60,
                lineHeight = 21.sp,
            )
            Button(
                onClick = onSignIn,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.paper,
                ),
            ) {
                Text("Sign in with Firefox", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            }
        }
    }
    SettingsCard(title = "How sync works") {
        Text(
            text = "• Pull: Zen Spaces, Essentials, pinned and normal tabs from the " +
                "encrypted Firefox Sync \"spaces\" collection.\n" +
                "• Push: tabs saved with Save → a Space go to the matching Zen Space. " +
                "Normal tabs fall back to pinned when the desktop does not support them.\n" +
                "• Open tabs on this device are published to the standard Firefox " +
                "\"tabs\" collection so they appear on your other devices.",
            style = ZenType.body,
            color = colors.ink60,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
    }
}

@Composable
private fun AdBlockingContent(
    adblockCount: UInt,
    busy: Boolean,
    onAddFilters: (String) -> Unit,
    onClearFilters: () -> Unit,
) {
    val colors = zen
    var filterText by remember { mutableStateOf("") }
    SettingsCard {
        Text(
            text = "$adblockCount filter list(s) active",
            style = ZenType.body,
            color = colors.ink60,
        )
        OutlinedTextField(
            value = filterText,
            onValueChange = { filterText = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Paste an Adblock / uBlock filter list") },
            minLines = 4,
            maxLines = 8,
            shape = RoundedCornerShape(14.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = {
                    onAddFilters(filterText)
                    filterText = ""
                },
                enabled = !busy && filterText.isNotBlank(),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.paper,
                ),
            ) { Text("Add list", fontWeight = FontWeight.SemiBold) }
            TextButton(
                onClick = onClearFilters,
                enabled = !busy && adblockCount > 0u,
            ) {
                Text("Clear all", color = colors.ink60)
            }
        }
        Text(
            text = "Every request made by the in-app browser is checked against these " +
                "lists in the Rust core before WebView loads it.",
            style = ZenType.body,
            color = colors.ink45,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun AboutContent() {
    val colors = zen
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ZenMark(size = 52.dp)
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    text = "rustara",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                Text(text = "Version 1.0.0 · GeckoView engine", fontSize = 14.sp, color = colors.ink60)
            }
        }
        Text(
            text = "A calm, private browser for Android, with your Zen Browser Spaces, " +
                "Essentials and pinned tabs built in.",
            style = ZenType.body,
            color = colors.ink60,
            lineHeight = 21.sp,
        )
        Text(
            text = "A calm, private browser: tara-core (Rust) + Mozilla GeckoView + a thin " +
                "Jetpack Compose shell. Firefox extensions supported. " +
                "Not affiliated with Zen Browser.",
            style = ZenType.body,
            color = colors.ink45,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
    }
}

@Composable
fun ArchiveSheet(
    localTabs: List<TabItem>,
    onOpenUrl: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = zen
    ModalSheet(onDismiss = onDismiss) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Archive",
                fontSize = 30.sp,
                fontWeight = FontWeight.Normal,
                color = colors.ink,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Close archive",
                    tint = colors.ink60,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "THIS DEVICE",
                style = ZenType.deviceHeader,
                color = colors.ink45,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 2.dp),
            )
            if (localTabs.isEmpty()) {
                Text(
                    text = "Tabs you open on this device show up here and are " +
                        "published to Firefox Sync's open tabs on the next sync.",
                    style = ZenType.body,
                    color = colors.ink60,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            } else {
                localTabs.forEach { tab ->
                    Surface(
                        onClick = { onOpenUrl(tab.url) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = colors.cell,
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SiteIcon(url = tab.url, faviconUrl = tab.faviconUrl, size = 24.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tab.title.ifBlank { displayHost(tab.url).ifBlank { tab.url } },
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = displayHost(tab.url).ifBlank { tab.url },
                                    fontSize = 14.sp,
                                    color = colors.ink60,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { onCloseTab(tab.id) },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Close tab",
                                    tint = colors.ink45,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatSyncTimestamp(seconds: Long?): String {
    if (seconds == null || seconds <= 0L) return "Never"
    val format = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
    return format.format(Date(seconds * 1000L))
}
