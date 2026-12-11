# Material 3 Expressive Engineering & Design Rules Summary

- **Canonical Repository / Gradle Project**: `hermes-master` (`rootProject.name = "hermes-master"`; external prompts referencing `hermes-android` refer to this repository)
- **Android Package / `namespace` / `applicationId`**: `moe.okay.hermes_master`
- **Design Skill Source (Read-Only)**: `~/.gemini/config/skills/material-expressive-skill/` (`v0.2.0`, 18 references, 3 templates, 3 audit scripts)
- **Target Android Platform Stack**: Jetpack Compose BOM `2026.11.01` (`Compose 1.13.0`, `Material 3 1.5.0`, `M3 Adaptive 1.3.0`, `Navigation 3 1.2.2`)

---

## 1. Core Material 3 Expressive Principles & Anti-Patterns

Synthesized from `SKILL.md`, `references/expressive-principles.md`, `references/review-checklist.md`, and `templates/design-brief.md`:

### 1.1 Eight Non-Negotiable Principles
1. **Task before treatment**: Understand the user, primary task, information hierarchy, and interaction flow before selecting expressive styling.
2. **Semantics before spectacle**: Choose components by behavior and meaning; keep familiar navigation, selection, and destructive-action semantics intact.
3. **Expression with a reason**: Every expressive treatment must demonstrably improve hierarchy, recognition, state comprehension, or action feedback.
4. **Platform truth**: Never invent APIs, dependencies, version availability, or framework constants; clearly distinguish stable vs. `@ExperimentalMaterial3ExpressiveApi` APIs.
5. **Complete behavior**: Design and build all applicable states (Loading, Empty, Error, Reconnecting, Disabled, Selected, Reduced Motion) and explicit recovery paths.
6. **Accessible by default**: Screen-reader semantics, WCAG 2.2 AA contrast, dynamic text scaling, 48 dp touch targets, keyboard/pointer navigation, reduced motion, localization, and RTL support.
7. **Preserve codebase boundaries**: Keep `./_refs/hermes-agent/` and `~/.gemini/config/skills/material-expressive-skill/` strictly read-only; isolate experimental M3E wrappers inside `core/designsystem`.
8. **Evidence over confidence**: Never claim a visual review, build, test, API check, or accessibility audit passed without recorded file/line or tool-output evidence.

### 1.2 The 5-Question Expressive Governing Test
Every Hero Moment or expressive choice must pass all five questions (remove it if any answer is weak):
1. What concrete user task or decision does this help?
2. What critical information or action becomes easier to recognize or act on?
3. Why is this treatment better than a calmer standard Material 3 component?
4. Does it preserve familiar semantics, accessibility, and brand identity?
5. Does the flow still work cleanly when animation, accent color, or visual emphasis is reduced?

### 1.3 Six Expressive Levers & Hero vs. Restraint Rules
- **Six Levers**: Size & component flexibility, Shape, Color, Typography, Containment, Motion.
- **Documentation cap**: Limit major expressive treatments to **1–2 intentional Hero Moments per core screen**, each documented with **Priority / Treatment / Reason / Fallback / Verification** (`templates/design-brief.md`).
- **Where expression helps**: Clear primary actions (e.g., morphing Send/Stop floating toolbar), high-stakes safety decisions (dangerous tool/command approval cards), significant status/progress transitions (reconnecting/streaming/loading morph), and primary top-level navigation.
- **Where restraint wins**: **Settings**, **logs/diagnostics**, **terminal stdout**, dense data tables, repetitive form rows, and secondary list metadata.

### 1.4 Explicitly Banned Anti-Patterns
- **Nested cards / cardifying every list row**: Prefer spacing, typography, dividers, and tonal surface contrast (`surfaceContainer*`) before adding bordered or elevated nested cards.
- **Oversizing every component**: Destroys hierarchy, scanning speed, and viewport density.
- **Random corner radii**: Breaks shape system coherence (`shapes` token vocabulary).
- **Accent color everywhere**: Destroys semantic signal for primary CTAs, warnings, and errors.
- **Motion on every element**: Creates noise, latency, and cognitive load.
- **Decorative gradients/blur or oversized display text for routine text**.
- **Copying showcase screenshots literally** instead of designing around the remote Hermes agent workflow.

---

## 2. Locked Toolchain & Compose 1.13 / Material 3 1.5.0 API Matrix

### 2.1 Project Toolchain Baseline (`AGENTS.md` + `references/api-version-matrix.md`)
All versions must be managed centrally in `gradle/libs.versions.toml`:

| Layer | Locked Version / Artifact | Notes |
|---|---|---|
| Gradle / AGP | Gradle `9.5.0+`, AGP `9.3.3` | Built-in Kotlin in AGP 9; do NOT apply legacy `org.jetbrains.kotlin.android` |
| JVM Runtime / Target | JDK `25` runtime → Java `21` bytecode | `JavaVersion.VERSION_21` + `JvmTarget.JVM_21`; do not force `jvmToolchain(21)` |
| Android SDK | `compileSdk = 37.1`, `targetSdk = 37`, `minSdk = 31` | Requires `platforms;android-37.1` installed locally |
| Kotlin | `2.5.0` (fallback `2.4.21` only if AGP/Compose sync requires) | Apply Compose & Serialization plugins only on `:app` |
| Compose BOM | `androidx.compose:compose-bom:2026.11.01` | Maps Compose `1.13.0`, Material 3 `1.5.0` |
| M3 Adaptive | `androidx.compose.material3.adaptive:adaptive-*:1.3.0` | Adaptive navigation suite, list-detail, supporting pane |
| Navigation | `androidx.navigation3:navigation3-*:1.2.2` + `lifecycle-viewmodel-navigation3` | `NavDisplay`, `NavEntry`, predictive back, `@Serializable NavKey` |
| Activity / Lifecycle | `activity-compose:1.13.0`, `lifecycle-*:2.11.1` | Edge-to-edge + ViewModel state preservation |
| Network / JSON / Async | `okhttp-bom:5.5.1` (`mockwebserver3` test), `kotlinx-serialization-json:1.13.0`, `kotlinx-coroutines-android:1.11.0` | No Retrofit, no Ktor |
| Storage & Security | `datastore-preferences:1.3.0`, `datastore-tink:1.3.0` | `AeadSerializer` + `DataStore.Builder` for encrypted node credentials |
| Dependency Injection | Manual `AppContainer` + `ViewModelProvider.Factory` | Zero KSP / Hilt annotation-processor friction |

*(Any minimal patch deviation forced by real Gradle sync issues must be recorded in this file.)*

### 2.2 Material 3 `1.5.0` & Compose `1.13.0` Stability Matrix (`references/api-version-matrix.md` + `AGENTS.md`)

| API / Component Family | Status in M3 `1.5.0` / Compose `1.13` | Usage Policy in `hermes-master` |
|---|---|---|
| `ShortNavigationBar`, `WideNavigationRail` | M3 `1.5.0` Adaptive Nav | Use for Compact bottom bar (`ShortNavigationBar`) and Medium/Expanded rail (`WideNavigationRail`) |
| `HorizontalFloatingToolbar`, `FloatingActionButtonMenu` | M3 `1.5.0` Expressive Containers | Use in Chat composer / contextual actions with clear single primary focus |
| `ToggleButton`, `ElevatedToggleButton`, `FilledTonalToggleButton`, `OutlinedToggleButton` | M3 `1.5.0` Stable | Use for stateful toggles (e.g., MCP filters, terminal quick modifiers, stream controls) |
| `ButtonGroup`, `SplitButton` | M3 `1.5.0` Stable | Use for segmented related actions and primary+secondary split actions |
| `FilterChip`, `ElevatedFilterChip`, `InputChip` (shape-morphing overloads) | M3 `1.5.0` Stable | Use for category filtering (Skills/Memory, Inbox filters, Slash scopes) |
| `SelectableDropdownMenuItem`, `CheckableDropdownMenuItem` | M3 `1.5.0` Stable | Use for model/profile/approval-mode pickers |
| `WavyLinearProgressIndicator`, `WavyCircularProgressIndicator` | M3 `1.5.0` Stable | Use sparingly for active streaming/reconnecting progress where determinate or active wait matters |
| `PolygonShape`, `MorphPolygonShape`, `FlexBox`, `Grid` | Compose `1.13` Foundation | Use for expressive geometric morphing & responsive grid/pill panels |
| `TextFieldState` / `rememberTextFieldState`, `SliderState`, `MaterialTheme.motionScheme` | Compose `1.13` / M3 `1.5.0` | Mandatory state-based input, slider, and official motion scheme APIs |
| `LoadingIndicator`, `ContainedLoadingIndicator`, `MaterialShapes` (+ conversion helpers), `AppBarWithSearch`, `Modifier.carouselParallaxScrollEffect`, static `BottomSheet` | **`@ExperimentalMaterial3ExpressiveApi`** | **Must be wrapped exclusively inside `core/designsystem`** with `@OptIn(ExperimentalMaterial3ExpressiveApi::class)` so `feature/*` consumes stable internal wrappers only |

### 2.3 Explicitly Banned APIs & Patterns
- Material 2 (`androidx.compose.material:*`)
- `ConstraintLayout` for Compose
- Legacy value-based `TextField(value, onValueChange)` (use `TextFieldState`)
- Legacy `LocalMotionScheme` (use `MaterialTheme.motionScheme`)
- Legacy Navigation 2 (`androidx.navigation:navigation-compose`)
- Deprecated `EncryptedSharedPreferences`
- Manual duplicated click sounds inside `Modifier.clickable` (Compose `1.13` triggers standard Android interaction sounds automatically)
- Pre-release `material3:1.6.0-alpha*` artifacts

---

## 3. Design Foundations & Motion Physics

Synthesized from `references/design-foundations.md`, `references/motion-and-feedback.md`, and `references/compose-recipes.md`:

### 3.1 Color & Tonal Surface Hierarchy
- Define complete **Light and Dark** `ColorScheme` definitions plus extended semantic tokens in `core/designsystem` (`success`, `warning`, `dangerApproval`, `thinkingAccent`, `toolCallContainer`, `codeSurface`, `reconnectingContainer`)—never treat raw seed colors directly as accessible UI colors.
- Support optional **Dynamic Color** on Android 12+ (`minSdk = 31`) with a brand-preserving curated fallback palette.
- Check **resolved foreground/background contrast pairings** across normal, selected, pressed, error, warning, success, disabled, focus, and inverse states.
- Never rely on color alone to convey connection status, approval risk, validation error, or selection; always pair with icons, shape/stroke changes, and semantic text labels.
- Prefer **surface tonal hierarchy** (`surface`, `surfaceContainerLowest` → `surfaceContainerHighest`), spacing, and typography before adding drop shadows or outlining every container.

### 3.2 Typography & Shape Vocabulary
- Semantic type scale (`display`, `headline`, `title`, `body`, `label`) + dedicated **monospace code/terminal family** + tabular numerals (`tnum`) for token counts, gateway RTT latency, and timestamps.
- Reserve Display/Headline styles for Hero Moments and empty/error headers; keep body text legible for long-form streaming Markdown.
- **Never shrink font sizes or place text in fixed-height containers** to fit a layout; allow containers to grow cleanly under system font scaling.
- Maintain a small, coherent corner-radius vocabulary mapped by component role (`ShapeTokens`), reserving `PolygonShape` / `MorphPolygonShape` / `MaterialShapes` for deliberate semantic emphasis (e.g., morphing Send/Stop state, active loading indicator, high-risk approval emblem). Verify clipping and ripple bounds on every shaped control.

### 3.3 Motion Physics & Feedback Hierarchy
- **7-Point Motion Spec**: Every non-trivial animation must define **Trigger, Meaning, Elements, Direction, Timing, Interruption** (always reversible/dismissible without blocking input), and **Fallback** (Reduced Motion).
- **Official Physics Only**: Consume `MaterialTheme.motionScheme` (spatial springs for layout/bounds/shape morphs; effects springs for color/alpha/selection) and official M3 component motion defaults. **Never copy arbitrary damping/stiffness constants from foreign frameworks.**
- **Feedback Hierarchy (least interruptive first)**:
  1. **Inline state**: Connection status pill, inline form validation, step progress inside tool cards.
  2. **Component state**: Pressed, toggled, selected, expanded/collapsed, wavy progress.
  3. **Transient message**: `SnackbarHost` for brief recoverable confirmations (never for persistent instructions or critical errors).
  4. **Modal interruption**: Strictly reserved for high-stakes actions—dangerous command/network/sandbox approvals, destructive deletes, or auth expiration (`4401`). Never show modal dialogs for routine success.
- **Reduced Motion Fallback**: Respect OS reduced-motion/animator scale + an in-app accessibility toggle. Replace spatial movement, parallax, and pulsing indicators with crisp crossfades or immediate state transitions. Status and meaning must never depend on motion.

---

## 4. Complete Interaction States Contract

Every feature screen and interactive control must implement all applicable states (synthesized from `references/components-and-patterns.md` & `AGENTS.md`):
1. **Loading**: Determinate progress when measurable, wavy/morphing indeterminate indicator during unknown gateway waits, and stable layout placeholders when geometry is known—keeping navigation and context visible with cancel/retry support.
2. **Empty**: Task-focused onboarding/explanation + single clear primary action (e.g., connect node, start new chat, enter Demo Mock mode).
3. **No-results**: Distinct from initial Empty state when search/filter yields zero matches (e.g., Skills/Slash/MCP search), offering a one-tap filter reset.
4. **Error**: Inline validation preserves user edits; global/network failures explain the failure surface (HTTP vs. Auth vs. WS) and offer explicit **Retry** / **Diagnose** recovery.
5. **Success**: Clear visual/semantic confirmation without blocking workflow.
6. **Interactive States**: Enabled, Disabled, Hovered, Focused (visible focus ring), Pressed, Selected/Unselected, Expanded/Collapsed.
7. **Reconnecting / Offline**: Non-blocking inline/banner reconnection status showing backoff/replay progress and preserving composer input draft.
8. **Access & Safety**: Read-only state (e.g., live running Inbox cron session before completion), Destructive confirmation, Dangerous Approval two-step/deliberate confirmation.
9. **Reduced Motion**: Verified static/crossfade equivalence.

---

## 5. Adaptive Layouts, Accessibility & Internationalization Gates

### 5.1 Adaptive Breakpoints (`references/adaptive-layouts.md`)
Measure actual window bounds (`WindowSizeClass` / M3 Adaptive `1.3.0`), never device-model sniffing:
- **Compact (`< 600 dp`)**: Single-pane flow + `ShortNavigationBar` + modal drawer/sheet for session list; clear back navigation via Navigation 3 predictive back.
- **Medium (`600 dp .. < 840 dp`)**: `WideNavigationRail` + adaptive `ListDetailPaneScaffold` / `SupportingPaneScaffold` where context fits cleanly.
- **Expanded (`840 dp .. < 1200 dp`) / Large (`1200 .. < 1600 dp`) / Extra-Large (`>= 1600 dp`)**: `WideNavigationRail` + persistent Desktop-parity multi-pane workbench with readable `maxWidth` constraints on prose columns.
- **8-Scenario Matrix**: Verify Compact portrait, Medium tablet/unfolded inner screen, Expanded tablet/desktop window, split-screen resize, fold/unfold posture changes, landscape, large OS font scale, and hardware keyboard/pointer navigation—preserving active selection, scroll offset, focus, and unsent composer text across all transitions.
- **Edge-to-Edge**: Call `enableEdgeToEdge()`, handle `WindowInsets.safeDrawing` and `WindowInsets.ime` properly in Chat and Terminal.

### 5.2 Accessibility & i18n (`references/accessibility-and-internationalization.md`)
- **Touch targets**: Minimum **48 dp × 48 dp** on all Android interactive controls (larger/well-spaced for frequent chat actions and dangerous approval Deny/Approve buttons).
- **Contrast**: WCAG 2.2 AA (`>= 4.5:1` normal text; `>= 3.0:1` large text, icons, boundaries, and focus outlines) verified after runtime theme/dynamic color resolution.
- **TalkBack & Keyboard**: Explicit `contentDescription` on every icon button; semantic state descriptions (`selected`, `expanded`, live connection/streaming announcements without spamming per-token updates); logical keyboard `Tab`/arrow focus order with zero focus traps.
- **i18n, CJK & RTL**: Externalize all UI strings to `strings.xml` (default + Chinese/English support cleanly via resource formatting); avoid hardcoded string concatenation assuming word order; use `Arrangement`/`Alignment`/`padding(start, end)` strictly instead of left/right; mirror directional icons only (never code/terminal glyphs or brand marks); protect mixed BiDi URLs/IDs/code blocks.

---

## 6. Automated Audit & Scoring Contract

### 6.1 Project Static Analysis (`scripts/analyze_project.py`)
Run in `.` targeting `./app` so `./_refs/hermes-agent/` is excluded from the 6,000-file limit:
```bash
python ~/.gemini/config/skills/material-expressive-skill/scripts/analyze_project.py ./app --format text
```
Supplement by directly inspecting root `gradle/libs.versions.toml` and root `build.gradle.kts`.

### 6.2 Design Evidence Scoring (`scripts/score_design.py`)
Final milestone generates `./docs/design-review-evidence.json` conforming strictly to `templates/design-review-evidence.json` and runs:
```bash
python ~/.gemini/config/skills/material-expressive-skill/scripts/score_design.py ./docs/design-review-evidence.json
```
Exact required categories (`checks` keys must match verbatim; `evidence` must be non-empty; status in `pass | partial | fail | na`):

| Category ID | Weight | Verification Scope |
|---|---|---|
| `material_foundations` | `20` | Color roles, Dynamic Color fallback, Typography, Shape tokens, Tonal surfaces |
| `visual_hierarchy` | `15` | Task-first scan order, primary/secondary emphasis, low card-nesting noise |
| `expressive_intent` | `15` | 1–2 justified Hero Moments per core screen, restrained Settings/Logs/Terminal, physics motion |
| `interaction_states` | `10` | Loading, Empty, No-results, Error, Success, Disabled, Pressed, Selected, Reconnecting, Reduced Motion |
| `adaptive_layout` | `10` | Compact/Medium/Expanded layouts, `ShortNavigationBar`/`WideNavigationRail`, fold/IME/insets preservation |
| `accessibility_localization` | `10` | 48dp targets, WCAG AA contrast, TalkBack semantics, font scaling, i18n/RTL |
| `platform_correctness` | `10` | Compose 1.13 / M3 1.5.0 / Navigation 3 `1.2.2` APIs, `@OptIn` isolation in `core/designsystem`, zero banned APIs |
| `verification` | `10` | Clean builds (`assembleDebug`, `testDebugUnitTest`, `lintDebug`, `assembleRelease`), visual/runtime audit honesty |

- **Scoring math**: `pass = 1.0 × weight`, `partial = 0.5 × weight`, `fail = 0.0 × weight`, `na = excluded from denominator`.
- **Thresholds**: `90.0–100.0` = Strong evidence of release readiness; `75.0–89.9` = Good foundation; `< 75.0` = Significant issues remain. A confirmed accessibility or task blocker prevents release regardless of score.
- **Honesty Policy**: If real device/emulator screenshots were not captured during verification, visual runtime checks MUST be recorded as `partial` or `na` with concrete explanation rather than `pass`.
