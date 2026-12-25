package com.tara.browser.ui

import android.content.Context
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

/**
 * Fetches favicons for bookmarks so the Bookmarks / Zen Bookmarks pages show
 * real icons without opening a tab. Lookup order: memory cache → disk cache
 * (`cacheDir/favicons`) → the site's own `/favicon.ico` → a public logo
 * service for non-private hosts (same fallback the official app uses).
 * Everything runs off the main thread and never throws.
 */
internal object BookmarkFavicons {
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/126.0.0.0 Mobile Safari/537.36"
    private const val MAX_BYTES = 512 * 1024

    fun cacheKey(url: String): String? = hostOf(url)?.let { "web:$it" }

    private fun hostOf(url: String): String? {
        val clean = url.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return null
        return runCatching {
            URI(clean).host?.lowercase()?.removePrefix("www.")?.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    /**
     * Synchronous (call from an IO dispatcher): memory cache, disk cache, then
     * network. Returns `null` when no icon can be found and remembers the
     * failure for this session.
     */
    fun load(context: Context, url: String): ImageBitmap? {
        val host = hostOf(url) ?: return null
        val key = "web:$host"
        FaviconCache.peek(key)?.let { return it }
        if (FaviconCache.hasFailed(key)) return null

        val disk = diskFile(context, host)
        if (disk.isFile) {
            val cached = runCatching { FaviconCache.decodeBytes(disk.readBytes()) }.getOrNull()
            if (cached != null) {
                FaviconCache.put(key, cached)
                return cached
            }
            runCatching { disk.delete() }
        }

        val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return fail(key)
        val scheme = parsed.scheme?.lowercase()?.takeIf { it == "http" || it == "https" }
            ?: return fail(key)
        val port = if (parsed.port > 0) ":${parsed.port}" else ""
        val candidates = buildList {
            add("$scheme://$host$port/favicon.ico")
            // Never ask a public logo service about a LAN / loopback host.
            if (!isPrivateHost(host)) {
                add("https://www.google.com/s2/favicons?domain=$host&sz=128")
            }
        }
        for (candidate in candidates) {
            val bytes = download(candidate) ?: continue
            val decoded = FaviconCache.decodeBytes(bytes) ?: continue
            FaviconCache.put(key, decoded)
            runCatching {
                disk.parentFile?.mkdirs()
                disk.writeBytes(bytes)
            }
            return decoded
        }
        return fail(key)
    }

    /**
     * Warms the favicon cache for a batch of page URLs with a few parallel
     * workers. Runs on IO; callers may launch and forget.
     */
    suspend fun prefetch(context: Context, urls: List<String>) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        FaviconCache.resetWebFailures()
        val unique = urls.distinctBy { hostOf(it) }.filter { hostOf(it) != null }
        if (unique.isEmpty()) return@withContext
        val permits = Semaphore(4)
        coroutineScope {
            unique.forEach { url ->
                launch { permits.withPermit { load(app, url) } }
            }
        }
    }

    private fun fail(key: String): ImageBitmap? {
        FaviconCache.markFailed(key)
        return null
    }

    private fun download(url: String): ByteArray? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 4000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "image/*,*/*;q=0.8")
            }
            if (connection.responseCode !in 200..299) return null
            val declared = connection.contentLength
            if (declared > MAX_BYTES) return null
            connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > MAX_BYTES) return null
                }
                out.toByteArray()
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private fun isPrivateHost(host: String): Boolean {
        if (host == "localhost" || host == "127.0.0.1" || host.endsWith(".local") ||
            host.endsWith(".lan") || host.endsWith(".internal")
        ) return true
        val parts = host.split(".")
        if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
            val a = parts[0].toInt()
            val b = parts[1].toInt()
            return a == 10 || a == 127 || a == 0 ||
                (a == 192 && b == 168) || (a == 172 && b in 16..31)
        }
        return false
    }

    private fun diskFile(context: Context, host: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(host.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(24)
        return File(File(context.cacheDir, "favicons"), digest)
    }
}
