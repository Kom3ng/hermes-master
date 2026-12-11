package moe.okay.hermes_master.core.model

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * Navigation 3 routes for the Hermes workstation.
 */
@Serializable
sealed interface HermesRoute : NavKey {
    @Serializable
    data class Chat(val sessionId: String? = null) : HermesRoute

    @Serializable
    data object Inbox : HermesRoute

    @Serializable
    data class Skills(val selectedNodeId: String? = null) : HermesRoute

    @Serializable
    data class Mcp(val selectedServer: String? = null) : HermesRoute

    @Serializable
    data class Terminal(val terminalId: String? = null) : HermesRoute

    @Serializable
    data object Settings : HermesRoute

    @Serializable
    data class NodeDiagnostics(val nodeId: String? = null) : HermesRoute

    @Serializable
    data object DesignSystemGallery : HermesRoute
}
