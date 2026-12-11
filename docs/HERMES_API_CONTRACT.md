# Hermes Agent Gateway API & Protocol Contract

> **Source of Truth**: All URLs, headers, JSON-RPC 2.0 methods, event schemas, close codes, and timing constants in this document are verified directly against read-only `./_refs/hermes-agent/`. Unknown JSON-RPC parameter keys are strictly rejected by `tui_gateway/contracts/registry.py:136-151` (`extra_forbidden`, error `4000`/`4001`), so clients MUST send only declared parameter fields.

---

## 1. Triple-Surface Backend Topology

The Hermes backend (`hermes serve`, default `127.0.0.1:9119` in `hermes_cli/web_server.py:1499-1501`, `hermes_cli/main_dashboard.py:55`, `hermes_cli/_parser.py:137`) serves **three distinct surfaces** from the same origin/reverse-proxy `basePath`:

| Surface | URL Pattern | Transport / Wire Format | Primary Responsibilities in `hermes-master` |
|---|---|---|---|
| **1. Gateway JSON-RPC WS** | `ws(s)://<host>[:port][<basePath>]/api/ws` | WebSocket Text Frames (one JSON-RPC 2.0 object per frame) | Chat sessions, prompt submit, streaming tokens, reasoning, tool calls, dual approvals, clarify, slash commands, Inbox (`inbox.list`/`read`), MCP status/test/OAuth, `tools.configure`, `learning.*`, background processes (`process.*`, `agent.terminal.output`), `shell.exec`, live change watchers |
| **2. HTTP REST API** | `http(s)://<host>[:port][<basePath>]/api/...` | HTTPS / HTTP JSON & multipart | Public `/api/health` & `/api/status`, ticket minting (`POST /api/auth/ws-ticket`, `POST /api/webapp/socket-ticket`), full Cron CRUD/runs/trigger/blueprints (`/api/cron/jobs/*`), Skills toggle/lock/content/Hub (`/api/skills/*`), persisted MCP server `enabled` & `{include, exclude}` tool filters (`/api/mcp/servers/*`), Memory/Providers (`/api/memory*`), Profiles/`SOUL.md`, Config/Env/Logs |
| **3. Host PTY WS** | `ws(s)://<host>[:port][<basePath>]/api/host-terminal` | Raw PTY stream (binary UTF-8 stdout + `\u0000HERMES_TERMINAL_META:` + `\u001b[RESIZE:cols;rows]`) | Full interactive shell (primary mode; auto-falls back to WS `shell.exec` + `process.list` if `/api/webapp/socket-ticket?socket=host-terminal` returns `404` or host lacks POSIX PTY). Distinct from `/api/pty` (`chat_ws.py:493`, embedded Node/Ink TUI) |

Reverse-proxy subpath derivation (`apps/shared/src/websocket-url.ts:147-177`, `hermes_cli/dashboard_auth/middleware.py:73-81`):
- HTTP `https://host/prefix` → WS `wss://host/prefix/api/ws`; HTTP `http://host:9119` → WS `ws://host:9119/api/ws`.
- Reverse proxies forward subpath via `X-Forwarded-Prefix`.

---

## 2. Authentication, Host/Origin Checks & Secret Hygiene

### 2.1 Runtime Modes (`auth_required`)
- **Loopback Mode (`auth_required == false`)**: Bound to `127.0.0.1` / `localhost` / `::1` with no non-loopback `dashboard.public_url` (`web_server_boundary.py:179-222`). Session token read from `HERMES_DASHBOARD_SESSION_TOKEN` or per-process `secrets.token_urlsafe(32)`. Non-loopback peers are rejected with WS close `4408` (`web_server_boundary.py:253-273`).
- **Gated / LAN / Tailscale / HTTPS Mode (`auth_required == true`)**: Automatically enforced on any non-loopback bind (RFC1918 LAN, Tailscale `100.64.0.0/10`, `0.0.0.0`, `::`) or non-loopback `dashboard.public_url` (`web_server_boundary.py:179-192`).

### 2.2 HTTP & WebSocket Authentication Headers / Tickets
- **HTTP Requests** (`web_server.py:307-321`, `dashboard_auth/middleware.py:179-225`):
  - Send `Authorization: Bearer <token>` OR `X-Hermes-Session-Token: <token>` (note: `X-Hermes-Session-Token` avoids reverse-proxy `Authorization` header collisions and verifies directly against `HERMES_DASHBOARD_SESSION_TOKEN` when no Bearer header is sent).
  - Native mobile OAuth RFC 8252 PKCE flow is supported on `/auth/native/authorize` → `POST /auth/native/token` → `POST /auth/native/refresh` (`dashboard_auth/routes.py:381, 708-755`).
- **WebSocket `/api/ws` Upgrade** (`web_server_chat.py:269-424`, `dashboard_auth/ws_tickets.py:21-65`):
  - **Preferred in token/OAuth mode**: Mint a 30 s single-use ticket via `POST /api/auth/ws-ticket` (`routes.py:686-698`) and send `Sec-WebSocket-Protocol: hermes-gateway-v1, hermes-gateway-ticket.<ticket>` (server selects `hermes-gateway-v1` without echoing the ticket). Query `?ticket=<ticket>` is also accepted.
  - **Direct token mode (remote LAN/Tailscale/HTTPS)**: `?token=<token>` verified via `verify_bearer(...)` (`web_server_chat.py:304-349`). (Note: Query `?token=` on HTTP is restricted strictly to `/api/files/download`, `web_server.py:328-337`.)
- **Host & Origin Validation** (`web_server_boundary.py:95-177, 314-366`):
  - `Host` header must match bound/public host (or any host under `0.0.0.0`/`::`), else HTTP `400`.
  - Non-browser native OkHttp clients send **no `Origin` header**, which cleanly passes the server's WS Origin validation (`web_server_boundary.py:346-348`).
- **Max Frame Size**: `_DESKTOP_ATTACHMENT_WS_MAX_BYTES = 384 * 1024 * 1024` (384 MiB, `web_server_boundary.py:27`).
- **Secret Hygiene**: Never log `Authorization`, `X-Hermes-Session-Token`, `?token=`, `ticket`, or decrypted Tink payloads in OkHttp `logging-interceptor` or Logcat.

---

## 3. HTTP REST Endpoint Matrix

Query `?profile=<name>` scopes profile-aware endpoints to the active agent profile.

### 3.1 Public (Unauthenticated Allowlist) (`dashboard_auth/public_paths.py:9-27`, `middleware.py:44-50`)
| Method & Path | Response / Purpose | Source |
|---|---|---|
| `GET /api/health` | `{ok, version, displayVersion, commit, auth_required}` (step 1 of diagnostics) | `web_routers/status.py:157-168` |
| `GET /api/status` | Gateway health, version, session counts, auth-gate shape (redacted if unauth) | `status.py:624`, `status_public.py:1-23` |
| `GET /api/config/defaults`, `GET /api/config/schema` | Default config & JSON schema | `config_env.py:112, 117` |
| `GET /api/model/info` | Current active model/provider summary | `models.py:124` |
| `GET /api/auth/providers`, `/auth/native/*` | Auth provider discovery & mobile RFC 8252 PKCE OAuth | `routes.py:273-755` |

### 3.2 Authenticated Endpoints (HTTP `401` `{error, detail, reason, login_url}` when unauth)
| Domain | Endpoints | Purpose & Key Payloads | Source |
|---|---|---|---|
| **Auth & Tickets** | `GET /api/auth/me` | `{user_id, email, display_name, org_id, provider, expires_at}` | `routes.py:654-683` |
| | `POST /api/auth/ws-ticket` | `{ticket, ttl_seconds: 30}` for `/api/ws` | `routes.py:686-698` |
| | `POST /api/webapp/socket-ticket?socket=host-terminal` | `{ticket}` for `/api/host-terminal` (`404` if unsupported) | `webapp.py:44-65`, `remote-terminal-api.ts:12-84` |
| **Sessions** | `GET /api/sessions`, `/search`, `/stats` | List/search persisted sessions | `sessions.py:290-1284` |
| | `GET /api/sessions/{sid}`, `PATCH`, `DELETE` | Read/update/delete stored session | `sessions.py` |
| | `GET /api/sessions/{sid}/mutation-snapshot` | `{session_id, exists, runtime_revision, runtime_generation, project_id?}` | `session-http-mutations.ts:1-7` |
| | `GET /api/sessions/{sid}/messages`, `/timeline`, `/export` | Message history & timeline fetches | `sessions.py` |
| **Cron / Routines** | `GET /api/cron/jobs?profile=all\|<name>` | Full job list (`profile`, `scheduler_heartbeat_age_s`) | `cron.py:788-1003`, `apps/desktop/src/api/cron.ts:51-209` |
| | `POST /api/cron/jobs`, `GET/PUT/DELETE /api/cron/jobs/{id}` | Create, read, update (`{updates}`), delete routine | `cron.py` |
| | `POST /api/cron/jobs/{id}/{pause,resume,trigger,cancel}` | Lifecycle controls & immediate run trigger | `cron.py` |
| | `GET /api/cron/jobs/{id}/runs?limit=20` | `{runs: SessionInfo[]}` (openable in Chat) | `cron.py` |
| | `GET /api/cron/delivery-targets`, `GET /api/cron/blueprints`, `POST .../instantiate` | Delivery target discovery & automation templates | `cron.py` |
| **Skills & Hub** | `GET /api/skills`, `POST /api/skills` | `SkillInfo[]` metadata (`enabled`, `locked`, `category`, `description`) | `skills.py:99-495`, `apps/desktop/src/api/skills.ts:14-202` |
| | `GET/PUT /api/skills/content?name=<name>` | Read/write raw `SKILL.md` | `skills.py` |
| | `PUT /api/skills/toggle` (`{name, enabled}`), `PUT /api/skills/lock` (`{name, locked}`) | Toggle skill activation & lock against curator edits | `skills.py` |
| | `GET /api/skills/hub/{official,sources,search,preview,scan,updates}`, `POST .../hub/{install,uninstall,update}` | Skills Hub search, security scan, install/update | `skills.py` |
| **MCP & Toolsets** | `GET/POST/PUT /api/mcp/servers`, `DELETE /api/mcp/servers/{name}`, `POST .../test?refresh=true` | Persisted MCP server CRUD & probe | `mcp.py:77-436`, `apps/desktop/src/api/mcp.ts:33-129` |
| | `PUT /api/mcp/servers/{name}/enabled` (`{enabled}`) | Persist server enable/disable (config & plugin servers) | `mcp.py` |
| | `PUT /api/mcp/servers/{name}/tools` (`{include?, exclude?}`) | Persist per-server tool allow/deny filters | `mcp.py` |
| | `GET /api/tools/toolsets`, `PUT /api/tools/toolsets/{name}` (`{enabled}`), `GET/PUT /api/tools/terminal/backends` | Toolset toggles & backend settings | `tools.py:234-715` |
| **Memory & Learning** | `GET /api/memory`, `PUT /api/memory/provider`, `POST /api/memory/reset` (`{target: "all"\|"memory"\|"user"}`) | Memory status (`builtin_files: {memory, user}`), provider switch, reset | `ops.py:518-555` |
| | `GET /api/learning/graph`, `GET/PUT/DELETE /api/learning/node?id=` | Knowledge graph + Memory/Skill node CRUD | `status.py:902-953` |
| **Profiles & Agent** | `GET/POST /api/profiles`, `GET/POST /api/profiles/active`, `PATCH/DELETE /api/profiles/{name}` | Agent profile lifecycle & active selection | `profiles.py:570-1379` |
| | `GET/PUT /api/profiles/{name}/soul` (`{content}`) | Read/edit agent `SOUL.md` persona | `profiles.py:1172-1208` |
| **Config, Models & Logs** | `GET/PUT /api/config`, `GET /api/config/issues`, `GET/PUT/DELETE /api/env` | Full config & env management | `config_env.py:82-1307` |
| | `GET /api/model/options`, `POST /api/model/set`, `GET /api/analytics/usage` | Model catalog, switching, usage metrics | `models.py:124-414`, `analytics.py:33-332` |
| | `GET /api/logs?file=&lines=&level=&component=&search=`, `GET /api/system/stats`, `POST /api/gateway/restart` | Gateway diagnostics, host stats, restart | `status.py:794,1055`, `ops.py:312-325` |

---

## 4. WebSocket `/api/ws` Framing, Dispatch Lanes & Handshake

### 4.1 Wire Framing (`tui_gateway/ws.py:307-320, 924-952`, `apps/shared/src/json-rpc-channel.ts:530, 713-720`)
- **CRITICAL**: Unlike stdio NDJSON (`tui_gateway/entry.py:389-399`), **WebSocket `/api/ws` carries strictly ONE JSON-RPC 2.0 JSON object per WebSocket text frame**. `ws.py` runs `raw.strip()` then `json.loads(line)` once per `receive_text()`, so sending multiple `\n`-delimited objects in one WS frame fails with `-32700 parse error`.
  - **Android client requirement**: Encode strictly **1 JSON object per `webSocket.send(text)`** (no trailing `\n` needed); decode defensively by splitting non-empty lines if a future/legacy frame ever bundles `\n`-delimited lines.
- **Four Envelope Types**:
  1. **Client → Server Request**: `{"jsonrpc": "2.0", "id": "r1", "method": "<name>", "params": {...}}`
  2. **Server → Client Response**: `{"jsonrpc": "2.0", "id": "r1", "result": {...}}` or `{"jsonrpc": "2.0", "id": "r1", "error": {"code": <int>, "message": "<str>", "data"?: {...}}}`
  3. **Server → Client Notification (Event)**: `{"jsonrpc": "2.0", "method": "event", "params": {"type": "<event_name>", "session_id"?: "<sid>", "seq"?: <int>, "replay_epoch"?: "<str>", "payload": {...}}}`
  4. **Server → Client Request & Reply**: Request `{"jsonrpc": "2.0", "id": "srq-<12hex>", "method": "<method>", "params": {...}}` (`server_requests.py:75,96-98`); Client replies with matching `"id"` and `"result"` or `"error"`.
- **Standard Gateway Error Codes** (`rpc_dispatch.py:14-46`, `contracts/registry.py:136-166`):
  - `-32700` parse error, `-32601` method not found, `-32603` internal error
  - `4000` (sidecar) / `4001` (canonical) strict validation (`extra_forbidden` / invalid params)
  - `4064` unavailable profile, `4404` `NOT_SHOWN_CODE` (declined UI bridge), `5035` retiring backend.

### 4.2 Server Dispatch Lanes (`tui_gateway/ws.py:85-150, 677-729`)
1. **Inline on reader** (zero queue delay): `gateway.ping` (`{"ok": true}`), client responses to `srq-*`, and `clarify.lock`.
2. **Control lane** (`_WS_CONTROL_METHODS`, cap 8): `session.interrupt`, `session.redirect`, `session.steer`, `prompt.cancel`, `prompt.replace_queued`, `prompt.steer_queued`.
3. **Concurrent read lane** (2 active + 8 queued): `session.context_breakdown`, `session.transcript`, `session.account_usage`.
4. **Serial lane** (cap 256): All other RPCs in arrival order.

### 4.3 Post-Upgrade Handshake Sequence (`ws.py:864-921`, `json-rpc-gateway.ts:645-957`, `canonical_hello.py:30-88`)

```mermaid
sequenceDiagram
    participant C as "Android Client (OkHttp WS)"
    participant S as "Hermes Gateway (/api/ws)"
    C->>S: "WS Upgrade (?ticket= or Sec-WebSocket-Protocol or ?token=)"
    S-->>C: "event: gateway.ready {heartbeat, replay_epoch, resumed_handshake, session_authority, skin_etag}"
    Note over C: "If heartbeat=true, start 15s gateway.ping timer"
    alt "resumed_handshake == true"
        C->>S: "RPC client.hello {capabilities: {server_requests: true}, watermarks, replay_epoch, session_epochs, session_profiles}"
        alt "Success"
            S-->>C: "Result {capabilities_result, skin_etag, per_session_replay, open_requests}"
        else "RPC -32601 or 10s timeout (same socket fallback)"
            C->>S: "RPC client.capabilities {server_requests: true}"
            S-->>C: "Result {server_requests: [...], ...}"
            C->>S: "RPC session.events.since {session_id, last_seen, last_sequence, replay_epoch}"
        end
    else "resumed_handshake != true"
        C->>S: "RPC client.capabilities {server_requests: true}"
        S-->>C: "Result {server_requests: [...], ...}"
        opt "Tracked sessions exist"
            C->>S: "RPC session.events.since per session"
        end
    end
    opt "session_authority == true"
        C->>S: "RPC runtime.describe {}"
        S-->>C: "Result {instance_id, profile_id, authority_epoch, capabilities, session_create}"
    end
    C->>S: "RPC session.create / session.resume {session_id, profile?}"
    S-->>C: "Snapshot {session_id, subscription_id, messages, running, revision, execution_generation, open_requests}"
```

- **CRITICAL RULE**: Always send `capabilities: {server_requests: true}` in `client.hello` / `client.capabilities`; without it, the server refuses to send interactive `approval` / `clarify` / `sudo` / `secret` requests (`server_requests.py:32-36, 169-174`).
- **No `session.subscribe`**: Subscriptions attach to the WS `FanoutTransport` exclusively via `session.create` or `session.resume` (or legacy `session.activate`) and detach via `session.detach` (canonical) / `session.close` (legacy).

---

## 5. Client → Server JSON-RPC Method Catalog (Core Client Scope)

| Domain | Method | Key Params | Key Result |
|---|---|---|---|
| **Liveness & Caps** | `gateway.ping` | `{}` | `{ok: true}` |
| | `ping` | `{}` | `{pong: true}` |
| | `client.hello` | `{capabilities?, replay_epoch?, watermarks, session_epochs?, session_profiles?}` | `{capabilities_result, skin_etag, per_session_replay, open_requests}` |
| | `client.capabilities` | `{server_requests?, client?: {name, version, kind}}` | `{server_requests: [...], canonical_clarify_batch, ...}` |
| | `runtime.describe` | `{}` | `{instance_id, profile_id, authority_epoch, capabilities, session_create, skin}` |
| **Sessions** | `session.create` | Canonical: `{profile?, request_id?, source: "gui", cwd?, model?, provider?, reasoning?, title?}` | `{session_id, stored_session_id, messages, running, authority_epoch, replay_epoch, last_sequence, subscription_id, revision, execution_generation, prompts, info, open_requests}` |
| | `session.resume` | `{session_id, profile?, title?, latest?, defer_history?, omit_messages?, display_projection?}` | `LiveSessionSnapshot` / `CanonicalSnapshot` |
| | `session.detach` / `session.close` | `{session_id, subscription_id, end_reason?}` / `{session_id}` | `{detached}` / `{closed, messages}` |
| | `session.list` | `{profile?, scope?: "live"\|"stored", limit?, include_hidden?, query?, cursor?}` | `{sessions: [...], next_cursor?}` |
| | `session.transcript` | `{session_id, profile?}` | Transcript rows & projection |
| | `session.mutate` | `{session_id, request_id, expected_revision, expected_generation?, operation, payload}` | `{session_id, operation, revision?}` (`rename`, `archive`, `branch`, `delete`, `rewind`, `reset`, `model`, `reasoning`, `compress`) |
| | `session.events.since` | `{session_id, last_seen, last_sequence?, replay_epoch?}` | `{events, latest_seq, last_sequence?, replay_epoch?, truncated, snapshot_required?, open_requests}` |
| **Prompt & Control** | `prompt.submit` | Legacy: `{session_id, text, surface?, queued?, title_preview?}` / Canonical adds `{submission_id?, attachments?, clarify_batch?}` | `{status, user_row_id?, admission_id?}` / `{admission_id, sequence, status, outcome, execution_generation}` |
| | `session.interrupt` | Legacy: `{session_id, resume?}` / Canonical: `{session_id, execution_generation, hold_queue?}` | `SessionInterruptResult` / `CanonicalSessionHandle` |
| | `session.steer` / `session.redirect` | Legacy: `{session_id, text}` / Canonical: `{session_id, execution_generation, text}` | `{status, text, execution_generation?}` |
| | `prompt.cancel` | `{session_id, admission_id}` | Cancelled admission status |
| | `image.attach_bytes` / `file.attach` | `{session_id, content_base64\|data, filename?, ext?}` / `{session_id, path?, data_url?, name?}` | Attachment confirmation |
| **Approvals & Clarify** | `approval.pending` | `{session_id}` | `{approvals: PendingApproval[]}` |
| | `approval.received` | `{session_id, request_id}` | `{acknowledged: bool}` |
| | `approval.respond` | Legacy: `{session_id, choice?, all?, request_id?, reason?}` / Canonical: `{session_id, execution_generation, prompt_id, choice}` | `{resolved}` / `{status: "resolved"\|"already_resolved", prompt_id}` |
| | `clarify.lock` / `clarify.respond` | `{request_id, question_id, answer, profile?}` / `{session_id, execution_generation, prompt_id, answer}` | `{status, remaining?}` |
| **Inbox & Cron** | `inbox.list` | `{profile?, limit? (1..200, default 50)}` | `{items: [{session_id, job_id, job_name, delivered_at, preview, unread, running}], unread_count}` |
| | `inbox.read` | `{profile?, session_id, read?: bool}` | `{session_id, unread}` |
| | `cron.manage` / `cron.cancel` | `{action: "list"\|"add"\|"remove"\|"pause"\|"resume", ...}` | `{success?, jobs?, job?, error?}` |
| **Slash & Complete** | `commands.catalog` | `{session_id?, profile?}` | `{commands, categories, skills, skill_count, plugin_commands, retired}` |
| | `complete.slash` / `complete.path` | `{text?, session_id?, profile?}` / `{word?, cwd?, session_id?, profile?}` | `{items: [{text, display, meta, kind?}], replace_from?}` |
| | `command.dispatch` | `{name, arg?, session_id?, profile?}` | `{type: "exec"\|"plugin"\|"alias"\|"skill"\|"send"\|"prefill", output?, target?, message?, display?, name?, notice?}` |
| | `slash.exec` | `{session_id, command, profile?, ask_owner?}` | `{output?, warning?, type?, message?, display?, ...}` |
| **MCP & Tools** | `mcp.servers.list` / `.status` | `{profile?}` | `{servers: [...], checked_at?}` |
| | `mcp.servers.{add,set_api_key,test,remove}` | `{profile?, name, ...}` | `{ok, tools?, annotations?, oauth_needed?}` |
| | `mcp.servers.oauth.{start,poll,cancel,callback}` | `{profile?, name, session_id?, ...}` | `{ok, status, auth_url?, error_message?}` |
| | `reload.mcp` | `{session_id?, confirm?, always?, rev?}` | `{status: "confirm_required"\|"reloaded", ...}` |
| | `tools.list` / `tools.show` / `tools.configure` | `{action: "enable"\|"disable", names: string[], session_id?, profile?}` (`names` accepts `server:tool` or toolset key) | `{changed, enabled_toolsets, missing_servers, reset, unknown}` |
| **Skills & Learning** | `skills.manage` / `skills.reload` | `{action: "list"\|"search"\|"install"\|"browse"\|"inspect", query?, ...}` | `{skills?, results?, items?, info?}` |
| | `learning.{frames,detail,edit,delete}` | `{id?, content?}` | `{ok, kind: "memory"\|"skill", id, label, content}` |
| **Terminal & Processes** | `process.list` / `process.kill` | `{session_id, profile?}` / `{session_id, process_id, profile?}` | `{processes: ProcessEntry[]}` / `{status, output?, exit_code?}` |
| | `shell.exec` / `cli.exec` | `{command, session_id? (req canonical), profile?}` / `{argv, timeout?, profile?}` | `{stdout, stderr, code}` |
| **Setup & Config** | `setup.status` / `setup.runtime_check` | `{profile?, provider?}` | `{ready, provider_configured, inference_provider, ok?, error_code?}` |
| | `config.get` / `config.set` | `{key, profile?, session_id?}` / `{key, value, ...}` | Current/updated curated config values |
| | `model.options` / `profiles.list` | `{profile?, session_id?, refresh?}` / `{include_sessions?}` | Model options list / `{profiles, install_id}` |

### 5.1 Slash Command Client Parsing & Inbox Promotion Semantics
- **Slash detection** (`apps/shared/src/slash.ts:11-90`): Match `^\/[^\s/]*(?:\s|$)` before treating input as a slash command (preserves paths like `/usr/local`); split command/arg via `^(\S+)([\s\S]*)$`; render `display` instead of raw expanded `message` when `command.dispatch` returns `type: "skill"`.
- **Inbox promotion** (`gateway/session_inbox.py:7-18, 155-181`): Inbox items are cron sessions delivered with `deliver=inbox`.
  - If `running == true` (`ended_at == null`): open transcript **read-only**.
  - If `running == false`: opening calls `inbox.read(session_id, read=true)` and the first user `prompt.submit` automatically promotes the frozen `cron` policy into an interactive `gui` session via `continue_if_inbox`.

---

## 6. Server → Client Events & Server Requests

### 6.1 Key Push Events (`method: "event"`, `contracts/events.py`)
| Category | Event `type` | Key `payload` Fields |
|---|---|---|
| **Gateway** | `gateway.ready`, `error`, `notice` | `{heartbeat, replay_epoch, resumed_handshake, session_authority, skin_etag}`, `{message, code?, error_surface?}` |
| **Streaming** | `message.start` | `{turn_id?, display_kind?, display_text?}` |
| | `message.delta` | `{text: string \| null, turn_id?, segment?, offset?}` (`null` = segment boundary) |
| | `reasoning.delta`, `thinking.delta` | `{text, rendered?, verbose?}` |
| | `message.interim` | `{text, already_streamed, turn_id?, segment?}` (seals segment before tool calls) |
| | `message.complete` | `{text, usage?, status?: "complete"\|"error"\|"interrupted", reasoning?, warning?, failure_reason?, error?, recoverable?, partial?}` |
| | `status.update` | `{kind, text}` (`status`, `compacting`, `goal`, `loop`, `heartbeat`, `process`) |
| **Tools & Todos** | `tool.generating` / `tool.start` | `{name}` / `{tool_id, name, context?, args?, args_text?, preview?, labels?}` |
| | `tool.progress` | `{tool_id, name, progress, total?, percent?, message?}` (server-throttled 1/500 ms) |
| | `tool.complete` | `{tool_id, name, duration_s?, result?, summary?, result_text?, inline_diff?, todos?, revision?}` |
| | `tool.output_risk` / `todo.updated` | `{tool_id, name, risk, findings, redacted}` / `{todos, revision}` |
| **Session & Usage** | `session.info`, `session.usage`, `session.title`, `session.reclaimed` | Live info, token counts/context limits, updated title |
| **Controls** | `approval.request`, `approval.settled`, `clarify.request`, `clarify.settled`, `request.cancel`, `approval.cancelled` | Canonical control lifecycle + cancellation notifications |
| **Watchers & Processes** | `sessions.changed`, `cron.changed`, `skills.changed`, `projects.changed`, `groups.changed` | Cache invalidation triggers (coalesce `inbox.list` ~1.5 s on `sessions.changed`) |
| | `agent.terminal.output`, `terminal.close` | `{process_id, chunk}` / `{process_id}` |

### 6.2 Server → Client JSON-RPC Requests (`contracts/server_requests.py`)
- **Supported interactively on Android**: `approval`, `clarify`, `sudo`, `secret`, `vault.{unlock_prompt,save_login,code}`, `setup_beat`.
- **Desktop/Window-only bridges** (`terminal.read`, `preview.{read,act}`, `window.read`, `tour`, `theme.{apply,pick}`, `plugin.request`, `device.*`): Android client MUST reply immediately with JSON-RPC error `-32601` (`Method not supported on Android`) so the gateway fails fast rather than timing out.

---

## 7. Streaming Coalescing, UTF-16 Deduplication & Sequence Replay

1. **Server Coalescing (`ws.py:151-156, 222-270`)**: Buffers `message.delta`, `reasoning.delta`, and `thinking.delta` for `_TOKEN_COALESCE_S = 0.033s` (~30 fps) and flushes immediately in strict causal order whenever any non-streaming frame (`tool.start`, `approval`, `message.interim`, `message.complete`) is emitted.
2. **UTF-16 Segment Deduplication (`stream_segments.py:1-75`)**:
   - Each turn assigns `turn_id` (32-hex UUID), starting `segment = 0, offset = 0`.
   - `message.delta` increments `offset` by `_utf16_len(text)`—which matches Kotlin `String.length` identically.
   - `message.interim` seals the active segment and advances `segment += 1, offset = 0`.
   - Android stream assembler MUST key/upsert chunks by `(turn_id, segment, offset)` so replayed chunks never duplicate output.
3. **Sequence Ring & `replayHold` Barrier (`event_replay.py:26-243`, `json-rpc-gateway.ts:187-261, 669-1207`)**:
   - Server ring holds `_REPLAY_BUFFER_MAX = 512` events / `4 MiB` per session (`64` sessions / `64 MiB` total).
   - Client maintains `lastSeenSeq[sid]` (LRU max `256`) and `replayEpochBySession[sid]`.
   - On reconnect with active sessions, install a `replayHold` buffer *before* dispatching live events; fetch `client.hello` / `session.events.since` (10 s timeout); drop or trigger full `session.resume` + emit synthetic `session.replay_gap` if `snapshot_required == true` or `window.error == "not_found"`; otherwise dispatch `seq > lastSeenSeq` in order, drain parked `replayHold` frames (`seq > lastSeenSeq`), and surface returned `open_requests`.

---

## 8. Dual Approval Protocol (Path A + Path B)

The Android client MUST support both server approval paths with `APPROVAL_RESPOND_TIMEOUT_MS = 300_000` (5 min):

### 8.1 Path A: Server → Client `approval` Request (Legacy / Sidecar)
1. Server sends `id: "srq-..."`, `method: "approval"`, `params`:
   - `{session_id, request_id, command, description, choices, allow_permanent, allow_session, smart_denied, tool_name, kind?: "command"|"access"|"network", path?, access?: "read"|"read_write", host?, label?, risk?}` (`contracts/server_requests.py:169-238`).
   - `choices` is an authoritative subset of `["once", "session", "always", "deny"]` (`server.py:646-652`).
2. Client may optionally send `approval.received({session_id, request_id})` to acknowledge receipt (`contracts/prompt_voice.py:320-329`).
3. Client responds either by replying directly to `"srq-..."` with `result: {"choice": "once"|"session"|"always"|"deny", "all"?: bool, "reason"?: string}` OR calling `approval.respond`.
4. Cancelled externally via `request.cancel` / `approval.cancelled`.

### 8.2 Path B: Canonical Authority Event (`session_authority: true`)
1. Server pushes event `approval.request` (and restores open approvals inside `session.resume.prompts`):
   - `{kind: "approval", prompt_id, execution_generation, command, description, choices, edit?, timeout_s?}` (`gateway/session_pending_controls.py:19-112`).
2. Client replies via RPC `approval.respond`:
   - Exact params: `{session_id, execution_generation, prompt_id, choice}` (`gateway/session_controls.py:1143`) → `{status: "resolved"|"already_resolved", prompt_id}`.
3. Server pushes `approval.settled` `{prompt_id, execution_generation}`.

*(Note: Interactive `clarify` follows the same dual model: either canonical `clarify.request` → `clarify.respond` → `clarify.settled`, or batch server→client request `clarify` + optional `clarify.lock` when `clarify_batch: true`.)*

---

## 9. Dual-Mode Interactive Terminal Protocol

1. **Primary Mode — Dedicated Host PTY WebSocket (`/api/host-terminal`)** (`webapp.py:44-65`, `web_host_terminal_sessions.py:1-250`, `apps/desktop/src/app/right-sidebar/terminal/remote-terminal-api.ts:12-84`):
   - Step 1: `POST /api/webapp/socket-ticket?socket=host-terminal` → `{ticket}`.
   - Step 2: Connect WS to `/api/host-terminal?cols=80&rows=24[&cwd=...][&attach=<terminalId>][&profile=...]` with `Sec-WebSocket-Protocol: hermes-gateway-v1, hermes-gateway-ticket.<ticket>`.
   - Step 3: Receive `\u0000HERMES_TERMINAL_META:{"shell":...,"cwd":...,"terminalId":...,"reconnected":...,"truncated":...}` followed by binary UTF-8 output (first binary frame contains up to 1 MiB retained replay snapshot; sessions survive 15 min for `attach=<terminalId>`).
   - Step 4: Send keystrokes as text/bytes (`\u0003` for Ctrl+C, `\t` for Tab, `\u001b` for Esc, ANSI arrow sequences); resize via text frame `\u001b[RESIZE:<cols>;<rows>]`.
   - Step 5: Explicit close via `?attach=<terminalId>&action=close`. Close codes: `4401` signed-out, `4403` denied, `4409` superseded, `4410` expired/process exited, `1013` max 16 shells capacity.
2. **Automatic Fallback Mode** (`404` on `/api/webapp/socket-ticket?socket=host-terminal` or non-POSIX Windows host):
   - Gracefully switch UI to **Command & Process Console** backed by WS `/api/ws`: `shell.exec` for command execution + `process.list` / `process.kill` + live `agent.terminal.output` / `terminal.close` streams. UI surfaces the active mode pill (`PTY` vs `RPC Shell Fallback`) transparently.

---

## 10. Disconnect, Heartbeat & Exponential Backoff State Machine

### 10.1 Exact Constants (`apps/shared/src/json-rpc-gateway.ts`, `reconnect-backoff.ts`, `gateway-liveness-policy.ts`)
- `DEFAULT_CONNECT_TIMEOUT_MS = 15_000`
- `DEFAULT_REQUEST_TIMEOUT_MS = 120_000` | `APPROVAL_RESPOND_TIMEOUT_MS = 300_000` | `REPLAY_REQUEST_TIMEOUT_MS = 10_000`
- `DEFAULT_HEARTBEAT_INTERVAL_MS = 15_000` | `DEFAULT_HEARTBEAT_DEADLINE_MS = 45_000` | `LATE_TICK_INTERVALS = 1.5`
- `LIVENESS_PROBE_TIMEOUT_MS = 5_000` | `LIVENESS_REPROBE_DELAY_MS = 3_000` | `LIVENESS_PROBE_FAILURE_STREAK = 2`
- `DEFAULT_BASE_DELAY_MS = 300` | `DEFAULT_CAP_MS = 15_000` | `RECONNECT_STABLE_OPEN_MS = 5_000`

### 10.2 State Diagram

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Connecting : "Connect(node)"
    Connecting --> Handshaking : "WS onOpen (start 15s connect guard)"
    Connecting --> Reconnecting : "Network / Timeout (15s)"
    Connecting --> AuthRequired : "Close 4401 / 4403 / 4408 or HTTP 401"
    Handshaking --> Ready : "gateway.ready -> client.hello/capabilities OK"
    Handshaking --> Reconnecting : "Handshake failure or non-fatal close"
    Handshaking --> AuthRequired : "Close 4401 / 4403 / 4408"
    Ready --> Ready : "Any inbound frame resets lastLivenessAt"
    Ready --> StallProbing : "15s silence + pending RPC + unanswered ping"
    StallProbing --> Ready : "gateway.ping OK or -32601"
    StallProbing --> Reconnecting : "Probe fail (idle) OR 2 consecutive fails (working turn)"
    Ready --> Reconnecting : "Close 1011/1013/4513/4514 or 45s heartbeat deadline"
    Ready --> AuthRequired : "Close 4401 / 4403 / 4408"
    Reconnecting --> Connecting : "AWS Full Jitter delay: rand() * min(15s, 300ms * 2^attempt)"
    AuthRequired --> Connecting : "User updates token / re-authenticates"
    Ready --> Disconnected : "Explicit disconnect / switch to Mock"
    Reconnecting --> Disconnected : "Explicit disconnect"
    Disconnected --> [*]
```

### 10.3 WebSocket Close Code Policy (`web_server_chat.py:451-484`, `json-rpc-gateway.ts:21-33,498-523`)
- **Fatal (stop auto-reconnect, surface Auth/Access recovery CTA)**: `4401` (unauthorized / expired token or ticket), `4403` (Host/Origin/scope forbidden), `4408` (non-loopback peer against loopback server).
- **Retryable with Backoff + Sequence Replay**: `1011` (send deadline/lane stall), `1013` (draining/restarting/capacity), `4513` (`WS_CLOSE_GATEWAY_UNAVAILABLE`), `4514` (`WS_CLOSE_GATEWAY_LOST`), unexpected TCP drop.
- **Stable-Open Reset Rule**: Reset `attempt = 0` **only** if the socket stayed open `>= 5_000 ms` (`RECONNECT_STABLE_OPEN_MS`); instant open-close drops keep escalating backoff. In ticket mode, every reconnect mints a fresh `POST /api/auth/ws-ticket`.

---

## 11. Milestone 2 `MockHermesClient` Parity Contract

Only `MockHermesClient` simulates backend behavior in production builds; all scenarios below must be testable offline:
1. **Handshake & Telemetry**: Emits `gateway.ready`, accepts `client.hello`/`client.capabilities`, responds to `gateway.ping`, reports mock RTT & version in Diagnostics.
2. **Multi-Session Chat & Streaming**: Simulates `message.start` → `reasoning.delta` (collapsible Thinking) → `tool.generating` / `tool.start` / `tool.progress` / `tool.complete` → `message.interim` → chunked UTF-16 `message.delta` rendering rich Markdown (Kotlin/Python fenced code blocks, GFM tables, lists) → `message.complete` with token usage.
3. **Mid-Turn Controls & Slash Commands**: Supports `session.interrupt`, `session.steer`, `commands.catalog`, `complete.slash`, and `command.dispatch`.
4. **Dual Approval Simulation**: Triggers realistic high-risk command/network/file-access approval cards (both Path A and Path B semantics), waits on user verdict (`once` / `session` / `always` / `deny`), and resumes or cancels cleanly.
5. **Inbox & Routines Promotion**: Lists unread & finished cron runs plus one running cron job; opening & replying to a finished Inbox item promotes it to an interactive session while running items enforce read-only UI.
6. **Skills, Memory (`SOUL.md`), MCP & Dual-Mode Terminal**: Supports toggling/locking skills, inspecting/editing memory & `SOUL.md`, testing MCP servers & toggling `server:tool` filters, running commands/Ctrl+C/resize in mock PTY + simulated fallback mode, and triggering a recoverable disconnect/reconnecting banner with sequence replay.
