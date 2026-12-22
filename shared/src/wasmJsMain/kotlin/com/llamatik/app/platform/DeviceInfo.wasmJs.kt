package com.llamatik.app.platform

private const val MB_PER_GB = 1024L

/** `navigator.deviceMemory`: gigabytes, rounded down to a power of two and capped at 8; 0 when not offered. */
private fun deviceMemoryGb(): Double =
    js("(typeof navigator !== 'undefined' && navigator.deviceMemory) ? navigator.deviceMemory : 0")

private fun hardwareConcurrency(): Int =
    js("(typeof navigator !== 'undefined' && navigator.hardwareConcurrency) ? navigator.hardwareConcurrency : 0")

actual object DeviceInfo {
    actual fun profile(): DeviceProfile {
        val memoryGb = deviceMemoryGb()
        val cores = hardwareConcurrency()
        return DeviceProfile(
            kind = DeviceKind.Web,
            totalRamMb = if (memoryGb > 0) (memoryGb * MB_PER_GB).toLong() else null,
            cores = cores.takeIf { it > 0 },
            freeDiskMb = null,
        )
    }
}
