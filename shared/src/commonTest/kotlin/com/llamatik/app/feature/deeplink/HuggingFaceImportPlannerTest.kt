package com.llamatik.app.feature.deeplink

import com.llamatik.app.feature.chatbot.model.ModelCategory
import com.llamatik.app.platform.DeviceKind
import com.llamatik.app.platform.DeviceProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HuggingFaceImportPlannerTest {

    private fun mb(n: Int) = n * 1_000_000L

    private fun repository(
        files: List<HuggingFaceFile>,
        pipelineTag: String? = "text-generation",
    ) = HuggingFaceRepository(
        id = "Qwen/Qwen3-4B-GGUF", pipelineTag = pipelineTag, license = "apache-2.0", architecture = "qwen3",
        parameterCount = 4_000_000_000L, contextLength = 32768, downloads = 10, description = "A model.", files = files,
    )

    private val quantizations = listOf(
        HuggingFaceFile("README.md", 5_000),
        HuggingFaceFile("Qwen3-4B-Q2_K.gguf", mb(1_600)),
        HuggingFaceFile("Qwen3-4B-Q4_K_M.gguf", mb(2_500)),
        HuggingFaceFile("Qwen3-4B-Q5_K_M.gguf", mb(2_900)),
        HuggingFaceFile("Qwen3-4B-Q8_0.gguf", mb(4_300)),
        HuggingFaceFile("Qwen3-4B-f16.gguf", mb(8_000)),
        HuggingFaceFile("mmproj-Qwen3-4B-F16.gguf", mb(600)),
        HuggingFaceFile("imatrix.gguf", mb(5)),
    )

    private fun device(ramGb: Int, kind: DeviceKind = DeviceKind.Desktop, unified: Boolean = false, disk: Long? = 500_000) =
        DeviceProfile(kind, ramGb * 1024L, cores = 8, freeDiskMb = disk, unifiedMemory = unified)

    private fun ready(plan: ImportPlan) = assertIs<ImportPlan.Ready>(plan)
    private fun rejected(plan: ImportPlan) = assertIs<ImportPlan.Rejected>(plan)

    // ---- repository resolution and file selection ----

    @Test
    fun `a repository with several quantizations offers them, smallest first, without projectors or matrices`() {
        val plan = ready(HuggingFaceImportPlanner.plan(repository(quantizations), HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF"), device(16)))
        assertEquals(
            listOf("Qwen3-4B-Q2_K.gguf", "Qwen3-4B-Q4_K_M.gguf", "Qwen3-4B-Q5_K_M.gguf", "Qwen3-4B-Q8_0.gguf", "Qwen3-4B-f16.gguf"),
            plan.options.map { it.path },
        )
        assertEquals(listOf("Q2_K", "Q4_K_M", "Q5_K_M", "Q8_0", "F16"), plan.options.map { it.quantization })
        assertEquals(ModelCategory.Generate, plan.category)
        assertFalse(plan.fileWasRequested)
    }

    @Test
    fun `with no file in the link the usual balance of size and quality is suggested, and it must fit`() {
        // A 16 GB desktop offers 8 GB: Q4_K_M (2.5 GB) fits and is preferred over larger quantizations.
        assertEquals("Qwen3-4B-Q4_K_M.gguf", ready(HuggingFaceImportPlanner.plan(repository(quantizations), HuggingFaceModelImportRequest("a/b"), device(16))).selectedPath)

        // A 4 GB phone offers 1.4 GB: nothing fits, so the smallest is suggested and flagged.
        val small = ready(HuggingFaceImportPlanner.plan(repository(quantizations), HuggingFaceModelImportRequest("a/b"), device(4, DeviceKind.Phone)))
        assertEquals("Qwen3-4B-Q2_K.gguf", small.selectedPath)
        assertTrue(small.options.all { it.fits == false })

        // An 8 GB desktop offers 4 GB: Q2, Q4 and Q5 fit, Q8 (needs 5.2 GB) and F16 do not, and neither is suggested.
        val mid = ready(HuggingFaceImportPlanner.plan(repository(quantizations), HuggingFaceModelImportRequest("a/b"), device(8)))
        assertEquals(listOf(true, true, true, false, false), mid.options.map { it.fits == true })
        assertEquals("Qwen3-4B-Q4_K_M.gguf", mid.selectedPath)
    }

    @Test
    fun `a file named in the link is the selection, and the link is only confirmed`() {
        val plan = ready(HuggingFaceImportPlanner.plan(repository(quantizations), HuggingFaceModelImportRequest("a/b", "Qwen3-4B-Q8_0.gguf"), device(16)))
        assertEquals("Qwen3-4B-Q8_0.gguf", plan.selectedPath)
        assertTrue(plan.fileWasRequested)
    }

    @Test
    fun `a file in a subfolder is matched by its full path`() {
        val files = listOf(HuggingFaceFile("Q4_K_M/model-Q4_K_M.gguf", mb(2_000)), HuggingFaceFile("Q8_0/model-Q8_0.gguf", mb(3_000)))
        val plan = ready(HuggingFaceImportPlanner.plan(repository(files), HuggingFaceModelImportRequest("a/b", "Q8_0/model-Q8_0.gguf"), device(16)))
        assertEquals("Q8_0/model-Q8_0.gguf", plan.selectedPath)
        // The bare name is not the path, so it is not found.
        assertEquals(
            ImportRejection.FileNotFound,
            rejected(HuggingFaceImportPlanner.plan(repository(files), HuggingFaceModelImportRequest("a/b", "model-Q8_0.gguf"), device(16))).reason,
        )
    }

    // ---- what is refused, and why ----

    @Test
    fun `a requested file that is not in the repository`() {
        val result = rejected(HuggingFaceImportPlanner.plan(repository(quantizations), HuggingFaceModelImportRequest("a/b", "Missing-Q4.gguf"), device(16)))
        assertEquals(ImportRejection.FileNotFound, result.reason)
        assertEquals("Missing-Q4.gguf", result.detail)
    }

    @Test
    fun `a requested file that is there but cannot be run on its own`() {
        listOf("mmproj-Qwen3-4B-F16.gguf", "imatrix.gguf").forEach { file ->
            assertEquals(
                ImportRejection.FileNotSupported,
                rejected(HuggingFaceImportPlanner.plan(repository(quantizations), HuggingFaceModelImportRequest("a/b", file), device(16))).reason,
                file,
            )
        }
    }

    @Test
    fun `a repository without GGUF files`() {
        val files = listOf(HuggingFaceFile("model.safetensors", mb(8_000)), HuggingFaceFile("config.json", 100))
        assertEquals(ImportRejection.NoGgufFiles, rejected(HuggingFaceImportPlanner.plan(repository(files), HuggingFaceModelImportRequest("a/b"), device(16))).reason)
        // Only projectors: also nothing to run.
        val projectorOnly = listOf(HuggingFaceFile("mmproj-x.gguf", mb(500)))
        assertEquals(ImportRejection.NoGgufFiles, rejected(HuggingFaceImportPlanner.plan(repository(projectorOnly), HuggingFaceModelImportRequest("a/b"), device(16))).reason)
    }

    @Test
    fun `image video and speech models are recognised and not imported yet`() {
        listOf("text-to-image", "text-to-video", "automatic-speech-recognition", "text-to-speech").forEach { tag ->
            assertEquals(
                ImportRejection.UnsupportedKind,
                rejected(HuggingFaceImportPlanner.plan(repository(quantizations, pipelineTag = tag), HuggingFaceModelImportRequest("a/b"), device(16))).reason,
                tag,
            )
        }
    }

    @Test
    fun `embedding models are imported as embedding models`() {
        val plan = ready(HuggingFaceImportPlanner.plan(repository(quantizations, pipelineTag = "feature-extraction"), HuggingFaceModelImportRequest("a/b"), device(16)))
        assertEquals(ModelCategory.Embed, plan.category)
        assertEquals(ModelCategory.Generate, HuggingFaceImportPlanner.categoryFor(null))
    }

    // ---- split models ----

    private val split = listOf(
        HuggingFaceFile("Q4_K_M/m-Q4_K_M-00001-of-00003.gguf", mb(4_000)),
        HuggingFaceFile("Q4_K_M/m-Q4_K_M-00002-of-00003.gguf", mb(4_000)),
        HuggingFaceFile("Q4_K_M/m-Q4_K_M-00003-of-00003.gguf", mb(1_000)),
        HuggingFaceFile("m-Q2_K.gguf", mb(3_000)),
    )

    @Test
    fun `the shards of a split model are one option, with their total size`() {
        val plan = ready(HuggingFaceImportPlanner.plan(repository(split), HuggingFaceModelImportRequest("a/b"), device(32, unified = true)))
        assertEquals(listOf("m-Q2_K.gguf", "Q4_K_M/m-Q4_K_M-00001-of-00003.gguf"), plan.options.map { it.path })
        val option = plan.options.last()
        assertTrue(option.isSplit)
        assertEquals(3, option.files.size)
        assertEquals(9_000, option.sizeMb)
        assertEquals("Q4_K_M", option.quantization)
    }

    @Test
    fun `asking for any shard selects the whole split model`() {
        val plan = ready(HuggingFaceImportPlanner.plan(repository(split), HuggingFaceModelImportRequest("a/b", "Q4_K_M/m-Q4_K_M-00002-of-00003.gguf"), device(32, unified = true)))
        assertEquals("Q4_K_M/m-Q4_K_M-00001-of-00003.gguf", plan.selectedPath)
    }

    @Test
    fun `a split model with a shard missing is not offered, and asking for it says why`() {
        val incomplete = split.filterNot { it.path.contains("00002") }
        val plan = ready(HuggingFaceImportPlanner.plan(repository(incomplete), HuggingFaceModelImportRequest("a/b"), device(32, unified = true)))
        assertEquals(listOf("m-Q2_K.gguf"), plan.options.map { it.path })
        assertEquals(
            ImportRejection.FileNotSupported,
            rejected(HuggingFaceImportPlanner.plan(repository(incomplete), HuggingFaceModelImportRequest("a/b", "Q4_K_M/m-Q4_K_M-00001-of-00003.gguf"), device(32, unified = true))).reason,
        )
    }

    // ---- reading the quantization out of a file name ----

    @Test
    fun `the quantization is read from the name`() {
        assertEquals("Q4_K_M", HuggingFaceImportPlanner.quantizationOf("Qwen3-4B-Q4_K_M.gguf"))
        assertEquals("IQ3_XXS", HuggingFaceImportPlanner.quantizationOf("model.IQ3_XXS.gguf"))
        assertEquals("Q8_0", HuggingFaceImportPlanner.quantizationOf("model-q8_0.gguf"))
        assertEquals("BF16", HuggingFaceImportPlanner.quantizationOf("model-BF16.gguf"))
        assertEquals("F16", HuggingFaceImportPlanner.quantizationOf("model-f16.gguf"))
        assertNull(HuggingFaceImportPlanner.quantizationOf("model.gguf"))
        assertNull(HuggingFaceImportPlanner.quantizationOf("Llama-3Q-chat.gguf"))
    }
}
