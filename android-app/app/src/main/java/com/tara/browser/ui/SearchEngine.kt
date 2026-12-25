package com.tara.browser.ui

import android.content.Context

/** One selectable search engine; `%s` in [template] is the encoded query. */
data class SearchEngineOption(val id: String, val label: String, val template: String)

object SearchEngines {
    val DUCKDUCKGO = SearchEngineOption("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s")
    val GOOGLE = SearchEngineOption("google", "Google", "https://www.google.com/search?q=%s")
    val BRAVE = SearchEngineOption("brave", "Brave Search", "https://search.brave.com/search?q=%s")
    val BING = SearchEngineOption("bing", "Bing", "https://www.bing.com/search?q=%s")
    val ECOSIA = SearchEngineOption("ecosia", "Ecosia", "https://www.ecosia.org/search?q=%s")
    val STARTPAGE = SearchEngineOption("startpage", "Startpage", "https://www.startpage.com/sp/search?query=%s")
    val CUSTOM = SearchEngineOption("custom", "Custom", "https://duckduckgo.com/?q=%s")

    val presets = listOf(DUCKDUCKGO, GOOGLE, BRAVE, BING, ECOSIA, STARTPAGE, CUSTOM)
    val default = DUCKDUCKGO

    fun byId(id: String): SearchEngineOption = presets.firstOrNull { it.id == id } ?: default

    /** Builds the search URL for [query] from a URL template containing `%s`. */
    fun searchUrl(template: String, query: String): String {
        val encoded = android.net.Uri.encode(query)
        val clean = template.trim().ifEmpty { default.template }
        return if (clean.contains("%s")) clean.replace("%s", encoded) else clean + encoded
    }
}

/** Persisted search-engine choice (preset id + custom URL template). */
data class SearchSettings(
    val engineId: String = SearchEngines.default.id,
    val customTemplate: String = SearchEngines.CUSTOM.template,
) {
    val active: SearchEngineOption
        get() = if (engineId == SearchEngines.CUSTOM.id) {
            SearchEngines.CUSTOM.copy(template = customTemplate.ifBlank { SearchEngines.CUSTOM.template })
        } else {
            SearchEngines.byId(engineId)
        }

    val label: String
        get() {
            val engine = active
            return if (engine.id == SearchEngines.CUSTOM.id) {
                val host = displayHost(engine.template)
                if (host.isNotBlank() && host != engine.template) "Custom ($host)" else "Custom"
            } else {
                engine.label
            }
        }

    val template: String get() = active.template
}

object SearchPrefs {
    private const val FILE = "rustara_ui"
    private const val KEY_ENGINE = "search_engine"
    private const val KEY_CUSTOM = "search_engine_custom"

    fun read(context: Context): SearchSettings {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return SearchSettings(
            engineId = prefs.getString(KEY_ENGINE, null) ?: SearchEngines.default.id,
            customTemplate = prefs.getString(KEY_CUSTOM, null) ?: SearchEngines.CUSTOM.template,
        )
    }

    fun write(context: Context, settings: SearchSettings) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY_ENGINE, settings.engineId)
            .putString(KEY_CUSTOM, settings.customTemplate)
            .apply()
    }
}
