package com.tara.browser.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import uniffi.tara_core.TabItem

/**
 * The pages overview — the first screen of the official Tara Browser: the
 * Nebelwald fog, one glass card per open page in a carousel, the gear in the
 * top corner and the floating dock (archive · + · spaces) at the bottom.
 */
@Composable
fun OverviewScreen(
    localTabs: List<TabItem>,
    spaceCount: Int,
    signedIn: Boolean,
    onOpenUrl: (String) -> Unit,
    onCloseLocalTab: (String) -> Unit,
    onNewPage: () -> Unit,
    onOpenSpaces: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenArchive: () -> Unit,
) {
    val colors = zen
    Box(modifier = Modifier.fillMaxSize()) {
        NebelwaldBackground()

        // Settings gear in the top corner, resting on the fog.
        RoundIconButton(
            icon = Icons.Outlined.Settings,
            contentDescription = "Settings",
            onClick = onOpenSettings,
            size = 48.dp,
            iconSize = 24.dp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 8.dp, end = 16.dp),
        )

        // The deck of open pages.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(top = 66.dp)
                .padding(bottom = 100.dp),
        ) {
            if (localTabs.isEmpty()) {
                EmptyDeckCard(
                    spaceCount = spaceCount,
                    signedIn = signedIn,
                    onNewPage = onNewPage,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp),
                )
            } else {
                val pagerState = rememberPagerState(pageCount = { localTabs.size })
                // Carousel: the centre card keeps most of the width and the
                // neighbouring tabs peek in from both sides (2–3 tabs visible
                // at once, like the official Tara tab deck). Side cards sit
                // slightly smaller and dimmer for depth.
                val sidePad = if (localTabs.size > 1) 52.dp else 16.dp
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = sidePad),
                    pageSpacing = 0.dp,
                ) { page ->
                    val tab = localTabs[page]
                    val distance = abs(
                        (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                    ).coerceIn(0f, 1f)
                    PageCard(
                        tab = tab,
                        onOpen = { onOpenUrl(tab.url) },
                        onClose = { onCloseLocalTab(tab.id) },
                        modifier = Modifier.graphicsLayer {
                            val scale = 1f - 0.10f * distance
                            scaleX = scale
                            scaleY = scale
                            alpha = 1f - 0.50f * distance
                        },
                    )
                }
            }
        }

        // Bottom dock: archive (left), new page (centre capsule), spaces (right).
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            DockCircleButton(
                icon = TaraIcons.Archive,
                label = "Archive and open tabs",
                onClick = onOpenArchive,
                modifier = Modifier.align(Alignment.CenterStart),
            )
            Surface(
                onClick = onNewPage,
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(132.dp)
                    .height(52.dp),
                shape = CircleShape,
                color = colors.lift,
                contentColor = colors.ink,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = "New page",
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            DockCircleButton(
                icon = TaraIcons.Laptop,
                label = "Zen Spaces",
                onClick = onOpenSpaces,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

@Composable
private fun PageCard(
    tab: TabItem,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = zen
    val title = tab.title.ifBlank { displayHost(tab.url).ifBlank { tab.url } }
    Column(modifier = modifier.fillMaxSize().padding(horizontal = 10.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 2.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SiteIcon(url = tab.url, faviconUrl = tab.faviconUrl, size = 22.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                text = title,
                style = ZenType.tabTitle,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Close tab",
                    tint = colors.ink45,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Surface(
            onClick = onOpen,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(28.dp),
            color = colors.sheet,
            border = BorderStroke(1.dp, colors.separator),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SiteIcon(url = tab.url, faviconUrl = tab.faviconUrl, size = 64.dp)
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = title,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = displayHost(tab.url).ifBlank { tab.url },
                        fontSize = 14.sp,
                        color = colors.ink45,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "Tap to open",
                    fontSize = 12.sp,
                    color = colors.ink28,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 18.dp),
                )
            }
        }
    }
}

@Composable
private fun EmptyDeckCard(
    spaceCount: Int,
    signedIn: Boolean,
    onNewPage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = zen
    Surface(
        onClick = onNewPage,
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = colors.sheet,
        border = BorderStroke(1.dp, colors.separator),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ZenMark(size = 60.dp)
            Spacer(Modifier.height(20.dp))
            Text(
                text = "Nothing open yet",
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Tap + below to search the web or enter an address.",
                style = ZenType.body,
                color = colors.ink60,
                textAlign = TextAlign.Center,
            )
            if (spaceCount == 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (signedIn) {
                        "Pull your Zen Spaces from Settings → Zen Sync."
                    } else {
                        "Sign in with Firefox in Settings → Zen Sync to bring your Zen Spaces and pinned tabs here."
                    },
                    style = ZenType.body,
                    color = colors.ink45,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
internal fun DockCircleButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    iconSize: Dp = 22.dp,
    enabled: Boolean = true,
) {
    val colors = zen
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(size),
        shape = CircleShape,
        color = colors.lift,
        contentColor = if (enabled) colors.ink else colors.ink28,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}
