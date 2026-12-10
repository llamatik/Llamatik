package com.llamatik.app.feature.chatbot

import com.llamatik.app.feature.chatbot.model.AgentSupport
import com.llamatik.app.feature.chatbot.model.SplitGguf
import com.llamatik.app.feature.chatbot.model.allFiles
import com.llamatik.app.feature.chatbot.model.isSplit
import com.llamatik.app.feature.chatbot.model.rememberedFirst
import com.llamatik.app.feature.chatbot.repositories.ModelsRepository
import com.llamatik.app.platform.ServiceClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ModelCatalogTest {

    private val models = ModelsRepository(ServiceClient).getDefaultGenerateModels()

    @Test
    fun `names and urls are unique and usable`() {
        // The name is the key the saved file path is stored under, so a clash would mix up two models.
        assertEquals(models.size, models.map { it.name }.toSet().size)
        assertEquals(models.size, models.map { it.url }.toSet().size)
        models.forEach { assertTrue(it.url.startsWith("https://huggingface.co/"), it.name) }
    }

    @Test
    fun `every text model says whether it works as the agent`() {
        models.forEach { assertNotNull(it.agentSupport, "${it.name} has no agent rating") }
    }

    @Test
    fun `models too compressed or answering in an unreadable form are not suited to the agent`() {
        fun rating(name: String) = models.first { it.name == name }.agentSupport
        // Q2 is too lossy to keep a strict JSON format.
        models.filter { it.name.contains("Q2", ignoreCase = true) }
            .forEach { assertEquals(AgentSupport.NotSuitable, it.agentSupport, it.name) }
        // Qwen 3 starts with a reasoning block the agent cannot read yet.
        assertEquals(AgentSupport.NotSuitable, rating("Qwen 3 1.7B Q8"))
        // The Qwen 2.5 Instruct models answer directly.
        assertEquals(AgentSupport.Recommended, rating("Qwen 2.5 7B Instruct Q4 KM"))
        assertEquals(AgentSupport.Basic, rating("Qwen 2.5 1.5B Instruct Q8_0"))
        assertEquals(AgentSupport.Basic, rating("Qwen 2.5 1.5B Instruct Q4 KM"))
    }

    @Test
    fun `new models were added after the existing ones so startup keeps loading the same model`() {
        // The model loaded at start is the first downloaded one in this order.
        assertEquals("Gemma 3 1B Instruct Q4 KM", models.first().name)
        assertEquals(
            listOf(
                "Qwen 2.5 1.5B Instruct Q8_0", "Qwen 2.5 1.5B Instruct Q4 KM",
                "Qwen 3 4B Instruct 2507 Q4 KM", "Qwen 2.5 7B Instruct Q4 KM", "Qwen 2.5 14B Instruct Q4 KM",
                "Qwen 3 30B A3B Instruct 2507 Q4 KM",
            ),
            models.takeLast(6).map { it.name },
        )
    }

    @Test
    fun `no model in the catalog has a license that forbids commercial use`() {
        // The Qwen 2.5 3B model (Qwen Research License) was removed for that reason.
        assertTrue(models.none { it.restrictedLicense })
        assertTrue(models.none { it.name.contains("3B Instruct Q4 KM") })
        models.takeLast(6).forEach { assertEquals("Apache-2.0", it.license, it.name) }
    }

    @Test
    fun `a model made of several files lists them as shards one to N, with sizes that add up`() {
        val split = models.filter { it.isSplit }
        assertEquals(listOf("Qwen 2.5 7B Instruct Q4 KM", "Qwen 2.5 14B Instruct Q4 KM"), split.map { it.name })
        split.forEach { model ->
            val urls = model.allFiles.map { it.url }
            assertTrue(SplitGguf.isConsistent(urls), model.name)
            assertTrue(SplitGguf.parse(SplitGguf.fileNameOf(model.url))?.index == 1, "${model.name}: url must be the first shard")
            assertEquals(model.sizeMb, model.allFiles.sumOf { it.sizeMb }, model.name)
            assertTrue(model.allFiles.all { it.sizeMb > 0 }, model.name)
        }
        // Single-file models are not split.
        assertTrue(models.filter { !it.isSplit }.all { it.extraFiles.isEmpty() })
    }

    @Test
    fun `the model loaded last time is loaded first after a restart`() {
        // Gemma is first in the catalog, so without this a chosen Qwen model was replaced by it at every start.
        val ordered = models.rememberedFirst("Qwen 2.5 7B Instruct Q4 KM")
        assertEquals("Qwen 2.5 7B Instruct Q4 KM", ordered.first().name)
        assertEquals(models.size, ordered.size)
        assertEquals(models.map { it.name }.toSet(), ordered.map { it.name }.toSet())
        // The rest keep their order.
        assertEquals(models.map { it.name }.filter { it != "Qwen 2.5 7B Instruct Q4 KM" }, ordered.drop(1).map { it.name })
    }

    @Test
    fun `without a remembered model, or one that is gone, the catalog order is used`() {
        assertEquals(models, models.rememberedFirst(null))
        assertEquals(models, models.rememberedFirst(""))
        assertEquals(models, models.rememberedFirst("A model that was deleted"))
    }
}
