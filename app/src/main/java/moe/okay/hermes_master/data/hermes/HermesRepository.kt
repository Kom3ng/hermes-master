package moe.okay.hermes_master.data.hermes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.GatewayNodeSecret
import moe.okay.hermes_master.core.model.HermesUserPreferences
import moe.okay.hermes_master.core.model.NodeKind
import moe.okay.hermes_master.core.storage.CredentialVault
import moe.okay.hermes_master.core.storage.HermesPreferencesStore

/**
 * Coordinates user preferences, Tink-encrypted node secrets, and switching cleanly
 * between [RealHermesClient] and [MockHermesClient].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HermesRepository(
    val preferencesStore: HermesPreferencesStore,
    val credentialVault: CredentialVault,
    val realClient: RealHermesClient,
    val mockClient: MockHermesClient,
    private val appScope: CoroutineScope,
) {
    val preferences: StateFlow<HermesUserPreferences> = preferencesStore.preferences.stateIn(
        scope = appScope,
        started = SharingStarted.Eagerly,
        initialValue = HermesUserPreferences(),
    )

    private val _activeClient = MutableStateFlow<HermesClient>(mockClient)
    val activeClient: StateFlow<HermesClient> = _activeClient.asStateFlow()

    val configuredSecretNodeIds: Flow<Set<String>> = credentialVault.observeConfiguredNodeIds()

    init {
        appScope.launch {
            preferencesStore.preferences.collect { prefs ->
                val shouldUseMock = prefs.useMockMode || prefs.activeNode?.kind == NodeKind.MOCK
                val target: HermesClient = if (shouldUseMock) mockClient else realClient
                if (_activeClient.value !== target) {
                    _activeClient.value.disconnect()
                    _activeClient.value = target
                }
            }
        }
    }

    fun <T> observeFromActiveClient(selector: (HermesClient) -> StateFlow<T>): Flow<T> =
        activeClient.flatMapLatest { selector(it) }

    suspend fun connectActiveNode() {
        val prefs = preferencesStore.preferences.first()
        val node = prefs.activeNode ?: HermesUserPreferences.defaultGatewayNodes().first()
        val useMock = prefs.useMockMode || node.kind == NodeKind.MOCK
        val client = if (useMock) mockClient else realClient
        if (_activeClient.value !== client) {
            _activeClient.value.disconnect()
            _activeClient.value = client
        }
        client.connect(node = node, profile = prefs.activeProfile)
    }

    suspend fun switchNode(nodeId: String) {
        val prefs = preferencesStore.preferences.first()
        val targetNode = prefs.nodes.firstOrNull { it.id == nodeId } ?: return
        preferencesStore.selectNode(nodeId)
        preferencesStore.setMockMode(targetNode.kind == NodeKind.MOCK)
        val client = if (targetNode.kind == NodeKind.MOCK) mockClient else realClient
        _activeClient.value.disconnect()
        _activeClient.value = client
        client.connect(targetNode, prefs.activeProfile)
    }

    suspend fun setMockMode(enabled: Boolean) {
        preferencesStore.setMockMode(enabled)
        connectActiveNode()
    }

    suspend fun saveNodeWithSecret(node: GatewayNodeConfig, secret: GatewayNodeSecret?) {
        preferencesStore.upsertNode(node, selectIfNew = true)
        if (secret != null) {
            credentialVault.saveSecret(secret.copy(nodeId = node.id))
        }
    }

    suspend fun deleteNode(nodeId: String) {
        if (nodeId == HermesUserPreferences.DEFAULT_MOCK_NODE_ID) return
        preferencesStore.deleteNode(nodeId)
        credentialVault.deleteSecret(nodeId)
        connectActiveNode()
    }

    suspend fun clearNodeSecret(nodeId: String) {
        credentialVault.deleteSecret(nodeId)
    }

    suspend fun updateActiveProfile(profile: String) {
        preferencesStore.selectProfile(profile)
        connectActiveNode()
    }
}
