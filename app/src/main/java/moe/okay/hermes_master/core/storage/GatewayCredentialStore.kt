package moe.okay.hermes_master.core.storage

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.FileStorage
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.tink.AeadSerializer
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import moe.okay.hermes_master.core.model.GatewayNodeSecret
import moe.okay.hermes_master.core.model.GatewaySecretVault

/**
 * Abstraction for node-scoped sensitive credentials (Bearer, session, and refresh tokens).
 */
interface CredentialVault {
    suspend fun getSecret(nodeId: String): GatewayNodeSecret?
    suspend fun saveSecret(secret: GatewayNodeSecret)
    suspend fun deleteSecret(nodeId: String)
    fun observeConfiguredNodeIds(): Flow<Set<String>>
}

/**
 * In-memory credential vault used in deterministic JVM unit tests and Mock mode.
 */
class InMemoryCredentialVault(
    initialSecrets: Map<String, GatewayNodeSecret> = emptyMap(),
) : CredentialVault {
    private val state = MutableStateFlow(initialSecrets)

    override suspend fun getSecret(nodeId: String): GatewayNodeSecret? = state.value[nodeId]

    override suspend fun saveSecret(secret: GatewayNodeSecret) {
        state.update { current -> current + (secret.nodeId to secret) }
    }

    override suspend fun deleteSecret(nodeId: String) {
        state.update { current -> current - nodeId }
    }

    override fun observeConfiguredNodeIds(): Flow<Set<String>> =
        state.map { secrets ->
            secrets.filterValues { it.hasAnyCredential }.keys
        }
}

private class GatewaySecretVaultSerializer(
    private val json: Json,
) : Serializer<GatewaySecretVault> {
    override val defaultValue: GatewaySecretVault = GatewaySecretVault()

    override suspend fun readFrom(input: InputStream): GatewaySecretVault {
        val raw = input.readBytes().decodeToString()
        if (raw.isBlank()) return defaultValue
        return try {
            json.decodeFromString<GatewaySecretVault>(raw)
        } catch (e: SerializationException) {
            throw CorruptionException("Corrupted gateway credential payload", e)
        }
    }

    override suspend fun writeTo(t: GatewaySecretVault, output: OutputStream) {
        output.write(json.encodeToString(t).encodeToByteArray())
    }
}

/**
 * Encrypted multi-node credential vault backed by `datastore-tink` (`AeadSerializer` + `DataStore.Builder`)
 * and Android Keystore hardware-backed AES256-GCM master key.
 */
class TinkGatewayCredentialStore(
    context: Context,
    scope: CoroutineScope,
    json: Json = HermesPreferencesStore.DefaultJson,
) : CredentialVault {
    private val aead: Aead = buildOrLoadAead(context.applicationContext)

    private val encryptedSerializer: AeadSerializer<GatewaySecretVault> = AeadSerializer(
        aead = aead,
        wrappedSerializer = GatewaySecretVaultSerializer(json),
        associatedData = ASSOCIATED_DATA,
    )

    private val dataStore: DataStore<GatewaySecretVault> = DataStore.Builder(
        storage = FileStorage(
            serializer = encryptedSerializer,
            produceFile = {
                File(context.applicationContext.filesDir, "datastore/$VAULT_FILE_NAME").apply {
                    parentFile?.mkdirs()
                }
            },
        ),
        context = scope.coroutineContext,
    )
        .setCorruptionHandler(ReplaceFileCorruptionHandler { GatewaySecretVault() })
        .build()

    override suspend fun getSecret(nodeId: String): GatewayNodeSecret? =
        dataStore.data.first().secrets[nodeId]

    override suspend fun saveSecret(secret: GatewayNodeSecret) {
        dataStore.updateData { vault ->
            if (secret.hasAnyCredential) {
                vault.copy(secrets = vault.secrets + (secret.nodeId to secret))
            } else {
                vault.copy(secrets = vault.secrets - secret.nodeId)
            }
        }
    }

    override suspend fun deleteSecret(nodeId: String) {
        dataStore.updateData { vault ->
            vault.copy(secrets = vault.secrets - nodeId)
        }
    }

    override fun observeConfiguredNodeIds(): Flow<Set<String>> =
        dataStore.data.map { vault ->
            vault.secrets.filterValues { it.hasAnyCredential }.keys
        }

    companion object {
        private const val VAULT_FILE_NAME = "hermes_gateway_secrets.aead"
        private const val KEYSET_NAME = "hermes_master_secret_keyset"
        private const val PREF_FILE_NAME = "hermes_master_tink_keyset_prefs"
        private const val MASTER_KEY_URI = "android-keystore://hermes_master_credential_key"
        private val ASSOCIATED_DATA = "moe.okay.hermes_master.gateway_vault.v1".encodeToByteArray()

        @Volatile
        private var tinkRegistered = false

        private fun buildOrLoadAead(context: Context): Aead {
            if (!tinkRegistered) {
                synchronized(this) {
                    if (!tinkRegistered) {
                        AeadConfig.register()
                        tinkRegistered = true
                    }
                }
            }
            val keysetHandle = AndroidKeysetManager.Builder()
                .withSharedPref(context, KEYSET_NAME, PREF_FILE_NAME)
                .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                .withMasterKeyUri(MASTER_KEY_URI)
                .build()
                .keysetHandle
            return keysetHandle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        }
    }
}
