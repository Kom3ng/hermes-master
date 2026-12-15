package moe.okay.hermes_master.core.notifications

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.HermesNotificationEvent
import moe.okay.hermes_master.core.model.NotificationNavTarget
import moe.okay.hermes_master.data.hermes.HermesRepository

@OptIn(ExperimentalCoroutinesApi::class)
class HermesNotificationCoordinator(
    private val context: Context,
    private val appScope: CoroutineScope,
    private val repository: HermesRepository,
    val notificationManager: HermesNotificationManager,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : Application.ActivityLifecycleCallbacks {

    private val decisionEngine = NotificationDecisionEngine()

    private var startedActivityCount = 0
    private var keepAliveActive = false
    private val _isAppForeground = MutableStateFlow(false)
    val isAppForeground: StateFlow<Boolean> = _isAppForeground.asStateFlow()

    private val _isInboxVisible = MutableStateFlow(false)
    private val _refreshTick = MutableStateFlow(0)
    private val _pendingNavTarget = MutableStateFlow<NotificationNavTarget?>(null)
    val pendingNavTarget: StateFlow<NotificationNavTarget?> = _pendingNavTarget.asStateFlow()

    fun start() {
        notificationManager.ensureChannels()
        appScope.launch {
            repository.activeClient
                .flatMapLatest { it.notificationEvents }
                .collect { event ->
                    handleNotificationEvent(event)
                }
        }
        appScope.launch {
            val connectionFlow = repository.activeClient.flatMapLatest { it.connectionState }
            combine(
                repository.preferences,
                connectionFlow,
                isAppForeground,
                _refreshTick,
            ) { prefs, connState, foreground, _ ->
                val nodeName = prefs.activeNode?.name ?: "Hermes"
                val shouldRun = prefs.notifications.enabled &&
                    prefs.notifications.backgroundKeepAlive &&
                    notificationManager.hasNotificationPermission() &&
                    connState !is ConnectionState.Idle &&
                    connState !is ConnectionState.Disconnected &&
                    connState !is ConnectionState.AuthRequired
                Triple(shouldRun, foreground, nodeName to (connState is ConnectionState.Ready))
            }
                .distinctUntilChanged()
                .collect { (shouldRun, foreground, nodeStatus) ->
                    val (nodeName, isConnected) = nodeStatus
                    if (shouldRun && (foreground || keepAliveActive)) {
                        try {
                            HermesKeepAliveService.startOrUpdate(
                                context = context,
                                nodeName = nodeName,
                                isConnected = isConnected,
                            )
                            keepAliveActive = true
                        } catch (_: Throwable) {
                            keepAliveActive = false
                        }
                    } else if (!shouldRun && keepAliveActive) {
                        try {
                            HermesKeepAliveService.stop(context)
                        } catch (_: Throwable) {
                        }
                        keepAliveActive = false
                    }
                }
        }
    }

    fun setInboxVisible(visible: Boolean) {
        _isInboxVisible.value = visible
    }

    fun refreshKeepAlive() {
        _refreshTick.value += 1
    }

    fun submitNavTarget(target: NotificationNavTarget?) {
        if (target != null) {
            _pendingNavTarget.value = target
        }
    }

    fun consumeNavTarget(target: NotificationNavTarget) {
        if (_pendingNavTarget.value == target) {
            _pendingNavTarget.value = null
        }
    }

    private fun handleNotificationEvent(event: HermesNotificationEvent) {
        val prefs = repository.preferences.value.notifications
        val foreground = _isAppForeground.value
        val activeSessionId = repository.activeClient.value.activeSessionId.value
        val timestamp = nowMs()

        when (event) {
            is HermesNotificationEvent.ApprovalRequested -> {
                if (decisionEngine.shouldNotifyApproval(
                        prefs = prefs,
                        approval = event.approval,
                        isAppForeground = foreground,
                        activeSessionId = activeSessionId,
                        nowMs = timestamp,
                    )
                ) {
                    val sessionTitle = repository.activeClient.value.sessions.value
                        .firstOrNull { it.sessionId == event.approval.sessionId }
                        ?.title
                        .orEmpty()
                    notificationManager.notifyApproval(event.approval, sessionTitle)
                }
            }

            is HermesNotificationEvent.ApprovalResolved -> {
                notificationManager.cancelApproval(event.approvalKey)
            }

            is HermesNotificationEvent.TurnCompleted -> {
                if (decisionEngine.shouldNotifyTurnDone(
                        prefs = prefs,
                        sessionId = event.sessionId,
                        isError = false,
                        isAppForeground = foreground,
                        nowMs = timestamp,
                    )
                ) {
                    notificationManager.notifyTurnComplete(
                        sessionId = event.sessionId,
                        sessionTitle = event.sessionTitle,
                        replyPreview = event.replyPreview,
                    )
                }
            }

            is HermesNotificationEvent.TurnFailed -> {
                if (decisionEngine.shouldNotifyTurnDone(
                        prefs = prefs,
                        sessionId = event.sessionId,
                        isError = true,
                        isAppForeground = foreground,
                        nowMs = timestamp,
                    )
                ) {
                    notificationManager.notifyTurnError(
                        sessionId = event.sessionId,
                        sessionTitle = event.sessionTitle,
                        errorMessage = event.errorMessage,
                    )
                }
            }

            is HermesNotificationEvent.InboxArrived -> {
                if (decisionEngine.shouldNotifyInbox(
                        prefs = prefs,
                        itemId = event.item.sessionId,
                        isAppForeground = foreground,
                        isInboxVisible = _isInboxVisible.value,
                        nowMs = timestamp,
                    )
                ) {
                    notificationManager.notifyInboxItem(event.item)
                }
            }
        }
    }

    override fun onActivityStarted(activity: Activity) {
        startedActivityCount += 1
        _isAppForeground.value = startedActivityCount > 0
    }

    override fun onActivityStopped(activity: Activity) {
        startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
        _isAppForeground.value = startedActivityCount > 0
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
