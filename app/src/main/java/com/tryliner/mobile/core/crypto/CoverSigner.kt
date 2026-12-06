package com.tryliner.mobile.core.crypto

import java.net.URI
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Exact 1:1 port of `src/features/covers/lib/coverSigner.ts`.
 * Derives signed `https://covers.tryliner.fun/c/<payload>.<sig>?size=1024` fallback URLs.
 */
class CoverSigner(
    private val signer: WasmRequestSigner,
) {
    private val cache = ConcurrentHashMap<String, String>()

    fun prepareFallback(coverUrl: String?): String? {
        if (coverUrl.isNullOrBlank()) return null
        cache[coverUrl]?.let { return it.ifEmpty { null } }

        val uri = runCatching { URI(coverUrl) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (uri.scheme?.lowercase() != "https" || host !in COVER_PROXY_HOSTS) {
            cache[coverUrl] = ""
            return null
        }

        val normalizedUrl = sizeAgnosticUrl(coverUrl, host)
        val json = """{"u":${jsonQuote(normalizedUrl)},"s":$COVER_PROXY_SIZE}"""
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(json.toByteArray(Charsets.UTF_8))

        val token = runCatching {
            val sig = signer.signCoverUrl(payload)
            if (sig.isNotEmpty()) "$payload.$sig" else payload
        }.getOrDefault(payload)

        val fallback = "$COVER_PROXY_BASE/c/$token?size=$COVER_PROXY_SIZE"
        cache[coverUrl] = fallback
        return fallback
    }

    private fun sizeAgnosticUrl(rawUrl: String, host: String): String {
        if (host.endsWith(".sndcdn.com") || host == "sndcdn.com" || host == "i.ytimg.com") {
            return rawUrl
        }
        val eq = rawUrl.indexOf('=')
        return if (eq == -1) rawUrl else rawUrl.substring(0, eq)
    }

    private fun jsonQuote(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    companion object {
        const val COVER_PROXY_BASE = "https://covers.tryliner.fun"
        const val COVER_PROXY_SIZE = 1024
        val COVER_PROXY_HOSTS = setOf(
            "i1.sndcdn.com",
            "i2.sndcdn.com",
            "i3.sndcdn.com",
            "i4.sndcdn.com",
            "img.sndcdn.com",
            "a1.sndcdn.com",
        )
    }
}
