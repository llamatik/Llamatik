package com.llamatik.app.feature.deeplink

import io.ktor.http.decodeURLQueryComponent

/**
 * A request to import a model from Hugging Face, as sent by "Use this model, Llamatik" on a model page.
 * [filename] is the path of a file inside the repository ("Q4_K_M/model.gguf" is allowed), or null to let
 * the user choose.
 */
data class HuggingFaceModelImportRequest(
    val repositoryId: String,
    val filename: String? = null,
)

/** Why a link was not accepted. The link is untrusted input: anything unexpected is refused, never guessed. */
enum class LinkRejection {
    NotALlamatikLink,
    UnsupportedRoute,
    MissingModel,
    InvalidModel,
    InvalidFile,
    UnsupportedFileFormat,
    UnexpectedParameter,
    DuplicateParameter,
    Malformed,
}

sealed interface LinkParseResult {
    data class Accepted(val request: HuggingFaceModelImportRequest) : LinkParseResult
    data class Rejected(val reason: LinkRejection) : LinkParseResult
}

/**
 * Reads `llamatik://open_from_hf?model=<owner/repo>[&file=<path>]`, the contract of Hugging Face's
 * "Local Apps" deep link.
 *
 * Only that scheme and route are accepted, with only those two parameters, each at most once. Nothing here
 * is a download address or a place on disk: the repository is a Hugging Face id and the file a relative path
 * inside it, and the file is later looked up in that repository's own file list, never fetched by the text
 * of the link.
 */
object HuggingFaceLink {
    const val SCHEME = "llamatik"
    const val ROUTE = "open_from_hf"

    private const val MAX_LINK_LENGTH = 2_048
    private const val MAX_FILE_LENGTH = 256

    // Hugging Face ids: owner/name, each made of letters, digits, '.', '_' and '-'.
    private val repositoryId = Regex("""^[A-Za-z0-9][A-Za-z0-9._-]{0,95}/[A-Za-z0-9][A-Za-z0-9._-]{0,95}$""")

    // One path segment of a file name inside the repository.
    private val fileSegment = Regex("""^[A-Za-z0-9_][A-Za-z0-9._()+=,~@-]*$""")

    fun parse(link: String): LinkParseResult {
        val raw = link.trim()
        if (raw.isEmpty() || raw.length > MAX_LINK_LENGTH || raw.any { it.isISOControl() }) {
            return LinkParseResult.Rejected(LinkRejection.Malformed)
        }

        val schemeEnd = raw.indexOf("://")
        if (schemeEnd <= 0) return LinkParseResult.Rejected(LinkRejection.NotALlamatikLink)
        if (!raw.substring(0, schemeEnd).equals(SCHEME, ignoreCase = true)) {
            return LinkParseResult.Rejected(LinkRejection.NotALlamatikLink)
        }

        val afterScheme = raw.substring(schemeEnd + 3).substringBefore('#')
        val route = afterScheme.substringBefore('?').trimEnd('/')
        if (!route.equals(ROUTE, ignoreCase = true)) return LinkParseResult.Rejected(LinkRejection.UnsupportedRoute)

        val query = if ('?' in afterScheme) afterScheme.substringAfter('?') else ""
        val parameters = linkedMapOf<String, String>()
        if (query.isNotEmpty()) {
            for (pair in query.split('&')) {
                if (pair.isEmpty()) continue
                val key = decode(pair.substringBefore('=')) ?: return LinkParseResult.Rejected(LinkRejection.Malformed)
                val value = decode(pair.substringAfter('=', "")) ?: return LinkParseResult.Rejected(LinkRejection.Malformed)
                if (key != "model" && key != "file") return LinkParseResult.Rejected(LinkRejection.UnexpectedParameter)
                if (key in parameters) return LinkParseResult.Rejected(LinkRejection.DuplicateParameter)
                parameters[key] = value
            }
        }

        val model = parameters["model"]?.trim().orEmpty()
        if (model.isEmpty()) return LinkParseResult.Rejected(LinkRejection.MissingModel)
        if (!isValidRepositoryId(model)) return LinkParseResult.Rejected(LinkRejection.InvalidModel)

        val file = parameters["file"]?.trim()?.takeIf { it.isNotEmpty() }
        if (file != null) {
            if (!isSafeFilePath(file)) return LinkParseResult.Rejected(LinkRejection.InvalidFile)
            if (!file.endsWith(".gguf", ignoreCase = true)) return LinkParseResult.Rejected(LinkRejection.UnsupportedFileFormat)
        }
        return LinkParseResult.Accepted(HuggingFaceModelImportRequest(model, file))
    }

    fun isValidRepositoryId(id: String): Boolean =
        repositoryId.matches(id) && !id.contains("..") && !id.contains("--")

    /** A relative path of safe segments: no "..", no leading or doubled slash, no backslash, nothing odd. */
    fun isSafeFilePath(path: String): Boolean {
        if (path.isEmpty() || path.length > MAX_FILE_LENGTH) return false
        if (path.startsWith("/") || path.endsWith("/") || '\\' in path) return false
        return path.split('/').all { it != ".." && it != "." && fileSegment.matches(it) && !it.contains("..") }
    }

    /** Percent-decoding (and `+` as a space) as in a query string; null when the text is not valid. */
    private fun decode(text: String): String? =
        runCatching { text.decodeURLQueryComponent(plusIsSpace = true) }.getOrNull()
}
