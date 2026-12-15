package moe.okay.hermes_master.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import moe.okay.hermes_master.BuildConfig
import moe.okay.hermes_master.core.model.CodeFontPreset
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.HermesUserPreferences
import moe.okay.hermes_master.core.model.NodeKind
import moe.okay.hermes_master.core.model.NotificationPreferences

/**
 * Non-sensitive user preferences and gateway node metadata backed by Preferences DataStore.
 */
class HermesPreferencesStore(
    private val dataStore: DataStore<Preferences>,
    private val json: Json = DefaultJson,
    private val allowMockMode: Boolean = BuildConfig.DEBUG,
) {
    val preferences: Flow<HermesUserPreferences> = dataStore.data
        .catch { cause ->
            if (cause is IOException) {
                emit(emptyPreferences())
            } else {
                throw cause
            }
        }
        .map { prefs -> decodePreferences(prefs) }

    suspend fun updateThemeMode(themeMode: String) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = themeMode
        }
    }

    suspend fun updateDynamicColor(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_DYNAMIC_COLOR] = enabled
        }
    }

    suspend fun updateReducedMotionOverride(override: Boolean?) {
        dataStore.edit { prefs ->
            if (override == null) {
                prefs.remove(KEY_REDUCED_MOTION_OVERRIDE)
            } else {
                prefs[KEY_REDUCED_MOTION_OVERRIDE] = override
            }
        }
    }

    suspend fun updateCodeFontPreset(preset: CodeFontPreset) {
        dataStore.edit { prefs ->
            prefs[KEY_CODE_FONT_PRESET] = preset.name
        }
    }

    suspend fun updateCustomCodeFont(path: String, displayName: String) {
        dataStore.edit { prefs ->
            prefs[KEY_CUSTOM_CODE_FONT_PATH] = path
            prefs[KEY_CUSTOM_CODE_FONT_NAME] = displayName
            prefs[KEY_CODE_FONT_PRESET] = CodeFontPreset.CUSTOM.name
        }
    }

    suspend fun clearCustomCodeFont() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_CUSTOM_CODE_FONT_PATH)
            prefs.remove(KEY_CUSTOM_CODE_FONT_NAME)
            if (prefs[KEY_CODE_FONT_PRESET] == CodeFontPreset.CUSTOM.name) {
                prefs[KEY_CODE_FONT_PRESET] = CodeFontPreset.IOSEVKA.name
            }
        }
    }

    suspend fun updateCodeFontSizeSp(sizeSp: Int) {
        val coerced = sizeSp.coerceIn(
            HermesUserPreferences.MIN_CODE_FONT_SIZE_SP,
            HermesUserPreferences.MAX_CODE_FONT_SIZE_SP,
        )
        dataStore.edit { prefs ->
            prefs[KEY_CODE_FONT_SIZE_SP] = coerced
        }
    }

    suspend fun setMockMode(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_USE_MOCK_MODE] = if (allowMockMode) enabled else false
        }
    }

    suspend fun selectNode(nodeId: String) {
        dataStore.edit { prefs ->
            prefs[KEY_ACTIVE_NODE_ID] = nodeId
        }
    }

    suspend fun selectProfile(profile: String) {
        val sanitized = profile.trim().ifEmpty { "default" }
        dataStore.edit { prefs ->
            prefs[KEY_ACTIVE_PROFILE] = sanitized
        }
    }

    suspend fun upsertNode(node: GatewayNodeConfig, selectIfNew: Boolean = false) {
        if (!allowMockMode && (node.kind == NodeKind.MOCK || node.id == HermesUserPreferences.DEFAULT_MOCK_NODE_ID)) {
            return
        }
        dataStore.edit { prefs ->
            val current = decodeNodes(prefs[KEY_NODES_JSON]).toMutableList()
            val index = current.indexOfFirst { it.id == node.id }
            if (index >= 0) {
                current[index] = node
            } else {
                current.add(node)
                if (selectIfNew) {
                    prefs[KEY_ACTIVE_NODE_ID] = node.id
                }
            }
            prefs[KEY_NODES_JSON] = json.encodeToString(current)
        }
    }

    suspend fun deleteNode(nodeId: String) {
        if (allowMockMode && nodeId == HermesUserPreferences.DEFAULT_MOCK_NODE_ID) return
        dataStore.edit { prefs ->
            val current = decodeNodes(prefs[KEY_NODES_JSON]).filterNot { it.id == nodeId }
            val safeNodes = current.ifEmpty { HermesUserPreferences.defaultGatewayNodes(includeMock = allowMockMode) }
            prefs[KEY_NODES_JSON] = json.encodeToString(safeNodes)
            if (prefs[KEY_ACTIVE_NODE_ID] == nodeId) {
                prefs[KEY_ACTIVE_NODE_ID] = safeNodes.first().id
            }
            val currentSessions = decodeLastActiveSessionIds(prefs[KEY_LAST_ACTIVE_SESSION_IDS_JSON])
            val prefix = "$nodeId::"
            val filteredSessions = currentSessions.filterKeys { !it.startsWith(prefix) }
            if (filteredSessions.isEmpty()) {
                prefs.remove(KEY_LAST_ACTIVE_SESSION_IDS_JSON)
            } else {
                prefs[KEY_LAST_ACTIVE_SESSION_IDS_JSON] = json.encodeToString(filteredSessions)
            }
        }
    }

    suspend fun updateLastActiveSessionId(nodeId: String, profile: String, sessionId: String?) {
        if (nodeId.isBlank()) return
        val sanitizedProfile = profile.trim().ifEmpty { "default" }
        val key = "$nodeId::$sanitizedProfile"
        dataStore.edit { prefs ->
            val current = decodeLastActiveSessionIds(prefs[KEY_LAST_ACTIVE_SESSION_IDS_JSON]).toMutableMap()
            if (sessionId.isNullOrBlank()) {
                current.remove(key)
            } else {
                current[key] = sessionId
            }
            if (current.isEmpty()) {
                prefs.remove(KEY_LAST_ACTIVE_SESSION_IDS_JSON)
            } else {
                prefs[KEY_LAST_ACTIVE_SESSION_IDS_JSON] = json.encodeToString(current)
            }
        }
    }

    suspend fun markNodeConnected(nodeId: String, connectedAtEpochMs: Long) {
        dataStore.edit { prefs ->
            val current = decodeNodes(prefs[KEY_NODES_JSON])
            val updated = current.map { node ->
                if (node.id == nodeId) {
                    node.copy(lastConnectedEpochMs = connectedAtEpochMs)
                } else {
                    node
                }
            }
            prefs[KEY_NODES_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun updateNotificationPreferences(
        transform: (NotificationPreferences) -> NotificationPreferences,
    ) {
        dataStore.edit { prefs ->
            val updated = transform(decodeNotificationPreferences(prefs))
            prefs[KEY_NOTIFY_ENABLED] = updated.enabled
            prefs[KEY_NOTIFY_APPROVALS] = updated.notifyApprovals
            prefs[KEY_NOTIFY_TURN_COMPLETE] = updated.notifyTurnComplete
            prefs[KEY_NOTIFY_TURN_ERROR] = updated.notifyTurnError
            prefs[KEY_NOTIFY_INBOX] = updated.notifyInbox
            prefs[KEY_NOTIFY_BACKGROUND_KEEP_ALIVE] = updated.backgroundKeepAlive
        }
    }

    private fun decodePreferences(prefs: Preferences): HermesUserPreferences {
        val nodes = decodeNodes(prefs[KEY_NODES_JSON])
        val activeNodeId = prefs[KEY_ACTIVE_NODE_ID]
            ?.takeIf { id -> nodes.any { it.id == id } }
            ?: nodes.firstOrNull()?.id
            ?: if (allowMockMode) {
                HermesUserPreferences.DEFAULT_MOCK_NODE_ID
            } else {
                HermesUserPreferences.DEFAULT_LOCAL_NODE_ID
            }

        val codeFontPreset = CodeFontPreset.entries
            .firstOrNull { it.name == prefs[KEY_CODE_FONT_PRESET] }
            ?: CodeFontPreset.IOSEVKA
        val customCodeFontPath = prefs[KEY_CUSTOM_CODE_FONT_PATH]?.takeIf { it.isNotBlank() }
        val customCodeFontName = prefs[KEY_CUSTOM_CODE_FONT_NAME]?.takeIf { it.isNotBlank() }
        val codeFontSizeSp = (prefs[KEY_CODE_FONT_SIZE_SP] ?: HermesUserPreferences.DEFAULT_CODE_FONT_SIZE_SP)
            .coerceIn(
                HermesUserPreferences.MIN_CODE_FONT_SIZE_SP,
                HermesUserPreferences.MAX_CODE_FONT_SIZE_SP,
            )

        return HermesUserPreferences(
            themeMode = prefs[KEY_THEME_MODE] ?: "System",
            dynamicColor = prefs[KEY_DYNAMIC_COLOR] ?: false,
            reducedMotionOverride = prefs[KEY_REDUCED_MOTION_OVERRIDE],
            codeFontPreset = codeFontPreset,
            customCodeFontPath = customCodeFontPath,
            customCodeFontName = customCodeFontName,
            codeFontSizeSp = codeFontSizeSp,
            useMockMode = if (allowMockMode) (prefs[KEY_USE_MOCK_MODE] ?: true) else false,
            activeNodeId = activeNodeId,
            activeProfile = prefs[KEY_ACTIVE_PROFILE] ?: "default",
            nodes = nodes,
            lastActiveSessionIds = decodeLastActiveSessionIds(prefs[KEY_LAST_ACTIVE_SESSION_IDS_JSON]),
            notifications = decodeNotificationPreferences(prefs),
        )
    }

    private fun decodeNotificationPreferences(prefs: Preferences): NotificationPreferences =
        NotificationPreferences(
            enabled = prefs[KEY_NOTIFY_ENABLED] ?: true,
            notifyApprovals = prefs[KEY_NOTIFY_APPROVALS] ?: true,
            notifyTurnComplete = prefs[KEY_NOTIFY_TURN_COMPLETE] ?: true,
            notifyTurnError = prefs[KEY_NOTIFY_TURN_ERROR] ?: true,
            notifyInbox = prefs[KEY_NOTIFY_INBOX] ?: true,
            backgroundKeepAlive = prefs[KEY_NOTIFY_BACKGROUND_KEEP_ALIVE] ?: true,
        )

    private fun decodeLastActiveSessionIds(rawJson: String?): Map<String, String> {
        if (rawJson.isNullOrBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, String>>(rawJson)
        }.getOrElse { emptyMap() }
    }

    private fun decodeNodes(rawJson: String?): List<GatewayNodeConfig> {
        if (rawJson.isNullOrBlank()) {
            return HermesUserPreferences.defaultGatewayNodes(includeMock = allowMockMode)
        }
        return runCatching {
            val decoded = json.decodeFromString<List<GatewayNodeConfig>>(rawJson)
            val filtered = if (allowMockMode) {
                decoded
            } else {
                decoded.filterNot {
                    it.kind == NodeKind.MOCK || it.id == HermesUserPreferences.DEFAULT_MOCK_NODE_ID
                }
            }
            filtered.ifEmpty { HermesUserPreferences.defaultGatewayNodes(includeMock = allowMockMode) }
        }.getOrElse {
            HermesUserPreferences.defaultGatewayNodes(includeMock = allowMockMode)
        }
    }

    companion object {
        private const val PREFERENCES_FILE = "hermes_user_preferences"

        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        private val KEY_REDUCED_MOTION_OVERRIDE = booleanPreferencesKey("reduced_motion_override")
        private val KEY_CODE_FONT_PRESET = stringPreferencesKey("code_font_preset")
        private val KEY_CUSTOM_CODE_FONT_PATH = stringPreferencesKey("custom_code_font_path")
        private val KEY_CUSTOM_CODE_FONT_NAME = stringPreferencesKey("custom_code_font_name")
        private val KEY_CODE_FONT_SIZE_SP = intPreferencesKey("code_font_size_sp")
        private val KEY_USE_MOCK_MODE = booleanPreferencesKey("use_mock_mode")
        private val KEY_ACTIVE_NODE_ID = stringPreferencesKey("active_node_id")
        private val KEY_ACTIVE_PROFILE = stringPreferencesKey("active_profile")
        private val KEY_NODES_JSON = stringPreferencesKey("gateway_nodes_json")
        private val KEY_LAST_ACTIVE_SESSION_IDS_JSON = stringPreferencesKey("last_active_session_ids_json")
        private val KEY_NOTIFY_ENABLED = booleanPreferencesKey("notify_enabled")
        private val KEY_NOTIFY_APPROVALS = booleanPreferencesKey("notify_approvals")
        private val KEY_NOTIFY_TURN_COMPLETE = booleanPreferencesKey("notify_turn_complete")
        private val KEY_NOTIFY_TURN_ERROR = booleanPreferencesKey("notify_turn_error")
        private val KEY_NOTIFY_INBOX = booleanPreferencesKey("notify_inbox")
        private val KEY_NOTIFY_BACKGROUND_KEEP_ALIVE = booleanPreferencesKey("notify_background_keep_alive")

        val DefaultJson: Json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun create(
            context: Context,
            scope: CoroutineScope,
            allowMockMode: Boolean = BuildConfig.DEBUG,
        ): HermesPreferencesStore {
            val dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { context.preferencesDataStoreFile(PREFERENCES_FILE) },
            )
            return HermesPreferencesStore(dataStore = dataStore, allowMockMode = allowMockMode)
        }
    }
}
