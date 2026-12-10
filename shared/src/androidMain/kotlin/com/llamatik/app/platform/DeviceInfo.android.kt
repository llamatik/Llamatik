package com.llamatik.app.platform

import android.os.Environment
import android.os.StatFs
import java.io.File

private const val BYTES_PER_MB = 1_048_576L

actual object DeviceInfo {
    actual fun profile(): DeviceProfile = DeviceProfile(
        kind = DeviceKind.Phone,
        totalRamMb = totalRamMb(),
        cores = Runtime.getRuntime().availableProcessors(),
        freeDiskMb = runCatching { StatFs(Environment.getDataDirectory().path).availableBytes / BYTES_PER_MB }.getOrNull(),
        unifiedMemory = false,
    )

    /** `MemTotal` from /proc/meminfo (in kB), which needs no Context. */
    private fun totalRamMb(): Long? = runCatching {
        File("/proc/meminfo").useLines { lines ->
            lines.firstOrNull { it.startsWith("MemTotal:") }
                ?.let { Regex("""\d+""").find(it)?.value?.toLong() }
                ?.div(1024)
        }
    }.getOrNull()
}
