package moe.okay.hermes_master

import android.app.Application

class HermesApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notificationCoordinator.start()
        registerActivityLifecycleCallbacks(container.notificationCoordinator)
    }
}
