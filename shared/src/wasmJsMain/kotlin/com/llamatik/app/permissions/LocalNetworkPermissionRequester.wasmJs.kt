package com.llamatik.app.permissions

import androidx.compose.runtime.Composable

@Composable
actual fun rememberLocalNetworkPermissionRequester(): LocalNetworkPermissionRequester {
    return LocalNetworkPermissionRequester { onResult -> onResult(true) }
}
