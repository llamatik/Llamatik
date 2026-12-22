package com.llamatik.app.permissions

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

private const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
private const val ANDROID_17_API = 37

@Composable
actual fun rememberLocalNetworkPermissionRequester(): LocalNetworkPermissionRequester {
    val context = LocalContext.current
    var pendingResult by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pendingResult?.invoke(granted)
        pendingResult = null
    }

    return remember {
        LocalNetworkPermissionRequester { onResult ->
            if (Build.VERSION.SDK_INT < ANDROID_17_API) {
                onResult(true)
                return@LocalNetworkPermissionRequester
            }
            val granted = ContextCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) ==
                PackageManager.PERMISSION_GRANTED
            if (granted) {
                onResult(true)
            } else {
                pendingResult = onResult
                launcher.launch(ACCESS_LOCAL_NETWORK)
            }
        }
    }
}
