package com.llamatik.app.platform

import platform.Foundation.NSProcessInfo

private const val BYTES_PER_MB = 1_048_576L

actual object DeviceInfo {
    actual fun profile(): DeviceProfile {
        val info = NSProcessInfo.processInfo
        return DeviceProfile(
            kind = DeviceKind.Phone,
            totalRamMb = info.physicalMemory.toLong() / BYTES_PER_MB,
            cores = info.activeProcessorCount.toInt(),
            // Free space is not read on iOS; a download that does not fit fails with its own error.
            freeDiskMb = null,
            // iPhones and iPads share one memory between CPU and GPU, but the system ends apps that use
            // too much of it, which is why a phone gets the smaller share (see ModelChooser).
            unifiedMemory = false,
        )
    }
}
