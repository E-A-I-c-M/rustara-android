package com.tara.browser.ui

import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Collections

private val SitePalette = listOf(
    Color(0xFF5B7CFA),
    Color(0xFFE0663A),
    Color(0xFF2F9E7A),
    Color(0xFF8B5CF6),
    Color(0xFFD4A017),
    Color(0xFF3B82C4),
    Color(0xFFCB4B7A),
    Color(0xFF528163),
)

private fun hostOf(url: String): String = runCatching {
    android.net.Uri.parse(url).host.orEmpty().removePrefix("www.")
}.getOrDefault("")

private val TEXT_NODE = Regex("<text[^>]*>(.*?)</text", RegexOption.DOT_MATCHES_ALL)
private val XML_ESCAPES = listOf(
    "&lt;" to "<",
    "&gt;" to ">",
    "&quot;" to "\"",
    "&#39;" to "'",
    "&amp;" to "&",
)

/**
 * Decoded favicon cache shared by every row, tile and card. Favicons arrive as
 * `data:` URLs that would otherwise be Base64-decoded and rasterised again each
 * time a row scrolls back into composition; the LRU keeps that work off the
 * frame path.
 */
private object FaviconCache {
    private const val MAX_EDGE_PX = 72

    private val cache = object : LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1)
    }
    private val failed = Collections.synchronizedSet(HashSet<String>())

    fun keyFor(faviconUrl: String): String = "${faviconUrl.length}:${faviconUrl.hashCode()}"
    fun peek(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, bitmap: ImageBitmap) { cache.put(key, bitmap) }
    fun markFailed(key: String) { failed.add(key) }
    fun hasFailed(key: String): Boolean = failed.contains(key)

    /** Decodes `data:image/...` bitmap payloads, downscaled for list rows. */
    fun decode(favicon: String?): ImageBitmap? {
        val clean = favicon?.trim().orEmpty()
        if (!clean.startsWith("data:image/")) return null
        val comma = clean.indexOf(',')
        if (comma < 0) return null
        val meta = clean.substring(0, comma).lowercase()
        val payload = clean.substring(comma + 1)
        // BitmapFactory handles PNG, JPEG, WebP and GIF; SVG/ICO fall back to initials.
        if (!(meta.contains("png") || meta.contains("jpeg") || meta.contains("jpg") ||
                meta.contains("webp") || meta.contains("gif"))
        ) return null
        val bytes = if (meta.contains(";base64")) {
            runCatching { Base64.decode(payload, Base64.DEFAULT) }.getOrNull()
        } else {
            runCatching { java.net.URLDecoder.decode(payload, "UTF-8").toByteArray() }.getOrNull()
        } ?: return null
        return runCatching {
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val largest = maxOf(raw.width, raw.height)
            val bitmap = if (largest > MAX_EDGE_PX) {
                val scale = MAX_EDGE_PX.toFloat() / largest
                val scaled = android.graphics.Bitmap.createScaledBitmap(
                    raw,
                    maxOf(1, (raw.width * scale).toInt()),
                    maxOf(1, (raw.height * scale).toInt()),
                    true,
                )
                if (scaled !== raw) raw.recycle()
                scaled
            } else {
                raw
            }
            bitmap.asImageBitmap()
        }.getOrNull()
    }
}

/** The emoji inside Zen's emoji-as-SVG data URL, or null. */
private fun emojiFromSvgDataUrl(icon: String): String? {
    val clean = icon.trim()
    if (!clean.startsWith("data:image/svg+xml")) return null
    val comma = clean.indexOf(',')
    if (comma < 0) return null
    val meta = clean.substring(0, comma).lowercase()
    val payload = clean.substring(comma + 1)
    val svg = if (meta.contains(";base64")) {
        val bytes = runCatching { Base64.decode(payload, Base64.DEFAULT) }.getOrNull() ?: return null
        String(bytes, Charsets.UTF_8)
    } else {
        runCatching { java.net.URLDecoder.decode(payload, "UTF-8") }.getOrNull() ?: return null
    }
    val match = TEXT_NODE.find(svg) ?: return null
    val text = XML_ESCAPES.fold(match.groupValues[1]) { acc, (escaped, raw) -> acc.replace(escaped, raw) }
    return text.trim().takeIf { it.isNotEmpty() }
}

private fun zenAssetName(raw: String): String? {
    val clean = raw.trim()
    if (clean.isEmpty()) return null
    val lastSegment = clean.split("/").lastOrNull() ?: clean
    val base = lastSegment.replace(".svg", "").replace(".png", "").trim()
    if (base.isEmpty()) return null
    return "zen_${base.replace('-', '_')}"
}

/**
 * Renders a Zen space/folder icon: the synced `chrome://.../zen-icons/...`
 * asset name (bundled Zen vector drawables, tinted with the theme ink), an
 * emoji wrapped in an SVG data URL, a plain emoji/glyph, or nothing when the
 * value is unknown so callers can fall back to a letter tile.
 */
@Composable
fun ZenSyncedIcon(
    icon: String?,
    size: Dp,
    tint: Color,
    modifier: Modifier = Modifier,
): Boolean {
    val clean = icon?.trim().orEmpty()
    if (clean.isEmpty()) return false
    val context = LocalContext.current

    val emoji = remember(clean) { emojiFromSvgDataUrl(clean) }
    val assetName = remember(clean) { zenAssetName(clean) }
    val resId = remember(assetName) {
        if (assetName == null) 0
        else context.resources.getIdentifier(assetName, "drawable", context.packageName)
    }

    return when {
        emoji != null -> {
            Box(modifier.size(size), contentAlignment = Alignment.Center) {
                Text(
                    text = emoji,
                    fontSize = (size.value * 0.8f).sp,
                    lineHeight = (size.value * 0.9f).sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
            true
        }
        clean.startsWith("data:") -> false
        resId != 0 -> {
            Image(
                painter = painterResource(resId),
                contentDescription = null,
                colorFilter = ColorFilter.tint(tint),
                modifier = modifier.size(size),
            )
            true
        }
        !clean.contains("://") -> {
            Box(modifier.size(size), contentAlignment = Alignment.Center) {
                Text(
                    text = clean,
                    fontSize = (size.value * 0.78f).sp,
                    lineHeight = (size.value * 0.9f).sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
            true
        }
        else -> false
    }
}

/**
 * The site's favicon: a synced `data:image/...` bitmap when decodable
 * (cached, decoded off the main thread), otherwise the site's initial in a
 * soft rounded square.
 */
@Composable
fun SiteIcon(url: String, faviconUrl: String? = null, size: Dp, modifier: Modifier = Modifier) {
    val key = remember(faviconUrl) {
        val clean = faviconUrl?.trim().orEmpty()
        if (clean.startsWith("data:image/")) FaviconCache.keyFor(clean) else null
    }
    var bitmap by remember(key) { mutableStateOf(key?.let(FaviconCache::peek)) }
    // A cached icon needs no coroutine at all: scrolling rows in and out of the
    // list only reads the LRU instead of launching and cancelling an effect.
    if (bitmap == null && key != null && !FaviconCache.hasFailed(key)) {
        LaunchedEffect(key) {
            val decoded = withContext(Dispatchers.Default) { FaviconCache.decode(faviconUrl) }
            if (decoded != null) {
                FaviconCache.put(key, decoded)
                bitmap = decoded
            } else {
                FaviconCache.markFailed(key)
            }
        }
    }
    val image = bitmap
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = null,
            modifier = modifier.size(size),
        )
        return
    }
    val host = remember(url) { hostOf(url) }
    val seed = host.ifEmpty { url }
    val letter = remember(seed) {
        seed.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "•"
    }
    val color = remember(seed) {
        SitePalette[(seed.hashCode() and 0x7fffffff) % SitePalette.size]
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.24f))
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = letter,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.5f).sp,
            lineHeight = (size.value * 0.55f).sp,
        )
    }
}

/** Round tonal icon button from the Tara chrome (tile / dock / top bar). */
@Composable
fun RoundIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    container: Color? = null,
) {
    val colors = zen
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(size),
        shape = CircleShape,
        color = container ?: colors.lift,
        contentColor = if (enabled) colors.ink else colors.ink35,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/** Rounded tile used for essential shortcuts in the overview grid. */
@Composable
fun EssentialTile(
    url: String,
    title: String,
    faviconUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = zen
    Surface(
        onClick = onClick,
        modifier = modifier.height(56.dp),
        shape = RoundedCornerShape(16.dp),
        color = colors.lift,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            SiteIcon(url = url, faviconUrl = faviconUrl, size = 26.dp)
        }
    }
}
