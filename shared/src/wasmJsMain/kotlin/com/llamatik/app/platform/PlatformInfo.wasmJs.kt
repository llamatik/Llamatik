package com.llamatik.app.platform

actual object PlatformInfo {
        actual val deviceName: String = "Web browser"
    actual val isWasm: Boolean = true
    actual val isMobile: Boolean = false
}