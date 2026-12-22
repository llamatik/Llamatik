package com.llamatik.app.feature.deeplink

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

data class HuggingFaceFile(val path: String, val sizeBytes: Long)

/** What the import screen shows about a repository, taken from Hugging Face's public API. */
data class HuggingFaceRepository(
    val id: String,
    val pipelineTag: String?,
    val license: String?,
    val architecture: String?,
    val parameterCount: Long?,
    val contextLength: Int?,
    val downloads: Long?,
    val description: String?,
    val files: List<HuggingFaceFile>,
)

sealed interface RepositoryLookup {
    data class Found(val repository: HuggingFaceRepository) : RepositoryLookup
    data object NotFound : RepositoryLookup

    /** Needs an account or an accepted agreement; the app never signs in, so it cannot download it. */
    data object Gated : RepositoryLookup
    data object Private : RepositoryLookup

    /** Offline, too slow, or an answer that could not be read. */
    data object Unavailable : RepositoryLookup
}

/**
 * Reads a repository through Hugging Face's public API, with no account and no token. The repository id has
 * already been validated by [HuggingFaceLink]; the files offered are those the API lists, so a download
 * address is never built from the text of a link.
 */
class HuggingFaceRepositoryReader(
    private val client: HttpClient,
    private val timeoutMs: Long = 12_000,
) {
    suspend fun lookup(repositoryId: String): RepositoryLookup {
        if (!HuggingFaceLink.isValidRepositoryId(repositoryId)) return RepositoryLookup.NotFound
        return try {
            withTimeout(timeoutMs) { read(repositoryId) }
        } catch (e: TimeoutCancellationException) {
            RepositoryLookup.Unavailable
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RepositoryLookup.Unavailable
        }
    }

    private suspend fun read(id: String): RepositoryLookup {
        val info = client.get("$API/models/$id") {
            listOf("gated", "private", "gguf", "cardData", "downloads", "pipeline_tag").forEach { parameter("expand[]", it) }
            header(HttpHeaders.Accept, "application/json")
        }
        when {
            info.status == HttpStatusCode.NotFound -> return RepositoryLookup.NotFound
            info.status == HttpStatusCode.Unauthorized || info.status == HttpStatusCode.Forbidden -> return RepositoryLookup.Private
            !info.status.isSuccess() -> return RepositoryLookup.Unavailable
        }
        val root = json.parseToJsonElement(info.bodyAsText()).jsonObject
        if (root.bool("private") == true) return RepositoryLookup.Private
        // false, or "auto" / "manual" when an agreement has to be accepted first.
        if ((root["gated"] as? JsonPrimitive)?.let { it.booleanOrNull != false } == true) return RepositoryLookup.Gated

        val files = mutableListOf<HuggingFaceFile>()
        // The listing comes in pages; the next one is named in the Link header. Only addresses on
        // Hugging Face's own API are followed, and only up to MAX_PAGES.
        var next: String? = "$API/models/$id/tree/main?recursive=true"
        var pages = 0
        while (next != null && pages < MAX_PAGES) {
            val tree = client.get(next) { header(HttpHeaders.Accept, "application/json") }
            if (tree.status == HttpStatusCode.NotFound) return RepositoryLookup.NotFound
            if (!tree.status.isSuccess()) return RepositoryLookup.Unavailable
            json.parseToJsonElement(tree.bodyAsText()).jsonArray.mapNotNullTo(files) { it.toFile() }
            next = nextPage(tree.headers[HttpHeaders.Link], id)
            pages++
        }

        val gguf = root["gguf"] as? JsonObject
        val card = root["cardData"] as? JsonObject
        return RepositoryLookup.Found(
            HuggingFaceRepository(
                id = id,
                pipelineTag = root.text("pipeline_tag"),
                license = card?.text("license"),
                architecture = gguf?.text("architecture"),
                parameterCount = (gguf?.get("total") as? JsonPrimitive)?.longOrNull,
                contextLength = (gguf?.get("context_length") as? JsonPrimitive)?.intOrNull,
                downloads = (root["downloads"] as? JsonPrimitive)?.longOrNull,
                description = readDescription(id),
                files = files,
            ),
        )
    }

    /** The first paragraph of the model card, best effort: a repository without a readable card just has none. */
    private suspend fun readDescription(id: String): String? = try {
        val response = client.get("https://huggingface.co/$id/raw/main/README.md")
        if (response.status.isSuccess()) firstParagraph(response.bodyAsText()) else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun JsonElement.toFile(): HuggingFaceFile? {
        val obj = this as? JsonObject ?: return null
        if (obj.text("type") != "file") return null
        val path = obj.text("path") ?: return null
        return HuggingFaceFile(path, (obj["size"] as? JsonPrimitive)?.longOrNull ?: 0L)
    }

    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (get(key) as? JsonPrimitive)?.booleanOrNull

    companion object {
        private const val API = "https://huggingface.co/api"
        private const val MAX_DESCRIPTION = 400
        private const val MAX_PAGES = 10

        /** The `rel="next"` address of a Link header, if it stays on this repository's file listing. */
        internal fun nextPage(linkHeader: String?, id: String): String? {
            if (linkHeader == null) return null
            val url = Regex("""<([^>]+)>\s*;\s*rel="next"""").find(linkHeader)?.groupValues?.get(1) ?: return null
            return url.takeIf { it.startsWith("$API/models/$id/tree/") }
        }
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /**
         * The first paragraph of readable text in a model card: the YAML header, headings, images, badges,
         * HTML and tables are skipped, and links keep only their text.
         */
        fun firstParagraph(readme: String): String? {
            var body = readme.trimStart()
            if (body.startsWith("---")) {
                val end = body.indexOf("\n---", 3)
                body = if (end >= 0) body.substring(end + 4) else ""
            }
            val paragraph = body.split(Regex("""\n\s*\n"""))
                .map { block -> block.trim() }
                .firstOrNull { block ->
                    block.isNotEmpty() && !block.startsWith("#") && !block.startsWith("<") && !block.startsWith("![") &&
                        !block.startsWith("|") && !block.startsWith("```") && !block.startsWith("[![") && !block.startsWith(">") &&
                        block.count { it.isLetter() } > 20
                } ?: return null
            val text = paragraph
                .replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1")
                .replace(Regex("""[*_`]+"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
            return text.take(MAX_DESCRIPTION).let { if (text.length > MAX_DESCRIPTION) it.trimEnd() + "…" else it }
        }
    }
}
