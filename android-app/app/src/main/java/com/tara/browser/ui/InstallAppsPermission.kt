package com.tara.browser.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * Android's "Install unknown apps" special access: there is no runtime dialog
 * for this permission, the OS asks through a Settings toggle scoped to this
 * app ("Allow from this source"). Rustara prompts in-app once and opens that
 * exact Settings page.
 */
object InstallAppsPermission {
    private const val PREFS = "rustara_ui"
    private const val KEY_ASKED = "install_apps_prompt_shown"

    fun isAllowed(context: Context): Boolean =
        runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    fun openSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /** First launch: ask once until the user answers via Android settings. */
    fun shouldPrompt(context: Context): Boolean {
        if (isAllowed(context)) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_ASKED, false)) return false
        prefs.edit().putBoolean(KEY_ASKED, true).apply()
        return true
    }
}
