package com.tara.browser.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Page previews for the tab deck: a small JPEG screenshot of each loaded page,
 * captured from GeckoView after the page stops loading and keyed by page URL.
 */
object TabPreviewStore {
    private const val DIR = "previews"
    private const val MAX_WIDTH = 480
    private const val QUALITY = 82

    fun previewFile(context: Context, url: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(32)
        return File(File(context.filesDir, DIR), "$digest.jpg")
    }

    /** Saves [bitmap] as a downscaled JPEG preview for [url]. Call on IO. */
    fun save(context: Context, url: String, bitmap: Bitmap): Boolean {
        return runCatching {
            val target = previewFile(context, url)
            target.parentFile?.mkdirs()
            val scaled = if (bitmap.width > MAX_WIDTH) {
                val height = (bitmap.height * (MAX_WIDTH.toFloat() / bitmap.width))
                    .toInt()
                    .coerceAtLeast(1)
                Bitmap.createScaledBitmap(bitmap, MAX_WIDTH, height, true)
            } else {
                bitmap
            }
            FileOutputStream(target).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            }
            if (scaled !== bitmap) scaled.recycle()
            true
        }.getOrDefault(false)
    }

    /** Loads the saved preview for [url], or null when there is none. Call on IO. */
    fun load(context: Context, url: String): ImageBitmap? {
        val file = previewFile(context, url)
        if (!file.isFile) return null
        return runCatching {
            BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
        }.getOrNull()
    }
}
