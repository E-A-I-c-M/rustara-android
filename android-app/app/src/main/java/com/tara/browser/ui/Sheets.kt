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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

private enum class SettingsPage { Root, ZenSync, Appearance, AdBlocking, About }

@Composable
fun SettingsSheet(
    status: SyncStatus?,
    adblockCount: UInt,
    busy: Boolean,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDismiss: () -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSyncNow: () -> Unit,
    onAddFilters: (String) -> Unit,
    onClearFilters: () -> Unit,
) {
    var page by remember { mutableStateOf(SettingsPage.Root) }
    ModalSheet(onDismiss = onDismiss) {
        when (page) {
            SettingsPage.Root -> SettingsRoot(
                status = status,
                adblockCount = adblockCount,
                themeMode = themeMode,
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
                    subtitle = "Version 0.1.0",
                    onClick = { onOpen(SettingsPage.About) },
                )
            }
        }
    }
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
                    text = "Rustara Browser",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                Text(text = "Version 0.1.0", fontSize = 14.sp, color = colors.ink60)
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
            text = "The Rust edition: tara-core (Rust) + a thin Jetpack Compose shell. " +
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
