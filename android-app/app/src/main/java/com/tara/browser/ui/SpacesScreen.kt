package com.tara.browser.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import uniffi.tara_core.TabItem
import uniffi.tara_core.ZenSpace

/**
 * The Zen Spaces view, following the official Tara layout: fixed Essentials
 * grid at the top, fixed Space header with a scrolling tab list, horizontal
 * paging between Spaces, and the icon-only Space switcher at the bottom.
 */
@Composable
fun SpacesScreen(
    spaces: List<ZenSpace>,
    tabs: List<TabItem>,
    busy: Boolean,
    selectedSpaceId: String?,
    onSelectSpace: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onCloseRegular: (String) -> Unit,
    onOpenOverview: () -> Unit,
    onNewPage: () -> Unit,
    onSignIn: () -> Unit,
    onSyncNow: () -> Unit,
) {
    val orderedSpaces = remember(spaces) {
        spaces.sortedWith(compareBy({ it.position }, { it.name.lowercase() }))
    }
    val essentials = remember(tabs) { tabs.filter { it.isEssential } }
    val regular = remember(tabs) {
        tabs.filter { it.spaceId.isEmpty() && !it.isEssential && !it.isPinned }
            .sortedBy { it.position }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (orderedSpaces.isEmpty()) {
            NebelwaldBackground()
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptySpacesCard(
                        busy = busy,
                        signedIn = false,
                        onSignIn = onSignIn,
                        onSyncNow = onSyncNow,
                    )
                }
                SpaceSwitcherRow(
                    spaces = emptyList(),
                    selectedIndex = -1,
                    onSelect = {},
                    onOverview = onOpenOverview,
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(bottom = 10.dp),
                )
            }
            return@Box
        }

        val initialPage = orderedSpaces.indexOfFirst { it.id == selectedSpaceId }.coerceAtLeast(0)
        val pagerState = rememberPagerState(
            initialPage = initialPage.coerceIn(0, orderedSpaces.lastIndex),
            pageCount = { orderedSpaces.size },
        )
        val scope = rememberCoroutineScope()

        // Backdrop follows the settled space's theme colours.
        SpaceBackdrop(space = orderedSpaces.getOrNull(pagerState.currentPage) ?: orderedSpaces.first())

        LaunchedEffect(pagerState.settledPage, orderedSpaces) {
            orderedSpaces.getOrNull(pagerState.settledPage)?.let { onSelectSpace(it.id) }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            // Essentials are shared across Spaces, so the grid stays pinned at
            // the top while the tabs below swipe between Spaces — the same
            // behavior as the official Spaces pager when grids match.
            if (essentials.isNotEmpty()) {
                EssentialsGrid(
                    tabs = essentials,
                    onOpenUrl = onOpenUrl,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 6.dp),
                )
            }
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                beyondViewportPageCount = 1,
            ) { page ->
                val space = orderedSpaces.getOrNull(page) ?: return@HorizontalPager
                SpacePage(
                    space = space,
                    tabs = tabs,
                    regular = regular,
                    onOpenUrl = onOpenUrl,
                    onCloseRegular = onCloseRegular,
                )
            }
            SpaceSwitcherRow(
                spaces = orderedSpaces,
                selectedIndex = pagerState.currentPage,
                onSelect = { index ->
                    scope.launch { pagerState.animateScrollToPage(index) }
                },
                onOverview = onOpenOverview,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(top = 2.dp, bottom = 10.dp),
            )
        }

        // The collapsed browser card on the left edge (opens a new page composer).
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 4.dp)
                .width(6.dp)
                .height(116.dp)
                .clip(CircleShape)
                .background(zen.chrome.copy(alpha = 0.9f))
                .clickable(onClick = onNewPage),
        )
    }
}

@Composable
private fun SpaceBackdrop(space: ZenSpace?) {
    Box(modifier = Modifier.fillMaxSize()) {
        NebelwaldBackground()
        val themeColors = remember(space?.id, space?.themeColors) {
        space?.themeColors?.mapNotNull(::parseThemeColor)?.take(4).orEmpty()
    }
        if (themeColors.isNotEmpty()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val stops = buildList {
                    add(0.0f to themeColors[0].copy(alpha = 0.38f))
                    if (themeColors.size > 1) add(0.35f to themeColors[1].copy(alpha = 0.20f))
                    if (themeColors.size > 2) add(0.65f to themeColors[2].copy(alpha = 0.10f))
                    add(1.0f to Color.Transparent)
                }
                val radius = maxOf(w, h) * 0.95f
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = stops.toTypedArray(),
                        center = Offset(w * 0.5f, h * 0.05f),
                        radius = radius,
                    ),
                )
            }
        }
    }
}

@Composable
private fun SpacePage(
    space: ZenSpace,
    tabs: List<TabItem>,
    regular: List<TabItem>,
    onOpenUrl: (String) -> Unit,
    onCloseRegular: (String) -> Unit,
) {
    val colors = zen
    val pinned = remember(space.id, tabs) {
        tabs.filter { it.spaceId == space.id && !it.isEssential && it.isPinned }
            .sortedBy { it.position }
    }
    val normal = remember(space.id, tabs) {
        tabs.filter { it.spaceId == space.id && !it.isEssential && !it.isPinned }
            .sortedBy { it.position }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Fixed Space title, matching the tab rows' 28dp icon slot + 12dp gap.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 2.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (space.icon.isNotBlank() && ZenSyncedIcon(icon = space.icon, size = 24.dp, tint = colors.ink)) {
                Spacer(Modifier.width(12.dp))
            } else if (space.icon.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.lift),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = space.icon.trim().take(2),
                        fontSize = 15.sp,
                        color = colors.ink,
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Text(
                text = space.name.ifBlank { "Unnamed space" },
                style = ZenType.spaceTitle,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
        ) {
            items(pinned, key = { it.id }) { tab ->
                TabRowItem(
                    tab = tab,
                    onOpen = { onOpenUrl(tab.url) },
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
            if (pinned.isNotEmpty() && normal.isNotEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 20.dp, vertical = 6.dp)
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(colors.separator),
                    )
                }
            }
            items(normal, key = { it.id }) { tab ->
                TabRowItem(
                    tab = tab,
                    onOpen = { onOpenUrl(tab.url) },
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
            if (regular.isNotEmpty()) {
                item {
                    Text(
                        text = "THIS DEVICE",
                        style = ZenType.deviceHeader,
                        color = colors.ink45,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp),
                    )
                }
                items(regular, key = { it.id }) { tab ->
                    TabRowItem(
                        tab = tab,
                        onOpen = { onOpenUrl(tab.url) },
                        onClose = { onCloseRegular(tab.id) },
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun TabRowItem(
    tab: TabItem,
    onOpen: () -> Unit,
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = zen
    val title = tab.title.ifBlank {
        displayHost(tab.url).ifBlank { tab.url }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SiteIcon(url = tab.url, faviconUrl = tab.faviconUrl, size = 22.dp)
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            style = ZenType.tabTitle,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onClose != null) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Close tab",
                    tint = colors.ink45,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

/** Automatic Essentials column rule from the official app. */
private fun essentialsColumns(count: Int): Int = when {
    count <= 0 -> 1
    count <= 4 -> count
    count <= 6 -> 3
    else -> 4
}

@Composable
private fun EssentialsGrid(
    tabs: List<TabItem>,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val columns = essentialsColumns(tabs.size)
    Column(
        modifier = modifier.padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        var tileIndex = 0
        // Every row is a plain weighted Row: a full row splits the width into
        // `columns` equal tiles, and a short final row (e.g. 3 of 4) stretches
        // its tiles to fill the whole width instead of leaving a gap on the
        // right — the official Essentials grid behavior.
        tabs.chunked(columns).forEach { rowTabs ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rowTabs.forEach { tab ->
                    EssentialTile(
                        url = tab.url,
                        title = tab.title,
                        faviconUrl = tab.faviconUrl,
                        onClick = { onOpenUrl(tab.url) },
                        modifier = Modifier.weight(1f),
                        index = tileIndex++,
                    )
                }
            }
        }
    }
}

@Composable
private fun SpaceSwitcherRow(
    spaces: List<ZenSpace>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onOverview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = zen
    val itemCount = spaces.size.coerceAtLeast(1) + 1
    val itemWidth: Dp = when {
        itemCount <= 5 -> 36.dp
        itemCount <= 8 -> 32.dp
        else -> 30.dp
    }
    val spacing: Dp = when {
        itemCount <= 5 -> 16.dp
        itemCount <= 8 -> 10.dp
        else -> 8.dp
    }
    val iconSize: Dp = when {
        itemCount <= 5 -> 22.dp
        itemCount <= 8 -> 20.dp
        else -> 18.dp
    }
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterHorizontally),
        contentPadding = PaddingValues(horizontal = 20.dp),
    ) {
        // Leading glyph: the pages overview, separated by a thin rule.
        item(key = "overview-glyph") {
            SwitcherSlot(
                isSelected = false,
                label = "Open pages overview",
                itemWidth = itemWidth,
                iconSize = iconSize,
                onClick = onOverview,
            ) {
                Icon(
                    imageVector = TaraIcons.Pages,
                    contentDescription = null,
                    tint = colors.ink,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
        item(key = "overview-divider") {
            Box(
                modifier = Modifier
                    .width(1.5.dp)
                    .height(iconSize * 0.9f)
                    .background(colors.ink.copy(alpha = 0.18f), CircleShape),
            )
        }
        itemsIndexed(spaces, key = { _, space -> space.id }) { index, space ->
            SwitcherSlot(
                isSelected = index == selectedIndex,
                label = space.name.ifBlank { "Space" },
                itemWidth = itemWidth,
                iconSize = iconSize,
                onClick = { onSelect(index) },
            ) {
                if (space.icon.isNotBlank() && ZenSyncedIcon(icon = space.icon, size = iconSize, tint = colors.ink)) {
                    // Drawn by ZenSyncedIcon.
                } else {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(colors.ink, CircleShape),
                    )
                }
            }
        }
    }
}

@Composable
private fun SwitcherSlot(
    isSelected: Boolean,
    label: String,
    itemWidth: Dp,
    iconSize: Dp,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val opacity by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0.35f,
        label = "switcherOpacity",
    )
    Box(
        modifier = Modifier
            .size(width = itemWidth, height = 38.dp)
            .alpha(opacity)
            .clickable(onClick = onClick)
            .semantics {
                selected = isSelected
                contentDescription = label
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun EmptySpacesCard(
    busy: Boolean,
    signedIn: Boolean,
    onSignIn: () -> Unit,
    onSyncNow: () -> Unit,
) {
    val colors = zen
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = colors.cell,
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ZenMark(size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "Your Spaces, from Zen.",
                    style = ZenType.spaceTitle,
                    color = colors.ink,
                )
            }
            Text(
                text = "Sign in with your Mozilla account and sync to bring your Spaces, " +
                    "Essentials and pinned tabs to your phone — end-to-end encrypted with " +
                    "Firefox Sync. No server in between.",
                style = ZenType.body,
                color = colors.ink60,
                lineHeight = 21.sp,
            )
            Button(
                onClick = if (signedIn) onSyncNow else onSignIn,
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
                Text(
                    text = if (signedIn) "Sync now" else "Sign in with Firefox",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                )
            }
        }
    }
}

fun parseThemeColor(hex: String?): Color? {
    if (hex.isNullOrBlank()) return null
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()
}
