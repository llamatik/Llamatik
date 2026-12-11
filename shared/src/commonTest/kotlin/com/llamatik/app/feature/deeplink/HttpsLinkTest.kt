package com.llamatik.app.feature.deeplink

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The canonical `https://www.llamatik.com/open_from_hf` link, which Hugging Face's Local Apps entry sends. */
class HttpsLinkTest {

    private val base = "https://www.llamatik.com/open_from_hf"

    private fun accepted(link: String): HuggingFaceModelImportRequest =
        assertIs<LinkParseResult.Accepted>(HuggingFaceLink.parse(link), link).request

    private fun rejected(link: String): LinkRejection =
        assertIs<LinkParseResult.Rejected>(HuggingFaceLink.parse(link), link).reason

    @Test
    fun `a link with only the repository`() {
        assertEquals(HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF"), accepted("$base?model=Qwen/Qwen3-4B-GGUF"))
    }

    @Test
    fun `a link with the repository and a file`() {
        assertEquals(
            HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf"),
            accepted("$base?model=Qwen/Qwen3-4B-GGUF&file=Qwen3-4B-Q4_K_M.gguf"),
        )
    }

    @Test
    fun `what Hugging Face sends, with the slashes encoded, is decoded`() {
        assertEquals(
            HuggingFaceModelImportRequest("unsloth/Qwen3-4B-GGUF", "Q4_K_M/model.gguf"),
            accepted("$base?model=unsloth%2FQwen3-4B-GGUF&file=Q4_K_M%2Fmodel.gguf"),
        )
    }

    @Test
    fun `the host may be written in any letter case, a fragment is ignored`() {
        assertEquals(
            HuggingFaceModelImportRequest("a/b"),
            accepted("HTTPS://WWW.Llamatik.COM/open_from_hf?model=a/b#top"),
        )
    }

    @Test
    fun `only the exact host is trusted`() {
        // The apex domain has no verified association, and look-alikes must never be taken.
        listOf(
            "https://llamatik.com/open_from_hf?model=a/b",
            "https://evil.example/open_from_hf?model=a/b",
            "https://www.llamatik.com.evil.example/open_from_hf?model=a/b",
            "https://evil.example/www.llamatik.com/open_from_hf?model=a/b",
            "https://docs.llamatik.com/open_from_hf?model=a/b",
            "https://www.llamatik.com:8443/open_from_hf?model=a/b",
            "https://user@www.llamatik.com/open_from_hf?model=a/b",
            "https://www.llamatik.com@evil.example/open_from_hf?model=a/b",
        ).forEach { assertEquals(LinkRejection.NotALlamatikLink, rejected(it), it) }
    }

    @Test
    fun `only http s with the exact scheme is trusted`() {
        assertEquals(LinkRejection.NotALlamatikLink, rejected("http://www.llamatik.com/open_from_hf?model=a/b"))
        assertEquals(LinkRejection.NotALlamatikLink, rejected("ftp://www.llamatik.com/open_from_hf?model=a/b"))
        assertEquals(LinkRejection.NotALlamatikLink, rejected("javascript://www.llamatik.com/open_from_hf?model=a/b"))
    }

    @Test
    fun `only the exact path is supported`() {
        listOf(
            "https://www.llamatik.com/?model=a/b",
            "https://www.llamatik.com?model=a/b",
            "https://www.llamatik.com/open_from_hf/?model=a/b",
            "https://www.llamatik.com/open_from_hf/extra?model=a/b",
            "https://www.llamatik.com/OPEN_FROM_HF?model=a/b",
            "https://www.llamatik.com/open%5Ffrom_hf?model=a/b",
            "https://www.llamatik.com/download?model=a/b",
            "https://www.llamatik.com/../open_from_hf?model=a/b",
            "https://www.llamatik.com/x/open_from_hf?model=a/b",
        ).forEach { assertEquals(LinkRejection.UnsupportedRoute, rejected(it), it) }
    }

    @Test
    fun `the same rules apply to the parameters as for the custom scheme`() {
        assertEquals(LinkRejection.MissingModel, rejected(base))
        assertEquals(LinkRejection.MissingModel, rejected("$base?file=x.gguf"))
        assertEquals(LinkRejection.InvalidModel, rejected("$base?model=not-a-repo"))
        assertEquals(LinkRejection.InvalidModel, rejected("$base?model=../etc/passwd"))
        assertEquals(LinkRejection.DuplicateParameter, rejected("$base?model=a/b&model=c/d"))
        assertEquals(LinkRejection.UnexpectedParameter, rejected("$base?model=a/b&url=https://evil.example/x.gguf"))
        assertEquals(LinkRejection.InvalidFile, rejected("$base?model=a/b&file=../../x.gguf"))
        assertEquals(LinkRejection.InvalidFile, rejected("$base?model=a/b&file=%2Fetc%2Fx.gguf"))
        assertEquals(LinkRejection.UnsupportedFileFormat, rejected("$base?model=a/b&file=model.bin"))
        assertEquals(LinkRejection.Malformed, rejected("$base?model=%ZZ"))
    }

    @Test
    fun `very long and odd links never throw`() {
        assertEquals(LinkRejection.Malformed, rejected("$base?model=a/b&file=" + "a".repeat(3000) + ".gguf"))
        assertEquals(LinkRejection.Malformed, rejected("$base?model=a/b\u0000"))
        assertEquals(LinkRejection.NotALlamatikLink, rejected("https:/www.llamatik.com/open_from_hf?model=a/b"))
        assertEquals(LinkRejection.NotALlamatikLink, rejected("https://"))
    }

    @Test
    fun `the web link and the custom scheme describe the same request`() {
        assertEquals(
            accepted("llamatik://open_from_hf?model=a/b&file=x.gguf"),
            accepted("$base?model=a/b&file=x.gguf"),
        )
    }
}
