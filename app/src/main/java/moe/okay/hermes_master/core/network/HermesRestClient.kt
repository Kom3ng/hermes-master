package moe.okay.hermes_master.core.network

import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import moe.okay.hermes_master.core.model.ConnectionDiagnostics
import moe.okay.hermes_master.core.model.CronJob
import moe.okay.hermes_master.core.model.DiagnosticStep
import moe.okay.hermes_master.core.model.DiagnosticStepStatus
import moe.okay.hermes_master.core.model.GatewayAuthMode
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.GatewayNodeSecret
import moe.okay.hermes_master.core.model.McpServerInfo
import moe.okay.hermes_master.core.model.McpServerStatus
import moe.okay.hermes_master.core.model.McpToolInfo
import moe.okay.hermes_master.core.model.MemoryDocument
import moe.okay.hermes_master.core.model.MemoryKind
import moe.okay.hermes_master.core.model.MemoryOverview
import moe.okay.hermes_master.core.model.SkillItem
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

sealed interface RestResult<out T> {
    data class Success<T>(val value: T, val httpCode: Int = 200, val latencyMs: Long = 0L) : RestResult<T>
    data class Unauthorized(val httpCode: Int = 401, val message: String) : RestResult<Nothing>
    data class NotFound(val httpCode: Int = 404, val message: String) : RestResult<Nothing>
    data class Failure(val message: String, val httpCode: Int? = null) : RestResult<Nothing>
}

sealed interface HostTerminalTicketResult {
    data class Ticket(val ticket: String) : HostTerminalTicketResult
    data object Unsupported404 : HostTerminalTicketResult
    data class Unauthorized(val message: String) : HostTerminalTicketResult
    data class Failure(val message: String, val httpCode: Int? = null) : HostTerminalTicketResult
}

data class HealthPayload(
    val ok: Boolean,
    val version: String? = null,
    val displayVersion: String? = null,
    val commit: String? = null,
    val authRequired: Boolean = false,
)

data class SessionMutationSnapshot(
    val sessionId: String,
    val exists: Boolean,
    val runtimeRevision: Long,
    val runtimeGeneration: Long?,
)

/**
 * OkHttp 5.5.1 REST client implementing `/api/...` endpoints from `docs/HERMES_API_CONTRACT.md`.
 */
class HermesRestClient(
    private val okHttpClient: OkHttpClient,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val json = HermesJsonRpcCodec.wireJson
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val emptyJsonBody: RequestBody = "{}".toRequestBody(jsonMediaType)
    private val emptyBody: RequestBody = ByteArray(0).toRequestBody(null)

    suspend fun health(node: GatewayNodeConfig): RestResult<HealthPayload> =
        executeJsonObject(
            node = node,
            secret = null,
            method = "GET",
            apiPath = "api/health",
            authenticated = false,
        ).mapSuccess { obj ->
            HealthPayload(
                ok = obj.bool("ok") ?: true,
                version = obj.str("version"),
                displayVersion = obj.str("displayVersion"),
                commit = obj.str("commit"),
                authRequired = obj.bool("auth_required") ?: false,
            )
        }

    suspend fun status(node: GatewayNodeConfig, secret: GatewayNodeSecret?): RestResult<JsonObject> =
        executeJsonObject(
            node = node,
            secret = secret,
            method = "GET",
            apiPath = "api/status",
            authenticated = true,
        )

    suspend fun authMe(node: GatewayNodeConfig, secret: GatewayNodeSecret?): RestResult<JsonObject> =
        executeJsonObject(
            node = node,
            secret = secret,
            method = "GET",
            apiPath = "api/auth/me",
            authenticated = true,
        )

    suspend fun mintWsTicket(node: GatewayNodeConfig, secret: GatewayNodeSecret?): RestResult<String> =
        executeJsonObject(
            node = node,
            secret = secret,
            method = "POST",
            apiPath = "api/auth/ws-ticket",
            body = emptyJsonBody,
            authenticated = true,
        ).mapSuccess { obj ->
            obj.str("ticket") ?: throw IOException("Missing ticket field in /api/auth/ws-ticket response")
        }

    suspend fun getMediaDataUrl(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        remotePath: String,
        profile: String? = null,
    ): RestResult<ByteArray> = executeJsonObject(
        node = node,
        secret = secret,
        method = "GET",
        apiPath = "api/media",
        profile = profile,
        extraQuery = mapOf("path" to remotePath),
        authenticated = true,
    ).mapSuccess { obj ->
        val dataUrl = obj.str("data_url")?.trim().orEmpty()
        val base64Part = dataUrl.substringAfter(";base64,", missingDelimiterValue = "")
            .replace(Regex("\\s+"), "")
        if (base64Part.isEmpty()) {
            throw IOException("Missing base64 data_url from /api/media")
        }
        Base64.getDecoder().decode(base64Part)
    }

    suspend fun mintHostTerminalTicket(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
    ): HostTerminalTicketResult = when (
        val res = executeJsonObject(
            node = node,
            secret = secret,
            method = "POST",
            apiPath = "api/webapp/socket-ticket",
            extraQuery = mapOf("socket" to "host-terminal"),
            body = emptyBody,
            authenticated = true,
        )
    ) {
        is RestResult.Success -> {
            val ticket = res.value.str("ticket")
            if (ticket.isNullOrBlank()) {
                HostTerminalTicketResult.Failure("Missing host-terminal ticket in response", res.httpCode)
            } else {
                HostTerminalTicketResult.Ticket(ticket)
            }
        }
        is RestResult.NotFound -> HostTerminalTicketResult.Unsupported404
        is RestResult.Unauthorized -> HostTerminalTicketResult.Unauthorized(res.message)
        is RestResult.Failure -> HostTerminalTicketResult.Failure(res.message, res.httpCode)
    }

    suspend fun listCronJobs(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        profile: String?,
    ): RestResult<List<CronJob>> = executeJsonElement(
        node = node,
        secret = secret,
        method = "GET",
        apiPath = "api/cron/jobs",
        profile = profile,
    ).mapSuccess { elem ->
        val jobs = extractJsonArray(elem, "jobs")
        jobs.mapNotNull { itemElem ->
            val jobObj = itemElem as? JsonObject ?: return@mapNotNull null
            val id = jobObj.str("id") ?: jobObj.str("job_id") ?: return@mapNotNull null
            val scheduleObj = jobObj["schedule"] as? JsonObject
            val schedule = jobObj.str("schedule_display")
                ?: jobObj.str("schedule")
                ?: scheduleObj?.let { it.str("display") ?: it.str("expr") ?: it.str("kind") }
                ?: jobObj.str("cron").orEmpty()
            val stateStr = jobObj.str("state")?.lowercase()
            val paused = jobObj.bool("paused")
                ?: ((stateStr == "paused") || !(jobObj.bool("enabled") ?: true))
            val running = jobObj.bool("running") ?: (stateStr == "running")
            CronJob(
                id = id,
                name = jobObj.str("name")?.ifBlank { null } ?: id,
                schedule = schedule,
                prompt = jobObj.str("prompt").orEmpty(),
                profile = jobObj.str("profile") ?: profile ?: "default",
                deliver = jobObj.str("deliver") ?: "inbox",
                paused = paused,
                running = running,
                lastRunSummary = jobObj.str("last_run_summary") ?: jobObj.str("last_status"),
                nextRunAt = jobObj.str("next_run_at"),
            )
        }
    }

    suspend fun controlCronJob(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        jobId: String,
        action: String,
        profile: String? = null,
    ): RestResult<JsonObject> = executeJsonObject(
        node = node,
        secret = secret,
        method = "POST",
        apiPath = "api/cron/jobs/$jobId/$action",
        pathSegments = listOf("api", "cron", "jobs", jobId, action),
        profile = profile,
        body = emptyJsonBody,
    )

    suspend fun listSkills(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        profile: String?,
    ): RestResult<List<SkillItem>> = executeJsonElement(
        node = node,
        secret = secret,
        method = "GET",
        apiPath = "api/skills",
        profile = profile,
    ).mapSuccess { elem ->
        val items = extractJsonArray(elem, "skills")
        items.mapNotNull { skillElem ->
            val skill = skillElem as? JsonObject ?: return@mapNotNull null
            SkillItem(
                name = skill.str("name") ?: return@mapNotNull null,
                description = skill.str("description").orEmpty(),
                category = skill.str("category") ?: "general",
                enabled = skill.bool("enabled") ?: true,
                locked = skill.bool("locked") ?: false,
                source = skill.str("provenance") ?: skill.str("source") ?: "builtin",
            )
        }
    }

    suspend fun readSkillContent(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        name: String,
    ): RestResult<String> = executeJsonObject(
        node = node,
        secret = secret,
        method = "GET",
        apiPath = "api/skills/content",
        extraQuery = mapOf("name" to name),
    ).mapSuccess { obj -> obj.str("content").orEmpty() }

    suspend fun toggleSkill(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        name: String,
        enabled: Boolean,
    ): RestResult<JsonObject> = executeJsonObject(
        node = node,
        secret = secret,
        method = "PUT",
        apiPath = "api/skills/toggle",
        body = buildJsonObject {
            put("name", name)
            put("enabled", enabled)
        }.toBody(),
    )

    suspend fun lockSkill(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        name: String,
        locked: Boolean,
    ): RestResult<JsonObject> = executeJsonObject(
        node = node,
        secret = secret,
        method = "PUT",
        apiPath = "api/skills/lock",
        body = buildJsonObject {
            put("name", name)
            put("locked", locked)
        }.toBody(),
    )

    suspend fun fetchMemoryOverview(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        profile: String,
    ): RestResult<MemoryOverview> {
        val memRes = executeJsonObject(
            node = node,
            secret = secret,
            method = "GET",
            apiPath = "api/memory",
            profile = profile,
        )
        return when (memRes) {
            is RestResult.Unauthorized -> memRes
            is RestResult.NotFound -> memRes
            is RestResult.Failure -> memRes
            is RestResult.Success -> {
                val obj = memRes.value
                val builtinFiles = obj["builtin_files"] as? JsonObject
                val docs = mutableListOf<MemoryDocument>()
                formatBuiltinMemoryContent(builtinFiles?.get("memory") as? JsonPrimitive, "MEMORY.md")?.let { content ->
                    docs.add(
                        MemoryDocument(
                            id = "builtin:memory",
                            title = "MEMORY.md",
                            kind = MemoryKind.MEMORY,
                            content = content,
                        ),
                    )
                }
                formatBuiltinMemoryContent(builtinFiles?.get("user") as? JsonPrimitive, "USER.md")?.let { content ->
                    docs.add(
                        MemoryDocument(
                            id = "builtin:user",
                            title = "USER.md",
                            kind = MemoryKind.USER,
                            content = content,
                        ),
                    )
                }
                val soulRes = executeJsonObject(
                    node = node,
                    secret = secret,
                    method = "GET",
                    apiPath = "api/profiles/$profile/soul",
                )
                if (soulRes is RestResult.Success) {
                    docs.add(
                        MemoryDocument(
                            id = "profile:$profile:soul",
                            title = "SOUL.md",
                            kind = MemoryKind.SOUL,
                            content = soulRes.value.str("content").orEmpty(),
                        ),
                    )
                }
                RestResult.Success(
                    MemoryOverview(
                        provider = obj.str("active")?.ifBlank { null }
                            ?: obj.str("provider")?.ifBlank { null }
                            ?: "builtin",
                        documents = docs,
                    ),
                    httpCode = memRes.httpCode,
                    latencyMs = memRes.latencyMs,
                )
            }
        }
    }

    suspend fun saveSoulDocument(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        profile: String,
        content: String,
    ): RestResult<JsonObject> = executeJsonObject(
        node = node,
        secret = secret,
        method = "PUT",
        apiPath = "api/profiles/$profile/soul",
        body = buildJsonObject { put("content", content) }.toBody(),
    )

    suspend fun listMcpServers(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        profile: String?,
    ): RestResult<List<McpServerInfo>> = executeJsonObject(
        node = node,
        secret = secret,
        method = "GET",
        apiPath = "api/mcp/servers",
        profile = profile,
    ).mapSuccess { obj ->
        val servers = (obj["servers"] as? JsonArray).orEmpty()
        servers.mapNotNull { elem ->
            val srv = elem as? JsonObject ?: return@mapNotNull null
            val enabled = srv.bool("enabled") ?: true
            val rawStatus = srv.str("status").orEmpty().lowercase()
            val status = when {
                !enabled -> McpServerStatus.DISABLED
                rawStatus == "needs_auth" -> McpServerStatus.NEEDS_AUTH
                rawStatus == "error" || rawStatus == "failed" -> McpServerStatus.ERROR
                else -> McpServerStatus.CONNECTED
            }
            val tools = (srv["tools"] as? JsonArray).orEmpty().mapNotNull { toolElem ->
                val t = toolElem as? JsonObject ?: return@mapNotNull null
                McpToolInfo(
                    name = t.str("name") ?: return@mapNotNull null,
                    description = t.str("description").orEmpty(),
                    enabled = t.bool("enabled") ?: true,
                    readOnly = t.bool("readOnly") ?: false,
                )
            }
            McpServerInfo(
                name = srv.str("name") ?: return@mapNotNull null,
                transport = srv.str("transport") ?: "stdio",
                endpointOrCommand = srv.str("url") ?: srv.str("command").orEmpty(),
                enabled = enabled,
                status = status,
                authUrl = srv.str("auth_url"),
                lastError = srv.str("error"),
                tools = tools,
            )
        }
    }

    suspend fun setMcpServerEnabled(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        serverName: String,
        enabled: Boolean,
    ): RestResult<JsonObject> = executeJsonObject(
        node = node,
        secret = secret,
        method = "PUT",
        apiPath = "api/mcp/servers/$serverName/enabled",
        body = buildJsonObject { put("enabled", enabled) }.toBody(),
    )

    suspend fun setMcpToolFilters(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        serverName: String,
        include: List<String>?,
        exclude: List<String>?,
    ): RestResult<JsonObject> = executeJsonObject(
        node = node,
        secret = secret,
        method = "PUT",
        apiPath = "api/mcp/servers/$serverName/tools",
        body = buildJsonObject {
            if (include != null) {
                put("include", buildJsonArray { include.forEach { add(JsonPrimitive(it)) } })
            }
            if (exclude != null) {
                put("exclude", buildJsonArray { exclude.forEach { add(JsonPrimitive(it)) } })
            }
        }.toBody(),
    )

    suspend fun testMcpServer(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        serverName: String,
    ): RestResult<JsonObject> = executeJsonObject(
        node = node,
        secret = secret,
        method = "POST",
        apiPath = "api/mcp/servers/$serverName/test",
        extraQuery = mapOf("refresh" to "true"),
        body = emptyJsonBody,
    )

    suspend fun getSessionMutationSnapshot(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        sessionId: String,
        profile: String? = null,
    ): RestResult<SessionMutationSnapshot> = executeJsonObject(
        node = node,
        secret = secret,
        method = "GET",
        apiPath = "api/sessions/$sessionId/mutation-snapshot",
        profile = profile,
    ).mapSuccess { obj ->
        SessionMutationSnapshot(
            sessionId = obj.str("session_id") ?: sessionId,
            exists = obj.bool("exists") ?: false,
            runtimeRevision = obj.long("runtime_revision") ?: 0L,
            runtimeGeneration = obj.long("runtime_generation"),
        )
    }

    suspend fun patchSessionPinned(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        sessionId: String,
        pinned: Boolean,
        profile: String? = null,
        requestId: String,
        expectedRevision: Long,
        expectedGeneration: Long? = null,
    ): RestResult<JsonObject> = executeJsonObject(
        node = node,
        secret = secret,
        method = "PATCH",
        apiPath = "api/sessions/$sessionId",
        body = buildJsonObject {
            put("pinned", pinned)
            put("request_id", requestId)
            put("expected_revision", expectedRevision)
            if (expectedGeneration != null) {
                put("expected_generation", expectedGeneration)
            }
            if (!profile.isNullOrBlank()) {
                put("profile", profile)
            }
        }.toBody(),
    )

    suspend fun deleteSession(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        sessionId: String,
        profile: String? = null,
        requestId: String,
        expectedRevision: Long,
        expectedGeneration: Long? = null,
    ): RestResult<JsonObject> = executeJsonObject(
        node = node,
        secret = secret,
        method = "DELETE",
        apiPath = "api/sessions/$sessionId",
        profile = profile,
        extraQuery = buildMap {
            put("request_id", requestId)
            put("expected_revision", expectedRevision.toString())
            if (expectedGeneration != null) {
                put("expected_generation", expectedGeneration.toString())
            }
        },
        body = null,
    )

    suspend fun probeHttpDiagnostics(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
    ): ConnectionDiagnostics {
        val steps = mutableListOf<DiagnosticStep>()
        val target = HermesUrlResolver.normalizeBaseUrl(node.baseUrl)

        val healthRes = health(node)
        val healthStep = when (healthRes) {
            is RestResult.Success -> DiagnosticStep(
                id = "http_health",
                title = "HTTP /api/health",
                status = DiagnosticStepStatus.PASSED,
                latencyMs = healthRes.latencyMs,
                httpOrCloseCode = healthRes.httpCode,
                detail = "Version ${healthRes.value.displayVersion ?: healthRes.value.version ?: "unknown"} (auth_required=${healthRes.value.authRequired})",
            )
            is RestResult.Failure -> DiagnosticStep(
                id = "http_health",
                title = "HTTP /api/health",
                status = DiagnosticStepStatus.FAILED,
                httpOrCloseCode = healthRes.httpCode,
                detail = healthRes.message,
            )
            is RestResult.Unauthorized -> DiagnosticStep(
                id = "http_health",
                title = "HTTP /api/health",
                status = DiagnosticStepStatus.FAILED,
                httpOrCloseCode = healthRes.httpCode,
                detail = healthRes.message,
            )
            is RestResult.NotFound -> DiagnosticStep(
                id = "http_health",
                title = "HTTP /api/health",
                status = DiagnosticStepStatus.FAILED,
                httpOrCloseCode = healthRes.httpCode,
                detail = healthRes.message,
            )
        }
        steps.add(healthStep)

        if (healthRes !is RestResult.Success) {
            steps.add(
                DiagnosticStep(
                    id = "auth_me",
                    title = "Auth /api/auth/me",
                    status = DiagnosticStepStatus.SKIPPED,
                    detail = "Skipped after HTTP health failure",
                ),
            )
            return ConnectionDiagnostics(
                nodeId = node.id,
                targetUrl = target,
                checkedAtEpochMs = nowMs(),
                steps = steps,
                lastErrorSummary = healthStep.detail,
            )
        }

        val authStep = if (!healthRes.value.authRequired && node.authMode == GatewayAuthMode.NONE) {
            DiagnosticStep(
                id = "auth_me",
                title = "Auth /api/auth/me",
                status = DiagnosticStepStatus.PASSED,
                detail = "Loopback mode (auth not required)",
            )
        } else {
            when (val meRes = authMe(node, secret)) {
                is RestResult.Success -> DiagnosticStep(
                    id = "auth_me",
                    title = "Auth /api/auth/me",
                    status = DiagnosticStepStatus.PASSED,
                    latencyMs = meRes.latencyMs,
                    httpOrCloseCode = meRes.httpCode,
                    detail = "Authenticated as ${meRes.value.str("display_name") ?: meRes.value.str("user_id") ?: "operator"}",
                )
                is RestResult.Unauthorized -> DiagnosticStep(
                    id = "auth_me",
                    title = "Auth /api/auth/me",
                    status = DiagnosticStepStatus.FAILED,
                    httpOrCloseCode = meRes.httpCode,
                    detail = meRes.message,
                )
                is RestResult.NotFound -> DiagnosticStep(
                    id = "auth_me",
                    title = "Auth /api/auth/me",
                    status = DiagnosticStepStatus.PASSED,
                    httpOrCloseCode = meRes.httpCode,
                    detail = "Token header accepted (profile endpoint not enabled)",
                )
                is RestResult.Failure -> DiagnosticStep(
                    id = "auth_me",
                    title = "Auth /api/auth/me",
                    status = DiagnosticStepStatus.FAILED,
                    httpOrCloseCode = meRes.httpCode,
                    detail = meRes.message,
                )
            }
        }
        steps.add(authStep)

        return ConnectionDiagnostics(
            nodeId = node.id,
            targetUrl = target,
            checkedAtEpochMs = nowMs(),
            steps = steps,
            lastErrorSummary = steps.firstOrNull { it.status == DiagnosticStepStatus.FAILED }?.detail,
        )
    }

    private suspend fun executeJsonObject(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        method: String,
        apiPath: String,
        profile: String? = null,
        pathSegments: List<String>? = null,
        extraQuery: Map<String, String?> = emptyMap(),
        body: RequestBody? = null,
        authenticated: Boolean = true,
    ): RestResult<JsonObject> = when (
        val res = executeJsonElement(
            node = node,
            secret = secret,
            method = method,
            apiPath = apiPath,
            profile = profile,
            pathSegments = pathSegments,
            extraQuery = extraQuery,
            body = body,
            authenticated = authenticated,
        )
    ) {
        is RestResult.Success -> {
            val obj = res.value as? JsonObject
            if (obj != null) {
                RestResult.Success(obj, httpCode = res.httpCode, latencyMs = res.latencyMs)
            } else {
                RestResult.Failure(
                    message = "Expected JSON object from /$apiPath",
                    httpCode = res.httpCode,
                )
            }
        }
        is RestResult.Unauthorized -> res
        is RestResult.NotFound -> res
        is RestResult.Failure -> res
    }

    private suspend fun executeJsonElement(
        node: GatewayNodeConfig,
        secret: GatewayNodeSecret?,
        method: String,
        apiPath: String,
        profile: String? = null,
        pathSegments: List<String>? = null,
        extraQuery: Map<String, String?> = emptyMap(),
        body: RequestBody? = null,
        authenticated: Boolean = true,
    ): RestResult<JsonElement> = withContext(Dispatchers.IO) {
        val url = try {
            if (pathSegments != null) {
                HermesUrlResolver.restUrlSegments(
                    baseUrl = node.baseUrl,
                    pathSegments = pathSegments,
                    profile = profile,
                    extraQuery = extraQuery,
                )
            } else {
                HermesUrlResolver.restUrl(
                    baseUrl = node.baseUrl,
                    apiPath = apiPath,
                    profile = profile,
                    extraQuery = extraQuery,
                )
            }
        } catch (t: Throwable) {
            return@withContext RestResult.Failure(t.message ?: "Invalid URL")
        }

        val cleartextDecision = HermesCleartextPolicy.check(node = node, targetUrl = url.toString())
        if (cleartextDecision is CleartextPolicyDecision.Blocked) {
            return@withContext RestResult.Failure(cleartextDecision.reason)
        }

        val builder = Request.Builder().url(url)
        when (method.uppercase()) {
            "GET" -> builder.get()
            "POST" -> builder.post(body ?: emptyJsonBody)
            "PUT" -> builder.put(body ?: emptyJsonBody)
            "PATCH" -> builder.patch(body ?: emptyJsonBody)
            "DELETE" -> builder.delete(body)
            else -> builder.method(method, body)
        }

        if (authenticated && secret != null) {
            applyAuthHeaders(builder, node.authMode, secret)
        }

        val startedMs = nowMs()
        try {
            okHttpClient.newCall(builder.build()).execute().use { response ->
                val elapsed = (nowMs() - startedMs).coerceAtLeast(0L)
                val rawBody = response.body.string()
                when (response.code) {
                    in 200..299 -> {
                        val parsed = if (rawBody.isBlank()) {
                            JsonObject(emptyMap())
                        } else {
                            json.parseToJsonElement(rawBody)
                        }
                        RestResult.Success(parsed, httpCode = response.code, latencyMs = elapsed)
                    }

                    401 -> RestResult.Unauthorized(
                        httpCode = 401,
                        message = extractErrorDetail(rawBody) ?: "HTTP 401 Unauthorized",
                    )

                    404 -> RestResult.NotFound(
                        httpCode = 404,
                        message = extractErrorDetail(rawBody) ?: "HTTP 404 Not Found",
                    )

                    else -> RestResult.Failure(
                        message = extractErrorDetail(rawBody) ?: "HTTP ${response.code}",
                        httpCode = response.code,
                    )
                }
            }
        } catch (t: Throwable) {
            RestResult.Failure(t.message ?: t.javaClass.simpleName)
        }
    }

    private fun extractJsonArray(element: JsonElement, objectKey: String): JsonArray = when (element) {
        is JsonArray -> element
        is JsonObject -> (element[objectKey] as? JsonArray) ?: JsonArray(emptyList())
        else -> JsonArray(emptyList())
    }

    private fun formatBuiltinMemoryContent(primitive: JsonPrimitive?, fileLabel: String): String? {
        if (primitive == null) return null
        if (primitive.isString) return primitive.content
        val bytes = primitive.longOrNull ?: return primitive.contentOrNull
        return "$fileLabel ($bytes bytes on gateway)"
    }

    private fun applyAuthHeaders(
        builder: Request.Builder,
        authMode: GatewayAuthMode,
        secret: GatewayNodeSecret,
    ) {
        secret.customHeaders.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                builder.header(k, v)
            }
        }
        when (authMode) {
            GatewayAuthMode.SESSION_TOKEN -> {
                val token = secret.sessionToken.ifBlank { secret.bearerToken }
                if (token.isNotBlank()) builder.header("X-Hermes-Session-Token", token)
            }
            GatewayAuthMode.BEARER_TOKEN, GatewayAuthMode.WS_TICKET -> {
                if (secret.bearerToken.isNotBlank()) {
                    builder.header("Authorization", "Bearer ${secret.bearerToken}")
                } else if (secret.sessionToken.isNotBlank()) {
                    builder.header("X-Hermes-Session-Token", secret.sessionToken)
                }
            }
            GatewayAuthMode.NONE -> Unit
        }
    }

    private fun extractErrorDetail(rawBody: String): String? = runCatching {
        val obj = json.parseToJsonElement(rawBody).jsonObject
        obj.str("detail") ?: obj.str("error") ?: obj.str("message")
    }.getOrNull()

    private fun JsonObject.toBody(): RequestBody =
        json.encodeToString(JsonObject.serializer(), this).toRequestBody(jsonMediaType)

    private inline fun <T, R> RestResult<T>.mapSuccess(transform: (T) -> R): RestResult<R> =
        when (this) {
            is RestResult.Success -> try {
                RestResult.Success(transform(value), httpCode = httpCode, latencyMs = latencyMs)
            } catch (t: Throwable) {
                RestResult.Failure(t.message ?: "Response parse failure", httpCode = httpCode)
            }
            is RestResult.Unauthorized -> this
            is RestResult.NotFound -> this
            is RestResult.Failure -> this
        }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
}
