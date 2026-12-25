package com.tara.browser.ui

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebExtension

/** A pending WebExtension permission request waiting for the user's answer. */
data class ExtensionPermissionRequest(
    val id: Long,
    val kind: Kind,
    val extensionId: String,
    val extensionName: String,
    val required: List<String>,
    val optional: List<String>,
    val dataCollection: List<String>,
) {
    enum class Kind(val confirmLabel: String) {
        INSTALL("Add extension"),
        UPDATE("Update"),
        OPTIONAL("Allow"),
    }
}

/**
 * Bridges GeckoView's WebExtension prompts into Compose: when an extension is
 * installed (or asks for more access), the request is parked here, the UI
 * shows a permission dialog, and the user's Allow / Cancel answer completes
 * Gecko's [GeckoResult].
 */
object ExtensionPermissionCenter {
    private val main = Handler(Looper.getMainLooper())
    private var nextId = 1L
    private var resolver: ((Boolean) -> Unit)? = null

    private val _request = MutableStateFlow<ExtensionPermissionRequest?>(null)
    val request: StateFlow<ExtensionPermissionRequest?> = _request.asStateFlow()

    /** Counts denied prompts so an install failure can be reported as a cancel. */
    @Volatile
    var denials: Long = 0L
        private set

    fun askInstall(
        extension: WebExtension,
        permissions: Array<String>?,
        optionalPermissions: Array<String>?,
        dataCollectionPermissions: Array<String>?,
    ): GeckoResult<WebExtension.PermissionPromptResponse> {
        val result = GeckoResult<WebExtension.PermissionPromptResponse>()
        main.post {
            resolver = { allow ->
                result.complete(WebExtension.PermissionPromptResponse(allow, allow, allow))
            }
            _request.value = ExtensionPermissionRequest(
                id = nextId++,
                kind = ExtensionPermissionRequest.Kind.INSTALL,
                extensionId = extension.id.orEmpty(),
                extensionName = extension.metaData?.name ?: extension.id ?: "Extension",
                required = permissions.orEmpty().toList(),
                optional = optionalPermissions.orEmpty().toList(),
                dataCollection = dataCollectionPermissions.orEmpty().toList(),
            )
        }
        return result
    }

    fun askUpdate(
        extension: WebExtension,
        permissions: Array<String>?,
        optionalPermissions: Array<String>?,
        dataCollectionPermissions: Array<String>?,
    ): GeckoResult<AllowOrDeny> = askAllowOrDeny(
        kind = ExtensionPermissionRequest.Kind.UPDATE,
        extension = extension,
        permissions = permissions,
        optionalPermissions = optionalPermissions,
        dataCollectionPermissions = dataCollectionPermissions,
    )

    fun askOptional(
        extension: WebExtension,
        permissions: Array<String>?,
        optionalPermissions: Array<String>?,
        dataCollectionPermissions: Array<String>?,
    ): GeckoResult<AllowOrDeny> = askAllowOrDeny(
        kind = ExtensionPermissionRequest.Kind.OPTIONAL,
        extension = extension,
        permissions = permissions,
        optionalPermissions = optionalPermissions,
        dataCollectionPermissions = dataCollectionPermissions,
    )

    private fun askAllowOrDeny(
        kind: ExtensionPermissionRequest.Kind,
        extension: WebExtension,
        permissions: Array<String>?,
        optionalPermissions: Array<String>?,
        dataCollectionPermissions: Array<String>?,
    ): GeckoResult<AllowOrDeny> {
        val result = GeckoResult<AllowOrDeny>()
        main.post {
            resolver = { allow ->
                result.complete(if (allow) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
            }
            _request.value = ExtensionPermissionRequest(
                id = nextId++,
                kind = kind,
                extensionId = extension.id.orEmpty(),
                extensionName = extension.metaData?.name ?: extension.id ?: "Extension",
                required = permissions.orEmpty().toList(),
                optional = optionalPermissions.orEmpty().toList(),
                dataCollection = dataCollectionPermissions.orEmpty().toList(),
            )
        }
        return result
    }

    fun allow(id: Long) = answer(id, true)

    fun deny(id: Long) = answer(id, false)

    private fun answer(id: Long, allow: Boolean) {
        val current = _request.value ?: return
        if (current.id != id) return
        _request.value = null
        if (!allow) denials += 1
        val pending = resolver
        resolver = null
        main.post { pending?.invoke(allow) }
    }
}

/** Human-readable wording for a WebExtension permission string. */
fun describeExtensionPermission(raw: String): String {
    val permission = raw.trim()
    return when {
        permission == "<all_urls>" -> "Read and change all your data on all websites"
        permission == "http://*/*" || permission == "https://*/*" || permission == "*://*/*" ->
            "Access your data on all websites"
        permission.startsWith("http://") || permission.startsWith("https://") || permission.startsWith("*://") -> {
            val site = permission
                .removePrefix("https://").removePrefix("http://").removePrefix("*://")
                .trimEnd('*', '/')
            if (site.isEmpty()) "Access websites" else "Access your data on $site"
        }
        permission == "tabs" -> "Read your open tabs"
        permission == "storage" -> "Store data on this device"
        permission == "unlimitedStorage" -> "Store unlimited data on this device"
        permission == "webRequest" -> "Observe network requests"
        permission == "webRequestBlocking" -> "Block network requests"
        permission == "webNavigation" -> "Monitor page navigation"
        permission == "privacy" -> "Change privacy settings"
        permission == "alarms" -> "Schedule background tasks"
        permission == "menus" || permission == "contextMenus" -> "Add browser menu items"
        permission == "cookies" -> "Read and modify cookies"
        permission == "downloads" -> "Manage downloads"
        permission == "bookmarks" -> "Read and change bookmarks"
        permission == "history" -> "Read and change browsing history"
        permission == "scripting" -> "Run scripts on pages"
        permission == "notifications" -> "Show notifications"
        permission == "dns" -> "Resolve host names"
        permission == "publicSuffix" -> "Identify site domains"
        permission == "management" -> "Manage other extensions"
        permission == "devtools" -> "Use developer tools"
        permission == "clipboardWrite" -> "Write to the clipboard"
        permission == "clipboardRead" -> "Read the clipboard"
        else -> permission
    }
}

/** Compact one-line permission summary for an installed extension row. */
fun summarizeExtensionPermissions(permissions: List<String>): String {
    val meaningful = permissions.map(::describeExtensionPermission).distinct()
    if (meaningful.isEmpty()) return "No special permissions requested"
    val shown = meaningful.take(3).joinToString(" · ")
    return if (meaningful.size > 3) "$shown · +${meaningful.size - 3} more" else shown
}
