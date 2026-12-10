package com.llamatik.app.feature.deeplink

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class HuggingFaceLinkTest {

    private fun accepted(link: String): HuggingFaceModelImportRequest =
        assertIs<LinkParseResult.Accepted>(HuggingFaceLink.parse(link), link).request

    private fun rejected(link: String): LinkRejection =
        assertIs<LinkParseResult.Rejected>(HuggingFaceLink.parse(link), link).reason

    // ---- what Hugging Face sends (new URL(...).searchParams.set(...) encodes the slash) ----

    @Test
    fun `a link with only the repository`() {
        assertEquals(
            HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF"),
            accepted("llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF"),
        )
    }

    @Test
    fun `a link with the repository and a file`() {
        assertEquals(
            HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf"),
            accepted("llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF&file=Qwen3-4B-Q4_K_M.gguf"),
        )
    }

    @Test
    fun `parameters are percent-decoded`() {
        val request = accepted("llamatik://open_from_hf?model=Qwen%2FQwen3-4B-GGUF&file=Q4_K_M%2Fmodel-Q4_K_M.gguf")
        assertEquals("Qwen/Qwen3-4B-GGUF", request.repositoryId)
        assertEquals("Q4_K_M/model-Q4_K_M.gguf", request.filename)
        // And a plus is a space in a query, which then makes the file name invalid rather than silently altered.
        assertEquals(LinkRejection.InvalidFile, rejected("llamatik://open_from_hf?model=a/b&file=my+model.gguf"))
    }

    @Test
    fun `the order of the parameters, a trailing slash and the letter case of the scheme do not matter`() {
        val expected = HuggingFaceModelImportRequest("a/b", "c.gguf")
        assertEquals(expected, accepted("llamatik://open_from_hf?file=c.gguf&model=a/b"))
        assertEquals(expected, accepted("llamatik://open_from_hf/?model=a/b&file=c.gguf"))
        assertEquals(expected, accepted("LLAMATIK://open_from_hf?model=a/b&file=c.gguf"))
        assertEquals(expected, accepted("  llamatik://open_from_hf?model=a/b&file=c.gguf  "))
    }

    @Test
    fun `an empty file parameter means no file`() {
        assertEquals(HuggingFaceModelImportRequest("a/b", null), accepted("llamatik://open_from_hf?model=a/b&file="))
    }

    // ---- what is refused ----

    @Test
    fun `a missing or empty model`() {
        assertEquals(LinkRejection.MissingModel, rejected("llamatik://open_from_hf"))
        assertEquals(LinkRejection.MissingModel, rejected("llamatik://open_from_hf?file=a.gguf"))
        assertEquals(LinkRejection.MissingModel, rejected("llamatik://open_from_hf?model="))
        assertEquals(LinkRejection.MissingModel, rejected("llamatik://open_from_hf?model=%20%20"))
    }

    @Test
    fun `an invalid repository identifier`() {
        listOf(
            "justaname", "a/b/c", "/b", "a/", "a b/c", "a/b c", "../x", "a/..", "a/b..c", "a--b/c", "-a/b",
            "a/b;rm", "a/b%00", "http://evil.example/x", "a/b?x=1", "a".repeat(100) + "/b",
        ).forEach { model ->
            val encoded = model.replace("%", "%25").replace(" ", "%20").replace("?", "%3F").replace("/", "%2F").replace(";", "%3B")
            val reason = rejected("llamatik://open_from_hf?model=$encoded")
            assertEquals(LinkRejection.InvalidModel, reason, model)
        }
    }

    @Test
    fun `an unsupported scheme or route`() {
        assertEquals(LinkRejection.NotALlamatikLink, rejected("https://open_from_hf?model=a/b"))
        assertEquals(LinkRejection.NotALlamatikLink, rejected("llamatik:open_from_hf?model=a/b"))
        assertEquals(LinkRejection.NotALlamatikLink, rejected("javascript://open_from_hf?model=a/b"))
        assertEquals(LinkRejection.NotALlamatikLink, rejected("file:///etc/passwd"))
        assertEquals(LinkRejection.UnsupportedRoute, rejected("llamatik://other?model=a/b"))
        assertEquals(LinkRejection.UnsupportedRoute, rejected("llamatik://open_from_hf/extra?model=a/b"))
        assertEquals(LinkRejection.UnsupportedRoute, rejected("llamatik://?model=a/b"))
    }

    @Test
    fun `surrounding whitespace from a copy and paste is harmless`() {
        assertEquals(HuggingFaceModelImportRequest("a/b"), accepted("llamatik://open_from_hf?model=a/b\n"))
    }

    @Test
    fun `malformed links never throw`() {
        listOf(
            "", "   ", "llamatik", "llamatik://", "://", "llamatik://open_from_hf?model=%ZZ", "llamatik://open_from_hf?model=%",
            "llamatik://open_from_hf?model=a/b&file=%E0%A4%A", "llamatik://open_from_hf?&&&", "llamatik://open_from_hf?=",
            "llamatik://open_from_hf?model=a/b\nx", "llamatik://open_from_hf?model=a/b&file=\u0000x.gguf", "llamatik://" + "x".repeat(5000),
        ).forEach { link ->
            val result = HuggingFaceLink.parse(link)
            assertIs<LinkParseResult.Rejected>(result, link.take(60))
        }
    }

    @Test
    fun `duplicate and unexpected parameters`() {
        assertEquals(LinkRejection.DuplicateParameter, rejected("llamatik://open_from_hf?model=a/b&model=c/d"))
        assertEquals(LinkRejection.DuplicateParameter, rejected("llamatik://open_from_hf?model=a/b&file=x.gguf&file=y.gguf"))
        assertEquals(LinkRejection.UnexpectedParameter, rejected("llamatik://open_from_hf?model=a/b&url=https://evil.example/x.gguf"))
        assertEquals(LinkRejection.UnexpectedParameter, rejected("llamatik://open_from_hf?model=a/b&path=/etc"))
        assertEquals(LinkRejection.UnexpectedParameter, rejected("llamatik://open_from_hf?model=a/b&Model=c/d"))
    }

    @Test
    fun `file names that try to leave the repository or point somewhere else`() {
        listOf(
            "../x.gguf", "a/../x.gguf", "a/./x.gguf", "/etc/passwd.gguf", "a//x.gguf", "a/x.gguf/", "..\\x.gguf",
            "a\\x.gguf", "C:\\x.gguf", "https://evil.example/x.gguf", "x.gguf;rm -rf", "x.gguf|cat", "a:b.gguf", "x..gguf",
            "a".repeat(300) + ".gguf",
        ).forEach { file ->
            val encoded = file.replace("%", "%25").replace("\\", "%5C").replace("/", "%2F").replace(":", "%3A")
                .replace(";", "%3B").replace("|", "%7C").replace(" ", "%20")
            assertEquals(LinkRejection.InvalidFile, rejected("llamatik://open_from_hf?model=a/b&file=$encoded"), file)
        }
    }

    @Test
    fun `only gguf files are accepted`() {
        assertEquals(LinkRejection.UnsupportedFileFormat, rejected("llamatik://open_from_hf?model=a/b&file=model.safetensors"))
        assertEquals(LinkRejection.UnsupportedFileFormat, rejected("llamatik://open_from_hf?model=a/b&file=model.bin"))
        assertEquals(LinkRejection.UnsupportedFileFormat, rejected("llamatik://open_from_hf?model=a/b&file=model"))
        assertEquals("M.GGUF", accepted("llamatik://open_from_hf?model=a/b&file=M.GGUF").filename)
    }

    @Test
    fun `a fragment is ignored`() {
        assertEquals(HuggingFaceModelImportRequest("a/b"), accepted("llamatik://open_from_hf?model=a/b#section"))
    }

    @Test
    fun `repository ids and file paths`() {
        assertEquals(true, HuggingFaceLink.isValidRepositoryId("unsloth/Qwen3-4B-Instruct-2507-GGUF"))
        assertEquals(true, HuggingFaceLink.isSafeFilePath("UD-Q4_K_XL/Qwen3-30B-A3B-UD-Q4_K_XL-00001-of-00003.gguf"))
        assertEquals(false, HuggingFaceLink.isSafeFilePath(""))
        assertEquals(false, HuggingFaceLink.isValidRepositoryId(""))
    }
}
