# Hermes Android (`hermes-master`) Project Rules

## 1. Project Identity & Directory Boundaries
- **Project naming**: The canonical project/repository name is `hermes-master` (`rootProject.name = "hermes-master"` in `settings.gradle.kts`). External prompts or docs may refer to it as `hermes-android`; treat those references as this `hermes-master` project.
- **Android package / `namespace` / `applicationId`**: `moe.okay.hermes_master` (hyphens `-` are illegal in Android `applicationId`, AGP `namespace`, and Kotlin package identifiers; keep `hermes-master` for repo/Gradle project name and `moe.okay.hermes_master` for code/package identity).
- **Writable project root**: `.` (the current directory IS the Android Gradle root containing `app/`, `gradle/`, `docs/`, `build.gradle.kts`, `settings.gradle.kts`, etc.).
- **Read-only reference directories** (do not modify, format, include in Gradle source sets, or treat their internal `AGENTS.md` as rules for this repo):
  - `~/.gemini/config/skills/material-expressive-skill/` (global Material 3 Expressive design skill & audit scripts)
  - `./_refs/hermes-agent/` (already cloned Hermes official repo; source of truth for `tui_gateway/ws.py`, `tui_gateway/server.py`, `apps/shared/`, `apps/desktop/`)
- Ensure `.gitignore` keeps `_refs/`, `local.properties`, `*.jks`, `*.keystore`, Gradle build outputs (`.gradle/`, `build/`, `app/build/`), and `.agents/skills/` (if ever present) ignored.
- **Git workflow**: Maintain work on `main` with clean, atomic Conventional Commits per milestone/task (`docs(...)`, `chore(...)`, `feat(...)`, `fix(...)`); never commit `_refs/`, `local.properties`, keystores, or build outputs; verify `git status` is clean before milestone sign-off.

## 2. Locked Latest Stable Toolchain & Dependencies (Dec 2026)
Verify Gradle sync passes with these latest stable baselines (do not downgrade to legacy stacks unless a real Gradle incompatibility forces a minimal patch adjustment, and document any change in `./docs/M3E_RULES_SUMMARY.md`). Manage all plugin and library versions centrally in `gradle/libs.versions.toml` (no scattered hardcoded versions in `build.gradle.kts`):
- **AGP**: `9.3.3` with **Gradle** `9.5.0+` (uses AGP 9 Built-in Kotlin; do not apply legacy `org.jetbrains.kotlin.android` on `:app`, only apply Compose & Serialization plugins).
- **JVM Runtime & Bytecode Target**: Run Gradle/AGP on the installed **JDK 25**, and target **Java 21** bytecode for Android compilation (`compileOptions` `sourceCompatibility = JavaVersion.VERSION_21`, `targetCompatibility = JavaVersion.VERSION_21`, and `kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_21) } }`). Do not force `jvmToolchain(21)` unless JDK 21 is explicitly installed, so Gradle builds cleanly on JDK 25 without requiring a separate toolchain download.
- **SDK**: `compileSdk` = `37.1` (`compileSdk { version = release(37) { minorApiLevel = 1 } }`), `targetSdk = 37`, `minSdk = 31`. Configure SDK location via gitignored `local.properties` (e.g. `sdk.dir=/home/ast/Android/Sdk`) and ensure `platforms;android-37.1` is installed before sync/build.
- **Kotlin**: `2.5.0` (if Compose/AGP sync reports incompatibility, fall back to `2.4.21`).
- **Compose BOM**: `androidx.compose:compose-bom:2026.11.01` (Compose `1.13.0`, Material 3 `1.5.0`).
- **Material 3 Adaptive**: `androidx.compose.material3.adaptive:adaptive-*:1.3.0`.
- **Navigation**: **Navigation 3** `androidx.navigation3:navigation3-*:1.2.2` (`NavDisplay`, `NavEntry`, predictive back) paired with `androidx.lifecycle:lifecycle-viewmodel-navigation3` for `NavEntry`-scoped ViewModels and `@Serializable` `NavKey` routes. Do not use legacy Navigation 2.
- **Activity / Lifecycle**: `activity-compose:1.13.0`, `lifecycle-*:2.11.1`.
- **Networking & Serialization**: `com.squareup.okhttp3:okhttp-bom:5.5.1` (`okhttp`, `logging-interceptor`; `mockwebserver3` under `testImplementation`) + `kotlinx-serialization-json:1.13.0` + `kotlinx-coroutines-android:1.11.0` (`kotlinx-coroutines-test` and Compose Testing v2 / JUnit under test configurations). No Retrofit/Ktor.
- **Storage & Security**: `androidx.datastore:datastore-preferences:1.3.0` (non-sensitive UI preferences) + `androidx.datastore:datastore-tink:1.3.0` (`AeadSerializer` + `DataStore.Builder` with application-scoped `CoroutineContext` for tokens/credentials). Do not use deprecated `EncryptedSharedPreferences`.
- **DI**: Manual `AppContainer` + `ViewModelProvider.Factory` (avoid KSP/Hilt annotation-processor friction).
- **Project Layout**: Single Gradle module `:app` under `moe.okay.hermes_master` with clean package boundaries (`core/designsystem`, `core/network`, `core/storage`, `core/model`, `data/hermes`, `feature/chat`, `feature/inbox`, `feature/skills`, `feature/mcp`, `feature/terminal`, `feature/settings`).

## 3. Compose 1.13, Material 3 1.5.0 & Android Runtime Rules
- Avoid Material 2, `ConstraintLayout for Compose`, and deprecated value-based `TextField` (use `TextFieldState` / `rememberTextFieldState`).
- Use `SliderState` for `Slider`/`RangeSlider` and `MaterialTheme.motionScheme` instead of deprecated `LocalMotionScheme`.
- Leverage Compose 1.13 + M3 1.5.0 native capabilities where appropriate: `PolygonShape` / `MorphPolygonShape` from `compose-foundation`, `ShortNavigationBar`, `WideNavigationRail`, `HorizontalFloatingToolbar`, `ButtonGroup`, `SplitButton`, `ToggleButton`, `FloatingActionButtonMenu`, wavy progress indicators, and `FlexBox`/`Grid` for responsive panels.
- **Experimental M3E API Policy**: Prefer stable APIs. Where required M3 Expressive APIs carry `@ExperimentalMaterial3ExpressiveApi` (e.g., `MaterialShapes`, `LoadingIndicator`), isolate `@OptIn(ExperimentalMaterial3ExpressiveApi::class)` wrappers inside `core/designsystem` so `feature/*` packages consume clean internal abstractions.
- Note: Compose 1.13 `Modifier.clickable` plays standard Android interaction sounds automatically—do not manually duplicate click sounds.
- **Edge-to-Edge & Adaptive Windowing**: Call `enableEdgeToEdge()`, handle `WindowInsets` (`safeDrawing` and `ime`, especially in `feature/chat` and `feature/terminal`), and adapt navigation by window size class (Compact: `ShortNavigationBar`; Medium/Expanded: `WideNavigationRail` + Adaptive panes).
- **Network & Secrets Hygiene**: Configure `network_security_config.xml` explicitly for local/LAN `ws://`/`http://` development without weakening release TLS globally. Never log Bearer tokens, API keys, or decrypted credentials in `logging-interceptor` or Logcat.
- Use Compose Testing v2 (`StandardTestDispatcher`) for UI tests.

## 4. Material 3 Expressive Skill Enforcement
- Apply `material-expressive-skill` from `~/.gemini/config/skills/material-expressive-skill/`.
- Remember Antigravity's per-read file limit (~800 lines / 45 KiB): if any skill reference file exceeds that limit, read it in chunks rather than truncating.
- Task before treatment; 1–2 intentional Hero Moments per core screen; restrained density on settings/logs.
- Implement full interaction states: Loading, Empty, Error, Success, Disabled, Pressed, Selected, Reconnecting, and Reduced Motion fallback.

## 5. Verification Loop (Mandatory Before Declaring Any Milestone Done)
1. No `TODO`, placeholder stubs, or omitted code in production paths (only `MockHermesClient` simulates backend responses).
2. Run `./gradlew :app:assembleDebug` and `./gradlew :app:testDebugUnitTest` directly in `.` and confirm exit code 0. Run `./gradlew :app:lintDebug` on milestones, and run `./gradlew :app:assembleRelease` before final sign-off to verify R8/ProGuard keep rules preserve `@Serializable` models and Navigation 3 `NavKey`s.
3. Run `python ~/.gemini/config/skills/material-expressive-skill/scripts/analyze_project.py ./app --format text` after scaffolding and before final audit (targeting `./app` so `./_refs/hermes-agent/` is excluded), and inspect root `gradle/libs.versions.toml` and `build.gradle.kts` directly.
4. Before final sign-off, generate real evidence (with actual file paths and line numbers) in `./docs/design-review-evidence.json` and run `python ~/.gemini/config/skills/material-expressive-skill/scripts/score_design.py ./docs/design-review-evidence.json`. Report runtime evidence honestly: if no device/emulator screenshots were captured, mark screenshot/runtime visual checks `partial` or `na` with concrete explanation rather than `pass`.
