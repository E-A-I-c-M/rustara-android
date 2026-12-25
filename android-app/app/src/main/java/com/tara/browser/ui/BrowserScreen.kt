package com.tara.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.tara.browser.TaraViewModel

/**
 * The browser, chromed like the official Tara Browser: the page fills the
 * window and the bottom carries the capsule address bar (back / forward /
 * domain + lock / reload) above the dock (pages · + · save). While typing, the
 * capsule becomes the composer and rides the keyboard.
 */
@Composable
fun BrowserScreen(
    viewModel: TaraViewModel,
    chrome: BrowserChromeState,
    controller: GeckoBrowserController,
    isBookmarked: Boolean,
    onToggleBookmark: () -> Unit,
    searchTemplate: String,
    onOpenOverview: () -> Unit,
    onNewPage: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = zen
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(chrome.editing) {
        if (chrome.editing) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val submit: () -> Unit = {
        val target = normalizeUrlInput(chrome.editText, searchTemplate)
        if (target != null) {
            chrome.url = target
            chrome.title = ""
            controller.open(target)
        }
        chrome.editing = false
        focusManager.clearFocus()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        // Top bezel: a solid strip behind the status bar / hole-punch camera,
        // so page content always starts below it.
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp),
            color = colors.sheet,
            border = BorderStroke(1.dp, colors.separator),
            shadowElevation = 6.dp,
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsTopHeight(WindowInsets.statusBars),
            )
        }

        // Page area: the page ends above the bottom bezel, so the address bar
        // and dock never cover page content.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val host = GeckoBrowser(ctx, chrome, viewModel)
                controller.attach(host)
                controller.consumePendingUrl()?.let { pending ->
                    host.load(pending)
                }
                host.createView(ctx)
            },
            onRelease = { _ ->
                // Leaving the browser closes the Gecko session; the next open
                // queues its URL so the fresh session loads it in-app.
                controller.release()
            },
        )

        // Blank start surface while there is no page.
        if (!chrome.hasPage) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.background)
                    .clickable {
                        chrome.editText = ""
                        chrome.editing = true
                    },
            ) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ZenMark(size = 64.dp)
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = "Search or enter address",
                        style = ZenType.tabTitle,
                        color = colors.ink45,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Private by design · synced with Zen",
                        style = ZenType.body,
                        color = colors.ink28,
                    )
                }
            }
        }

        }

        // Bottom chrome in its own bezel: a solid footer with rounded top
        // corners, so the address capsule and dock never sit on page content.
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
            color = colors.sheet,
            border = BorderStroke(1.dp, colors.separator),
            shadowElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp)
                    .padding(top = 8.dp, bottom = 8.dp),
            ) {
            if (chrome.editing) {
                // Composer: capsule field on the keyboard.
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = CircleShape,
                    color = colors.chrome,
                    shadowElevation = 3.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = colors.ink48,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            BasicTextField(
                                value = chrome.editText,
                                onValueChange = { chrome.editText = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester),
                                singleLine = true,
                                textStyle = TextStyle(
                                    fontFamily = MapleMonoNF,
                                    fontSize = 16.sp,
                                    color = colors.ink,
                                ),
                                cursorBrush = SolidColor(colors.ink),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Go,
                                ),
                                keyboardActions = KeyboardActions(onGo = { submit() }),
                                decorationBox = { inner ->
                                    if (chrome.editText.isEmpty()) {
                                        Text(
                                            text = "Search or enter address",
                                            style = TextStyle(
                                                fontFamily = MapleMonoNF,
                                                fontSize = 16.sp,
                                                color = colors.ink38,
                                            ),
                                        )
                                    }
                                    inner()
                                },
                            )
                        }
                        RoundIconButton(
                            icon = Icons.AutoMirrored.Outlined.ArrowForward,
                            contentDescription = "Go",
                            onClick = submit,
                            size = 38.dp,
                            iconSize = 18.dp,
                        )
                    }
                }
            } else {
                // Address capsule: back / forward, domain with lock, reload.
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp),
                    shape = CircleShape,
                    color = colors.chrome,
                    shadowElevation = 2.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (chrome.canGoBack) {
                            NavGlyph(
                                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                                label = "Back",
                                onClick = { controller.goBack() },
                            )
                        }
                        if (chrome.canGoForward) {
                            NavGlyph(
                                icon = Icons.AutoMirrored.Outlined.ArrowForward,
                                label = "Forward",
                                onClick = { controller.goForward() },
                            )
                        }
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable {
                                    chrome.editText = if (chrome.hasPage) chrome.url else ""
                                    chrome.editing = true
                                },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = colors.ink48,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (chrome.hasPage) {
                                    displayHost(chrome.url)
                                } else {
                                    "Search or enter address"
                                },
                                style = TextStyle(
                                    fontFamily = MapleMonoNF,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (chrome.hasPage) colors.ink else colors.ink38,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (chrome.hasPage) {
                            IconButton(
                                onClick = onToggleBookmark,
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(
                                    imageVector = if (isBookmarked) TaraIcons.BookmarkFilled else TaraIcons.Bookmark,
                                    contentDescription = if (isBookmarked) "Remove bookmark" else "Bookmark this page",
                                    tint = if (isBookmarked) colors.ink else colors.ink60,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        NavGlyph(
                            icon = if (chrome.loading) Icons.Outlined.Close else Icons.Outlined.Refresh,
                            label = if (chrome.loading) "Stop" else "Reload",
                            onClick = {
                                if (chrome.loading) {
                                    controller.stop()
                                    chrome.loading = false
                                } else {
                                    controller.reload()
                                }
                            },
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Dock: overview pages (left) · new page capsule (centre) · save (right).
                Box(modifier = Modifier.fillMaxWidth()) {
                    DockCircleButton(
                        icon = TaraIcons.Pages,
                        label = "Open pages overview",
                        onClick = onOpenOverview,
                        modifier = Modifier.align(Alignment.CenterStart),
                        size = 42.dp,
                        iconSize = 20.dp,
                    )
                    Surface(
                        onClick = onNewPage,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .width(124.dp)
                            .height(44.dp),
                        shape = CircleShape,
                        color = colors.lift,
                        contentColor = colors.ink,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = "New page",
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    DockCircleButton(
                        icon = Icons.Outlined.Star,
                        label = "Save to Space",
                        onClick = onSave,
                        enabled = chrome.hasPage,
                        modifier = Modifier.align(Alignment.CenterEnd),
                        size = 42.dp,
                        iconSize = 20.dp,
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun NavGlyph(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val colors = zen
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(40.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = colors.ink,
            modifier = Modifier.size(19.dp),
        )
    }
}
