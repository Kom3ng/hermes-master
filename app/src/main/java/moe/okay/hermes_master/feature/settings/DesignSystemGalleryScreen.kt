package moe.okay.hermes_master.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.components.HermesApprovalDecision
import moe.okay.hermes_master.core.designsystem.components.HermesComposerFloatingToolbar
import moe.okay.hermes_master.core.designsystem.components.HermesConnectionStatus
import moe.okay.hermes_master.core.designsystem.components.HermesDangerApprovalCard
import moe.okay.hermes_master.core.designsystem.components.HermesEmptyStateView
import moe.okay.hermes_master.core.designsystem.components.HermesErrorRecoveryView
import moe.okay.hermes_master.core.designsystem.components.HermesExpressiveShape
import moe.okay.hermes_master.core.designsystem.components.HermesLoadingMorph
import moe.okay.hermes_master.core.designsystem.components.HermesMorphSendStopButton
import moe.okay.hermes_master.core.designsystem.components.HermesReconnectingBanner
import moe.okay.hermes_master.core.designsystem.components.HermesStatusBadge
import moe.okay.hermes_master.core.designsystem.components.HermesWavyProgress
import moe.okay.hermes_master.core.designsystem.components.toComposeShape
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme
import moe.okay.hermes_master.core.designsystem.theme.HermesThemeMode

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DesignSystemGalleryScreen(
    themeMode: HermesThemeMode,
    onThemeModeChange: (HermesThemeMode) -> Unit,
    dynamicColor: Boolean,
    onDynamicColorChange: (Boolean) -> Unit,
    reducedMotion: Boolean,
    onReducedMotionChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onNavigateBack: (() -> Unit)? = null,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val composerState = rememberTextFieldState()
    val sliderState = remember { SliderState(value = 0.64f) }
    var isStreaming by rememberSaveable { mutableStateOf(false) }

    val feedbackTemplate = stringResource(R.string.feedback_action_triggered)
    val showFeedback: (String) -> Unit = { label ->
        scope.launch {
            snackbarHostState.showSnackbar(String.format(feedbackTemplate, label))
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (onNavigateBack != null) {
                        IconButton(onClick = onNavigateBack) {
                            Icon(
                                imageVector = HermesIcons.ArrowBack,
                                contentDescription = stringResource(R.string.nav_back),
                            )
                        }
                    }
                },
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.gallery_title),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.gallery_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                item("theme_controls") {
                    GallerySection(title = stringResource(R.string.gallery_section_theme)) {
                        HermesStatusBadge(
                            status = HermesConnectionStatus.Mock,
                            detailText = "9119",
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ToggleButton(
                                checked = themeMode == HermesThemeMode.System,
                                onCheckedChange = { if (it) onThemeModeChange(HermesThemeMode.System) },
                            ) {
                                Text(stringResource(R.string.theme_mode_system))
                            }
                            ToggleButton(
                                checked = themeMode == HermesThemeMode.Light,
                                onCheckedChange = { if (it) onThemeModeChange(HermesThemeMode.Light) },
                            ) {
                                Text(stringResource(R.string.theme_mode_light))
                            }
                            ToggleButton(
                                checked = themeMode == HermesThemeMode.Dark,
                                onCheckedChange = { if (it) onThemeModeChange(HermesThemeMode.Dark) },
                            ) {
                                Text(stringResource(R.string.theme_mode_dark))
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.theme_dynamic_color),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = dynamicColor,
                                onCheckedChange = onDynamicColorChange,
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.theme_reduced_motion),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    text = stringResource(R.string.theme_reduced_motion_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = reducedMotion,
                                onCheckedChange = onReducedMotionChange,
                            )
                        }
                    }
                }

                item("colors") {
                    val extended = HermesTheme.extendedColors
                    GallerySection(title = stringResource(R.string.gallery_section_colors)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ColorSwatchChip(
                                label = stringResource(R.string.color_role_primary),
                                container = MaterialTheme.colorScheme.primaryContainer,
                                content = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            ColorSwatchChip(
                                label = stringResource(R.string.color_role_thinking),
                                container = extended.thinkingContainer,
                                content = extended.onThinkingContainer,
                            )
                            ColorSwatchChip(
                                label = stringResource(R.string.color_role_success),
                                container = extended.successContainer,
                                content = extended.onSuccessContainer,
                            )
                            ColorSwatchChip(
                                label = stringResource(R.string.color_role_warning),
                                container = extended.warningContainer,
                                content = extended.onWarningContainer,
                            )
                            ColorSwatchChip(
                                label = stringResource(R.string.color_role_danger),
                                container = extended.dangerApprovalContainer,
                                content = extended.onDangerApprovalContainer,
                            )
                            ColorSwatchChip(
                                label = stringResource(R.string.color_role_code),
                                container = extended.codeSurface,
                                content = extended.onCodeSurface,
                            )
                        }
                    }
                }

                item("typography") {
                    val extended = HermesTheme.extendedColors
                    GallerySection(title = stringResource(R.string.gallery_section_typography)) {
                        Text(
                            text = stringResource(R.string.typography_hero_sample),
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Text(
                            text = stringResource(R.string.typography_body_sample),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
                            color = extended.codeSurface,
                            contentColor = extended.onCodeSurface,
                            border = BorderStroke(1.dp, extended.codeBorder),
                        ) {
                            Text(
                                text = stringResource(R.string.typography_code_sample),
                                style = HermesTheme.codeTypography.codeBlock,
                                modifier = Modifier
                                    .padding(12.dp)
                                    .horizontalScroll(rememberScrollState()),
                            )
                        }
                        Text(
                            text = stringResource(R.string.typography_telemetry_sample),
                            style = HermesTheme.codeTypography.telemetry,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = stringResource(R.string.settings_code_font_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                item("shapes_morph") {
                    GallerySection(title = stringResource(R.string.gallery_section_shapes)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            HermesExpressiveShape.entries.forEach { shapeToken ->
                                Surface(
                                    shape = shapeToken.toComposeShape(),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = shapeToken.name.take(2),
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            HermesMorphSendStopButton(
                                isStreaming = isStreaming,
                                enabled = true,
                                onSend = { isStreaming = true },
                                onStop = { isStreaming = false },
                            )
                            Text(
                                text = stringResource(
                                    if (isStreaming) {
                                        R.string.shape_toggle_streaming
                                    } else {
                                        R.string.shape_toggle_idle
                                    },
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }

                item("indicators") {
                    val percent = (sliderState.value * 100f).roundToInt()
                    GallerySection(title = stringResource(R.string.gallery_section_indicators)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            HermesLoadingMorph(
                                contentDescription = stringResource(R.string.loading_morph_a11y),
                                contained = false,
                            )
                            HermesLoadingMorph(
                                contentDescription = stringResource(R.string.loading_morph_a11y),
                                contained = true,
                            )
                            HermesWavyProgress(
                                progress = { sliderState.value },
                                linear = false,
                                modifier = Modifier.size(44.dp),
                            )
                        }

                        HermesWavyProgress(linear = true)

                        Text(
                            text = stringResource(R.string.progress_determinate_label, percent),
                            style = HermesTheme.codeTypography.telemetry,
                        )
                        HermesWavyProgress(
                            progress = { sliderState.value },
                            linear = true,
                        )
                        Slider(
                            state = sliderState,
                            onValueChange = { sliderState.value = it },
                        )
                    }
                }

                item("status_badges") {
                    GallerySection(title = stringResource(R.string.gallery_section_status)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HermesStatusBadge(HermesConnectionStatus.Connected, detailText = "18 ms")
                            HermesStatusBadge(HermesConnectionStatus.Connecting)
                            HermesStatusBadge(HermesConnectionStatus.Reconnecting, detailText = "#2")
                            HermesStatusBadge(HermesConnectionStatus.Offline)
                            HermesStatusBadge(HermesConnectionStatus.AuthError, detailText = "4401")
                            HermesStatusBadge(HermesConnectionStatus.Mock)
                        }

                        val retryNowLabel = stringResource(R.string.reconnect_retry_now)
                        HermesReconnectingBanner(
                            attempt = 2,
                            retryInSeconds = 4,
                            onRetryNow = { showFeedback(retryNowLabel) },
                        )
                    }
                }

                item("floating_toolbar") {
                    val slashLabel = stringResource(R.string.action_slash_commands)
                    val attachLabel = stringResource(R.string.action_attach)
                    val inspectLabel = stringResource(R.string.action_voice_or_mic)
                    GallerySection(title = stringResource(R.string.gallery_section_toolbar)) {
                        OutlinedTextField(
                            state = composerState,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.composer_label)) },
                            placeholder = { Text(stringResource(R.string.composer_placeholder)) },
                        )

                        HermesComposerFloatingToolbar(
                            expanded = true,
                            leadingContent = {
                                IconButton(onClick = { showFeedback(slashLabel) }) {
                                    Icon(
                                        imageVector = HermesIcons.SlashCommand,
                                        contentDescription = slashLabel,
                                    )
                                }
                                IconButton(onClick = { showFeedback(attachLabel) }) {
                                    Icon(
                                        imageVector = HermesIcons.Attach,
                                        contentDescription = attachLabel,
                                    )
                                }
                            },
                            trailingContent = {
                                HermesMorphSendStopButton(
                                    isStreaming = isStreaming,
                                    enabled = composerState.text.isNotEmpty() || !isStreaming,
                                    onSend = { isStreaming = true },
                                    onStop = { isStreaming = false },
                                )
                            },
                        ) {
                            IconButton(onClick = { showFeedback(inspectLabel) }) {
                                Icon(
                                    imageVector = HermesIcons.Inspect,
                                    contentDescription = inspectLabel,
                                )
                            }
                        }
                    }
                }

                item("danger_approval") {
                    val denyLabel = stringResource(R.string.approval_deny)
                    val onceLabel = stringResource(R.string.approval_once)
                    val sessionLabel = stringResource(R.string.approval_session)
                    val alwaysLabel = stringResource(R.string.approval_always)
                    GallerySection(title = stringResource(R.string.gallery_section_approval)) {
                        HermesDangerApprovalCard(
                            riskBadge = stringResource(R.string.approval_risk_badge),
                            title = stringResource(R.string.approval_title),
                            rationale = stringResource(R.string.approval_rationale),
                            commandPreview = "systemctl restart hermes-gateway.service --force && rm -rf /tmp/hermes-cache/*",
                            onDecision = { decision ->
                                val label = when (decision) {
                                    HermesApprovalDecision.Deny -> denyLabel
                                    HermesApprovalDecision.Once -> onceLabel
                                    HermesApprovalDecision.Session -> sessionLabel
                                    HermesApprovalDecision.Always -> alwaysLabel
                                }
                                showFeedback(label)
                            },
                        )
                    }
                }

                item("empty_and_error") {
                    val connectLabel = stringResource(R.string.empty_primary_action)
                    val mockLabel = stringResource(R.string.empty_secondary_action)
                    val retryLabel = stringResource(R.string.error_retry_action)
                    val diagnoseLabel = stringResource(R.string.error_diagnose_action)
                    GallerySection(title = stringResource(R.string.gallery_section_states)) {
                        HermesEmptyStateView(
                            title = stringResource(R.string.empty_default_title),
                            body = stringResource(R.string.empty_default_body),
                            primaryActionLabel = connectLabel,
                            onPrimaryAction = { showFeedback(connectLabel) },
                            secondaryActionLabel = mockLabel,
                            onSecondaryAction = { showFeedback(mockLabel) },
                        )

                        HermesErrorRecoveryView(
                            surfaceBadge = stringResource(R.string.error_default_surface),
                            title = stringResource(R.string.error_default_title),
                            body = stringResource(R.string.error_default_body),
                            retryLabel = retryLabel,
                            onRetry = { showFeedback(retryLabel) },
                            diagnoseLabel = diagnoseLabel,
                            onDiagnose = { showFeedback(diagnoseLabel) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GallerySection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun ColorSwatchChip(
    label: String,
    container: Color,
    content: Color,
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = container,
        contentColor = content,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}
