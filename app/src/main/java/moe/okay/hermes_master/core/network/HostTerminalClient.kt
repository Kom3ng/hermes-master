package moe.okay.hermes_master.core.network

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import moe.okay.hermes_master.core.model.GatewayCloseCodes
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.HostTerminalMeta
import moe.okay.hermes_master.core.model.TerminalOutputChunk
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * Dual-mode host PTY WebSocket client (`/api/host-terminal`).
 */
class HostTerminalClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json = HermesJsonRpcCodec.wireJson,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val _output = MutableSharedFlow<TerminalOutputChunk>(extraBufferCapacity = 256)
    val output: SharedFlow<TerminalOutputChunk> = _output.asSharedFlow()

    private val _meta = MutableStateFlow<HostTerminalMeta?>(null)
    val meta: StateFlow<HostTerminalMeta?> = _meta.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    @Volatile
    private var webSocket: WebSocket? = null

    fun connectWithTicket(
        node: GatewayNodeConfig,
        ticket: String,
        cols: Int = 80,
        rows: Int = 24,
        cwd: String? = null,
        attachTerminalId: String? = null,
        profile: String? = null,
    ) {
        disconnect()
        val wsUrl = HermesUrlResolver.hostTerminalWebSocketUrl(
            baseUrl = node.baseUrl,
            cols = cols,
            rows = rows,
            cwd = cwd,
            attachTerminalId = attachTerminalId,
            profile = profile,
        )
        val cleartextDecision = HermesCleartextPolicy.check(node = node, targetUrl = wsUrl)
        if (cleartextDecision is CleartextPolicyDecision.Blocked) {
            _output.tryEmit(
                TerminalOutputChunk(
                    text = "\n[Terminal blocked: ${cleartextDecision.reason}]\n",
                    isError = true,
                    receivedAtMs = nowMs(),
                ),
            )
            return
        }
        val request = Request.Builder()
            .url(wsUrl)
            .header("Sec-WebSocket-Protocol", "hermes-gateway-v1, hermes-gateway-ticket.$ticket")
            .build()

        webSocket = okHttpClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    _isConnected.value = true
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.startsWith(META_PREFIX)) {
                        val jsonBody = text.removePrefix(META_PREFIX)
                        runCatching {
                            json.decodeFromString<HostTerminalMeta>(jsonBody)
                        }.onSuccess { parsed ->
                            _meta.value = parsed
                        }
                    } else {
                        _output.tryEmit(TerminalOutputChunk(text = text, receivedAtMs = nowMs()))
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    _output.tryEmit(
                        TerminalOutputChunk(
                            text = bytes.utf8(),
                            receivedAtMs = nowMs(),
                        ),
                    )
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    _isConnected.value = false
                    if (this@HostTerminalClient.webSocket === webSocket) {
                        this@HostTerminalClient.webSocket = null
                    }
                    if (code != GatewayCloseCodes.NORMAL_CLOSURE) {
                        _output.tryEmit(
                            TerminalOutputChunk(
                                text = "\n[Terminal closed ($code): $reason]\n",
                                isError = true,
                                receivedAtMs = nowMs(),
                            ),
                        )
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    _isConnected.value = false
                    if (this@HostTerminalClient.webSocket === webSocket) {
                        this@HostTerminalClient.webSocket = null
                    }
                    _output.tryEmit(
                        TerminalOutputChunk(
                            text = "\n[Terminal disconnected: ${t.message ?: t.javaClass.simpleName}]\n",
                            isError = true,
                            receivedAtMs = nowMs(),
                        ),
                    )
                }
            },
        )
    }

    fun sendInput(text: String): Boolean = webSocket?.send(text) ?: false

    fun sendCtrlC(): Boolean = sendInput("\u0003")

    fun sendTab(): Boolean = sendInput("\t")

    fun sendEsc(): Boolean = sendInput("\u001b")

    fun resize(cols: Int, rows: Int): Boolean {
        val safeCols = cols.coerceAtLeast(20)
        val safeRows = rows.coerceAtLeast(5)
        return webSocket?.send("\u001b[RESIZE:$safeCols;$safeRows]") ?: false
    }

    fun disconnect() {
        webSocket?.close(GatewayCloseCodes.NORMAL_CLOSURE, "Terminal closed")
        webSocket = null
        _isConnected.value = false
    }

    companion object {
        const val META_PREFIX = "\u0000HERMES_TERMINAL_META:"
    }
}
