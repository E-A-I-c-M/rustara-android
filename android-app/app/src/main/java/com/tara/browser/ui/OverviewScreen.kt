package com.tara.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.tara_core.TabItem
import kotlin.math.abs

/**
 * The pages overview — the first screen of the official Tara Browser: the
 * Nebelwald fog, an overlapping deck of open-page cards with live previews,
 * the gear in the top corner and the floating dock (archive · + · spaces).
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
                TabDeck(
                    tabs = localTabs,
                    onOpenUrl = onOpenUrl,
                    onCloseTab = onCloseLocalTab,
                )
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
                color = zen.lift,
                contentColor = zen.ink,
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

/**
 * Overlapping tab deck: a shorter, wider centre card with the neighbouring
 * tabs tucked beneath its left and right edges. Swipe left/right to change
 * tabs, swipe the centre card up to close it, tap a side card to bring it to
 * the centre, tap the centre card (or its header) to open the page.
 */
@Composable
private fun TabDeck(
    tabs: List<TabItem>,
    onOpenUrl: (String) -> Unit,
    onCloseTab: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var index by remember { mutableStateOf(0) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var dragAxis by remember { mutableStateOf(0) } // 0 none, 1 horizontal, 2 vertical

    LaunchedEffect(tabs.size) {
        if (index > tabs.lastIndex) index = tabs.lastIndex.coerceAtLeast(0)
        dragX = 0f
        dragY = 0f
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val cardWidth = maxWidth * 0.78f
        val overlap = cardWidth * 0.07f
        val step = cardWidth - overlap
        val centerLeft = (maxWidth - cardWidth) / 2f
        // Portrait rounded-rectangle cards (about 3:4), not squares.
        val cardHeight = (cardWidth * 1.32f).coerceAtMost(maxHeight * 0.82f)
        val headerHeight = 36.dp
        val spacing = 6.dp
        val totalHeight = headerHeight + spacing + cardHeight
        val top = ((maxHeight - totalHeight) / 2f).coerceAtLeast(0.dp)
        val threshold = step.value * 0.26f
        val closeThreshold = cardHeight.value * 0.24f

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(tabs.size) {
                    detectDragGestures(
                        onDragStart = { dragAxis = 0 },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            if (dragAxis == 0) {
                                dragAxis = if (abs(dragAmount.y) > abs(dragAmount.x)) 2 else 1
                            }
                            if (dragAxis == 1) {
                                val next = dragX + dragAmount.x / density.density
                                val lower = if (index == tabs.lastIndex) -step.value * 0.32f else -step.value * 1.1f
                                val upper = if (index == 0) step.value * 0.32f else step.value * 1.1f
                                dragX = next.coerceIn(lower, upper)
                            } else {
                                // Only an upward swipe closes; a downward pull resists.
                                dragY = (dragY + dragAmount.y / density.density).coerceAtMost(36f)
                            }
                        },
                        onDragCancel = {
                            dragAxis = 0
                            val dx = dragX
                            val dy = dragY
                            scope.launch {
                                animateDeckValue(dx, 0f, 160) { dragX = it }
                                animateDeckValue(dy, 0f, 160) { dragY = it }
                            }
                        },
                        onDragEnd = {
                            val axis = dragAxis
                            val dx = dragX
                            val dy = dragY
                            dragAxis = 0
                            if (axis == 2 && dy < -closeThreshold) {
                                val closing = tabs.getOrNull(index)
                                if (closing != null) {
                                    scope.launch {
                                        animateDeckValue(dy, -(cardHeight.value * 1.3f), 190) { dragY = it }
                                        dragY = 0f
                                        onCloseTab(closing.id)
                                    }
                                } else {
                                    scope.launch { animateDeckValue(dy, 0f, 160) { dragY = it } }
                                }
                            } else if (axis == 2) {
                                scope.launch { animateDeckValue(dy, 0f, 180) { dragY = it } }
                            } else {
                                scope.launch {
                                    when {
                                        dx < -threshold && index < tabs.lastIndex -> {
                                            animateDeckValue(dx, -step.value, 200) { dragX = it }
                                            index += 1
                                            dragX = 0f
                                        }
                                        dx > threshold && index > 0 -> {
                                            animateDeckValue(dx, step.value, 200) { dragX = it }
                                            index -= 1
                                            dragX = 0f
                                        }
                                        else -> animateDeckValue(dx, 0f, 180) { dragX = it }
                                    }
                                }
                            }
                        },
                    )
                },
        ) {
            // Side cards first (card body only, tucked behind), centre card
            // last with its header so the centre sits on top.
            for (relation in listOf(-1, 1, 0)) {
                val position = index + relation
                if (position !in tabs.indices) continue
                val tab = tabs[position]
                val isCenter = relation == 0
                val baseX = centerLeft + step * relation
                val x = if (isCenter) baseX + dragX.dp else baseX + (dragX * 0.35f).dp
                val y = if (isCenter) {
                    top + dragY.dp
                } else {
                    top + headerHeight + spacing
                }
                val dragFraction = (abs(dragX) / step.value).coerceIn(0f, 1f)
                val centerAlpha = if (isCenter) {
                    1f - (abs(dragY) / (cardHeight.value * 1.1f)).coerceIn(0f, 0.85f)
                } else {
                    (0.62f - 0.20f * dragFraction).coerceIn(0.2f, 0.62f)
                }
                val depth = if (isCenter) 1f else 0.94f - 0.03f * dragFraction
                DeckCard(
                    tab = tab,
                    isCenter = isCenter,
                    onOpen = {
                        if (isCenter) {
                            onOpenUrl(tab.url)
                        } else {
                            // Bring a peeking tab to the centre.
                            scope.launch {
                                val target = if (relation < 0) step.value else -step.value
                                animateDeckValue(dragX, target, 180) { dragX = it }
                                index = position
                                dragX = 0f
                            }
                        }
                    },
                    onClose = { onCloseTab(tab.id) },
                    modifier = Modifier
                        .offset(x = x, y = y)
                        .width(cardWidth)
                        .height(if (isCenter) totalHeight else cardHeight)
                        .graphicsLayer {
                            alpha = centerAlpha
                            scaleX = depth
                            scaleY = depth
                            transformOrigin = TransformOrigin(
                                if (relation < 0) 1f else if (relation > 0) 0f else 0.5f,
                                0.5f,
                            )
                        },
                )
            }
        }
    }
}

@Composable
private fun DeckCard(
    tab: TabItem,
    isCenter: Boolean,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = zen
    val context = LocalContext.current
    val title = tab.title.ifBlank { displayHost(tab.url).ifBlank { tab.url } }
    val preview by produceState<ImageBitmap?>(initialValue = null, key1 = tab.url) {
        value = withContext(Dispatchers.IO) { TabPreviewStore.load(context, tab.url) }
    }

    Column(modifier = modifier) {
        if (isCenter) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .clickable(onClick = onOpen)
                    .padding(horizontal = 2.dp),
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
            Spacer(Modifier.height(6.dp))
        }
        Surface(
            onClick = onOpen,
            modifier = if (isCenter) {
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
            } else {
                Modifier.fillMaxSize()
            },
            shape = RoundedCornerShape(26.dp),
            color = colors.sheet,
            border = BorderStroke(1.dp, colors.separator),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                val bitmap = preview
                if (bitmap != null) {
                    // Live page preview captured from GeckoView.
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        SiteIcon(url = tab.url, faviconUrl = tab.faviconUrl, size = 46.dp)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = title,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 22.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = displayHost(tab.url).ifBlank { tab.url },
                            fontSize = 12.sp,
                            color = colors.ink45,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Frame-driven ease-out animation for the deck's drag offsets (dp values). */
private suspend fun animateDeckValue(
    from: Float,
    to: Float,
    durationMs: Int,
    onUpdate: (Float) -> Unit,
) {
    if (from == to) {
        onUpdate(to)
        return
    }
    val start = System.nanoTime()
    while (true) {
        val elapsedMs = ((System.nanoTime() - start) / 1_000_000L).toFloat()
        val t = (elapsedMs / durationMs).coerceIn(0f, 1f)
        val eased = 1f - (1f - t) * (1f - t)
        onUpdate(from + (to - from) * eased)
        if (t >= 1f) break
        withFrameNanos { }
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
