package com.llamatik.sdk.agent.web

import io.ktor.http.Url

/**
 * Keeps the agent's page fetching on the public internet. A page (or a prompt-injected instruction
 * inside one) must not be able to make the agent read the user's router, a local service or a
 * `.local` device, so those hosts are refused.
 */
internal object WebUrlGuard {

    private const val LOCAL = "Pages on this device or local network cannot be read"

    /** Null when [url] may be fetched, otherwise the reason it may not. */
    fun problem(url: String): String? {
        val parsed = runCatching { Url(url.trim()) }.getOrNull() ?: return "Not a valid URL"
        if (parsed.protocol.name != "http" && parsed.protocol.name != "https") {
            return "Only http and https pages can be read"
        }
        val host = parsed.host.lowercase().trim('[', ']')
        if (host.isBlank()) return "Not a valid URL"
        if (isLocalName(host)) return LOCAL
        ipv4(host)?.let { if (isPrivateV4(it)) return LOCAL }
        if (':' in host && isPrivateV6(host)) return LOCAL
        return null
    }

    private fun isLocalName(host: String): Boolean {
        if (host == "localhost") return true
        val suffixes = listOf(".localhost", ".local", ".internal", ".lan", ".home.arpa")
        if (suffixes.any { host.endsWith(it) }) return true
        // A bare name such as "router" only resolves on the local network.
        return '.' !in host && ':' !in host
    }

    private fun ipv4(host: String): List<Int>? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val nums = parts.map { it.toIntOrNull() ?: return null }
        return nums.takeIf { n -> n.all { it in 0..255 } }
    }

    private fun isPrivateV4(ip: List<Int>): Boolean {
        val a = ip[0]
        val b = ip[1]
        return a == 0 || a == 10 || a == 127 ||
            (a == 169 && b == 254) ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 100 && b in 64..127)
    }

    private fun isPrivateV6(host: String): Boolean =
        host == "::1" || host == "::" || host.startsWith("fe80:") || host.startsWith("fc") ||
            host.startsWith("fd") || host.startsWith("::ffff:")
}
