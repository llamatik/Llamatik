package com.llamatik.app.feature.chatbot.repositories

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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** What Hugging Face says about a model file. */
sealed interface HfLookup {
    /** The file exists and may be downloaded without an account; [sizeMb] is its real size. */
    data class Found(val sizeMb: Int) : HfLookup

    /** The repository or the file is gone (renamed, deleted). */
    data object Missing : HfLookup

    /** The repository needs an account or an accepted agreement. */
    data object Gated : HfLookup

    /** Could not be asked (offline, slow, not a Hugging Face address): use what the catalog already says. */
    data object Unavailable : HfLookup
}

/**
 * Asks Hugging Face's public API (no account needed) whether a catalog file is still there and how big it
 * is, before it is chosen as the first download. The catalog keeps its own URLs and sizes for when the
 * lookup cannot be made.
 */
class HuggingFaceResolver(
    private val client: HttpClient,
    private val timeoutMs: Long = 8_000,
) {
    /** `https://huggingface.co/{owner}/{repo}/resolve/{revision}/{file}` taken apart. */
    data class FileRef(val repo: String, val revision: String, val file: String)

    /**
     * A model made of several files: every one has to be there. The size is the sum, and the result is the
     * first thing that is wrong (missing or gated), then "unavailable", then found.
     */
    suspend fun lookupAll(urls: List<String>): HfLookup {
        val results = urls.map { lookup(it) }
        return when {
            results.any { it == HfLookup.Missing } -> HfLookup.Missing
            results.any { it == HfLookup.Gated } -> HfLookup.Gated
            results.any { it == HfLookup.Unavailable } -> HfLookup.Unavailable
            else -> HfLookup.Found(results.filterIsInstance<HfLookup.Found>().sumOf { it.sizeMb })
        }
    }

    suspend fun lookup(url: String): HfLookup {
        val ref = parse(url) ?: return HfLookup.Unavailable
        return try {
            withTimeout(timeoutMs) {
                val info = client.get("$API/models/${ref.repo}") {
                    parameter("expand[]", "gated")
                    header(HttpHeaders.Accept, "application/json")
                }
                when {
                    info.status == HttpStatusCode.NotFound -> return@withTimeout HfLookup.Missing
                    info.status == HttpStatusCode.Unauthorized || info.status == HttpStatusCode.Forbidden -> return@withTimeout HfLookup.Gated
                    !info.status.isSuccess() -> return@withTimeout HfLookup.Unavailable
                }
                // `gated` is false, or "auto" / "manual" when an agreement has to be accepted.
                val gated = (json.parseToJsonElement(info.bodyAsText()).jsonObject["gated"] as? JsonPrimitive)
                    ?.let { it.booleanOrNull != false }
                    ?: false
                if (gated) return@withTimeout HfLookup.Gated

                val tree = client.get("$API/models/${ref.repo}/tree/${ref.revision}") {
                    header(HttpHeaders.Accept, "application/json")
                }
                if (tree.status == HttpStatusCode.NotFound) return@withTimeout HfLookup.Missing
                if (!tree.status.isSuccess()) return@withTimeout HfLookup.Unavailable

                val entries: JsonArray = json.parseToJsonElement(tree.bodyAsText()).jsonArray
                val entry = entries.firstOrNull { (it as? JsonObject)?.get("path")?.jsonPrimitive?.content == ref.file }
                    as? JsonObject ?: return@withTimeout HfLookup.Missing
                val bytes = entry["size"]?.jsonPrimitive?.longOrNull ?: return@withTimeout HfLookup.Unavailable
                HfLookup.Found((bytes / BYTES_PER_MB).toInt())
            }
        } catch (e: TimeoutCancellationException) {
            HfLookup.Unavailable
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            HfLookup.Unavailable
        }
    }

    companion object {
        private const val API = "https://huggingface.co/api"
        private const val BYTES_PER_MB = 1_000_000L
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val resolveUrl = Regex("""^https://huggingface\.co/([^/]+/[^/]+)/resolve/([^/]+)/([^?#]+)""")

        fun parse(url: String): FileRef? =
            resolveUrl.find(url.trim())?.let { FileRef(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
    }
}
