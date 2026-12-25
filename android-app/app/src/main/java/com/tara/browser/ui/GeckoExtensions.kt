package com.tara.browser.ui

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.WebExtension
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Firefox extensions through GeckoView's WebExtension API: list installed
 * add-ons, install from AMO (or a pasted .xpi URL/slug), enable/disable and
 * uninstall. Gecko persists installed extensions in its profile across launches.
 */
internal object GeckoExtensions {
    data class Installed(
        val id: String,
        val name: String,
        val version: String,
        val description: String,
        val enabled: Boolean,
        val permissions: List<String> = emptyList(),
    )

    data class StoreAddon(
        val slug: String,
        val name: String,
        val summary: String,
        val rating: Double,
        val users: Int,
        val installUrl: String,
    )

    private val live = ConcurrentHashMap<String, WebExtension>()

    private fun controller(context: Context) =
        GeckoRuntimeHolder.runtime(context).webExtensionController

    /** Lists the extensions Gecko currently has installed. */
    fun list(context: Context, onResult: (List<Installed>?, String?) -> Unit) {
        val controller = controller(context)
        controller.list().accept(
            { extensions ->
                live.clear()
                val installed = extensions.orEmpty().mapNotNull { ext ->
                    val meta = ext.metaData ?: return@mapNotNull null
                    live[ext.id] = ext
                    Installed(
                        id = ext.id,
                        name = meta.name ?: ext.id,
                        version = meta.version ?: "",
                        description = meta.description ?: "",
                        enabled = meta.enabled,
                        permissions = meta.requiredPermissions?.toList().orEmpty(),
                    )
                }
                onResult(installed, null)
            },
            { error -> onResult(null, error?.message ?: "Could not list extensions") },
        )
    }

    /** Installs an extension from an https .xpi URL (AMO download URL). */
    fun install(context: Context, url: String, onResult: (String?, String?) -> Unit) {
        val controller = controller(context)
        val denialsBefore = ExtensionPermissionCenter.denials
        controller.install(url).accept(
            { ext ->
                ext?.let { live[it.id] = it }
                onResult(ext?.metaData?.name ?: "Extension", null)
            },
            { error ->
                val message = error?.message ?: "Install failed"
                // A denied permission prompt surfaces as a generic Gecko
                // "Install failed" — report it as a deliberate cancel instead.
                val promptDenied = ExtensionPermissionCenter.denials > denialsBefore
                val cancelled = promptDenied ||
                    message.contains("cancel", ignoreCase = true) ||
                    message.contains("denied", ignoreCase = true) ||
                    message.contains("abort", ignoreCase = true) ||
                    message.contains("reject", ignoreCase = true)
                onResult(null, if (cancelled) "cancelled" else message)
            },
        )
    }

    /** Enables or disables an installed extension. */
    fun setEnabled(
        context: Context,
        id: String,
        enabled: Boolean,
        onResult: (Boolean, String?) -> Unit,
    ) {
        val ext = live[id]
        if (ext == null) {
            onResult(false, "Extension is no longer installed")
            return
        }
        val controller = controller(context)
        val result = if (enabled) controller.enable(ext, 0) else controller.disable(ext, 0)
        result.accept(
            { updated ->
                updated?.let { live[it.id] = it }
                onResult(true, null)
            },
            { error -> onResult(false, error?.message ?: "Could not update extension") },
        )
    }

    /** Uninstalls an extension. */
    fun uninstall(context: Context, id: String, onResult: (Boolean, String?) -> Unit) {
        val ext = live[id]
        if (ext == null) {
            onResult(false, "Extension is no longer installed")
            return
        }
        val controller = controller(context)
        controller.uninstall(ext).accept(
            {
                live.remove(id)
                onResult(true, null)
            },
            { error -> onResult(false, error?.message ?: "Could not remove extension") },
        )
    }

    /** Turns pasted store text into an installable URL (AMO slug or URL). */
    fun installUrlFor(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        if (text.startsWith("https://") || text.startsWith("http://")) {
            // An AMO add-on page URL becomes its latest .xpi download.
            val amoPage = Regex("^https?://addons\\.mozilla\\.org/[^/]+/firefox/addon/([^/?#]+)/?").find(text)
            if (amoPage != null && !text.endsWith(".xpi")) {
                val slug = amoPage.groupValues[1]
                return "https://addons.mozilla.org/firefox/downloads/latest/$slug/latest.xpi"
            }
            return text
        }
        val slug = text.lowercase().replace(Regex("[^a-z0-9_-]"), "")
        if (slug.isEmpty()) return null
        return "https://addons.mozilla.org/firefox/downloads/latest/$slug/latest.xpi"
    }

    /** Fetches the most popular Android-compatible extensions from AMO. */
    suspend fun fetchStore(): List<StoreAddon> = withContext(Dispatchers.IO) {
        val endpoint = "https://addons.mozilla.org/api/v5/addons/search/" +
            "?app=android&type=extension&sort=users&page_size=15&lang=en-US"
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "RustaraBrowser/0.1")
        }
        try {
            if (connection.responseCode !in 200..299) {
                throw RuntimeException("Firefox Add-ons returned HTTP ${connection.responseCode}")
            }
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            val results = JSONObject(text).optJSONArray("results") ?: JSONArray()
            buildList {
                for (index in 0 until results.length()) {
                    val item = results.optJSONObject(index) ?: continue
                    val slug = item.optString("slug")
                    if (slug.isEmpty()) continue
                    val file = item.optJSONObject("current_version")?.optJSONObject("file")
                    val installUrl = file?.optString("url").orEmpty().ifBlank {
                        "https://addons.mozilla.org/firefox/downloads/latest/$slug/latest.xpi"
                    }
                    val rating = item.optJSONObject("ratings")?.optDouble("average", 0.0) ?: 0.0
                    val users = item.optInt("average_daily_users", 0)
                    add(
                        StoreAddon(
                            slug = slug,
                            name = localized(item.opt("name")).ifBlank { slug },
                            summary = localized(item.opt("summary")),
                            rating = if (rating.isNaN()) 0.0 else rating,
                            users = users,
                            installUrl = installUrl,
                        )
                    )
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun localized(value: Any?): String {
        return when (value) {
            is String -> value
            is JSONObject -> {
                val keys = value.keys()
                var fallback = ""
                while (keys.hasNext()) {
                    val key = keys.next()
                    val text = value.optString(key)
                    if (key.equals("en-US", ignoreCase = true)) return text
                    if (fallback.isEmpty()) fallback = text
                }
                fallback
            }
            else -> ""
        }
    }
}
