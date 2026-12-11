package moe.okay.hermes_master

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class HermesDeviceSmokeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun launchChatSwitchAllPrimaryTabsAndOpenSettingsDiagnostics() {
        val activity = composeRule.activity
        val chatLabel = activity.getString(R.string.nav_chat)
        val inboxLabel = activity.getString(R.string.nav_inbox)
        val skillsLabel = activity.getString(R.string.nav_skills)
        val mcpLabel = activity.getString(R.string.nav_mcp)
        val terminalLabel = activity.getString(R.string.nav_terminal)
        val settingsLabel = activity.getString(R.string.nav_settings)
        val backLabel = activity.getString(R.string.nav_back)

        // 1. Chat cold start on Mock Sandbox with readable session title
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Gateway Operations").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText("Gateway Operations").onFirst().assertIsDisplayed()

        // 2. Inbox opens on ListPane on Compact phones
        composeRule.onNodeWithText(inboxLabel).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Nightly Security Audit").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText("Nightly Security Audit").onFirst().assertIsDisplayed()

        // 3. Skills opens on ListPane + Memory tab visible
        composeRule.onNodeWithText(skillsLabel).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("git-release-guard").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText("git-release-guard").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText(activity.getString(R.string.skills_tab_memory)).assertIsDisplayed()

        // 4. MCP opens on ListPane with both seeded servers
        composeRule.onNodeWithText(mcpLabel).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("github-mcp").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText("github-mcp").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("sentry-remote").onFirst().assertIsDisplayed()

        // 5. Terminal renders shell prompt & shortcut strip
        composeRule.onNodeWithText(terminalLabel).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Hermes Host Shell Ready", substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithText("Ctrl+C").assertIsDisplayed()

        // 6. Navigate back to Chat -> Settings -> Node Diagnostics -> back to Chat
        composeRule.onNodeWithText(chatLabel).performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodes(hasContentDescription(settingsLabel) or hasText(settingsLabel))
            .onFirst()
            .performClick()

        val settingsTitle = activity.getString(R.string.settings_title)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(settingsTitle).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(settingsTitle).assertIsDisplayed()

        val diagnoseLabel = activity.getString(R.string.settings_node_diagnose)
        composeRule.onAllNodesWithText(diagnoseLabel).onFirst().performClick()

        val diagnosticsTitle = activity.getString(R.string.diagnostics_title)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(diagnosticsTitle).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("HTTP /api/health").assertIsDisplayed()

        composeRule.onNodeWithContentDescription(backLabel).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(settingsTitle).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription(backLabel).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Gateway Operations").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
