package com.tara.browser.ui

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A website permission question waiting for the user's answer. */
data class SitePermissionRequest(
    val id: Long,
    val host: String,
    val kind: Kind,
) {
    enum class Kind {
        LOCATION,
        NOTIFICATIONS,
        CAMERA,
        MICROPHONE,
        CAMERA_AND_MICROPHONE,
    }

    val question: String
        get() = when (kind) {
            Kind.LOCATION -> "Allow $host to know your location?"
            Kind.NOTIFICATIONS -> "Allow $host to send you notifications?"
            Kind.CAMERA -> "Allow $host to use your camera?"
            Kind.MICROPHONE -> "Allow $host to use your microphone?"
            Kind.CAMERA_AND_MICROPHONE -> "Allow $host to use your camera and microphone?"
        }
}

/**
 * Firefox-style website permission prompts: Gecko asks, this center parks the
 * request for a Compose Allow / Don't allow dialog, then hands the answer back
 * (and the caller requests the matching Android runtime permission).
 */
object SitePermissionCenter {
    private val main = Handler(Looper.getMainLooper())
    private var nextId = 1L
    private var resolver: ((Boolean) -> Unit)? = null

    private val _request = MutableStateFlow<SitePermissionRequest?>(null)
    val request: StateFlow<SitePermissionRequest?> = _request.asStateFlow()

    fun ask(
        host: String,
        kind: SitePermissionRequest.Kind,
        onDecision: (Boolean) -> Unit,
    ) {
        main.post {
            // A new prompt supersedes any stale unanswered one.
            resolver?.invoke(false)
            resolver = onDecision
            _request.value = SitePermissionRequest(
                id = nextId++,
                host = host.ifBlank { "This site" },
                kind = kind,
            )
        }
    }

    fun allow(id: Long) = answer(id, true)

    fun deny(id: Long) = answer(id, false)

    private fun answer(id: Long, allow: Boolean) {
        val current = _request.value ?: return
        if (current.id != id) return
        _request.value = null
        val pending = resolver
        resolver = null
        main.post { pending?.invoke(allow) }
    }
}

/**
 * Small bridge between GeckoView delegates (which run on the main thread) and
 * the Activity's runtime-permission launcher registered in MainActivity.
 */
object RuntimePermissions {
    private var launch: ((List<String>) -> Unit)? = null
    private var pending: ((Boolean) -> Unit)? = null

    fun attach(launcher: (List<String>) -> Unit) {
        launch = launcher
    }

    fun detach() {
        launch = null
        pending = null
    }

    fun onResult(results: Map<String, Boolean>) {
        val callback = pending
        pending = null
        callback?.invoke(results.values.any { it })
    }

    /** Asks Android for [permissions]; [onResult] receives true when granted. */
    fun request(permissions: List<String>, onResult: (Boolean) -> Unit) {
        if (permissions.isEmpty()) {
            onResult(true)
            return
        }
        val launcher = launch
        if (launcher == null) {
            onResult(false)
            return
        }
        pending = onResult
        launcher(permissions)
    }

    fun granted(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
