package com.tara.browser.ui

import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.ui.graphics.graphicsLayer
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
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
internal object FaviconCache {
    private const val MAX_EDGE_PX = 72

    /** Bumped when a network-fetched icon lands so visible rows pick it up. */
    val tick = mutableStateOf(0)

    private val cache = object : LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1)
    }
    private val failed = Collections.synchronizedSet(HashSet<String>())

    fun keyFor(faviconUrl: String): String = "${faviconUrl.length}:${faviconUrl.hashCode()}"
    fun peek(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, bitmap: ImageBitmap) {
        cache.put(key, bitmap)
        if (key.startsWith("web:")) tick.value += 1
    }
    fun markFailed(key: String) { failed.add(key) }
    fun hasFailed(key: String): Boolean = failed.contains(key)

    /** Clears session failures for network-fetched icons so a new prefetch retries. */
    fun resetWebFailures() {
        synchronized(failed) { failed.removeAll { it.startsWith("web:") } }
    }

    /**
     * Decodes raw favicon bytes: SVG markup, ICO (largest frame), PNG, JPEG,
     * WebP or GIF — downscaled for list rows.
     */
    fun decodeBytes(bytes: ByteArray): ImageBitmap? {
        if (bytes.size < 8) return null
        val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8).trimStart()
        if (head.isNotEmpty() && head[0] == '<') {
            val text = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull() ?: return null
            return if (text.contains("<svg", ignoreCase = true)) rasterizeSvg(bytes) else null
        }
        val raw = runCatching {
            val candidate = if (isIco(bytes)) largestIcoFrame(bytes) ?: bytes else bytes
            BitmapFactory.decodeByteArray(candidate, 0, candidate.size)
        }.getOrNull() ?: return null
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
        return bitmap.asImageBitmap()
    }

    /** Decodes `data:image/...` payloads (PNG/JPEG/WebP/GIF, ICO, SVG). */
    fun decode(favicon: String?): ImageBitmap? {
        val clean = favicon?.trim().orEmpty()
        if (!clean.startsWith("data:image/")) return null
        val comma = clean.indexOf(',')
        if (comma < 0) return null
        val meta = clean.substring(0, comma).lowercase()
        val payload = clean.substring(comma + 1)
        val isSvg = meta.contains("svg")
        val bytes = if (meta.contains(";base64")) {
            runCatching { Base64.decode(payload, Base64.DEFAULT) }.getOrNull()
        } else {
            runCatching { java.net.URLDecoder.decode(payload, "UTF-8").toByteArray() }.getOrNull()
        } ?: return null

        if (isSvg) return rasterizeSvg(bytes)
        return decodeBytes(bytes)
    }

    private fun rasterizeSvg(bytes: ByteArray): ImageBitmap? = runCatching {
        val svg = String(bytes, Charsets.UTF_8)
        val parsed = SVG.getFromString(svg)
        parsed.setDocumentWidth(MAX_EDGE_PX.toFloat())
        parsed.setDocumentHeight(MAX_EDGE_PX.toFloat())
        val bitmap = android.graphics.Bitmap.createBitmap(
            MAX_EDGE_PX,
            MAX_EDGE_PX,
            android.graphics.Bitmap.Config.ARGB_8888,
        )
        parsed.renderToCanvas(Canvas(bitmap))
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        if (pixels.all { it == 0 }) {
            bitmap.recycle()
            null
        } else {
            // Trim transparent padding so the mark fills its 26dp slot.
            val cropped = cropTransparent(bitmap)
            if (cropped !== bitmap) bitmap.recycle()
            cropped.asImageBitmap()
        }
    }.getOrNull()

    private fun cropTransparent(source: android.graphics.Bitmap): android.graphics.Bitmap {
        val w = source.width
        val h = source.height
        var left = w
        var top = h
        var right = -1
        var bottom = -1
        val row = IntArray(w)
        for (y in 0 until h) {
            source.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                if ((row[x] ushr 24) > 8) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (right < left || bottom < top) return source
        val cw = right - left + 1
        val ch = bottom - top + 1
        if (cw == w && ch == h) return source
        // Square crop centred on the mark so non-square marks are not squashed.
        val side = maxOf(cw, ch).coerceAtMost(maxOf(w, h))
        val cx = (left + right) / 2
        val cy = (top + bottom) / 2
        val x0 = (cx - side / 2).coerceIn(0, (w - side).coerceAtLeast(0))
        val y0 = (cy - side / 2).coerceIn(0, (h - side).coerceAtLeast(0))
        val sw = side.coerceAtMost(w - x0)
        val sh = side.coerceAtMost(h - y0)
        return android.graphics.Bitmap.createBitmap(source, x0, y0, sw, sh)
    }

    // ---- ICO directory (largest frame, like the official FaviconDecoder) ----

    private fun isIco(data: ByteArray): Boolean =
        data.size > 6 && data[0].toInt() == 0 && data[1].toInt() == 0 &&
            data[2].toInt() == 1 && data[3].toInt() == 0

    private fun largestIcoFrame(data: ByteArray): ByteArray? {
        if (!isIco(data)) return null
        val count = readUShort(data, 4)
        var bestArea = -1
        var bestSize = -1
        var bestOffset = -1
        for (i in 0 until count) {
            val base = 6 + i * 16
            if (base + 16 > data.size) break
            val w = (data[base].toInt() and 0xFF).let { if (it == 0) 256 else it }
            val h = (data[base + 1].toInt() and 0xFF).let { if (it == 0) 256 else it }
            val byteSize = readUInt(data, base + 8)
            val offset = readUInt(data, base + 12)
            val area = w * h
            if (area > bestArea || (area == bestArea && byteSize > bestSize)) {
                bestArea = area
                bestSize = byteSize
                bestOffset = offset
            }
        }
        if (bestOffset < 0 || bestSize <= 0 || bestOffset + bestSize > data.size) return null
        return data.copyOfRange(bestOffset, bestOffset + bestSize)
    }

    private fun readUShort(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)

    private fun readUInt(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)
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
 * (cached, decoded off the main thread), or — when [loadFromWeb] is set and no
 * inline icon exists, as for bookmarks — a favicon fetched in the background
 * from the site / logo service and cached on disk. Falls back to the site's
 * initial in a soft rounded square while nothing is available.
 */
@Composable
fun SiteIcon(
    url: String,
    faviconUrl: String? = null,
    size: Dp,
    modifier: Modifier = Modifier,
    loadFromWeb: Boolean = false,
) {
    val context = LocalContext.current
    val dataKey = remember(faviconUrl) {
        val clean = faviconUrl?.trim().orEmpty()
        if (clean.startsWith("data:image/")) FaviconCache.keyFor(clean) else null
    }
    val webKey = remember(url, dataKey, loadFromWeb) {
        if (loadFromWeb && dataKey == null) BookmarkFavicons.cacheKey(url) else null
    }
    // Reading the tick lets a background prefetch update a row already on screen.
    val tick = if (webKey != null) FaviconCache.tick.value else 0

    var decoded by remember(dataKey, webKey) {
        mutableStateOf(dataKey?.let(FaviconCache::peek) ?: webKey?.let { FaviconCache.peek(it) })
    }
    val fromCache = if (decoded == null && webKey != null) {
        if (tick >= 0) FaviconCache.peek(webKey) else null
    } else {
        null
    }
    val image = decoded ?: fromCache

    if (image == null) {
        if (dataKey != null && !FaviconCache.hasFailed(dataKey)) {
            LaunchedEffect(dataKey) {
                val result = withContext(Dispatchers.Default) { FaviconCache.decode(faviconUrl) }
                if (result != null) {
                    FaviconCache.put(dataKey, result)
                    decoded = result
                } else {
                    FaviconCache.markFailed(dataKey)
                }
            }
        } else if (webKey != null && !FaviconCache.hasFailed(webKey)) {
            LaunchedEffect(webKey) {
                val result = withContext(Dispatchers.IO) {
                    BookmarkFavicons.load(context.applicationContext, url)
                }
                if (result != null) decoded = result
            }
        }
    }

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

/**
 * Rounded tile used for essential shortcuts in the overview grid, with the
 * official Expressive press feel: the tile scales to 0.94, dims to 0.58 and
 * tightens its corners while the finger is down, then springs back. Tiles
 * also pop in with a short staggered spring when the grid first appears.
 */
@Composable
fun EssentialTile(
    url: String,
    title: String,
    faviconUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    index: Int = 0,
) {
    val colors = zen
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (index > 0) delay((index.coerceAtMost(12) * 22L))
        appeared = true
    }

    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 700f),
        label = "tilePressScale",
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed) 0.58f else 1f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 800f),
        label = "tilePressAlpha",
    )
    val corner by animateDpAsState(
        targetValue = if (pressed) 8.dp else 16.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 650f),
        label = "tilePressCorner",
    )
    val enterScale by animateFloatAsState(
        targetValue = if (appeared) 1f else 0.86f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 420f),
        label = "tileEnterScale",
    )
    val enterAlpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 600f),
        label = "tileEnterAlpha",
    )

    val shape = RoundedCornerShape(corner)
    Box(
        modifier = modifier
            .height(56.dp)
            .graphicsLayer {
                scaleX = pressScale * enterScale
                scaleY = pressScale * enterScale
                alpha = pressAlpha * enterAlpha
            }
            .clip(shape)
            .background(colors.lift, shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClickLabel = title.ifBlank { null },
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        SiteIcon(url = url, faviconUrl = faviconUrl, size = 26.dp)
    }
}
