package com.llamatik.app.feature.chatbot

import com.llamatik.app.feature.chatbot.model.SplitGguf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitGgufTest {

    @Test
    fun `a shard name is taken apart`() {
        val part = SplitGguf.parse("qwen2.5-7b-instruct-q4_k_m-00002-of-00003.gguf")
        assertEquals(SplitGguf.Part("qwen2.5-7b-instruct-q4_k_m", 2, 3), part)
        assertNull(SplitGguf.parse("qwen2.5-1.5b-instruct-q4_k_m.gguf"))
        assertNull(SplitGguf.parse("model-1-of-3.gguf"))
        assertNull(SplitGguf.parse("model-00001-of-00003.bin"))
    }

    @Test
    fun `the file name is read from a download address`() {
        assertEquals(
            "q-00001-of-00002.gguf",
            SplitGguf.fileNameOf("https://huggingface.co/Qwen/X/resolve/main/q-00001-of-00002.gguf?download=true"),
        )
        assertEquals("a.gguf", SplitGguf.fileNameOf("https://example.com/a.gguf#part"))
    }

    @Test
    fun `all shard paths follow from the first one`() {
        assertEquals(
            listOf("/models/Qwen/q-00001-of-00003.gguf", "/models/Qwen/q-00002-of-00003.gguf", "/models/Qwen/q-00003-of-00003.gguf"),
            SplitGguf.shardPaths("/models/Qwen/q-00001-of-00003.gguf"),
        )
        assertEquals(
            listOf("C:\\m\\q-00001-of-00002.gguf", "C:\\m\\q-00002-of-00002.gguf"),
            SplitGguf.shardPaths("C:\\m\\q-00001-of-00002.gguf"),
        )
        // A file that is not a shard is just itself, so this is safe for every model.
        assertEquals(listOf("/models/a.gguf"), SplitGguf.shardPaths("/models/a.gguf"))
    }

    @Test
    fun `a list of addresses is consistent only when it is shards one to N of one model`() {
        fun u(i: Int, n: Int, prefix: String = "q") = "https://h/x/resolve/main/$prefix-0000$i-of-0000$n.gguf?download=true"
        assertTrue(SplitGguf.isConsistent(listOf(u(1, 3), u(2, 3), u(3, 3))))
        assertTrue(SplitGguf.isConsistent(listOf("https://h/x/resolve/main/single.gguf")))
        assertFalse(SplitGguf.isConsistent(emptyList()))
        // Missing a shard, out of order, wrong count, or another model mixed in.
        assertFalse(SplitGguf.isConsistent(listOf(u(1, 3), u(3, 3))))
        assertFalse(SplitGguf.isConsistent(listOf(u(2, 2), u(1, 2))))
        assertFalse(SplitGguf.isConsistent(listOf(u(1, 3), u(2, 3))))
        assertFalse(SplitGguf.isConsistent(listOf(u(1, 2), u(2, 2, prefix = "other"))))
        assertFalse(SplitGguf.isConsistent(listOf(u(1, 2), "https://h/x/resolve/main/plain.gguf")))
    }

    @Test
    fun `a model's folder name is safe to use in a path`() {
        assertEquals("Qwen_2.5_14B_Instruct_Q4_KM", SplitGguf.folderName("Qwen 2.5 14B Instruct Q4 KM"))
        assertEquals("a_b_c", SplitGguf.folderName("a/b\\c"))
        assertTrue(SplitGguf.folderName("x".repeat(200)).length <= 64)
    }
}
