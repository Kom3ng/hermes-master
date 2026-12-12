package moe.okay.hermes_master.core.network

import moe.okay.hermes_master.core.model.GatewayNodeConfig

sealed interface CleartextPolicyDecision {
    data object Allowed : CleartextPolicyDecision
    data class Blocked(val reason: String) : CleartextPolicyDecision
}

/**
 * Application-layer enforcement for per-node [GatewayNodeConfig.allowInsecureCleartext] opt-in.
 */
object HermesCleartextPolicy {

    fun isCleartextUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("ws://", ignoreCase = true)

    fun isLoopbackOrPrivateHost(host: String): Boolean {
        val normalized = host
            .trim()
            .trimStart('[')
            .trimEnd(']')
            .substringBefore('%')
            .lowercase()

        if (normalized.isEmpty()) return false
        if (normalized == "localhost" || normalized == "::1") return true

        val ipv4 = parseIpv4Octets(normalized)
        if (ipv4 != null) {
            val b0 = ipv4[0]
            val b1 = ipv4[1]
            return when {
                b0 == 127 -> true // Loopback 127.0.0.0/8
                b0 == 10 -> true // RFC 1918 10.0.0.0/8 (also covers emulator 10.0.2.2)
                b0 == 172 && b1 in 16..31 -> true // RFC 1918 172.16.0.0/12
                b0 == 192 && b1 == 168 -> true // RFC 1918 192.168.0.0/16
                b0 == 100 && b1 in 64..127 -> true // Tailscale / CGNAT 100.64.0.0/10
                b0 == 169 && b1 == 254 -> true // Link-local 169.254.0.0/16
                else -> false
            }
        }

        if (normalized.contains(':')) {
            // IPv6 Unique Local (fc00::/7) or Link-Local (fe80::/10)
            return normalized.startsWith("fc") ||
                normalized.startsWith("fd") ||
                normalized.startsWith("fe8") ||
                normalized.startsWith("fe9") ||
                normalized.startsWith("fea") ||
                normalized.startsWith("feb")
        }

        if (!normalized.contains('.')) return true

        return normalized.endsWith(".local") ||
            normalized.endsWith(".lan") ||
            normalized.endsWith(".home") ||
            normalized.endsWith(".internal") ||
            normalized.endsWith(".ts.net")
    }

    fun check(
        node: GatewayNodeConfig,
        targetUrl: String = node.baseUrl,
    ): CleartextPolicyDecision {
        if (!isCleartextUrl(targetUrl) || node.allowInsecureCleartext) {
            return CleartextPolicyDecision.Allowed
        }
        return CleartextPolicyDecision.Blocked(
            "Cleartext HTTP/WS is disabled for \"${node.name}\". " +
                "Enable \"Allow local/LAN cleartext\" in node settings or switch to https://.",
        )
    }

    private fun parseIpv4Octets(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        for (i in 0 until 4) {
            val value = parts[i].toIntOrNull() ?: return null
            if (value !in 0..255) return null
            octets[i] = value
        }
        return octets
    }
}
