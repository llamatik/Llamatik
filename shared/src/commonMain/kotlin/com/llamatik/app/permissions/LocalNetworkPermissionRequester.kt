package com.llamatik.app.permissions

import androidx.compose.runtime.Composable

/**
 * Platform abstraction for the local network permission (Android 17+ / API 37+), needed for
 * mDNS discovery and for sharing this device on the LAN.
 *
 * - Android: requests ACCESS_LOCAL_NETWORK at runtime on API 37+.
 * - Other platforms / older Android: no-op (always granted).
 */
class LocalNetworkPermissionRequester internal constructor(
    private val requestImpl: (onResult: (granted: Boolean) -> Unit) -> Unit
) {
    fun request(onResult: (granted: Boolean) -> Unit) = requestImpl(onResult)

    fun requestAndRun(onGranted: () -> Unit, onDenied: (() -> Unit)? = null) {
        request { granted -> if (granted) onGranted() else onDenied?.invoke() }
    }
}

@Composable
expect fun rememberLocalNetworkPermissionRequester(): LocalNetworkPermissionRequester
