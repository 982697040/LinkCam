package com.bgd.linkcam.feature.camera

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Devices
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bgd.linkcam.core.model.CameraStreamConfig
import com.bgd.linkcam.core.model.DarkThemeConfig
import com.bgd.linkcam.core.model.MonitorServicePhase
import com.bgd.linkcam.core.model.MonitorSessionState
import com.bgd.linkcam.core.ui.i18n.asString
import com.bgd.linkcam.core.ui.theme.CameraHudColors
import com.bgd.linkcam.core.ui.theme.LinkCamTheme
import com.bgd.linkcam.core.ui.theme.LocalAppSpacing
import java.util.Locale

/**
 * 摄像端主控台有状态路由入口
 *
 * 职责：
 * 1. 收集 [CameraViewModel] 状态流与一次性 Snackbar 副作用。
 * 2. 管理相机与麦克风运行时权限申请、系统电量广播订阅、窗口常亮与伪黑屏沉浸降亮控制。
 * 3. 在可见且非伪黑屏时挂载 WebRTC 本地预览视图；进入伪黑屏时自动解绑屏幕渲染以降低功耗。
 */
@Composable
internal fun CameraRoute(
    viewModel: CameraViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    val requestPermissions = remember {
        buildList {
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        viewModel.onIntent(CameraUiIntent.OnPermissionsUpdated(context.hasCameraAndAudioPermissions()))
    }

    // 首次进入及从系统设置页返回时刷新权限与预览生命周期
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onIntent(CameraUiIntent.OnPermissionsUpdated(context.hasCameraAndAudioPermissions()))
        viewModel.onIntent(CameraUiIntent.OnScreenResumed)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.onIntent(CameraUiIntent.OnScreenStopped)
    }

    // 监听一次性副作用提示
    LaunchedEffect(viewModel) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                is CameraUiEffect.ShowMessage -> {
                    snackbarHostState.showSnackbar(message = effect.message.asString(context))
                }
            }
        }
    }

    // 监听系统电池电量与充电状态，供伪黑屏状态栏展示
    DisposableEffect(context) {
        val batteryReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null) return
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                val percent = if (level >= 0 && scale > 0) (level * 100 / scale) else 100
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
                viewModel.onIntent(
                    CameraUiIntent.UpdateBatteryStatus(
                        percent = percent.coerceIn(0, 100),
                        isCharging = charging,
                    ),
                )
            }
        }
        val sticky = context.registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        batteryReceiver.onReceive(context, sticky)
        onDispose {
            runCatching { context.unregisterReceiver(batteryReceiver) }
        }
    }

    // 保持屏幕常亮 + 伪黑屏时自动调至最低亮度并隐藏系统状态栏/导航栏
    CameraWindowController(
        keepScreenOn = uiState.hasRequiredPermissions,
        isPowerSaveBlackScreen = uiState.isPowerSaveBlackScreen,
    )

    CameraScreen(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onIntent = viewModel::onIntent,
        onRequestPermissions = { permissionLauncher.launch(requestPermissions) },
        onOpenAppSettings = { context.openAppDetailsSettings() },
        onOpenBatteryOptimizationSettings = { context.openBatteryOptimizationSettings() },
        previewContent = {
            if (uiState.hasRequiredPermissions && !uiState.isPowerSaveBlackScreen) {
                LiveCameraPreviewHost(
                    createPreviewView = viewModel::createPreviewView,
                    attachPreviewView = viewModel::attachPreviewView,
                    detachPreviewView = viewModel::detachPreviewView,
                )
            } else {
                CameraPreviewBackdropPlaceholder(config = uiState.config)
            }
        },
    )
}

/**
 * 摄像端主控台无状态渲染组件（支持离线 Compose Preview 与纯 UI 测试）
 */
@Composable
internal fun CameraScreen(
    uiState: CameraUiState,
    snackbarHostState: SnackbarHostState,
    onIntent: (CameraUiIntent) -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenBatteryOptimizationSettings: () -> Unit,
    previewContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 摄像端监控界面统一使用深色视觉体系，确保取景器与半透明 HUD 具备一致的高对比度
    LinkCamTheme(darkThemeConfig = DarkThemeConfig.DARK) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = CameraHudColors.PowerSavePureBlack,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        ) { _ ->
            Box(modifier = Modifier.fillMaxSize()) {
                if (!uiState.hasRequiredPermissions) {
                    CameraPermissionGate(
                        onRequestPermissions = onRequestPermissions,
                        onOpenAppSettings = onOpenAppSettings,
                    )
                } else {
                    // 1. 底层全屏实时相机画面
                    Box(modifier = Modifier.fillMaxSize()) {
                        previewContent()
                    }

                    // 2. 顶部悬浮状态栏与局域网连接信息卡片
                    CameraTopHud(
                        uiState = uiState,
                        onOpenSettings = { onIntent(CameraUiIntent.OpenSettings) },
                        onRefreshIp = { onIntent(CameraUiIntent.RefreshNetworkAddress) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter),
                    )

                    // 3. 底部语音对讲状态胶囊与主控操作底座
                    CameraBottomControlHud(
                        uiState = uiState,
                        onIntent = onIntent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter),
                    )

                    // 4. 伪黑屏防烧屏省电覆盖层（全屏遮盖 HUD 与预览）
                    if (uiState.isPowerSaveBlackScreen) {
                        PowerSaveBlackScreenOverlay(
                            isServiceActive = uiState.session.isServiceActive,
                            connectedViewers = uiState.session.connectedViewers,
                            batteryPercent = uiState.batteryPercent,
                            isCharging = uiState.isCharging,
                            signalingUrl = uiState.session.signalingUrl,
                            onExit = { onIntent(CameraUiIntent.ExitPowerSaveBlackScreen) },
                        )
                    }
                }
            }

            // 5. 参数设置底部抽屉
            if (uiState.isSettingsSheetVisible) {
                CameraSettingsSheet(
                    config = uiState.config,
                    onDismiss = { onIntent(CameraUiIntent.DismissSettings) },
                    onSaveNetworkSettings = { name, port ->
                        onIntent(CameraUiIntent.UpdateNetworkSettings(name, port))
                    },
                    onSelectResolution = { onIntent(CameraUiIntent.SelectResolution(it)) },
                    onSelectFps = { onIntent(CameraUiIntent.SelectFps(it)) },
                    onOpenBatteryOptimizationSettings = onOpenBatteryOptimizationSettings,
                )
            }
        }
    }
}

@Composable
private fun LiveCameraPreviewHost(
    createPreviewView: (Context) -> View,
    attachPreviewView: (View) -> Unit,
    detachPreviewView: (View, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { context ->
            createPreviewView(context).also { view ->
                attachPreviewView(view)
            }
        },
        update = { view ->
            attachPreviewView(view)
        },
        onRelease = { view ->
            detachPreviewView(view, true)
        },
    )
}

@Composable
private fun CameraPreviewBackdropPlaceholder(
    config: CameraStreamConfig,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        CameraHudColors.ViewfinderBackdropTop,
                        CameraHudColors.ViewfinderBackdropMiddle,
                        CameraHudColors.ViewfinderBackdropBottom,
                    ),
                ),
            ),
    ) {
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            Icon(
                imageVector = Icons.Rounded.Videocam,
                contentDescription = null,
                tint = CameraHudColors.HudOnScrim.copy(alpha = 0.22f),
                modifier = Modifier.size(64.dp),
            )
            Text(
                text = stringResource(R.string.camera_preview_placeholder_title),
                color = CameraHudColors.HudOnScrim.copy(alpha = 0.35f),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "${config.resolution.width}×${config.resolution.height} · ${config.fps.fps}fps · ${config.resolution.bitrateKbps} kbps",
                color = CameraHudColors.HudOnScrim.copy(alpha = 0.25f),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun CameraTopHud(
    uiState: CameraUiState,
    onOpenSettings: () -> Unit,
    onRefreshIp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val session = uiState.session
    val formattedDuration = formatElapsedDuration(uiState.elapsedSeconds)

    val (dotColor, statusLabel) = when (session.phase) {
        MonitorServicePhase.STREAMING -> CameraHudColors.StatusLiveRed to
            stringResource(R.string.camera_status_live_format, formattedDuration)
        MonitorServicePhase.LISTENING -> CameraHudColors.StatusOnlineGreen to
            stringResource(R.string.camera_status_listening_format, formattedDuration)
        MonitorServicePhase.ERROR -> CameraHudColors.StatusLiveRed to
            stringResource(R.string.camera_status_error)
        MonitorServicePhase.IDLE,
        MonitorServicePhase.PREVIEW_ONLY,
        -> CameraHudColors.StatusStandbyAmber to stringResource(R.string.camera_status_standby)
    }

    Column(
        modifier = modifier
            .statusBarsPadding()
            .padding(horizontal = spacing.lg, vertical = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 顶部状态胶囊
            Surface(
                shape = RoundedCornerShape(50),
                color = CameraHudColors.HudScrim,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.xs + 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Text(
                        text = statusLabel,
                        color = CameraHudColors.HudOnScrim,
                        style = MaterialTheme.typography.labelLarge,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            // 参数设置按钮
            FilledTonalIconButton(
                onClick = onOpenSettings,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = CameraHudColors.HudScrim,
                    contentColor = CameraHudColors.HudOnScrim,
                ),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = stringResource(R.string.camera_cd_settings),
                )
            }
        }

        // 局域网地址与连接状态信息卡（点击可刷新本机 IP）
        val signalingUrl = session.signalingUrl
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = CameraHudColors.HudScrim,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onRefreshIp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.md, vertical = spacing.sm + 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    Icon(
                        imageVector = if (signalingUrl != null) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                        contentDescription = null,
                        tint = if (signalingUrl != null) {
                            CameraHudColors.StatusWifiAccent
                        } else {
                            CameraHudColors.StatusStandbyAmber
                        },
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = signalingUrl ?: stringResource(R.string.camera_lan_offline),
                            color = CameraHudColors.HudOnScrim,
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subtitleText = when {
                            session.phase == MonitorServicePhase.ERROR && !session.errorMessage.isNullOrBlank() ->
                                session.errorMessage.orEmpty()
                            !session.connectedViewerName.isNullOrBlank() -> stringResource(
                                R.string.camera_lan_subtitle_connected,
                                uiState.config.deviceName,
                                session.connectedViewerName.orEmpty(),
                            )
                            session.isServiceActive && session.isNsdAdvertising -> stringResource(
                                R.string.camera_lan_subtitle_nsd,
                                uiState.config.deviceName,
                            )
                            session.isServiceActive -> stringResource(
                                R.string.camera_lan_subtitle_active,
                                uiState.config.deviceName,
                            )
                            else -> stringResource(
                                R.string.camera_lan_subtitle_idle,
                                uiState.config.deviceName,
                            )
                        }
                        Text(
                            text = subtitleText,
                            color = if (session.phase == MonitorServicePhase.ERROR) {
                                CameraHudColors.StatusLiveRed
                            } else {
                                CameraHudColors.HudOnScrimMuted
                            },
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = CameraHudColors.StatusBadgeContainer,
                    ) {
                        Text(
                            text = if (session.connectedViewers > 0) {
                                stringResource(R.string.camera_viewers_online_format, session.connectedViewers)
                            } else {
                                stringResource(R.string.camera_viewers_waiting)
                            },
                            color = CameraHudColors.StatusBadgeText,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.camera_cd_refresh_ip),
                        tint = CameraHudColors.HudOnScrimMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CameraBottomControlHud(
    uiState: CameraUiState,
    onIntent: (CameraUiIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val session = uiState.session

    val intercomHint = when {
        session.isMicMuted -> stringResource(R.string.camera_intercom_muted)
        session.isIntercomActive -> stringResource(R.string.camera_intercom_active)
        else -> stringResource(R.string.camera_intercom_ready)
    }

    Column(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = spacing.lg, vertical = spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        // 对讲状态提示胶囊
        Surface(
            shape = RoundedCornerShape(50),
            color = if (session.isMicMuted) {
                CameraHudColors.HudScrim
            } else {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.90f)
            },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.xs + 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs + 2.dp),
            ) {
                Icon(
                    imageVector = if (session.isMicMuted) Icons.Rounded.MicOff else Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = if (session.isMicMuted) {
                        CameraHudColors.HudOnScrimMuted
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = intercomHint,
                    color = if (session.isMicMuted) {
                        CameraHudColors.HudOnScrimMuted
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        // 底部半透明五键主控底座
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = CameraHudColors.HudDockScrim,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.md, vertical = spacing.md),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HudControlButton(
                    icon = Icons.Rounded.Bedtime,
                    label = stringResource(R.string.camera_action_black_screen),
                    active = false,
                    onClick = { onIntent(CameraUiIntent.EnterPowerSaveBlackScreen) },
                )

                HudControlButton(
                    icon = if (session.isMicMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                    label = stringResource(
                        if (session.isMicMuted) R.string.camera_action_mic_muted else R.string.camera_action_mic_on,
                    ),
                    active = !session.isMicMuted,
                    onClick = { onIntent(CameraUiIntent.ToggleMicMute) },
                )

                // 中央大圆钮：启动 / 停止局域网监控服务
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    FilledIconButton(
                        onClick = { onIntent(CameraUiIntent.ToggleService) },
                        modifier = Modifier
                            .size(60.dp)
                            .border(
                                width = 2.dp,
                                color = CameraHudColors.HudOnScrim.copy(alpha = 0.25f),
                                shape = CircleShape,
                            ),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = if (session.isServiceActive) {
                                CameraHudColors.StatusStopAction
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            contentColor = CameraHudColors.HudOnScrim,
                        ),
                    ) {
                        Icon(
                            imageVector = if (session.isServiceActive) {
                                Icons.Rounded.Stop
                            } else {
                                Icons.Rounded.PlayArrow
                            },
                            contentDescription = stringResource(
                                if (session.isServiceActive) {
                                    R.string.camera_action_stop_service
                                } else {
                                    R.string.camera_action_start_service
                                },
                            ),
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    Spacer(modifier = Modifier.height(spacing.xs))
                    Text(
                        text = stringResource(
                            if (session.isServiceActive) {
                                R.string.camera_action_stop_service
                            } else {
                                R.string.camera_action_start_service
                            },
                        ),
                        color = CameraHudColors.HudOnScrim,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }

                HudControlButton(
                    icon = Icons.Rounded.Cameraswitch,
                    label = stringResource(R.string.camera_action_switch_lens),
                    active = false,
                    onClick = { onIntent(CameraUiIntent.SwitchCamera) },
                )

                HudControlButton(
                    icon = if (session.isTorchEnabled) {
                        Icons.Rounded.FlashlightOn
                    } else {
                        Icons.Rounded.FlashlightOff
                    },
                    label = stringResource(
                        if (session.isTorchEnabled) {
                            R.string.camera_action_torch_on
                        } else {
                            R.string.camera_action_torch_off
                        },
                    ),
                    active = session.isTorchEnabled,
                    enabled = session.isTorchAvailable,
                    onClick = { onIntent(CameraUiIntent.ToggleTorch) },
                )
            }
        }
    }
}

@Composable
private fun HudControlButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val spacing = LocalAppSpacing.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        FilledTonalIconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(44.dp),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = if (active) {
                    MaterialTheme.colorScheme.primary
                } else {
                    CameraHudColors.HudControlInactive
                },
                contentColor = CameraHudColors.HudOnScrim,
                disabledContainerColor = CameraHudColors.HudControlInactive.copy(alpha = 0.08f),
                disabledContentColor = CameraHudColors.HudOnScrim.copy(alpha = 0.35f),
            ),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = label,
            color = if (enabled) {
                CameraHudColors.HudOnScrimMuted
            } else {
                CameraHudColors.HudOnScrim.copy(alpha = 0.35f)
            },
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun CameraPermissionGate(
    onRequestPermissions: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        CameraHudColors.ViewfinderBackdropTop,
                        CameraHudColors.ViewfinderBackdropBottom,
                    ),
                ),
            )
            .padding(spacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(64.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Videocam,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.camera_permission_title),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.camera_permission_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(spacing.xs))
                Button(
                    onClick = onRequestPermissions,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.camera_permission_grant))
                }
                OutlinedButton(
                    onClick = onOpenAppSettings,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.camera_permission_open_settings))
                }
            }
        }
    }
}

/**
 * 窗口保活与伪黑屏沉浸降亮控制器
 */
@Composable
private fun CameraWindowController(
    keepScreenOn: Boolean,
    isPowerSaveBlackScreen: Boolean,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }

    DisposableEffect(activity, keepScreenOn, isPowerSaveBlackScreen) {
        val window = activity?.window
        if (window == null) {
            return@DisposableEffect onDispose {}
        }

        val originalBrightness = window.attributes.screenBrightness
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)

        if (keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        if (isPowerSaveBlackScreen) {
            window.attributes = window.attributes.apply {
                screenBrightness = POWER_SAVE_BRIGHTNESS
            }
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            window.attributes = window.attributes.apply {
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        }

        onDispose {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.attributes = window.attributes.apply {
                screenBrightness = originalBrightness
            }
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

private fun formatElapsedDuration(totalSeconds: Long): String {
    val safeSeconds = totalSeconds.coerceAtLeast(0L)
    val hours = safeSeconds / 3600L
    val minutes = (safeSeconds % 3600L) / 60L
    val seconds = safeSeconds % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
}

private fun Context.hasCameraAndAudioPermissions(): Boolean {
    val hasCamera = ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.CAMERA,
    ) == PackageManager.PERMISSION_GRANTED
    val hasAudio = ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED
    return hasCamera && hasAudio
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun Context.openAppDetailsSettings() {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", packageName, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { startActivity(intent) }
}

@SuppressLint("BatteryLife")
private fun Context.openBatteryOptimizationSettings() {
    val directIntent = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:$packageName"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    val opened = runCatching { startActivity(directIntent) }.isSuccess
    if (!opened) {
        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(fallback) }
    }
}

private const val POWER_SAVE_BRIGHTNESS = 0.01f

@Preview(name = "摄像端主控台（运行中）", device = Devices.PHONE, showSystemUi = true)
@Composable
private fun CameraConsoleActivePreview() {
    CameraScreen(
        uiState = CameraUiState(
            hasRequiredPermissions = true,
            session = MonitorSessionState(
                phase = MonitorServicePhase.STREAMING,
                localIpAddress = "192.168.1.105",
                signalingPort = 8080,
                connectedViewers = 1,
                isIntercomActive = true,
            ),
            config = CameraStreamConfig(deviceName = "客厅旧手机"),
            elapsedSeconds = 5058L,
        ),
        snackbarHostState = remember { SnackbarHostState() },
        onIntent = {},
        onRequestPermissions = {},
        onOpenAppSettings = {},
        onOpenBatteryOptimizationSettings = {},
        previewContent = { CameraPreviewBackdropPlaceholder(config = CameraStreamConfig()) },
    )
}

@Preview(name = "权限引导页", device = Devices.PHONE, showSystemUi = true)
@Composable
private fun CameraPermissionGatePreview() {
    CameraScreen(
        uiState = CameraUiState(hasRequiredPermissions = false),
        snackbarHostState = remember { SnackbarHostState() },
        onIntent = {},
        onRequestPermissions = {},
        onOpenAppSettings = {},
        onOpenBatteryOptimizationSettings = {},
        previewContent = {},
    )
}

@Preview(name = "伪黑屏省电模式", device = Devices.PHONE, showSystemUi = true)
@Composable
private fun CameraPowerSavePreview() {
    CameraScreen(
        uiState = CameraUiState(
            hasRequiredPermissions = true,
            isPowerSaveBlackScreen = true,
            batteryPercent = 86,
            isCharging = true,
            session = MonitorSessionState(
                phase = MonitorServicePhase.STREAMING,
                localIpAddress = "192.168.1.105",
                signalingPort = 8080,
                connectedViewers = 1,
            ),
        ),
        snackbarHostState = remember { SnackbarHostState() },
        onIntent = {},
        onRequestPermissions = {},
        onOpenAppSettings = {},
        onOpenBatteryOptimizationSettings = {},
        previewContent = {},
    )
}
