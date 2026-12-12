package moe.okay.hermes_master.app.ui

import androidx.annotation.StringRes
import androidx.navigation3.runtime.NavKey
import androidx.savedstate.serialization.SavedStateConfiguration
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import moe.okay.hermes_master.BuildConfig
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.model.HermesRoute

enum class HermesTopLevelTab(
    val route: HermesRoute,
    @param:StringRes val labelRes: Int,
) {
    Chat(HermesRoute.Chat(), R.string.nav_chat),
    Inbox(HermesRoute.Inbox, R.string.nav_inbox),
    Skills(HermesRoute.Skills(), R.string.nav_skills),
    Mcp(HermesRoute.Mcp(), R.string.nav_mcp),
    Terminal(HermesRoute.Terminal(), R.string.nav_terminal),
}

val HermesNavSavedStateConfiguration: SavedStateConfiguration = SavedStateConfiguration {
    serializersModule = SerializersModule {
        polymorphic(NavKey::class) {
            subclass(HermesRoute.Chat::class)
            subclass(HermesRoute.Inbox::class)
            subclass(HermesRoute.Skills::class)
            subclass(HermesRoute.Mcp::class)
            subclass(HermesRoute.Terminal::class)
            subclass(HermesRoute.Settings::class)
            subclass(HermesRoute.NodeDiagnostics::class)
            subclass(HermesRoute.DesignSystemGallery::class)
        }
    }
}

/**
 * Pure Navigation 3 backstack coordinator usable both in Compose [NavBackStack] and JUnit tests.
 */
object HermesBackStackController {
    fun currentRoute(backStack: List<NavKey>): HermesRoute =
        (backStack.lastOrNull() as? HermesRoute) ?: HermesRoute.Chat()

    fun selectedTab(backStack: List<NavKey>): HermesTopLevelTab =
        when (currentRoute(backStack)) {
            is HermesRoute.Chat -> HermesTopLevelTab.Chat
            HermesRoute.Inbox -> HermesTopLevelTab.Inbox
            is HermesRoute.Skills -> HermesTopLevelTab.Skills
            is HermesRoute.Mcp -> HermesTopLevelTab.Mcp
            is HermesRoute.Terminal -> HermesTopLevelTab.Terminal
            HermesRoute.Settings,
            is HermesRoute.NodeDiagnostics,
            HermesRoute.DesignSystemGallery,
            -> HermesTopLevelTab.Chat
        }

    fun showPrimaryNavigation(backStack: List<NavKey>): Boolean =
        when (currentRoute(backStack)) {
            HermesRoute.Settings,
            is HermesRoute.NodeDiagnostics,
            HermesRoute.DesignSystemGallery,
            -> false
            else -> true
        }

    fun selectTab(backStack: MutableList<NavKey>, tab: HermesTopLevelTab) {
        val current = backStack.lastOrNull()
        val sameTab = when (tab) {
            HermesTopLevelTab.Chat -> current is HermesRoute.Chat
            HermesTopLevelTab.Inbox -> current == HermesRoute.Inbox
            HermesTopLevelTab.Skills -> current is HermesRoute.Skills
            HermesTopLevelTab.Mcp -> current is HermesRoute.Mcp
            HermesTopLevelTab.Terminal -> current is HermesRoute.Terminal
        }
        if (sameTab) return

        val root = backStack.firstOrNull() ?: HermesRoute.Chat()
        backStack.clear()
        backStack.add(root)
        if (tab != HermesTopLevelTab.Chat) {
            backStack.add(tab.route)
        }
    }

    fun openChat(backStack: MutableList<NavKey>, sessionId: String? = null) {
        val target = HermesRoute.Chat(sessionId = sessionId)
        backStack.clear()
        backStack.add(target)
    }

    fun openSettings(backStack: MutableList<NavKey>) {
        if (backStack.lastOrNull() != HermesRoute.Settings) {
            backStack.add(HermesRoute.Settings)
        }
    }

    fun openDiagnostics(backStack: MutableList<NavKey>, nodeId: String? = null) {
        val target = HermesRoute.NodeDiagnostics(nodeId = nodeId)
        if (backStack.lastOrNull() != target) {
            backStack.add(target)
        }
    }

    fun openGallery(
        backStack: MutableList<NavKey>,
        allowDebugFeatures: Boolean = BuildConfig.DEBUG,
    ) {
        if (!allowDebugFeatures) return
        if (backStack.lastOrNull() != HermesRoute.DesignSystemGallery) {
            backStack.add(HermesRoute.DesignSystemGallery)
        }
    }

    fun popBack(backStack: MutableList<NavKey>): Boolean {
        if (backStack.size <= 1) return false
        backStack.removeAt(backStack.lastIndex)
        return true
    }
}
