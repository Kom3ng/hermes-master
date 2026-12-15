package moe.okay.hermes_master.core.notifications

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import kotlinx.coroutines.launch
import moe.okay.hermes_master.HermesApplication

class HermesKeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_FROM_NOTIFICATION -> {
                val app = application as? HermesApplication
                app?.container?.let { container ->
                    container.appScope.launch {
                        container.preferencesStore.updateNotificationPreferences {
                            it.copy(backgroundKeepAlive = false)
                        }
                    }
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START, null -> {
                val nodeName = intent?.getStringExtra(EXTRA_NODE_NAME).orEmpty().ifBlank { "Hermes" }
                val isConnected = intent?.getBooleanExtra(EXTRA_CONNECTED, false) ?: false
                val manager = (application as? HermesApplication)?.container?.notificationManager
                    ?: HermesNotificationManager(this)
                val stopIntent = Intent(this, HermesKeepAliveService::class.java).apply {
                    action = ACTION_STOP_FROM_NOTIFICATION
                }
                val stopPendingIntent = PendingIntent.getService(
                    this,
                    ACTION_STOP_REQUEST_CODE,
                    stopIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val notification = manager.buildKeepAliveNotification(
                    nodeName = nodeName,
                    isConnected = isConnected,
                    stopPendingIntent = stopPendingIntent,
                )
                runCatching {
                    startForeground(
                        HermesNotificationManager.KEEP_ALIVE_NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                    )
                }.onFailure {
                    stopSelf()
                }
                return START_STICKY
            }

            else -> return START_NOT_STICKY
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    companion object {
        const val ACTION_START = "moe.okay.hermes_master.action.START_KEEP_ALIVE"
        const val ACTION_STOP = "moe.okay.hermes_master.action.STOP_KEEP_ALIVE"
        const val ACTION_STOP_FROM_NOTIFICATION = "moe.okay.hermes_master.action.STOP_KEEP_ALIVE_FROM_NOTIFY"

        private const val EXTRA_NODE_NAME = "node_name"
        private const val EXTRA_CONNECTED = "is_connected"
        private const val ACTION_STOP_REQUEST_CODE = 9190

        fun startOrUpdate(context: Context, nodeName: String, isConnected: Boolean) {
            val intent = Intent(context, HermesKeepAliveService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_NODE_NAME, nodeName)
                putExtra(EXTRA_CONNECTED, isConnected)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, HermesKeepAliveService::class.java).apply {
                action = ACTION_STOP
            }
            context.stopService(intent)
        }
    }
}
