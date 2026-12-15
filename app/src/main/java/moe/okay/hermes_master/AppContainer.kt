package moe.okay.hermes_master

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import moe.okay.hermes_master.core.network.HermesOkHttpFactory
import moe.okay.hermes_master.core.notifications.HermesNotificationCoordinator
import moe.okay.hermes_master.core.notifications.HermesNotificationManager
import moe.okay.hermes_master.core.storage.CredentialVault
import moe.okay.hermes_master.core.storage.HermesPreferencesStore
import moe.okay.hermes_master.core.storage.TinkGatewayCredentialStore
import moe.okay.hermes_master.data.hermes.HermesRepository
import moe.okay.hermes_master.data.hermes.MockHermesClient
import moe.okay.hermes_master.data.hermes.RealHermesClient
import okhttp3.OkHttpClient

/**
 * Manual dependency injection container shared across Activity and Navigation 3 entries.
 */
class AppContainer(
    context: Context,
) {
    val applicationContext: Context = context.applicationContext
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val okHttpClient: OkHttpClient = HermesOkHttpFactory.create(
        enableHttpLogging = BuildConfig.DEBUG,
        logSink = if (BuildConfig.DEBUG) { line -> println("HermesHttp: $line") } else null,
    )

    val preferencesStore: HermesPreferencesStore = HermesPreferencesStore.create(
        context = applicationContext,
        scope = CoroutineScope(appScope.coroutineContext + Dispatchers.IO),
        allowMockMode = BuildConfig.DEBUG,
    )

    val credentialVault: CredentialVault = TinkGatewayCredentialStore(
        context = applicationContext,
        scope = CoroutineScope(appScope.coroutineContext + Dispatchers.IO),
    )

    val realHermesClient: RealHermesClient = RealHermesClient(
        okHttpClient = okHttpClient,
        credentialVault = credentialVault,
        appScope = appScope,
        preferredSessionIdProvider = { nodeId, profile ->
            preferencesStore.preferences.first().lastActiveSessionIdFor(nodeId, profile)
        },
        onActiveSessionChanged = { nodeId, profile, sessionId ->
            preferencesStore.updateLastActiveSessionId(nodeId, profile, sessionId)
        },
    )

    val mockHermesClient: MockHermesClient? = if (BuildConfig.DEBUG) {
        MockHermesClient(scope = appScope)
    } else {
        null
    }

    val hermesRepository: HermesRepository = HermesRepository(
        preferencesStore = preferencesStore,
        credentialVault = credentialVault,
        realClient = realHermesClient,
        mockClient = mockHermesClient,
        appScope = appScope,
    )

    val notificationManager: HermesNotificationManager = HermesNotificationManager(
        context = applicationContext,
    )

    val notificationCoordinator: HermesNotificationCoordinator = HermesNotificationCoordinator(
        context = applicationContext,
        appScope = appScope,
        repository = hermesRepository,
        notificationManager = notificationManager,
    )
}

inline fun <reified VM : ViewModel> hermesViewModelFactory(
    crossinline create: () -> VM,
): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(VM::class.java)) {
            return create() as T
        }
        throw IllegalArgumentException("Unsupported ViewModel class: ${modelClass.name}")
    }
}
