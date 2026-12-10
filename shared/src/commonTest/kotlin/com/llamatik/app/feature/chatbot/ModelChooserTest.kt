package com.llamatik.app.feature.chatbot

import com.llamatik.app.feature.chatbot.model.AgentSupport
import com.llamatik.app.feature.chatbot.model.ModelChooser
import com.llamatik.app.feature.chatbot.repositories.ModelsRepository
import com.llamatik.app.platform.DeviceKind
import com.llamatik.app.platform.DeviceProfile
import com.llamatik.app.platform.ServiceClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ModelChooserTest {

    private val models = ModelsRepository(ServiceClient).getDefaultGenerateModels()

    private fun phone(gb: Int) = DeviceProfile(DeviceKind.Phone, gb * 1024L, cores = 8, freeDiskMb = 100_000)
    private fun desktop(gb: Int, unified: Boolean = false, disk: Long? = 500_000) =
        DeviceProfile(DeviceKind.Desktop, gb * 1024L, cores = 8, freeDiskMb = disk, unifiedMemory = unified)

    private fun pick(profile: DeviceProfile) = ModelChooser.recommend(profile, models)?.model?.name

    @Test
    fun `phones get a model sized to their memory`() {
        assertEquals("Gemma 3 1B Instruct Q4 KM", pick(phone(4)))
        assertEquals("Qwen 2.5 1.5B Instruct Q4 KM", pick(phone(6)))
        assertEquals("Qwen 2.5 1.5B Instruct Q8_0", pick(phone(8)))
        assertEquals("Qwen 3 4B Instruct 2507 Q4 KM", pick(phone(12)))
        // A 16 GB phone offers 35% of its memory, 5.7 GB, which just takes the 7B model (it needs 5.65 GB).
        assertEquals("Qwen 2.5 7B Instruct Q4 KM", pick(phone(16)))
    }

    @Test
    fun `desktops get larger models, and Apple Silicon can use more of its memory`() {
        assertEquals("Qwen 3 4B Instruct 2507 Q4 KM", pick(desktop(8)))
        assertEquals("Qwen 2.5 7B Instruct Q4 KM", pick(desktop(16)))
        assertEquals("Qwen 2.5 7B Instruct Q4 KM", pick(desktop(16, unified = true)))
        // 18 GB: half is 9 GB, enough for the 7B model but not the 14B (10.4 GB); 60% is 10.8 GB, enough for it.
        assertEquals("Qwen 2.5 7B Instruct Q4 KM", pick(desktop(18)))
        assertEquals("Qwen 2.5 14B Instruct Q4 KM", pick(desktop(18, unified = true)))
        assertEquals("Qwen 2.5 14B Instruct Q4 KM", pick(desktop(32, unified = true)))
        assertEquals("Qwen 3 30B A3B Instruct 2507 Q4 KM", pick(desktop(64, unified = true)))
    }

    @Test
    fun `a browser is kept modest`() {
        val web = DeviceProfile(DeviceKind.Web, totalRamMb = 8 * 1024L, cores = 8, freeDiskMb = null)
        assertEquals("Qwen 2.5 1.5B Instruct Q4 KM", pick(web))
        // Whatever the browser says it has, the ceiling holds.
        assertTrue(ModelChooser.budgetMb(web.copy(totalRamMb = 64 * 1024L)) <= 2_500)
    }

    @Test
    fun `free disk space limits the choice`() {
        // 64 GB of unified memory would take the 30B model, but only 10 GB of disk is free.
        assertEquals("Qwen 2.5 7B Instruct Q4 KM", pick(desktop(64, unified = true, disk = 10_240)))
    }

    @Test
    fun `unknown memory is treated as a modest device of that kind`() {
        assertEquals("Gemma 3 1B Instruct Q4 KM", pick(DeviceProfile(DeviceKind.Phone, null, null, null)))
        assertEquals("Qwen 3 4B Instruct 2507 Q4 KM", pick(DeviceProfile(DeviceKind.Desktop, null, null, null)))
    }

    @Test
    fun `something is still offered when nothing fits, and it says so`() {
        val tiny = ModelChooser.recommend(phone(2), models)
        assertNotNull(tiny)
        assertFalse(tiny.fits)
        // The smallest candidate, not the largest.
        assertEquals("Gemma 3 1B Instruct Q4 KM", tiny.model.name)
    }

    @Test
    fun `models that cannot be a default are never chosen`() {
        val everything = listOf(phone(2), phone(16), desktop(8), desktop(64, unified = true))
            .flatMap { ModelChooser.rank(it, models) }.map { it.model }
        // The 3B model has a non-commercial license; the others are too weak or are not text models.
        assertFalse(everything.any { it.restrictedLicense })
        assertFalse(everything.any { it.agentSupport == AgentSupport.NotSuitable })
        assertFalse(everything.any { it.mmprojUrl != null || it.sdCapability != null })
        assertTrue(models.any { it.restrictedLicense }, "the restricted model must still be in the catalog")
    }

    @Test
    fun `a model that fits is always ranked before one that does not`() {
        listOf(phone(4), phone(8), desktop(16), desktop(64, unified = true)).forEach { profile ->
            val ranked = ModelChooser.rank(profile, models)
            val firstTooBig = ranked.indexOfFirst { !it.fits }
            if (firstTooBig >= 0) assertTrue(ranked.drop(firstTooBig).none { it.fits }, "$profile")
        }
    }

    @Test
    fun `the estimate follows the canirun formula`() {
        // File size plus 10%, plus half a gigabyte for the runtime.
        val seven = models.first { it.name == "Qwen 2.5 7B Instruct Q4 KM" }
        assertEquals((4683 * 1.1).toLong() + 500, ModelChooser.requiredMb(seven))
    }
}
