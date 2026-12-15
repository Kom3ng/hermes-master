package moe.okay.hermes_master.core.model

import kotlinx.serialization.Serializable
import moe.okay.hermes_master.BuildConfig

@Serializable
enum class GatewayAuthMode {
    NONE,
    BEARER_TOKEN,
    SESSION_TOKEN,
    WS_TICKET,
}

@Serializable
enum class NodeKind {
    LOCAL_LOOPBACK,
    LAN,
    TAILSCALE,
    HTTPS_PROXY,
    MOCK,
}

/**
 * Non-sensitive gateway endpoint metadata stored in Preferences DataStore.
 */
@Serializable
data class GatewayNodeConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val kind: NodeKind,
    val authMode: GatewayAuthMode = GatewayAuthMode.NONE,
    val defaultProfile: String = "default",
    val allowInsecureCleartext: Boolean = true,
    val lastConnectedEpochMs: Long? = null,
)

/**
 * Sensitive gateway credentials encrypted via Tink AEAD DataStore.
 */
@Serializable
data class GatewayNodeSecret(
    val nodeId: String,
    val bearerToken: String = "",
    val sessionToken: String = "",
    val refreshToken: String = "",
    val customHeaders: Map<String, String> = emptyMap(),
) {
    val hasAnyCredential: Boolean
        get() = bearerToken.isNotBlank() ||
            sessionToken.isNotBlank() ||
            refreshToken.isNotBlank() ||
            customHeaders.isNotEmpty()
}

@Serializable
data class GatewaySecretVault(
    val version: Int = 1,
    val secrets: Map<String, GatewayNodeSecret> = emptyMap(),
)

@Serializable
data class HermesUserPreferences(
    val themeMode: String = "System",
    val dynamicColor: Boolean = false,
    val reducedMotionOverride: Boolean? = null,
    val codeFontPreset: CodeFontPreset = CodeFontPreset.IOSEVKA,
    val customCodeFontPath: String? = null,
    val customCodeFontName: String? = null,
    val codeFontSizeSp: Int = DEFAULT_CODE_FONT_SIZE_SP,
    val useMockMode: Boolean = BuildConfig.DEBUG,
    val activeNodeId: String = if (BuildConfig.DEBUG) DEFAULT_MOCK_NODE_ID else DEFAULT_LOCAL_NODE_ID,
    val activeProfile: String = "default",
    val nodes: List<GatewayNodeConfig> = defaultGatewayNodes(includeMock = BuildConfig.DEBUG),
    val lastActiveSessionIds: Map<String, String> = emptyMap(),
    val notifications: NotificationPreferences = NotificationPreferences(),
) {
    val activeNode: GatewayNodeConfig?
        get() = nodes.firstOrNull { it.id == activeNodeId } ?: nodes.firstOrNull()

    fun lastActiveSessionIdFor(nodeId: String, profile: String): String? {
        val sanitizedProfile = profile.trim().ifEmpty { "default" }
        return lastActiveSessionIds["$nodeId::$sanitizedProfile"]?.takeIf { it.isNotBlank() }
    }

    companion object {
        const val DEFAULT_MOCK_NODE_ID = "mock-local"
        const val DEFAULT_LOCAL_NODE_ID = "local-9119"
        const val DEFAULT_CODE_FONT_SIZE_SP = 13
        const val MIN_CODE_FONT_SIZE_SP = 11
        const val MAX_CODE_FONT_SIZE_SP = 18

        fun defaultFor(allowMockMode: Boolean = BuildConfig.DEBUG): HermesUserPreferences =
            HermesUserPreferences(
                useMockMode = allowMockMode,
                activeNodeId = if (allowMockMode) DEFAULT_MOCK_NODE_ID else DEFAULT_LOCAL_NODE_ID,
                nodes = defaultGatewayNodes(includeMock = allowMockMode),
            )

        fun defaultGatewayNodes(includeMock: Boolean = BuildConfig.DEBUG): List<GatewayNodeConfig> = buildList {
            if (includeMock) {
                add(
                    GatewayNodeConfig(
                        id = DEFAULT_MOCK_NODE_ID,
                        name = "Offline Demo Sandbox",
                        baseUrl = "https://mock.hermes.local",
                        kind = NodeKind.MOCK,
                        authMode = GatewayAuthMode.NONE,
                        defaultProfile = "default",
                        allowInsecureCleartext = false,
                    ),
                )
            }
            add(
                GatewayNodeConfig(
                    id = DEFAULT_LOCAL_NODE_ID,
                    name = "Local Gateway (127.0.0.1:9119)",
                    baseUrl = "http://127.0.0.1:9119",
                    kind = NodeKind.LOCAL_LOOPBACK,
                    authMode = GatewayAuthMode.WS_TICKET,
                    defaultProfile = "default",
                    allowInsecureCleartext = true,
                ),
            )
        }
    }
}

sealed interface ConnectionState {
    data object Idle : ConnectionState
    data class Connecting(val nodeId: String, val attempt: Int = 0) : ConnectionState
    data class Handshaking(val nodeId: String, val resumedHandshake: Boolean = false) : ConnectionState
    data class Ready(
        val nodeId: String,
        val serverVersion: String? = null,
        val rttMs: Long? = null,
        val sessionAuthority: Boolean = false,
        val replayEpoch: String? = null,
        val isMock: Boolean = false,
    ) : ConnectionState

    data class StallProbing(val nodeId: String, val consecutiveFailures: Int) : ConnectionState
    data class Reconnecting(
        val nodeId: String,
        val attempt: Int,
        val nextRetryDelayMs: Long,
        val lastError: String? = null,
    ) : ConnectionState

    data class AuthRequired(
        val nodeId: String,
        val closeCode: Int? = null,
        val reason: String,
    ) : ConnectionState

    data class Disconnected(val nodeId: String? = null, val reason: String? = null) : ConnectionState
}

enum class DiagnosticStepStatus {
    PENDING,
    RUNNING,
    PASSED,
    FAILED,
    SKIPPED,
}

data class DiagnosticStep(
    val id: String,
    val title: String,
    val status: DiagnosticStepStatus,
    val latencyMs: Long? = null,
    val httpOrCloseCode: Int? = null,
    val detail: String = "",
)

data class ConnectionDiagnostics(
    val nodeId: String,
    val targetUrl: String,
    val checkedAtEpochMs: Long,
    val steps: List<DiagnosticStep> = emptyList(),
    val lastCloseCode: Int? = null,
    val lastErrorSummary: String? = null,
)
