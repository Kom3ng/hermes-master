# Hermes Android (`hermes-master`) Architecture & M3 Expressive Design Brief

- **Canonical Repository / Gradle Project**: `hermes-master` (`rootProject.name = "hermes-master"`)
- **Android Package / `namespace` / `applicationId`**: `moe.okay.hermes_master`
- **Target Experience**: Remote desktop-grade workstation for `hermes serve` across Compact phones, Medium foldables/tablets, and Expanded/Large displays using Material 3 Expressive (`Compose BOM 2026.11.01`, `M3 1.5.0`, `M3 Adaptive 1.3.0`, `Navigation 3 1.2.2`).

---

## 1. Product Mapping & Design Problem Statement

Hermes Agent operators manage long-running remote tasks, dangerous tool/command approvals, scheduled routines (Inbox), extensible Skills/Memory (`SOUL.md`), MCP servers, and live host shells from mobile and foldable hardware where accidental taps or silent disconnects carry real operational risk.

| Hermes Desktop Concept (`DESIGN.md`) | Android Surface in `hermes-master` | Core Job to Be Done |
|---|---|---|
| **Chats** | `feature/chat` (`Chat` home) | Multi-session streaming Markdown conversation, collapsible Thinking & Tool Calls, dangerous command approvals, slash command palette |
| **Inbox & Routines** | `feature/inbox` (`Inbox`) | Triage `deliver=inbox` cron digests, manage/trigger scheduled routines, promote finished results into interactive Chats |
| **Skills & Memory (`SOUL.md`)** | `feature/skills` (`Skills`) | Browse/search/toggle/lock `SKILL.md` skills, browse Skills Hub, inspect/edit Memory chunks & agent `SOUL.md` |
| **Connectors & MCP** | `feature/mcp` (`MCP`) | Inspect server runtime health, trigger probes/OAuth, toggle servers and per-tool allow/exclude filters (`tools.configure`) |
| **Working Terminal Pane** | `feature/terminal` (`Terminal`) | Dual-mode interactive host PTY (`/api/host-terminal`) with automatic `shell.exec` + `process.list` fallback & IME shortcut bar |
| **Machines & Settings** | `feature/settings` (`Settings`, `NodeDiagnostics`, `DesignSystemGallery`) | Multi-node Tink-encrypted gateway profiles, Demo Mock toggle, connection pipeline diagnostics, M3E theme/reduced-motion/gallery |

---

## 2. Single-Module `:app` Package & Dependency Architecture

Single Gradle module `:app` under `moe.okay.hermes_master`, wired cleanly via manual `AppContainer` + `ViewModelProvider.Factory` (zero KSP/Hilt).

```mermaid
flowchart TD
    APP["app (HermesApplication, AppContainer, MainActivity, NavDisplay)"] --> F_CHAT["feature/chat"]
    APP --> F_INBOX["feature/inbox"]
    APP --> F_SKILLS["feature/skills"]
    APP --> F_MCP["feature/mcp"]
    APP --> F_TERM["feature/terminal"]
    APP --> F_SET["feature/settings"]

    F_CHAT --> DS["core/designsystem"]
    F_INBOX --> DS
    F_SKILLS --> DS
    F_MCP --> DS
    F_TERM --> DS
    F_SET --> DS

    F_CHAT --> DATA["data/hermes"]
    F_INBOX --> DATA
    F_SKILLS --> DATA
    F_MCP --> DATA
    F_TERM --> DATA
    F_SET --> DATA

    DATA --> NET["core/network (OkHttp 5.5.1 REST + /api/ws + /api/host-terminal)"]
    DATA --> STORE["core/storage (Preferences DataStore + Tink AeadSerializer)"]
    DS --> MODEL["core/model"]
    NET --> MODEL
    STORE --> MODEL
    DATA --> MODEL
```

### 2.1 State Scoping, Security & Network Boundaries
- **Owner Scoping (`ENGINEERING.md`)**: Active gateway node (`nodeId`) + active agent profile (`profileName`) form a `(nodeId, profile)` scope key. Switching nodes or profiles cancels stale in-flight requests cleanly via `CoroutineScope` cancellation and invalidates scoped UI caches.
- **Optimistic + Reconcile Pattern**: Toggles (Inbox mark-read, Skill enable/lock, MCP server/tool enable) update UI immediately with a sequence guard and visibly roll back + emit an inline/Snackbar recovery message if the gateway returns an error.
- **Encrypted Credential Storage (`core/storage`)**:
  - `androidx.datastore:datastore-preferences:1.3.0`: Non-sensitive UI preferences (theme mode, dynamic color toggle, reduced motion override, density preset, active `nodeId`/`profile`).
  - `androidx.datastore:datastore-tink:1.3.0`: `AeadSerializer` + `DataStore.Builder` (AES256-GCM AEAD backed by Android Keystore master key) storing `GatewayNodeCredentials` (Bearer/session tokens, refresh tokens, custom headers). No `EncryptedSharedPreferences`.
- **Network Security (`network_security_config.xml`)**:
  - Release builds enforce system CAs for HTTPS/WSS (`https://`, `wss://`) and permit explicit cleartext only for local/LAN/Tailscale host endpoints configured intentionally by the operator (`ws://127.0.0.1`, RFC1918 LAN, Tailscale CGNAT, or explicit dev config) without weakening global release TLS validation.
  - OkHttp `HttpLoggingInterceptor` explicitly redacts `Authorization`, `X-Hermes-Session-Token`, `Sec-WebSocket-Protocol`, and query `?token=`/`?ticket=` values (`REDACT` headers + sanitized URL logging).

---

## 3. Dual-Form Adaptive Information Architecture

Measured exclusively from live window bounds via `Material 3 Adaptive 1.3.0` (`currentWindowAdaptiveInfo()`)—never device-model detection.

| Viewport Tier | Width Breakpoint | Navigation Chrome | Screen Composition & Context Preservation |
|---|---|---|---|
| **Compact (Phone Portrait)** | `< 600 dp` | `ShortNavigationBar` (5 primary tabs: Chat, Inbox, Skills, MCP, Terminal; Settings & Diagnostics accessible from top action pill/overflow and rail header) + Modal Navigation Drawer for Session Switcher | Single-pane drill-down; Chat keeps composer docked cleanly above `WindowInsets.ime` + `navigationBars`; Navigation 3 predictive back returns to list/root cleanly |
| **Medium (Foldable Unfolded / Small Tablet)** | `600 .. < 840 dp` | `WideNavigationRail` (collapsed/expandable rail with Settings anchored in footer) | `ListDetailPaneScaffold` for Chat (session list + active transcript), Inbox (feed + detail), Skills (catalog + `SKILL.md`/`SOUL.md`), MCP (servers + tools). Terminal opens as a dedicated full-height pane or supporting split |
| **Expanded / Large / XL (Tablet Landscape / Desktop Window)** | `>= 840 dp` | Persistent `WideNavigationRail` | Full Desktop-parity **Multi-Pane Workbench**: Session Sidebar + Center Streaming Chat (`maxWidth` capped for readable ~72ch prose) + Optional Contextual Supporting Pane (Live Approvals / Active Tool Inspector / Host Terminal) via `SupportingPaneScaffold`. State (selection, scroll position, unsent composer draft, active terminal ID) survives fold/unfold, split-screen resize, and rotation |

### 3.1 Edge-to-Edge & Insets Contract
- `MainActivity` invokes `enableEdgeToEdge()` with transparent system bars matching active Light/Dark theme.
- Root scaffold consumes `WindowInsets.safeDrawing` cleanly per pane (no double padding between `ShortNavigationBar`/`WideNavigationRail` and inner `Scaffold`s).
- `feature/chat` and `feature/terminal` anchor bottom toolbars strictly to `WindowInsets.ime.union(WindowInsets.navigationBars)` so keyboards never obscure the active prompt input or `Ctrl+C`/`Tab`/`Esc` bar.

---

## 4. Navigation 3 (`1.2.2`) Route Graph

Uses `@Serializable sealed interface HermesRoute : NavKey` with `NavDisplay`, `entryDecorators` (`rememberSaveableStateHolderNavEntryDecorator` + `rememberViewModelStoreNavEntryDecorator` from `lifecycle-viewmodel-navigation3`), and predictive back. Each top-level tab maintains a persistent backstack entry so Chat streaming and Terminal PTY sessions stay alive when visiting Settings or Inbox.

```mermaid
flowchart LR
    CHAT["HermesRoute.Chat (sessionId)"] -->|"Open Session"| CHAT
    INBOX["HermesRoute.Inbox"] -->|"Follow up finished cron run"| CHAT
    CHAT -->|"Inspect Diagnostics / Switch Node"| DIAG["HermesRoute.NodeDiagnostics (nodeId)"]
    SET["HermesRoute.Settings"] -->|"Open Node Diagnostics"| DIAG
    SET -->|"Open M3E Component Gallery"| GAL["HermesRoute.DesignSystemGallery"]
    SKILLS["HermesRoute.Skills (selectedNodeId)"] -->|"Ask about skill in Chat"| CHAT
    MCP["HermesRoute.Mcp (selectedServer)"]
    TERM["HermesRoute.Terminal (terminalId)"]
```

Route definitions (`core/model`):
- `@Serializable data class Chat(val sessionId: String? = null) : HermesRoute`
- `@Serializable data object Inbox : HermesRoute`
- `@Serializable data class Skills(val selectedNodeId: String? = null) : HermesRoute`
- `@Serializable data class Mcp(val selectedServer: String? = null) : HermesRoute`
- `@Serializable data class Terminal(val terminalId: String? = null) : HermesRoute`
- `@Serializable data object Settings : HermesRoute`
- `@Serializable data class NodeDiagnostics(val nodeId: String? = null) : HermesRoute`
- `@Serializable data object DesignSystemGallery : HermesRoute`

---

## 5. M3 Expressive Design Tokens Specification (`core/designsystem`)

### 5.1 Color System & Semantic Extensions
- **Brand Baseline (Fallback when Dynamic Color is off or unavailable)**:
  - Deep Forge Indigo / Azure primary (`primary` tuned for calm technical focus), Warm Amber/Gold tertiary for **Thinking / Reasoning** signals, Mint/Emerald extended semantic role for **Connected / Healthy**, Amber/Orange for **Reconnecting / Warning**, Crimson **Error / DangerContainer** reserved exclusively for **Dangerous Command Approvals** and fatal connection/auth errors.
- **Dynamic Color**: User-toggleable in Settings (`Preferences DataStore`), verified in both Light and Dark modes using resolved `on*` pairings (`>= 4.5:1` body text, `>= 3.0:1` icons/borders).
- **Surface Hierarchy**: `surface` → `surfaceContainerLowest` (transcript canvas) → `surfaceContainerLow` (chat bubbles/tool cards) → `surfaceContainer` (rails/bars) → `surfaceContainerHigh` (composer dock & sheets) → `surfaceContainerHighest` (code block surface / elevated chips).

### 5.2 Typography & Monospace Scale
- **Display & Headline** (`DisplaySmall`, `HeadlineMedium`): Used sparingly for empty-state hero headers, approval impact titles, and onboarding status.
- **Body** (`BodyLarge` / `BodyMedium` with generous line height): Streaming Markdown prose with clear paragraph spacing and `maxWidth` line-length comfort on tablets.
- **Code & Telemetry (`HermesTypography.code`, `HermesTypography.telemetry`)**: Monospace font family (`FontFamily.Monospace`) for fenced code blocks, inline code, tool JSON arguments, diffs, and Terminal PTY output; `fontFeatureSettings = "tnum"` for latency ms, token counts, and uptime timers. Never wrapped in fixed-height containers.

### 5.3 Shape Tokens & Isolated Experimental Wrappers
- **Standard Corner Scale (`HermesShapes`)**:
  - `extraSmall = 6.dp` (inline tags/badges)
  - `small = 12.dp` (chips, compact buttons, code blocks)
  - `medium = 18.dp` (tool-call cards, inbox items)
  - `large = 24.dp` (chat composer pill, floating toolbar, modal sheets)
  - `extraLarge = 32.dp` (Hero status/approval containers)
- **Foundation Expressive Geometry**: Compose `1.13` `PolygonShape` & `MorphPolygonShape` power smooth geometric transitions (e.g., Send arrow pill → Stop rounded square during streaming, and octagonal Shield/Warning badge on Dangerous Approvals).
- **Experimental M3E Isolation**: All `@OptIn(ExperimentalMaterial3ExpressiveApi::class)` usages (`MaterialShapes`, `LoadingIndicator`, `ContainedLoadingIndicator`, `AppBarWithSearch` if used) live strictly inside `core/designsystem/components/ExpressiveIndicators.kt` and `ExpressiveShapes.kt`; feature screens import clean internal components such as `HermesLoadingMorph` and `HermesBrandMark`.

### 5.4 Motion Tokens & Reduced Motion Contract
- Consume `MaterialTheme.motionScheme` directly (`expressive()`):
  - **Spatial Springs** (`motionScheme.defaultSpatialSpec()`, `fastSpatialSpec()`, `slowSpatialSpec()`): Bottom sheet/drawer glides, Thinking & Tool-Call spring expansion, adaptive pane resize transitions, `MorphPolygonShape` Send/Stop morph.
  - **Effects Springs** (`motionScheme.defaultEffectsSpec()`, `fastEffectsSpec()`): Selected tint transitions, approval banner urgency fades, wavy progress indicator state changes.
- **Interruption & Reduced Motion**:
  - Every spring transition cancels/reverses cleanly mid-flight (e.g., tapping Stop while Send morphs, collapsing a Thinking card mid-expand).
  - `LocalHermesReducedMotion` reads Android OS `ANIMATOR_DURATION_SCALE == 0f` **or** the user's in-app Settings override; when active, spatial displacements collapse to crisp crossfades (`snap()` / short alpha fade) and decorative wavy/morphing loops pause into static indicators.

---

## 6. Per-Screen Hero Moments vs. Restraint Matrix

Following `material-expressive-skill/templates/design-brief.md` (max 1–2 intentional Hero Moments per core screen; strict restraint on Settings, Logs, and Terminal):

| Screen | Priority | Hero Treatment (Expressive Choice) | User Task / Comprehension Reason | Reduced Motion / Calm Fallback | Verification Target |
|---|---|---|---|---|---|
| **Chat Workbench** | Hero 1 (Primary Action) | **Floating Composer + `HorizontalFloatingToolbar` & `MorphPolygonShape` Send/Stop Action** | Separates composition & primary submit/interrupt cleanly from scrollable Markdown; single-tap Interrupt control during live streaming | Static shape switch between Send icon and Stop square without morph frames | `Send -> Stream -> Interrupt` + IME docking + TalkBack action label |
| **Chat Workbench** | Hero 2 (Safety & Reasoning) | **High-Emphasis Danger Approval Card + Spring-Expandable Thinking/Tool Timeline** | Prevents accidental approval of destructive commands (`once`/`session`/`always`/`deny` explicit distinction, safe default emphasis on Deny/Inspect) while keeping verbose Thinking/Tool logs scannable | Instant expand/collapse via `AnimatedVisibility` fallback; red tonal container + icon + explicit warning label (color never sole cue) | Both Path A (`srq-*`) & Path B (`approval.request`) flows + 48 dp touch targets |
| **Inbox & Routines** | Hero 1 (Triage & Promotion) | **Unread Cron Digest Pill (`Wavy` / Tonal Badge) + One-Tap "Continue in Chat" Bar** | Immediately separates actionable finished digests from read-only running jobs and promotes completed runs into interactive Chat seamlessly | Static unread badge + clear "Read-only while running" status chip | `inbox.list` / `inbox.read` + promotion vs. running lock |
| **Skills & Memory** | Hero 1 (Capability Filtering) | **Shape-Morphing Category `FilterChip`s & Lock/Enabled `ToggleButton`s**; restrained Markdown/SOUL editor | Makes active vs. locked skills and `MEMORY.md`/`USER.md`/`SOUL.md` provenance obvious during scan without nested card clutter | Standard rounded `FilterChip` selection state + label cue | Filter toggle, lock state, `SOUL.md` edit & save rollback |
| **MCP Console** | Hero 1 (Connectivity & Safety) | **Live Server Health Status Pill + `SplitButton` (Test / Reconnect) & Per-Tool Filter Sheet** | Surfacing connected vs. `needs_auth` vs. failed state and per-tool `include`/`exclude` toggles prevents bloated tool contexts | Icon + text status badge + standard confirmation dialog for remove | Server enable toggle, `mcp.servers.test`, per-tool toggle, OAuth prompt banner |
| **Interactive Terminal** | Restrained | **High-Contrast Monospace Viewport + IME-Docked Shortcut Strip (`Ctrl+C`, `Tab`, `Esc`, Arrows) & Mode Pill (`PTY` / `RPC`)** | Legibility and thumb reachability for control keys dominate; decorative motion would distract during command output | Zero decorative motion; immediate keystroke echo & mode indicator | Primary `/api/host-terminal` + simulated `404` fallback to `shell.exec`/`process.list` |
| **Settings & Diagnostics** | Restrained | **Calm M3 List Sections + Step-by-Step Handshake Telemetry Strip (`HTTP -> Auth -> WS RTT`)** | Settings & network logs demand calm predictability and scannable numbers (`tnum`) rather than expressive spectacle | Pure tonal list items + deterministic status steps | Multi-node Tink persistence, `MockHermesClient` switch, latency step breakdown |
| **Design System Gallery** | Showcase | **Interactive Component & Token Playground** (inside `core/designsystem` / `feature/settings`) | Verifies all M3E tokens, shapes, wavy indicators, empty/error states, reduced motion, and contrast in one isolated screen | Supports live Reduced Motion & Light/Dark/Dynamic Color toggles | Visual check of every shared component state |

---

## 7. Implementation Roadmap & Milestone Verification Gates

- **Milestone 1 — Toolchain Scaffold + `core/designsystem` + `DesignSystemGalleryScreen`**:
  - Pre-flight: install `platforms;android-37.1` into `/home/ast/Android/Sdk` and configure gitignored `local.properties`.
  - Initialize `gradle/libs.versions.toml`, Gradle `9.5+` wrapper, `:app` AGP `9.3.3` build (`compileSdk 37.1`, `minSdk 31`, `targetSdk 37`, JDK 25 runtime / Java 21 bytecode).
  - Implement complete `core/designsystem` + `DesignSystemGalleryScreen`.
  - Gate: `./gradlew :app:assembleDebug` + `python ~/.gemini/config/skills/material-expressive-skill/scripts/analyze_project.py ./app --format text`.
- **Milestone 2 — Hermes Protocol Layer + Tink Storage + `MockHermesClient`**:
  - Implement `core/model`, `core/storage` (Preferences + Tink `AeadSerializer`), `core/network` (OkHttp 5.5.1 REST + `/api/ws` + `/api/host-terminal`), `data/hermes` (`HermesClient`, `RealHermesClient`, `MockHermesClient`), and `AppContainer`.
  - Gate: Unit tests (`mockwebserver3`, JSON-RPC framing, UTF-16 `TurnSegments` coalescing/dedup, dual approvals, AWS jitter backoff & close codes) + `./gradlew :app:testDebugUnitTest` + `./gradlew :app:assembleDebug`.
- **Milestone 3 — Adaptive Navigation 3 Shell + Multi-Session Chat + Approvals**:
  - Implement adaptive `ShortNavigationBar` / `WideNavigationRail` / multi-pane shell (`Navigation 3` `1.2.2` + `M3 Adaptive 1.3.0`) and full `feature/chat` workbench (streaming Markdown, code highlight/copy, horizontal-scroll tables, Thinking/Tool cards, Danger Approval flow, `HorizontalFloatingToolbar`, slash palette).
  - Gate: UI/unit tests + `./gradlew :app:testDebugUnitTest` + `./gradlew :app:assembleDebug` + `./gradlew :app:lintDebug`.
- **Milestone 4 — Desktop Capability Parity + Evidence-Driven M3E Audit & Polish**:
  - Complete `feature/inbox` (cron routines + Inbox promotion), `feature/skills` (Skills, Hub, Memory, `SOUL.md`), `feature/mcp` (MCP servers + per-tool filters + toolsets), `feature/terminal` (dual-mode PTY + RPC fallback), and `feature/settings` (multi-node Tink credentials, HTTP/Auth/WS diagnostics).
  - Audit accessibility, localization/RTL, and visual hierarchy; author real `./docs/design-review-evidence.json` with exact file/line citations and run `score_design.py`, fixing deductions until zero high-priority blockers remain; verify `:app:assembleDebug`, `:app:testDebugUnitTest`, `:app:lintDebug`, and `:app:assembleRelease` (R8/ProGuard verification).
