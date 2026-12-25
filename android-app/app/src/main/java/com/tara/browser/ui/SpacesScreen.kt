package com.tara.browser.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.outlined.Add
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tara.browser.R
import kotlinx.coroutines.launch
import uniffi.tara_core.BookmarkItem
import uniffi.tara_core.TabItem
import uniffi.tara_core.ZenSpace

/**
 * The Zen Spaces view, following the official Tara layout: fixed Essentials
 * grid at the top, then a horizontal pager holding the two bookmark pages
 * (Custom bookmarks and Zen bookmarks) and one page per Space, with a fixed
 * Space header and scrolling tab list, and the icon-only switcher at the
 * bottom. The small tab on the left edge opens the on-device tabs overview.
 */
@Composable
fun SpacesScreen(
    spaces: List<ZenSpace>,
    tabs: List<TabItem>,
    bookmarks: List<BookmarkItem>,
    busy: Boolean,
    signedIn: Boolean,
    selectedSpaceId: String?,
    onSelectSpace: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onCloseRegular: (String) -> Unit,
    onRemoveBookmark: (String) -> Unit,
    onNewTabInSpace: (ZenSpace) -> Unit,
    onOpenOverview: () -> Unit,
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
    val localBookmarks = remember(bookmarks) { bookmarks.filter { it.isLocal } }
    val zenBookmarks = remember(bookmarks) { bookmarks.filter { !it.isLocal } }

    // Pages: 0 = local bookmarks, 1 = Zen bookmarks, 2.. = spaces (or the
    // spaceless home when there are no spaces yet).
    val spacePageCount = orderedSpaces.size.coerceAtLeast(1)
    val pageCount = 2 + spacePageCount
    val selectedSpaceIndex = orderedSpaces.indexOfFirst { it.id == selectedSpaceId }
    val initialPage = if (selectedSpaceIndex >= 0) 2 + selectedSpaceIndex else 2
    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(0, pageCount - 1),
        pageCount = { pageCount },
    )
    val scope = rememberCoroutineScope()

    val currentPage = pagerState.currentPage
    val currentSpace = if (currentPage >= 2) orderedSpaces.getOrNull(currentPage - 2) else null

    Box(modifier = Modifier.fillMaxSize()) {
    // Backdrop follows the settled space's theme colours; bookmark pages keep
    // the neutral Nebelwald fog.
    SpaceBackdrop(space = currentSpace)

    LaunchedEffect(pagerState.settledPage, orderedSpaces) {
        val settled = pagerState.settledPage
        if (settled >= 2) {
            orderedSpaces.getOrNull(settled - 2)?.let { onSelectSpace(it.id) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        // Essentials are shared across Spaces, so the grid stays pinned at the
        // top while the pages below swipe — the official Spaces pager behavior.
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
            when (page) {
                0 -> BookmarkPage(
                    title = "Bookmarks",
                    glyph = {
                        Icon(
                            imageVector = TaraIcons.Bookmark,
                            contentDescription = null,
                            tint = zen.ink,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    items = localBookmarks,
                    showFolders = false,
                    emptyText = "No local bookmarks yet. Tap the bookmark icon in the browser's address bar to save a page here.",
                    onOpenUrl = onOpenUrl,
                    onRemove = onRemoveBookmark,
                )
                1 -> BookmarkPage(
                    title = "Zen Bookmarks",
                    glyph = {
                        Image(
                            painter = painterResource(R.drawable.ic_zen_ring),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(zen.ink),
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    items = zenBookmarks,
                    showFolders = true,
                    emptyText = if (signedIn) {
                        "No Zen bookmarks yet — sync from Settings → Zen Sync to pull your Firefox bookmarks."
                    } else {
                        "Sign in with Firefox and sync to see your Zen bookmarks here."
                    },
                    onOpenUrl = onOpenUrl,
                    onRemove = null,
                )
                else -> {
                    val space = orderedSpaces.getOrNull(page - 2)
                    if (space != null) {
                        SpacePage(
                            space = space,
                            tabs = tabs,
                            regular = regular,
                            onOpenUrl = onOpenUrl,
                            onCloseRegular = onCloseRegular,
                            onNewTab = { onNewTabInSpace(space) },
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 24.dp, vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            EmptySpacesCard(
                                busy = busy,
                                signedIn = signedIn,
                                onSignIn = onSignIn,
                                onSyncNow = onSyncNow,
                            )
                        }
                    }
                }
            }
        }
        SpaceSwitcherRow(
            spaces = orderedSpaces,
            selectedPage = currentPage,
            onSelectPage = { page ->
                scope.launch { pagerState.animateScrollToPage(page) }
            },
            modifier = Modifier
                .navigationBarsPadding()
                .padding(top = 2.dp, bottom = 10.dp),
        )
    }

    // The small tab on the left edge opens the on-device tabs (open pages deck).
    Box(
        modifier = Modifier
            .align(Alignment.CenterStart)
            .padding(start = 4.dp)
            .width(6.dp)
            .height(116.dp)
            .clip(CircleShape)
            .background(zen.ink.copy(alpha = 0.85f))
            .clickable(onClick = onOpenOverview)
            .semantics { contentDescription = "Open tabs on this device" },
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

// ---------------------------------------------------------------- bookmarks

private sealed interface BookmarkRow {
    data class Header(val text: String) : BookmarkRow
    data class Entry(val item: BookmarkItem) : BookmarkRow
}

@Composable
private fun BookmarkPage(
    title: String,
    glyph: @Composable () -> Unit,
    items: List<BookmarkItem>,
    showFolders: Boolean,
    emptyText: String,
    onOpenUrl: (String) -> Unit,
    onRemove: ((String) -> Unit)?,
) {
    val colors = zen
    val rows = remember(items, showFolders) {
        buildList {
            if (showFolders) {
                var lastFolder: String? = null
                for (item in items) {
                    if (item.folder != lastFolder) {
                        if (item.folder.isNotBlank()) add(BookmarkRow.Header(item.folder))
                        lastFolder = item.folder
                    }
                    add(BookmarkRow.Entry(item))
                }
            } else {
                items.forEach { add(BookmarkRow.Entry(it)) }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 2.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.CenterStart) {
                glyph()
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = title,
                style = ZenType.spaceTitle,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (rows.isEmpty()) {
            Text(
                text = emptyText,
                style = ZenType.body,
                color = colors.ink60,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
            ) {
                items(rows) { row ->
                    when (row) {
                        is BookmarkRow.Header -> Text(
                            text = row.text.uppercase(),
                            style = ZenType.deviceHeader,
                            color = colors.ink45,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
                        )
                        is BookmarkRow.Entry -> BookmarkRowItem(
                            item = row.item,
                            onOpen = { onOpenUrl(row.item.url) },
                            onRemove = onRemove?.let { remove -> { remove(row.item.id) } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BookmarkRowItem(
    item: BookmarkItem,
    onOpen: () -> Unit,
    onRemove: (() -> Unit)?,
) {
    val colors = zen
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SiteIcon(url = item.url, faviconUrl = null, size = 22.dp, loadFromWeb = true)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title.ifBlank { item.url },
                style = ZenType.tabTitle,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = displayHost(item.url).ifBlank { item.url },
                fontSize = 13.sp,
                color = colors.ink45,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onRemove != null) {
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Remove bookmark",
                    tint = colors.ink45,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

// ------------------------------------------------------------------- spaces

@Composable
private fun SpacePage(
    space: ZenSpace,
    tabs: List<TabItem>,
    regular: List<TabItem>,
    onOpenUrl: (String) -> Unit,
    onCloseRegular: (String) -> Unit,
    onNewTab: () -> Unit,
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
            // Opens a fresh tab on the phone whose page is saved straight into
            // this Zen Space (synced through the `spaces` collection).
            item(key = "new-tab-${space.id}") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onNewTab)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.lift),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = null,
                            tint = colors.ink60,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "New tab in ${space.name.ifBlank { "Space" }}",
                        style = ZenType.tabTitle,
                        color = colors.ink60,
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
    selectedPage: Int,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = zen
    val itemCount = spaces.size + 2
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
        // Two bookmark pages lead, separated from the Zen Spaces by a rule:
        // the outline bookmark for this device's bookmarks and Zen's ring for
        // the synced Zen bookmarks.
        item(key = "local-bookmarks") {
            SwitcherSlot(
                isSelected = selectedPage == 0,
                label = "Bookmarks",
                itemWidth = itemWidth,
                iconSize = iconSize,
                onClick = { onSelectPage(0) },
            ) {
                Icon(
                    imageVector = TaraIcons.Bookmark,
                    contentDescription = null,
                    tint = colors.ink,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
        item(key = "zen-bookmarks") {
            SwitcherSlot(
                isSelected = selectedPage == 1,
                label = "Zen Bookmarks",
                itemWidth = itemWidth,
                iconSize = iconSize,
                onClick = { onSelectPage(1) },
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_zen_ring),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(colors.ink),
                    modifier = Modifier.size(iconSize),
                )
            }
        }
        item(key = "bookmarks-divider") {
            Box(
                modifier = Modifier
                    .width(1.5.dp)
                    .height(iconSize * 0.9f)
                    .background(colors.ink.copy(alpha = 0.18f), CircleShape),
            )
        }
        itemsIndexed(spaces, key = { _, space -> space.id }) { index, space ->
            SwitcherSlot(
                isSelected = selectedPage == index + 2,
                label = space.name.ifBlank { "Space" },
                itemWidth = itemWidth,
                iconSize = iconSize,
                onClick = { onSelectPage(index + 2) },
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
