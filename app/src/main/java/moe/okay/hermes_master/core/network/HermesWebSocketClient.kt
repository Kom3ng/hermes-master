package moe.okay.hermes_master.core.network

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.GatewayAuthMode
import moe.okay.hermes_master.core.model.GatewayCloseCodes
import moe.okay.hermes_master.core.model.GatewayErrorCodes
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.GatewayNodeSecret
import moe.okay.hermes_master.core.model.InboundFrame
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

class HermesRpcException(
    val code: Int,
    override val message: String,
    val data: JsonElement? = null,
) : Exception(message)

/**
 * OkHttp 5.5.1 `/api/ws` JSON-RPC 2.0 client implementing:
 * - Ticket / token / unauthenticated WS upgrade with zero `Origin` header
 * - `gateway.ready` -> `client.hello` (with same-socket `-32601` fallback to `client.capabilities` + `session.events.since`) -> `runtime.describe`
 * - `15_000ms` heartbeat / `45_000ms` deadline + liveness probe streak
 * - Fast `-32601` rejection for desktop/window-only server requests
 * - AWS Full Jitter reconnect with `RECONNECT_STABLE_OPEN_MS` reset & fatal `4401`/`4403`/`4408` handling
 */
class HermesWebSocketClient(
    private val okHttpClient: OkHttpClient,
    private val restClient: HermesRestClient,
    private val scope: CoroutineScope,
    private val streamAssembler: HermesStreamAssembler = HermesStreamAssembler(),
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val randomProvider: () -> Double = { Random.nextDouble() },
    private val heartbeatIntervalMs: Long = HermesReconnectPolicy.DEFAULT_HEARTBEAT_INTERVAL_MS,
    private val onInteractiveServerRequest: suspend (InboundFrame.ServerRequest) -> Boolean = { false },
    private val onReplayOpenRequests: (String?, JsonArray?) -> Unit = { _, _ -> },
) {
    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _events = MutableSharedFlow<InboundFrame.Event>(extraBufferCapacity = 2048)
    val events: SharedFlow<InboundFrame.Event> = _events.asSharedFlow()

    private val pendingRpc = ConcurrentHashMap<String, CompletableDeferred<JsonElement>>()
    private val rpcCounter = AtomicLong(1L)
    private val generationCounter = AtomicLong(0L)

    @Volatile
    private var activeWebSocket: WebSocket? = null

    @Volatile
    private var connectionLoopJob: Job? = null

    @Volatile
    private var heartbeatJob: Job? = null

    @Volatile
    private var activeNode: GatewayNodeConfig? = null

    @Volatile
    private var lastLivenessAtMs: Long = 0L

    @Volatile
    private var lastServerVersion: String? = null

    @Volatile
    private var lastReplayEpoch: String? = null

    @Volatile
    private var lastSessionAuthority: Boolean = false

    @Volatile
    private var lastRttMs: Long? = null

    @Volatile
    var isTurnActive: Boolean = false

    private val consecutiveProbeFailures = AtomicInteger(0)

    fun connect(
        node: GatewayNodeConfig,
        secretProvider: suspend (String) -> GatewayNodeSecret?,
        trackedSessionIdsProvider: () -> List<String> = { emptyList() },
    ) {
        disconnectInternal(emitDisconnected = false)
        activeNode = node
        val myGeneration = generationCounter.incrementAndGet()

        connectionLoopJob = scope.launch(Dispatchers.IO) {
            var attempt = 0
            while (isActive && generationCounter.get() == myGeneration) {
                val trackedSessions = trackedSessionIdsProvider()
                trackedSessions.forEach { sid -> streamAssembler.installReplayHold(sid) }

                _connectionState.value = ConnectionState.Connecting(node.id, attempt)
                val secret = secretProvider(node.id)
                val ticketResult = prepareUpgradeHeadersAndUrl(node, secret)

                when (ticketResult) {
                    is UpgradePreparation.Unauthorized -> {
                        _connectionState.value = ConnectionState.AuthRequired(
                            nodeId = node.id,
                            closeCode = GatewayCloseCodes.UNAUTHORIZED,
                            reason = ticketResult.reason,
                        )
                        return@launch
                    }

                    is UpgradePreparation.PolicyBlocked -> {
                        _connectionState.value = ConnectionState.Disconnected(
                            nodeId = node.id,
                            reason = ticketResult.reason,
                        )
                        return@launch
                    }

                    is UpgradePreparation.Error -> {
                        val delayMs = HermesReconnectPolicy.computeDelayMs(
                            attempt = attempt,
                            randomFraction = randomProvider(),
                        )
                        _connectionState.value = ConnectionState.Reconnecting(
                            nodeId = node.id,
                            attempt = attempt + 1,
                            nextRetryDelayMs = delayMs,
                            lastError = ticketResult.reason,
                        )
                        attempt += 1
                        delay(delayMs)
                        continue
                    }

                    is UpgradePreparation.Ready -> {
                        val outcome = runSingleSocketSession(
                            node = node,
                            prep = ticketResult,
                            trackedSessions = trackedSessions,
                            generation = myGeneration,
                        )
                        when (outcome) {
                            is SocketOutcome.AuthStop -> {
                                _connectionState.value = ConnectionState.AuthRequired(
                                    nodeId = node.id,
                                    closeCode = outcome.closeCode,
                                    reason = outcome.reason,
                                )
                                return@launch
                            }

                            is SocketOutcome.IntentionalClose -> {
                                return@launch
                            }

                            is SocketOutcome.RetryableDrop -> {
                                if (HermesReconnectPolicy.shouldResetAttempts(outcome.openDurationMs)) {
                                    attempt = 0
                                }
                                val delayMs = HermesReconnectPolicy.computeDelayMs(
                                    attempt = attempt,
                                    randomFraction = randomProvider(),
                                )
                                _connectionState.value = ConnectionState.Reconnecting(
                                    nodeId = node.id,
                                    attempt = attempt + 1,
                                    nextRetryDelayMs = delayMs,
                                    lastError = outcome.reason,
                                )
                                attempt += 1
                                delay(delayMs)
                            }
                        }
                    }
                }
            }
        }
    }

    fun disconnect() {
        val nodeId = activeNode?.id
        disconnectInternal(emitDisconnected = true, nodeId = nodeId)
    }

    suspend fun callRpc(
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long = HermesReconnectPolicy.DEFAULT_REQUEST_TIMEOUT_MS,
    ): JsonElement {
        val ws = activeWebSocket ?: throw IOException("WebSocket is not connected")
        val id = "r${rpcCounter.getAndIncrement()}"
        val deferred = CompletableDeferred<JsonElement>()
        pendingRpc[id] = deferred
        val frame = HermesJsonRpcCodec.encodeRequest(id = id, method = method, params = params)
        val sent = ws.send(frame)
        if (!sent) {
            pendingRpc.remove(id)
            throw IOException("Failed to enqueue WebSocket JSON-RPC request: $method")
        }
        return try {
            withTimeout(timeoutMs) {
                deferred.await()
            }
        } catch (t: TimeoutCancellationException) {
            pendingRpc.remove(id)
            throw t
        }
    }

    fun replyServerRequestResult(rpcId: String, result: JsonElement): Boolean {
        val ws = activeWebSocket ?: return false
        return ws.send(HermesJsonRpcCodec.encodeClientReplyResult(rpcId, result))
    }

    fun replyServerRequestError(rpcId: String, code: Int, message: String): Boolean {
        val ws = activeWebSocket ?: return false
        return ws.send(HermesJsonRpcCodec.encodeClientReplyError(rpcId, code, message))
    }

    private fun disconnectInternal(emitDisconnected: Boolean, nodeId: String? = null) {
        generationCounter.incrementAndGet()
        heartbeatJob?.cancel()
        heartbeatJob = null
        connectionLoopJob?.cancel()
        connectionLoopJob = null
        activeWebSocket?.close(GatewayCloseCodes.NORMAL_CLOSURE, "Client disconnected")
        activeWebSocket = null
        failAllPendingRpc("Disconnected")
        if (emitDisconnected) {
            _connectionState.value = ConnectionState.Disconnected(nodeId = nodeId, reason = "Disconnected")
        }
    }

    private sealed interface UpgradePreparation {
        data class Ready(
            val wsUrl: String,
            val protocolsHeader: String? = null,
        ) : UpgradePreparation

        data class Unauthorized(val reason: String) : UpgradePreparation
        data class PolicyBlocked(val reason: String) : UpgradePreparation
        data class Error(val reason: String) : UpgradePreparation
    }

    private sealed interface SocketOutcome {
        data class RetryableDrop(val openDurationMs: Long, val reason: String) : SocketOutcome
        data class AuthStop(val closeCode: Int?, val reason: String) : SocketOutcome
        data object IntentionalClose : SocketOutcome
    }

    private suspend fun prepareUpgradeHeadersAndUrl(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
    ): UpgradePreparation {
        val resolvedTargetUrl = runCatching {
            HermesUrlResolver.gatewayWebSocketUrl(node.baseUrl)
        }.getOrElse { node.baseUrl }
        val baseDecision = HermesCleartextPolicy.check(node = node, targetUrl = resolvedTargetUrl)
        if (baseDecision is CleartextPolicyDecision.Blocked) {
            return UpgradePreparation.PolicyBlocked(baseDecision.reason)
        }

        val hasSecret = secret != null && (secret.bearerToken.isNotBlank() || secret.sessionToken.isNotBlank())
        if (node.authMode == GatewayAuthMode.WS_TICKET && hasSecret) {
            return when (val ticketRes = restClient.mintWsTicket(node, secret)) {
                is RestResult.Success -> UpgradePreparation.Ready(
                    wsUrl = HermesUrlResolver.gatewayWebSocketUrl(node.baseUrl),
                    protocolsHeader = "hermes-gateway-v1, hermes-gateway-ticket.${ticketRes.value}",
                )

                is RestResult.Unauthorized -> UpgradePreparation.Unauthorized(ticketRes.message)

                is RestResult.NotFound -> {
                    // Older gateway build without /api/auth/ws-ticket: fall back to query token.
                    val fallbackToken = secret.bearerToken.ifBlank { secret.sessionToken }
                    UpgradePreparation.Ready(
                        wsUrl = HermesUrlResolver.gatewayWebSocketUrl(
                            baseUrl = node.baseUrl,
                            queryToken = fallbackToken,
                        ),
                    )
                }

                is RestResult.Failure -> UpgradePreparation.Error(ticketRes.message)
            }
        }

        val token = when (node.authMode) {
            GatewayAuthMode.BEARER_TOKEN -> secret?.bearerToken.orEmpty().ifBlank { secret?.sessionToken.orEmpty() }
            GatewayAuthMode.SESSION_TOKEN -> secret?.sessionToken.orEmpty().ifBlank { secret?.bearerToken.orEmpty() }
            GatewayAuthMode.WS_TICKET -> secret?.bearerToken.orEmpty().ifBlank { secret?.sessionToken.orEmpty() }
            GatewayAuthMode.NONE -> ""
        }
        return UpgradePreparation.Ready(
            wsUrl = HermesUrlResolver.gatewayWebSocketUrl(
                baseUrl = node.baseUrl,
                queryToken = token.ifBlank { null },
            ),
        )
    }

    private suspend fun runSingleSocketSession(
        node: GatewayNodeConfig,
        prep: UpgradePreparation.Ready,
        trackedSessions: List<String>,
        generation: Long,
    ): SocketOutcome {
        val requestBuilder = Request.Builder().url(prep.wsUrl)
        if (!prep.protocolsHeader.isNullOrBlank()) {
            requestBuilder.header("Sec-WebSocket-Protocol", prep.protocolsHeader)
        }
        // Native non-browser OkHttp omits Origin header per HERMES_API_CONTRACT.md Section 2.2.

        val openSignal = CompletableDeferred<Unit>()
        val readySignal = CompletableDeferred<InboundFrame.Event>()
        val closedSignal = CompletableDeferred<SocketOutcome>()
        var openedAtMs = 0L

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                openedAtMs = nowMs()
                lastLivenessAtMs = openedAtMs
                consecutiveProbeFailures.set(0)
                activeWebSocket = webSocket
                if (!openSignal.isCompleted) openSignal.complete(Unit)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                lastLivenessAtMs = nowMs()
                consecutiveProbeFailures.set(0)
                val frames = HermesJsonRpcCodec.decodeFrame(text)
                frames.forEach { frame ->
                    when (frame) {
                        is InboundFrame.Response -> {
                            val deferred = pendingRpc.remove(frame.id)
                            if (deferred != null) {
                                if (frame.error != null) {
                                    deferred.completeExceptionally(
                                        HermesRpcException(
                                            code = frame.error.code,
                                            message = frame.error.message,
                                            data = frame.error.data,
                                        ),
                                    )
                                } else {
                                    deferred.complete(frame.result ?: JsonObject(emptyMap()))
                                }
                            }
                        }

                        is InboundFrame.Event -> {
                            if (frame.type == "gateway.ready") {
                                if (!readySignal.isCompleted) {
                                    readySignal.complete(frame)
                                }
                            } else {
                                val accepted = streamAssembler.onInboundEvent(frame)
                                if (accepted != null) {
                                    emitEvent(accepted)
                                }
                            }
                        }

                        is InboundFrame.ServerRequest -> {
                            handleServerRequestAsync(webSocket, frame)
                        }

                        is InboundFrame.ParseError -> {
                            // Ignore malformed frames cleanly without tearing down socket
                        }
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (activeWebSocket === webSocket) activeWebSocket = null
                failAllPendingRpc("Socket closed ($code: $reason)")
                val openDuration = if (openedAtMs > 0L) (nowMs() - openedAtMs).coerceAtLeast(0L) else 0L
                val outcome = when {
                    generationCounter.get() != generation || code == GatewayCloseCodes.NORMAL_CLOSURE ->
                        SocketOutcome.IntentionalClose

                    HermesReconnectPolicy.isFatalCloseCode(code) ->
                        SocketOutcome.AuthStop(code, reason.ifBlank { "Close $code" })

                    else ->
                        SocketOutcome.RetryableDrop(openDuration, "WS closed $code $reason".trim())
                }
                if (!openSignal.isCompleted) openSignal.completeExceptionally(IOException("Closed $code"))
                if (!readySignal.isCompleted) readySignal.completeExceptionally(IOException("Closed $code"))
                if (!closedSignal.isCompleted) closedSignal.complete(outcome)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (activeWebSocket === webSocket) activeWebSocket = null
                failAllPendingRpc(t.message ?: "Socket failure")
                val openDuration = if (openedAtMs > 0L) (nowMs() - openedAtMs).coerceAtLeast(0L) else 0L
                val outcome = if (generationCounter.get() != generation) {
                    SocketOutcome.IntentionalClose
                } else if (response?.code == 401 || response?.code == 403) {
                    SocketOutcome.AuthStop(response.code, "HTTP ${response.code} on WS upgrade")
                } else {
                    SocketOutcome.RetryableDrop(openDuration, t.message ?: t.javaClass.simpleName)
                }
                if (!openSignal.isCompleted) openSignal.completeExceptionally(t)
                if (!readySignal.isCompleted) readySignal.completeExceptionally(t)
                if (!closedSignal.isCompleted) closedSignal.complete(outcome)
            }
        }

        val ws = okHttpClient.newWebSocket(requestBuilder.build(), listener)

        try {
            withTimeout(HermesReconnectPolicy.DEFAULT_CONNECT_TIMEOUT_MS) {
                openSignal.await()
            }
        } catch (_: Throwable) {
            ws.cancel()
            return if (closedSignal.isCompleted) {
                closedSignal.await()
            } else {
                SocketOutcome.RetryableDrop(0L, "Connect timeout (${HermesReconnectPolicy.DEFAULT_CONNECT_TIMEOUT_MS}ms)")
            }
        }

        val readyEvent = try {
            withTimeout(HermesReconnectPolicy.DEFAULT_CONNECT_TIMEOUT_MS) {
                readySignal.await()
            }
        } catch (_: Throwable) {
            ws.cancel()
            return if (closedSignal.isCompleted) {
                closedSignal.await()
            } else {
                SocketOutcome.RetryableDrop(0L, "Timed out waiting for gateway.ready")
            }
        }

        val payload = readyEvent.payload
        val heartbeatEnabled = (payload["heartbeat"] as? JsonPrimitive)?.booleanOrNull ?: true
        val resumedHandshake = (payload["resumed_handshake"] as? JsonPrimitive)?.booleanOrNull ?: false
        val sessionAuthority = (payload["session_authority"] as? JsonPrimitive)?.booleanOrNull ?: false
        val replayEpoch = (payload["replay_epoch"] as? JsonPrimitive)?.contentOrNull
        val readyVersion = (payload["version"] as? JsonPrimitive)?.contentOrNull
        lastReplayEpoch = replayEpoch
        lastSessionAuthority = sessionAuthority
        if (!readyVersion.isNullOrBlank()) lastServerVersion = readyVersion

        _connectionState.value = ConnectionState.Handshaking(
            nodeId = node.id,
            resumedHandshake = resumedHandshake,
        )

        if (heartbeatEnabled) {
            startHeartbeatMonitor(node.id, ws)
        }

        try {
            performHandshake(
                resumedHandshake = resumedHandshake,
                sessionAuthority = sessionAuthority,
                replayEpoch = replayEpoch,
                trackedSessions = trackedSessions,
            )
        } catch (t: Throwable) {
            heartbeatJob?.cancel()
            ws.close(1011, "Handshake failed")
            val openDuration = if (openedAtMs > 0L) (nowMs() - openedAtMs).coerceAtLeast(0L) else 0L
            return if (closedSignal.isCompleted) {
                closedSignal.await()
            } else {
                SocketOutcome.RetryableDrop(openDuration, "Handshake failed: ${t.message}")
            }
        }

        _connectionState.value = ConnectionState.Ready(
            nodeId = node.id,
            serverVersion = lastServerVersion,
            rttMs = lastRttMs,
            sessionAuthority = lastSessionAuthority,
            replayEpoch = lastReplayEpoch,
            isMock = false,
        )

        val result = closedSignal.await()
        heartbeatJob?.cancel()
        return result
    }

    private suspend fun performHandshake(
        resumedHandshake: Boolean,
        sessionAuthority: Boolean,
        replayEpoch: String?,
        trackedSessions: List<String>,
    ) {
        val helloSucceeded = if (resumedHandshake) {
            try {
                val helloParams = buildJsonObject {
                    putJsonObject("capabilities") {
                        put("server_requests", true)
                        putJsonObject("client") {
                            put("name", "hermes-master")
                            put("version", "0.1.0")
                            put("kind", "mobile")
                        }
                    }
                    if (!replayEpoch.isNullOrBlank()) put("replay_epoch", replayEpoch)
                    putJsonObject("watermarks") {
                        streamAssembler.watermarkSnapshot().forEach { (sid, seq) -> put(sid, seq) }
                    }
                    putJsonObject("session_epochs") {
                        streamAssembler.epochSnapshot().forEach { (sid, ep) -> put(sid, ep) }
                    }
                }
                val helloResult = callRpc(
                    method = "client.hello",
                    params = helloParams,
                    timeoutMs = HermesReconnectPolicy.REPLAY_REQUEST_TIMEOUT_MS,
                ) as? JsonObject

                helloResult?.let { res ->
                    processPerSessionReplay(res["per_session_replay"])
                    onReplayOpenRequests(null, res["open_requests"] as? JsonArray)
                }
                true
            } catch (e: HermesRpcException) {
                if (e.code != GatewayErrorCodes.METHOD_NOT_FOUND) throw e
                false
            } catch (_: TimeoutCancellationException) {
                false
            }
        } else {
            false
        }

        if (!helloSucceeded) {
            callRpc(
                method = "client.capabilities",
                params = buildJsonObject {
                    put("server_requests", true)
                    putJsonObject("client") {
                        put("name", "hermes-master")
                        put("version", "0.1.0")
                        put("kind", "mobile")
                    }
                },
                timeoutMs = HermesReconnectPolicy.REPLAY_REQUEST_TIMEOUT_MS,
            )

            for (sid in trackedSessions) {
                replaySingleSession(sid)
            }
        }

        if (sessionAuthority) {
            val runtime = callRpc(
                method = "runtime.describe",
                params = JsonObject(emptyMap()),
                timeoutMs = HermesReconnectPolicy.REPLAY_REQUEST_TIMEOUT_MS,
            ) as? JsonObject
            val rtVersion = (runtime?.get("version") as? JsonPrimitive)?.contentOrNull
            if (!rtVersion.isNullOrBlank()) {
                lastServerVersion = rtVersion
            }
        }
    }

    private suspend fun replaySingleSession(sessionId: String) {
        val lastSeq = streamAssembler.getLastSeenSeq(sessionId) ?: 0L
        val epoch = streamAssembler.getReplayEpoch(sessionId)
        val params = buildJsonObject {
            put("session_id", sessionId)
            put("last_seen", lastSeq)
            put("last_sequence", lastSeq)
            if (!epoch.isNullOrBlank()) put("replay_epoch", epoch)
        }
        val res = runCatching {
            callRpc("session.events.since", params, HermesReconnectPolicy.REPLAY_REQUEST_TIMEOUT_MS) as? JsonObject
        }.getOrNull()

        if (res == null) {
            streamAssembler.releaseReplayHold(sessionId, emptyList(), snapshotRequired = true)
                .forEach { emitEvent(it) }
            return
        }

        val snapshotRequired = (res["snapshot_required"] as? JsonPrimitive)?.booleanOrNull ?: false
        val newEpoch = (res["replay_epoch"] as? JsonPrimitive)?.contentOrNull
        val events = (res["events"] as? JsonArray).orEmpty().mapNotNull { elem ->
            parseEmbeddedEvent(elem, sessionId, newEpoch)
        }
        onReplayOpenRequests(sessionId, res["open_requests"] as? JsonArray)
        streamAssembler.releaseReplayHold(sessionId, events, snapshotRequired, newEpoch)
            .forEach { emitEvent(it) }
    }

    private fun processPerSessionReplay(perSessionReplay: JsonElement?) {
        when (perSessionReplay) {
            null -> return
            is JsonArray -> {
                perSessionReplay.forEach { elem ->
                    val obj = elem as? JsonObject ?: return@forEach
                    val sid = (obj["session_id"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                    applySingleSessionReplaySnapshot(sid, obj)
                }
            }
            is JsonObject -> {
                perSessionReplay.forEach { (sid, value) ->
                    val obj = value as? JsonObject ?: return@forEach
                    applySingleSessionReplaySnapshot(sid, obj)
                }
            }
            else -> return
        }
    }

    private fun applySingleSessionReplaySnapshot(sid: String, obj: JsonObject) {
        val error = (obj["error"] as? JsonPrimitive)?.contentOrNull
        if (error == "not_found") {
            streamAssembler.clearSession(sid)
            return
        }
        val snapshotRequired = error != null ||
            ((obj["snapshot_required"] as? JsonPrimitive)?.booleanOrNull ?: false)
        val epoch = (obj["replay_epoch"] as? JsonPrimitive)?.contentOrNull
        val events = (obj["events"] as? JsonArray).orEmpty().mapNotNull { elem ->
            parseEmbeddedEvent(elem, sid, epoch)
        }
        onReplayOpenRequests(sid, obj["open_requests"] as? JsonArray)
        streamAssembler.releaseReplayHold(sid, events, snapshotRequired, epoch)
            .forEach { emitEvent(it) }
    }

    private fun parseEmbeddedEvent(
        elem: JsonElement,
        fallbackSessionId: String,
        fallbackEpoch: String?,
    ): InboundFrame.Event? {
        val obj = elem as? JsonObject ?: return null
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull ?: return null
        val sid = (obj["session_id"] as? JsonPrimitive)?.contentOrNull ?: fallbackSessionId
        val seq = (obj["seq"] as? JsonPrimitive)?.longOrNull
        val epoch = (obj["replay_epoch"] as? JsonPrimitive)?.contentOrNull ?: fallbackEpoch
        val executionGeneration = (obj["execution_generation"] as? JsonPrimitive)?.longOrNull
        val payload = (obj["payload"] as? JsonObject) ?: JsonObject(emptyMap())
        return InboundFrame.Event(
            type = type,
            sessionId = sid,
            seq = seq,
            replayEpoch = epoch,
            executionGeneration = executionGeneration,
            payload = payload,
        )
    }

    private fun handleServerRequestAsync(ws: WebSocket, request: InboundFrame.ServerRequest) {
        if (isDesktopOnlyServerRequest(request.method)) {
            ws.send(
                HermesJsonRpcCodec.encodeClientReplyError(
                    id = request.id,
                    code = GatewayErrorCodes.METHOD_NOT_FOUND,
                    message = "Method ${request.method} is not supported on Android",
                ),
            )
            return
        }

        scope.launch {
            val handled = onInteractiveServerRequest(request)
            if (!handled && request.method != "approval") {
                ws.send(
                    HermesJsonRpcCodec.encodeClientReplyError(
                        id = request.id,
                        code = GatewayErrorCodes.NOT_SHOWN,
                        message = "Interactive request ${request.method} was not handled",
                    ),
                )
            }
        }
    }

    private fun startHeartbeatMonitor(nodeId: String, ws: WebSocket) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive && activeWebSocket === ws) {
                delay(heartbeatIntervalMs)
                if (activeWebSocket !== ws) break

                val silentMs = nowMs() - lastLivenessAtMs
                if (silentMs >= HermesReconnectPolicy.DEFAULT_HEARTBEAT_DEADLINE_MS) {
                    ws.close(1011, "Heartbeat deadline exceeded")
                    break
                }

                if (silentMs >= heartbeatIntervalMs) {
                    val probeStart = nowMs()
                    val probeOk = try {
                        callRpc(
                            method = "gateway.ping",
                            params = JsonObject(emptyMap()),
                            timeoutMs = HermesReconnectPolicy.LIVENESS_PROBE_TIMEOUT_MS,
                        )
                        lastRttMs = (nowMs() - probeStart).coerceAtLeast(1L)
                        true
                    } catch (e: HermesRpcException) {
                        e.code == GatewayErrorCodes.METHOD_NOT_FOUND
                    } catch (_: Throwable) {
                        false
                    }

                    if (probeOk) {
                        consecutiveProbeFailures.set(0)
                        _connectionState.value = ConnectionState.Ready(
                            nodeId = nodeId,
                            serverVersion = lastServerVersion,
                            rttMs = lastRttMs,
                            sessionAuthority = lastSessionAuthority,
                            replayEpoch = lastReplayEpoch,
                            isMock = false,
                        )
                    } else {
                        val streak = consecutiveProbeFailures.incrementAndGet()
                        _connectionState.value = ConnectionState.StallProbing(nodeId, streak)
                        if (!isTurnActive || streak >= HermesReconnectPolicy.LIVENESS_PROBE_FAILURE_STREAK) {
                            ws.close(1011, "Liveness probe failed ($streak)")
                            break
                        }
                        delay(HermesReconnectPolicy.LIVENESS_REPROBE_DELAY_MS)
                    }
                }
            }
        }
    }

    private fun emitEvent(event: InboundFrame.Event) {
        if (!_events.tryEmit(event) && event.type in CRITICAL_CONTROL_EVENTS) {
            scope.launch { _events.emit(event) }
        }
    }

    private fun failAllPendingRpc(reason: String) {
        val keys = pendingRpc.keys.toList()
        keys.forEach { key ->
            pendingRpc.remove(key)?.completeExceptionally(IOException(reason))
        }
    }

    companion object {
        private val CRITICAL_CONTROL_EVENTS = setOf(
            "approval.request",
            "approval.settled",
            "approval.cancelled",
            "request.cancel",
            "message.complete",
            "error",
            "session.replay_gap",
        )

        private val DESKTOP_ONLY_PREFIXES = listOf(
            "terminal.read",
            "preview.",
            "window.read",
            "tour",
            "theme.",
            "plugin.request",
            "device.",
        )

        fun isDesktopOnlyServerRequest(method: String): Boolean =
            DESKTOP_ONLY_PREFIXES.any { prefix ->
                if (prefix.endsWith('.')) method.startsWith(prefix) else method == prefix
            }
    }
}
