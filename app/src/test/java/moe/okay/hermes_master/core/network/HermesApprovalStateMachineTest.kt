package moe.okay.hermes_master.core.network

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import moe.okay.hermes_master.core.model.ApprovalChoice
import moe.okay.hermes_master.core.model.ApprovalPath
import moe.okay.hermes_master.core.model.ApprovalStatus
import moe.okay.hermes_master.core.model.InboundFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesApprovalStateMachineTest {
    @Test
    fun pathA_serverRequestLifecycle() {
        var fakeClock = 1_000L
        val sm = HermesApprovalStateMachine(nowMs = { fakeClock })

        val req = InboundFrame.ServerRequest(
            id = "srq-123456abcdef",
            method = "approval",
            params = buildJsonObject {
                put("session_id", "s-1")
                put("request_id", "req-9")
                put("command", "rm -rf /var/tmp/cache")
                put("description", "Clean remote cache directory")
                put("tool_name", "terminal")
                put("choices", buildJsonArray {
                    add(JsonPrimitive("once"))
                    add(JsonPrimitive("deny"))
                })
            },
        )
        val pending = sm.onServerApprovalRequest(req)
        assertNotNull(pending)
        assertEquals(ApprovalPath.PATH_A_SERVER_REQUEST, pending?.path)
        assertEquals(listOf(ApprovalChoice.ONCE, ApprovalChoice.DENY), pending?.choices)

        val action = sm.buildDecisionAction("pathA:req-9", ApprovalChoice.ONCE)
        assertTrue(action is ApprovalOutboundAction.ReplyServerRequest)
        val reply = action as ApprovalOutboundAction.ReplyServerRequest
        assertEquals("srq-123456abcdef", reply.rpcId)
        assertEquals(ApprovalChoice.ONCE, reply.choice)
        assertEquals(ApprovalStatus.RESOLVED, sm.approvals.value.first().status)
    }

    @Test
    fun pathB_canonicalApprovalRequestAndSettled() {
        var fakeClock = 2_000L
        val sm = HermesApprovalStateMachine(nowMs = { fakeClock })

        val ev = InboundFrame.Event(
            type = "approval.request",
            sessionId = "s-canon",
            seq = 14L,
            payload = buildJsonObject {
                put("prompt_id", "prompt-77")
                put("execution_generation", 4L)
                put("command", "kubectl delete pod worker-2")
                put("description", "Restart worker pod")
                put("choices", buildJsonArray {
                    add(JsonPrimitive("once"))
                    add(JsonPrimitive("session"))
                    add(JsonPrimitive("always"))
                    add(JsonPrimitive("deny"))
                })
            },
        )
        val pending = sm.onCanonicalApprovalEvent(ev)
        assertNotNull(pending)
        assertEquals(ApprovalPath.PATH_B_CANONICAL_EVENT, pending?.path)

        val action = sm.buildDecisionAction("pathB:prompt-77", ApprovalChoice.SESSION)
            as ApprovalOutboundAction.RpcApprovalRespond
        val strictParams = action.toStrictParams()
        assertEquals(
            setOf("session_id", "execution_generation", "prompt_id", "choice"),
            strictParams.keys,
        )
        assertEquals("s-canon", strictParams["session_id"]?.jsonPrimitive?.content)
        assertEquals(4L, strictParams["execution_generation"]?.jsonPrimitive?.longOrNull)
        assertEquals("prompt-77", strictParams["prompt_id"]?.jsonPrimitive?.content)
        assertEquals("session", strictParams["choice"]?.jsonPrimitive?.content)
        assertEquals(ApprovalStatus.SUBMITTED, sm.approvals.value.first().status)

        sm.onCanonicalApprovalEvent(
            InboundFrame.Event(
                type = "approval.settled",
                sessionId = "s-canon",
                payload = buildJsonObject {
                    put("prompt_id", "prompt-77")
                    put("execution_generation", 4L)
                },
            ),
        )
        assertEquals(ApprovalStatus.RESOLVED, sm.approvals.value.first().status)
    }

    @Test
    fun approvalTimeoutAndExternalCancel_markNonPending() {
        var fakeClock = 10_000L
        val sm = HermesApprovalStateMachine(nowMs = { fakeClock })

        sm.onCanonicalApprovalEvent(
            InboundFrame.Event(
                type = "approval.request",
                sessionId = "s-timeout",
                payload = buildJsonObject {
                    put("prompt_id", "p-expire")
                    put("execution_generation", 1L)
                    put("command", "sudo reboot")
                },
            ),
        )
        fakeClock += HermesReconnectPolicy.APPROVAL_RESPOND_TIMEOUT_MS
        val expired = sm.sweepExpired()
        assertEquals(1, expired.size)
        assertEquals(ApprovalStatus.TIMED_OUT, sm.approvals.value.first().status)

        sm.onServerApprovalRequest(
            InboundFrame.ServerRequest(
                id = "srq-cancel",
                method = "approval",
                params = buildJsonObject {
                    put("session_id", "s-timeout")
                    put("request_id", "req-cancel")
                    put("command", "curl http://bad")
                },
            ),
        )
        sm.onCanonicalApprovalEvent(
            InboundFrame.Event(
                type = "approval.cancelled",
                sessionId = "s-timeout",
                payload = buildJsonObject { put("request_id", "req-cancel") },
            ),
        )
        assertEquals(
            ApprovalStatus.CANCELLED,
            sm.approvals.value.first { it.key == "pathA:req-cancel" }.status,
        )
    }

    @Test
    fun restoreOpenRequests_unwrapsNestedParamsAndSkipsNonApproval(): Unit {
        val sm = HermesApprovalStateMachine(nowMs = { 5_000L })
        val restored = sm.restoreOpenRequests(
            sessionIdFallback = "s-resume",
            openRequests = buildJsonArray {
                add(
                    buildJsonObject {
                        put("id", "srq-clarify-1")
                        put("method", "clarify")
                        put(
                            "params",
                            buildJsonObject {
                                put("session_id", "s-resume")
                                put("question", "Which env?")
                            },
                        )
                    },
                )
                add(
                    buildJsonObject {
                        put("id", "srq-appr-nested")
                        put("method", "approval")
                        put(
                            "params",
                            buildJsonObject {
                                put("session_id", "s-resume")
                                put("request_id", "req-nested")
                                put("tool_name", "terminal")
                                put("command", "systemctl restart caddy")
                                put("description", "Restart reverse proxy")
                                put(
                                    "choices",
                                    buildJsonArray {
                                        add(JsonPrimitive("once"))
                                        add(JsonPrimitive("deny"))
                                    },
                                )
                            },
                        )
                    },
                )
            },
        )

        assertEquals(1, restored.size)
        val item = sm.approvals.value.single()
        assertEquals("pathA:req-nested", item.key)
        assertEquals("srq-appr-nested", item.serverRpcId)
        assertEquals("systemctl restart caddy", item.command)
        assertEquals("Restart reverse proxy", item.description)
        assertEquals("terminal", item.toolName)
        assertEquals(listOf(ApprovalChoice.ONCE, ApprovalChoice.DENY), item.choices)
    }

    @Test
    fun pathB_usesOuterEventExecutionGeneration_revertAndReconcile(): Unit {
        val sm = HermesApprovalStateMachine(nowMs = { 9_000L })
        val ev = InboundFrame.Event(
            type = "approval.request",
            sessionId = "s-gen",
            executionGeneration = 7L,
            payload = buildJsonObject {
                put("prompt_id", "p-outer-gen")
                put("command", "apt upgrade -y")
            },
        )
        val pending = sm.onCanonicalApprovalEvent(ev)
        assertNotNull(pending)
        assertEquals(7L, pending?.executionGeneration)

        val action = sm.buildDecisionAction("pathB:p-outer-gen", ApprovalChoice.ONCE)
            as ApprovalOutboundAction.RpcApprovalRespond
        assertEquals(7L, action.executionGeneration)
        assertEquals(ApprovalStatus.SUBMITTED, sm.approvals.value.single().status)

        sm.revertToPending("pathB:p-outer-gen")
        assertEquals(ApprovalStatus.PENDING, sm.approvals.value.single().status)

        sm.reconcileSessionApprovals("s-gen", activeKeys = emptySet())
        assertEquals(ApprovalStatus.CANCELLED, sm.approvals.value.single().status)
    }

    @Test
    fun duplicateAndCrossPathApprovals_doNotResurrectSubmittedOrResolved(): Unit {
        val sm = HermesApprovalStateMachine(nowMs = { 12_000L })
        val reqEvent = InboundFrame.Event(
            type = "approval.request",
            sessionId = "s-dup",
            executionGeneration = 3L,
            payload = buildJsonObject {
                put("prompt_id", "shared-id-1")
                put("command", "chmod 777 /tmp/test")
            },
        )
        sm.onCanonicalApprovalEvent(reqEvent)
        assertEquals(1, sm.approvals.value.size)

        // Same logical ID delivered via Path A updates in place while still PENDING.
        sm.onServerApprovalRequest(
            InboundFrame.ServerRequest(
                id = "srq-same-1",
                method = "approval",
                params = buildJsonObject {
                    put("session_id", "s-dup")
                    put("request_id", "shared-id-1")
                    put("command", "chmod 777 /tmp/test")
                },
            ),
        )
        assertEquals(1, sm.approvals.value.size)

        // Build decision transitions Path B to SUBMITTED (or Path A to RESOLVED); replayed frames must NOT revert to PENDING.
        sm.onCanonicalApprovalEvent(
            InboundFrame.Event(
                type = "approval.request",
                sessionId = "s-dup",
                executionGeneration = 3L,
                payload = buildJsonObject {
                    put("prompt_id", "shared-id-2")
                    put("command", "rm -rf /tmp/other")
                },
            ),
        )
        assertNotNull(sm.buildDecisionAction("pathB:shared-id-2", ApprovalChoice.ONCE))
        assertEquals(ApprovalStatus.SUBMITTED, sm.approvals.value.first { it.key == "pathB:shared-id-2" }.status)

        sm.onCanonicalApprovalEvent(
            InboundFrame.Event(
                type = "approval.request",
                sessionId = "s-dup",
                executionGeneration = 3L,
                payload = buildJsonObject {
                    put("prompt_id", "shared-id-2")
                    put("command", "rm -rf /tmp/other")
                },
            ),
        )
        assertEquals(ApprovalStatus.SUBMITTED, sm.approvals.value.first { it.key == "pathB:shared-id-2" }.status)

        // Snapshot reconciliation clears SUBMITTED entries missing from activeKeys to RESOLVED.
        sm.reconcileSessionApprovals("s-dup", activeKeys = setOf("pathA:shared-id-1"))
        assertEquals(ApprovalStatus.RESOLVED, sm.approvals.value.first { it.key == "pathB:shared-id-2" }.status)
    }

    @Test
    fun approvalCancelled_handlesPluralRequestIdsAndCountFallback_andTurnCompletionPreservesSandbox(): Unit {
        val sm = HermesApprovalStateMachine(nowMs = { 20_000L })
        sm.onServerApprovalRequest(
            InboundFrame.ServerRequest(
                id = "srq-c1",
                method = "approval",
                params = buildJsonObject {
                    put("session_id", "s-can")
                    put("request_id", "req-plural-1")
                    put("command", "sudo ls")
                },
            ),
        )
        sm.onCanonicalApprovalEvent(
            InboundFrame.Event(
                type = "approval.cancelled",
                sessionId = "s-can",
                payload = buildJsonObject {
                    put("session_id", "s-can")
                    put("cancelled_count", 1)
                    put(
                        "request_ids",
                        buildJsonArray {
                            add(JsonPrimitive("req-plural-1"))
                        },
                    )
                },
            ),
        )
        assertEquals(ApprovalStatus.CANCELLED, sm.approvals.value.first { it.key == "pathA:req-plural-1" }.status)

        // Empty request_ids + cancelled_count > 0 cancels non-sandbox approvals only.
        sm.onCanonicalApprovalEvent(
            InboundFrame.Event(
                type = "approval.request",
                sessionId = "s-can",
                executionGeneration = 5L,
                payload = buildJsonObject {
                    put("prompt_id", "p-cmd")
                    put("kind", "command")
                    put("command", "dd if=/dev/zero of=/tmp/x")
                },
            ),
        )
        sm.onCanonicalApprovalEvent(
            InboundFrame.Event(
                type = "approval.request",
                sessionId = "s-can",
                executionGeneration = 5L,
                payload = buildJsonObject {
                    put("prompt_id", "p-sandbox")
                    put("kind", "network")
                    put("host", "api.example.com")
                },
            ),
        )
        sm.onCanonicalApprovalEvent(
            InboundFrame.Event(
                type = "approval.cancelled",
                sessionId = "s-can",
                payload = buildJsonObject {
                    put("session_id", "s-can")
                    put("cancelled_count", 1)
                    put("request_ids", buildJsonArray { })
                },
            ),
        )
        assertEquals(ApprovalStatus.CANCELLED, sm.approvals.value.first { it.key == "pathB:p-cmd" }.status)
        assertEquals(ApprovalStatus.PENDING, sm.approvals.value.first { it.key == "pathB:p-sandbox" }.status)

        // Turn completion reconciles command approvals while keeping sandbox approvals alive.
        sm.onCanonicalApprovalEvent(
            InboundFrame.Event(
                type = "approval.request",
                sessionId = "s-can",
                executionGeneration = 5L,
                payload = buildJsonObject {
                    put("prompt_id", "p-turn-cmd")
                    put("command", "echo hi")
                },
            ),
        )
        assertNotNull(sm.buildDecisionAction("pathB:p-turn-cmd", ApprovalChoice.ONCE))
        sm.reconcileCompletedTurnApprovals(sessionId = "s-can", executionGeneration = 5L)
        assertEquals(ApprovalStatus.RESOLVED, sm.approvals.value.first { it.key == "pathB:p-turn-cmd" }.status)
        assertEquals(ApprovalStatus.PENDING, sm.approvals.value.first { it.key == "pathB:p-sandbox" }.status)
    }
}
