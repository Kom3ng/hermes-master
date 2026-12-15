package moe.okay.hermes_master.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.WideNavigationRail
import androidx.compose.material3.WideNavigationRailItem
import androidx.compose.material3.WideNavigationRailValue
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.rememberWideNavigationRailState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.window.core.layout.WindowSizeClass
import kotlinx.coroutines.launch
import moe.okay.hermes_master.AppContainer
import moe.okay.hermes_master.BuildConfig
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.theme.HermesThemeMode
import moe.okay.hermes_master.core.model.HermesRoute
import moe.okay.hermes_master.core.model.NotificationNavTarget
import moe.okay.hermes_master.feature.chat.ChatRoute
import moe.okay.hermes_master.feature.inbox.InboxRoute
import moe.okay.hermes_master.feature.mcp.McpRoute
import moe.okay.hermes_master.feature.settings.DesignSystemGalleryScreen
import moe.okay.hermes_master.feature.settings.NodeDiagnosticsRoute
import moe.okay.hermes_master.feature.settings.SettingsRoute
import moe.okay.hermes_master.feature.skills.SkillsRoute
import moe.okay.hermes_master.feature.terminal.TerminalRoute

@Composable
fun HermesAppShell(
    container: AppContainer,
    modifier: Modifier = Modifier,
) {
    val backStack = rememberNavBackStack(HermesNavSavedStateConfiguration, HermesRoute.Chat())
    val adaptiveInfo = currentWindowAdaptiveInfoV2()
    val widthClass = adaptiveInfo.windowSizeClass
    val isExpanded = widthClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)
    val isMedium = !isExpanded && widthClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)
    val isCompact = !isExpanded && !isMedium

    val activeClient by container.hermesRepository.activeClient.collectAsStateWithLifecycle()
    val inboxItems by remember(activeClient) { activeClient.inboxItems }.collectAsStateWithLifecycle()
    val prefs by container.hermesRepository.preferences.collectAsStateWithLifecycle()
    val pendingNavTarget by container.notificationCoordinator.pendingNavTarget.collectAsStateWithLifecycle()
    val unreadInboxCount = inboxItems.count { it.unread }

    LaunchedEffect(Unit) {
        container.hermesRepository.ensureConnectedActiveNode()
    }

    val selectedTab = HermesBackStackController.selectedTab(backStack)
    val showPrimaryNavigation = HermesBackStackController.showPrimaryNavigation(backStack)
    val railState = rememberWideNavigationRailState(
        initialValue = if (isExpanded) WideNavigationRailValue.Expanded else WideNavigationRailValue.Collapsed,
    )
    val scope = rememberCoroutineScope()

    LaunchedEffect(selectedTab) {
        container.notificationCoordinator.setInboxVisible(selectedTab == HermesTopLevelTab.Inbox)
    }

    LaunchedEffect(pendingNavTarget) {
        val target = pendingNavTarget ?: return@LaunchedEffect
        when (target.tab) {
            NotificationNavTarget.TAB_INBOX -> {
                HermesBackStackController.selectTab(backStack, HermesTopLevelTab.Inbox)
            }
            NotificationNavTarget.TAB_CHAT -> {
                val sid = target.sessionId
                HermesBackStackController.openChat(backStack, sid)
                if (!sid.isNullOrBlank()) {
                    container.hermesRepository.activeClient.value.openSession(sid)
                }
            }
        }
        container.notificationCoordinator.consumeNavTarget(target)
    }

    val navContent: @Composable (Modifier) -> Unit = { navModifier ->
        NavDisplay(
            backStack = backStack,
            onBack = { HermesBackStackController.popBack(backStack) },
            modifier = navModifier,
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            entryProvider = entryProvider<NavKey> {
                entry<HermesRoute.Chat> { route ->
                    ChatRoute(
                        container = container,
                        initialSessionId = route.sessionId,
                        onOpenSettings = { HermesBackStackController.openSettings(backStack) },
                        onOpenDiagnostics = { nodeId ->
                            HermesBackStackController.openDiagnostics(backStack, nodeId)
                        },
                    )
                }
                entry<HermesRoute.Inbox> {
                    InboxRoute(
                        container = container,
                        onPromoteToChat = { sessionId ->
                            HermesBackStackController.openChat(backStack, sessionId)
                        },
                        onOpenDiagnostics = {
                            HermesBackStackController.openDiagnostics(backStack, prefs.activeNode?.id)
                        },
                    )
                }
                entry<HermesRoute.Skills> {
                    SkillsRoute(
                        container = container,
                        onAskAboutSkill = { prompt ->
                            scope.launch {
                                val client = container.hermesRepository.activeClient.value
                                val created = client.createSession(title = "Skill Guidance").getOrNull()
                                if (created != null) {
                                    client.sendPrompt(created.sessionId, prompt)
                                    HermesBackStackController.openChat(backStack, created.sessionId)
                                }
                            }
                        },
                    )
                }
                entry<HermesRoute.Mcp> {
                    McpRoute(container = container)
                }
                entry<HermesRoute.Terminal> {
                    TerminalRoute(container = container)
                }
                entry<HermesRoute.Settings> {
                    SettingsRoute(
                        container = container,
                        onNavigateBack = { HermesBackStackController.popBack(backStack) },
                        onOpenDiagnostics = { nodeId ->
                            HermesBackStackController.openDiagnostics(backStack, nodeId)
                        },
                        onOpenGallery = { HermesBackStackController.openGallery(backStack) },
                    )
                }
                entry<HermesRoute.NodeDiagnostics> { route ->
                    NodeDiagnosticsRoute(
                        container = container,
                        nodeId = route.nodeId,
                        onNavigateBack = { HermesBackStackController.popBack(backStack) },
                        onSwitchToMock = { HermesBackStackController.openChat(backStack) },
                    )
                }
                entry<HermesRoute.DesignSystemGallery> {
                    if (BuildConfig.DEBUG) {
                        val themeMode = when (prefs.themeMode) {
                            HermesThemeMode.Light.name -> HermesThemeMode.Light
                            HermesThemeMode.Dark.name -> HermesThemeMode.Dark
                            else -> HermesThemeMode.System
                        }
                        DesignSystemGalleryScreen(
                            themeMode = themeMode,
                            onThemeModeChange = { next ->
                                scope.launch { container.preferencesStore.updateThemeMode(next.name) }
                            },
                            dynamicColor = prefs.dynamicColor,
                            onDynamicColorChange = { next ->
                                scope.launch { container.preferencesStore.updateDynamicColor(next) }
                            },
                            reducedMotion = prefs.reducedMotionOverride ?: false,
                            onReducedMotionChange = { next ->
                                scope.launch {
                                    container.preferencesStore.updateReducedMotionOverride(if (next) true else null)
                                }
                            },
                            onNavigateBack = { HermesBackStackController.popBack(backStack) },
                        )
                    } else {
                        LaunchedEffect(Unit) {
                            HermesBackStackController.popBack(backStack)
                        }
                    }
                }
            },
        )
    }

    if (isCompact) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (showPrimaryNavigation) {
                    ShortNavigationBar {
                        HermesTopLevelTab.entries.forEach { tab ->
                            ShortNavigationBarItem(
                                selected = selectedTab == tab,
                                onClick = { HermesBackStackController.selectTab(backStack, tab) },
                                icon = { TabIconWithBadge(tab = tab, unreadInboxCount = unreadInboxCount) },
                                label = {
                                    Text(
                                        text = stringResource(tab.labelRes),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding),
            ) {
                navContent(Modifier.fillMaxSize())
            }
        }
    } else {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding),
            ) {
                if (showPrimaryNavigation) {
                    val railExpanded = railState.targetValue == WideNavigationRailValue.Expanded
                    WideNavigationRail(
                        modifier = Modifier.fillMaxHeight(),
                        state = railState,
                        header = {
                            IconButton(
                                onClick = { scope.launch { railState.toggle() } },
                                modifier = Modifier.padding(start = 16.dp),
                            ) {
                                Icon(
                                    imageVector = if (railExpanded) HermesIcons.MenuOpen else HermesIcons.Menu,
                                    contentDescription = stringResource(
                                        if (railExpanded) R.string.nav_collapse_rail else R.string.nav_expand_rail,
                                    ),
                                )
                            }
                        },
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            HermesTopLevelTab.entries.forEach { tab ->
                                WideNavigationRailItem(
                                    selected = selectedTab == tab,
                                    onClick = { HermesBackStackController.selectTab(backStack, tab) },
                                    icon = { TabIconWithBadge(tab = tab, unreadInboxCount = unreadInboxCount) },
                                    label = {
                                        Text(
                                            text = stringResource(tab.labelRes),
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    railExpanded = railExpanded,
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            WideNavigationRailItem(
                                selected = HermesBackStackController.currentRoute(backStack) == HermesRoute.Settings,
                                onClick = { HermesBackStackController.openSettings(backStack) },
                                icon = {
                                    Icon(
                                        imageVector = HermesIcons.Settings,
                                        contentDescription = null,
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(R.string.nav_settings),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                railExpanded = railExpanded,
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    navContent(Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun TabIconWithBadge(
    tab: HermesTopLevelTab,
    unreadInboxCount: Int,
) {
    val iconVector = when (tab) {
        HermesTopLevelTab.Chat -> HermesIcons.Chat
        HermesTopLevelTab.Inbox -> HermesIcons.Inbox
        HermesTopLevelTab.Skills -> HermesIcons.Skills
        HermesTopLevelTab.Mcp -> HermesIcons.Mcp
        HermesTopLevelTab.Terminal -> HermesIcons.Terminal
    }
    if (tab == HermesTopLevelTab.Inbox && unreadInboxCount > 0) {
        BadgedBox(
            badge = {
                Badge {
                    Text(unreadInboxCount.toString())
                }
            },
        ) {
            Icon(imageVector = iconVector, contentDescription = null)
        }
    } else {
        Icon(imageVector = iconVector, contentDescription = null)
    }
}
