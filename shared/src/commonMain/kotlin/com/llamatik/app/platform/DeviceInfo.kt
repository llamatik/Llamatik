package com.llamatik.app.platform

enum class DeviceKind { Phone, Desktop, Web }

/**
 * What the app can tell about the device, used to pick a model that fits it. Any value the platform
 * cannot read is null and the chooser then assumes a modest device of that kind.
 *
 * @property totalRamMb installed memory; in a browser only an approximation (rounded, capped at 8 GB, and
 *   missing in some browsers).
 * @property freeDiskMb space left for downloads.
 * @property unifiedMemory the GPU shares the main memory (Apple Silicon), so most of the RAM can hold a model.
 */
data class DeviceProfile(
    val kind: DeviceKind,
    val totalRamMb: Long?,
    val cores: Int?,
    val freeDiskMb: Long?,
    val unifiedMemory: Boolean = false,
)

expect object DeviceInfo {
    fun profile(): DeviceProfile
}
