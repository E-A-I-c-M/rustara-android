package com.tara.browser.ui

import android.content.Context

/** User-facing appearance mode, persisted in SharedPreferences. */
enum class ThemeMode(val storage: String, val label: String) {
    SYSTEM("system", "System"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark"),
    AMOLED("amoled", "AMOLED black"),
    ;

    companion object {
        fun parse(value: String?): ThemeMode =
            entries.firstOrNull { it.storage == value } ?: SYSTEM
    }
}

/** Tiny UI-preference store for the appearance mode (no business data here). */
object ThemePrefs {
    private const val FILE = "rustara_ui"
    private const val KEY = "theme_mode"

    fun read(context: Context): ThemeMode =
        ThemeMode.parse(
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
        )

    fun write(context: Context, mode: ThemeMode) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, mode.storage)
            .apply()
    }
}
