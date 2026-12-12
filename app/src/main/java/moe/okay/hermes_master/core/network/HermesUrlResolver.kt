package moe.okay.hermes_master.core.network

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Resolves REST, `/api/ws`, and `/api/host-terminal` URLs consistently across
 * direct `:9119`, Tailscale, LAN, and reverse-proxy subpath deployments.
 */
object HermesUrlResolver {
    private val REDACTED_QUERY_REGEX = Regex("([?&](?:token|ticket)=)[^&#\\s]+", RegexOption.IGNORE_CASE)

    fun normalizeBaseUrl(rawBaseUrl: String): String {
        val trimmed = rawBaseUrl.trim()
        require(trimmed.isNotEmpty()) { "Gateway URL must not be blank" }
        val withScheme = when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("ws://", ignoreCase = true) -> "http://${trimmed.substring(5)}"
            trimmed.startsWith("wss://", ignoreCase = true) -> "https://${trimmed.substring(6)}"
            else -> "http://$trimmed"
        }
        val parsed = withScheme.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid gateway URL: $rawBaseUrl")
        val cleanedSegments = parsed.pathSegments.dropLastWhile { it.isEmpty() }
        return parsed.newBuilder()
            .query(null)
            .fragment(null)
            .encodedPath("/")
            .apply {
                cleanedSegments.forEach { addPathSegment(it) }
            }
            .build()
            .toString()
            .trimEnd('/')
    }

    fun restUrl(
        baseUrl: String,
        apiPath: String,
        profile: String? = null,
        extraQuery: Map<String, String?> = emptyMap(),
    ): HttpUrl {
        val cleanPath = apiPath.trim().trimStart('/')
        val segments = cleanPath.split('/').filter { it.isNotEmpty() }
        return restUrlSegments(
            baseUrl = baseUrl,
            pathSegments = segments,
            profile = profile,
            extraQuery = extraQuery,
        )
    }

    fun restUrlSegments(
        baseUrl: String,
        pathSegments: List<String>,
        profile: String? = null,
        extraQuery: Map<String, String?> = emptyMap(),
    ): HttpUrl {
        val normalized = normalizeBaseUrl(baseUrl).toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid base URL: $baseUrl")
        val builder = normalized.newBuilder()
        pathSegments.filter { it.isNotEmpty() }.forEach { segment ->
            builder.addPathSegment(segment)
        }
        if (!profile.isNullOrBlank()) {
            builder.addQueryParameter("profile", profile)
        }
        extraQuery.forEach { (key, value) ->
            if (value != null) {
                builder.addQueryParameter(key, value)
            }
        }
        return builder.build()
    }

    fun gatewayWebSocketUrl(
        baseUrl: String,
        queryToken: String? = null,
        queryTicket: String? = null,
    ): String {
        val httpUrl = restUrl(
            baseUrl = baseUrl,
            apiPath = "api/ws",
            extraQuery = buildMap {
                if (!queryTicket.isNullOrBlank()) put("ticket", queryTicket)
                if (!queryToken.isNullOrBlank()) put("token", queryToken)
            },
        )
        return toWebSocketScheme(httpUrl.toString())
    }

    fun hostTerminalWebSocketUrl(
        baseUrl: String,
        cols: Int = 80,
        rows: Int = 24,
        cwd: String? = null,
        attachTerminalId: String? = null,
        profile: String? = null,
        action: String? = null,
    ): String {
        val httpUrl = restUrl(
            baseUrl = baseUrl,
            apiPath = "api/host-terminal",
            profile = profile,
            extraQuery = buildMap {
                put("cols", cols.coerceAtLeast(20).toString())
                put("rows", rows.coerceAtLeast(5).toString())
                if (!cwd.isNullOrBlank()) put("cwd", cwd)
                if (!attachTerminalId.isNullOrBlank()) put("attach", attachTerminalId)
                if (!action.isNullOrBlank()) put("action", action)
            },
        )
        return toWebSocketScheme(httpUrl.toString())
    }

    fun redactUrl(rawUrl: String): String =
        REDACTED_QUERY_REGEX.replace(rawUrl) { match -> "${match.groupValues[1]}REDACTED" }

    private fun toWebSocketScheme(httpUrl: String): String = when {
        httpUrl.startsWith("https://", ignoreCase = true) -> "wss://${httpUrl.substring(8)}"
        httpUrl.startsWith("http://", ignoreCase = true) -> "ws://${httpUrl.substring(7)}"
        else -> httpUrl
    }
}
