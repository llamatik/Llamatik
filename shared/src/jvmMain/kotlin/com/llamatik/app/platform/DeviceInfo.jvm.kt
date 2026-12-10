package com.llamatik.app.platform

import java.io.File
import java.lang.management.ManagementFactory

private const val BYTES_PER_MB = 1_048_576L

actual object DeviceInfo {
    actual fun profile(): DeviceProfile {
        val os = System.getProperty("os.name").orEmpty()
        val arch = System.getProperty("os.arch").orEmpty()
        val appleSilicon = os.startsWith("Mac", ignoreCase = true) && (arch == "aarch64" || arch == "arm64")
        return DeviceProfile(
            kind = DeviceKind.Desktop,
            totalRamMb = runCatching {
                (ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean)
                    .totalMemorySize / BYTES_PER_MB
            }.getOrNull(),
            cores = Runtime.getRuntime().availableProcessors(),
            freeDiskMb = runCatching { File(System.getProperty("user.home")).usableSpace / BYTES_PER_MB }.getOrNull(),
            // Apple Silicon GPUs use the same memory as the CPU.
            unifiedMemory = appleSilicon,
        )
    }
}
