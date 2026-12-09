package com.bgd.linkcam.feature.camera

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.bgd.linkcam.core.model.CameraStreamConfig
import com.bgd.linkcam.core.model.VideoFpsPreset
import com.bgd.linkcam.core.model.VideoResolutionPreset
import com.bgd.linkcam.core.ui.theme.LocalAppSpacing

/**
 * 摄像端参数设置底部抽屉（Material 3 标准表单 + Chip 选择器）
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CameraSettingsSheet(
    config: CameraStreamConfig,
    onDismiss: () -> Unit,
    onSaveNetworkSettings: (deviceName: String, portText: String) -> Unit,
    onSelectResolution: (VideoResolutionPreset) -> Unit,
    onSelectFps: (VideoFpsPreset) -> Unit,
    onOpenBatteryOptimizationSettings: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var deviceNameInput by rememberSaveable(config.deviceName) { mutableStateOf(config.deviceName) }
    var portInput by rememberSaveable(config.signalingPort) { mutableStateOf(config.signalingPort.toString()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.lg)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Text(
                text = stringResource(R.string.camera_settings_title),
                style = MaterialTheme.typography.titleLarge,
            )

            // 1. 设备名与监听端口
            OutlinedTextField(
                value = deviceNameInput,
                onValueChange = { deviceNameInput = it },
                label = { Text(stringResource(R.string.camera_settings_device_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = portInput,
                onValueChange = { input -> portInput = input.filter { it.isDigit() }.take(5) },
                label = { Text(stringResource(R.string.camera_settings_port)) },
                supportingText = { Text(stringResource(R.string.camera_settings_port_hint)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            FilledTonalButton(
                onClick = { onSaveNetworkSettings(deviceNameInput, portInput) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.camera_settings_save_network))
            }

            HorizontalDivider()

            // 2. 分辨率选择
            Text(
                text = stringResource(R.string.camera_settings_resolution),
                style = MaterialTheme.typography.titleSmall,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                VideoResolutionPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = config.resolution == preset,
                        onClick = { onSelectResolution(preset) },
                        label = { Text(preset.label) },
                    )
                }
            }

            // 3. 目标帧率选择
            Text(
                text = stringResource(R.string.camera_settings_fps),
                style = MaterialTheme.typography.titleSmall,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                VideoFpsPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = config.fps == preset,
                        onClick = { onSelectFps(preset) },
                        label = {
                            Text(stringResource(R.string.camera_settings_fps_value_format, preset.fps))
                        },
                    )
                }
            }

            HorizontalDivider()

            // 4. 息屏/后台电池优化白名单引导
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(spacing.md),
                    horizontalArrangement = Arrangement.spacedBy(spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        Text(
                            text = stringResource(R.string.camera_settings_battery_title),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = stringResource(R.string.camera_settings_battery_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = onOpenBatteryOptimizationSettings) {
                        Text(stringResource(R.string.camera_settings_battery_button))
                    }
                }
            }

            Spacer(modifier = Modifier.height(spacing.lg))
        }
    }
}
