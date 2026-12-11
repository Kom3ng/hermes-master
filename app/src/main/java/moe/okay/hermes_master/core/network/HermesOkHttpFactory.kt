package moe.okay.hermes_master.core.network

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor

/**
 * Constructs OkHttp 5.5.1 clients for Hermes gateway traffic while guaranteeing
 * Bearer tokens, session tokens, WebSocket tickets, and custom auth headers
 * are never written in cleartext to logging interceptors or Logcat.
 */
object HermesOkHttpFactory {
    private val SENSITIVE_HEADER_LINE_REGEX = Regex(
        pattern = "^((?:Authorization|X-Hermes-Session-Token|Sec-WebSocket-Protocol|Cookie|Set-Cookie)\\s*:\\s*).+$",
        options = setOf(RegexOption.IGNORE_CASE),
    )

    fun create(
        logSink: ((String) -> Unit)? = null,
        enableHttpLogging: Boolean = false,
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(HermesReconnectPolicy.DEFAULT_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(30_000L, TimeUnit.MILLISECONDS)
            .writeTimeout(30_000L, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)

        if (enableHttpLogging && logSink != null) {
            val interceptor = HttpLoggingInterceptor { rawMessage ->
                logSink(sanitizeLogLine(rawMessage))
            }.apply {
                level = HttpLoggingInterceptor.Level.HEADERS
                redactHeader("Authorization")
                redactHeader("X-Hermes-Session-Token")
                redactHeader("Sec-WebSocket-Protocol")
                redactHeader("Cookie")
                redactHeader("Set-Cookie")
            }
            builder.addInterceptor(interceptor)
        }

        return builder.build()
    }

    fun sanitizeLogLine(line: String): String {
        val withoutQuerySecrets = HermesUrlResolver.redactUrl(line)
        return SENSITIVE_HEADER_LINE_REGEX.replace(withoutQuerySecrets) { match ->
            "${match.groupValues[1]}<REDACTED>"
        }
    }
}
