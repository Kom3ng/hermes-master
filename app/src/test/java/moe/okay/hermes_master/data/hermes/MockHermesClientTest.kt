package moe.okay.hermes_master.data.hermes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.okay.hermes_master.core.model.ApprovalChoice
import moe.okay.hermes_master.core.model.ApprovalPath
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.HermesUserPreferences
import moe.okay.hermes_master.core.model.MemoryKind
import moe.okay.hermes_master.core.model.MessageStatus
import moe.okay.hermes_master.core.model.NodeKind
import moe.okay.hermes_master.core.model.TerminalTransportMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MockHermesClientTest {
    private lateinit var scope: CoroutineScope
    private lateinit var mockClient: MockHermesClient
    private val mockNode = GatewayNodeConfig(
        id = HermesUserPreferences.DEFAULT_MOCK_NODE_ID,
        name = "Offline Demo Sandbox",
        baseUrl = "https://mock.hermes.local",
        kind = NodeKind.MOCK,
    )

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        mockClient = MockHermesClient(scope = scope, stepDelayMs = 0L)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun fullOfflineWorkbenchEndToEnd_chatApprovalsInboxSkillsMcpTerminal(): Unit = runBlocking {
        withTimeout(5_000L) {
            mockClient.connect(mockNode, "default")
            assertTrue(mockClient.connectionState.value is ConnectionState.Ready)

            val session = mockClient.createSession("E2E Mock Check").getOrThrow()

            // 1. Standard Markdown streaming response
            mockClient.sendPrompt(session.sessionId, "Check gateway telemetry").getOrThrow()
            val msgsAfterSafe = mockClient.messagesBySession.first { map ->
                map[session.sessionId]?.lastOrNull()?.status == MessageStatus.COMPLETE
            }[session.sessionId].orEmpty()
            val assistantMsg = msgsAfterSafe.last()
            assertTrue(assistantMsg.reasoningText.isNotBlank())
            assertTrue(assistantMsg.toolCalls.isNotEmpty())
            assertTrue(assistantMsg.content.contains("```kotlin"))
            assertTrue((assistantMsg.usage?.totalTokens ?: 0) > 0)

            // 2. Path A approval (approve once)
            mockClient.sendPrompt(session.sessionId, "sudo rm /tmp/test.log").getOrThrow()
            val pathAApproval = mockClient.pendingApprovals.first { it.isNotEmpty() }.first()
            assertEquals(ApprovalPath.PATH_A_SERVER_REQUEST, pathAApproval.path)
            mockClient.respondApproval(pathAApproval.key, ApprovalChoice.ONCE).getOrThrow()
            mockClient.messagesBySession.first { map ->
                val last = map[session.sessionId]?.lastOrNull()
                last?.status == MessageStatus.COMPLETE && last.toolCalls.firstOrNull()?.resultSummary?.contains("once") == true
            }

            // 3. Path B approval (deny)
            mockClient.sendPrompt(session.sessionId, "deploy production cluster pathb").getOrThrow()
            val pathBApproval = mockClient.pendingApprovals.first { it.isNotEmpty() }.first()
            assertEquals(ApprovalPath.PATH_B_CANONICAL_EVENT, pathBApproval.path)
            mockClient.respondApproval(pathBApproval.key, ApprovalChoice.DENY).getOrThrow()
            val afterDeny = mockClient.messagesBySession.first { map ->
                map[session.sessionId]?.lastOrNull()?.content?.contains("blocked (`deny`)") == true
            }[session.sessionId].orEmpty()
            assertTrue(afterDeny.last().content.contains("blocked (`deny`)"))

            // 4. Inbox promotion vs running read-only guard
            val inbox = mockClient.refreshInbox().getOrThrow()
            val runningInbox = inbox.first { it.running }
            val finishedInbox = inbox.first { !it.running && it.unread }
            assertTrue(mockClient.promoteInboxToChat(runningInbox.sessionId).isFailure)
            val promoted = mockClient.promoteInboxToChat(finishedInbox.sessionId).getOrThrow()
            assertEquals(finishedInbox.sessionId, promoted.sessionId)
            assertFalse(mockClient.inboxItems.value.first { it.sessionId == finishedInbox.sessionId }.unread)

            // 5. Skills, Memory/SOUL, MCP tool toggles
            val skillName = mockClient.refreshSkills().getOrThrow().first().name
            mockClient.toggleSkill(skillName, false).getOrThrow()
            assertFalse(mockClient.skills.value.first { it.name == skillName }.enabled)
            mockClient.lockSkill(skillName, true).getOrThrow()
            assertTrue(mockClient.skills.value.first { it.name == skillName }.locked)

            mockClient.updateMemoryDocument(MemoryKind.SOUL, "# Updated Persona").getOrThrow()
            assertEquals(
                "# Updated Persona",
                mockClient.memoryOverview.value.documents.first { it.kind == MemoryKind.SOUL }.content,
            )

            mockClient.setMcpToolEnabled("github-mcp", "create_issue", true).getOrThrow()
            assertTrue(
                mockClient.mcpServers.value
                    .first { it.name == "github-mcp" }
                    .tools.first { it.name == "create_issue" }.enabled,
            )

            // 6. Dual-mode terminal + fallback switch
            assertEquals(TerminalTransportMode.MOCK_PTY, mockClient.openTerminal().getOrThrow())
            mockClient.sendTerminalInput("pwd").getOrThrow()
            assertTrue(mockClient.terminalOutput.value.contains("/home/hermes/workspace"))
            mockClient.setSimulatedFallbackMode(true)
            assertEquals(TerminalTransportMode.RPC_FALLBACK, mockClient.openTerminal().getOrThrow())
        }
    }
}
