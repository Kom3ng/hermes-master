package moe.okay.hermes_master.app.ui

import androidx.navigation3.runtime.NavKey
import moe.okay.hermes_master.core.model.HermesRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesNavStateTest {
    @Test
    fun selectTabAndSubRoutes_manageBackStackAndPrimaryChromeVisibility() {
        val backStack = mutableListOf<NavKey>(HermesRoute.Chat())
        assertEquals(HermesTopLevelTab.Chat, HermesBackStackController.selectedTab(backStack))
        assertTrue(HermesBackStackController.showPrimaryNavigation(backStack))

        HermesBackStackController.selectTab(backStack, HermesTopLevelTab.Inbox)
        assertEquals(HermesTopLevelTab.Inbox, HermesBackStackController.selectedTab(backStack))
        assertTrue(HermesBackStackController.showPrimaryNavigation(backStack))

        HermesBackStackController.openSettings(backStack)
        assertEquals(HermesRoute.Settings, HermesBackStackController.currentRoute(backStack))
        assertFalse(HermesBackStackController.showPrimaryNavigation(backStack))

        HermesBackStackController.openDiagnostics(backStack, "local-9119")
        assertEquals(
            HermesRoute.NodeDiagnostics("local-9119"),
            HermesBackStackController.currentRoute(backStack),
        )
        assertFalse(HermesBackStackController.showPrimaryNavigation(backStack))

        assertTrue(HermesBackStackController.popBack(backStack))
        assertEquals(HermesRoute.Settings, HermesBackStackController.currentRoute(backStack))

        assertTrue(HermesBackStackController.popBack(backStack))
        assertEquals(HermesRoute.Inbox, HermesBackStackController.currentRoute(backStack))

        HermesBackStackController.openChat(backStack, "inbox-cron-nightly")
        assertEquals(
            HermesRoute.Chat("inbox-cron-nightly"),
            HermesBackStackController.currentRoute(backStack),
        )
        assertFalse(HermesBackStackController.popBack(backStack))
    }
}
