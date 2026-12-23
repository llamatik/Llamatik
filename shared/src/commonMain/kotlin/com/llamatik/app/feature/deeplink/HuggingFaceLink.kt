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
 * Reads the link of Hugging Face's "Use this model, Llamatik" entry:
 *
 * - `https://www.llamatik.com/open_from_hf?model=<owner/repo>[&file=<path>]`, the canonical link. On Android and
 *   iOS the system opens the app for it when the domain is verified; elsewhere it opens a web page that offers
 *   the next step.
 * - `llamatik://open_from_hf?...`, the same request through the app's own scheme. The web page uses it for
 *   "Open in Llamatik", and desktop systems register it.
 *
 * Only those two forms are accepted: for the web form the exact host and path, no port and no user name,
 * and in both forms only the `model` and `file` parameters, each at most once. Nothing here is a download
 * address or a place on disk: the repository is a Hugging Face id and the file a relative path inside it, and
 * the file is later looked up in that repository's own file list, never fetched by the text of the link.
 */
object HuggingFaceLink {
    const val SCHEME = "llamatik"
    const val ROUTE = "open_from_hf"

    /** The one web address that opens the app. `llamatik.com` without `www` is not accepted. */
    const val WEB_SCHEME = "https"
    const val WEB_HOST = "www.llamatik.com"
    const val WEB_PATH = "/open_from_hf"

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
        val scheme = raw.substring(0, schemeEnd).lowercase()

        // What follows the scheme, without a fragment (it is never part of the request).
        val afterScheme = raw.substring(schemeEnd + 3).substringBefore('#')
        val beforeQuery = afterScheme.substringBefore('?')
        when (scheme) {
            SCHEME -> if (!beforeQuery.trimEnd('/').equals(ROUTE, ignoreCase = true)) {
                return LinkParseResult.Rejected(LinkRejection.UnsupportedRoute)
            }
            WEB_SCHEME -> {
                // Host and path are compared as written: no port, no user name, no encoded or extra segments.
                val host = beforeQuery.substringBefore('/')
                if (!host.equals(WEB_HOST, ignoreCase = true)) return LinkParseResult.Rejected(LinkRejection.NotALlamatikLink)
                val path = if ('/' in beforeQuery) "/" + beforeQuery.substringAfter('/') else ""
                if (path != WEB_PATH) return LinkParseResult.Rejected(LinkRejection.UnsupportedRoute)
            }
            else -> return LinkParseResult.Rejected(LinkRejection.NotALlamatikLink)
        }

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
