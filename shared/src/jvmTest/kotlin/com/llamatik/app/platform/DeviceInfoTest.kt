package com.llamatik.app.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DeviceInfoTest {

    @Test
    fun `the desktop profile reads real values from this machine`() {
        val profile = DeviceInfo.profile()
        assertEquals(DeviceKind.Desktop, profile.kind)
        assertTrue((profile.totalRamMb ?: 0) >= 1_024, "memory: ${profile.totalRamMb}")
        assertTrue((profile.cores ?: 0) >= 1)
        assertNotNull(profile.freeDiskMb)
        assertTrue(profile.freeDiskMb!! > 0)
    }
}
