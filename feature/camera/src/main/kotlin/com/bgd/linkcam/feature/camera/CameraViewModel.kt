package com.bgd.linkcam.feature.camera

import android.content.Context
import android.view.View
import androidx.lifecycle.viewModelScope
import com.bgd.linkcam.core.common.base.BaseViewModel
import com.bgd.linkcam.core.common.i18n.UiText
import com.bgd.linkcam.core.data.repository.CameraConfigRepository
import com.bgd.linkcam.core.data.repository.CameraMonitorRepository
import com.bgd.linkcam.core.model.CameraStreamConfig
import com.bgd.linkcam.core.model.VideoFpsPreset
import com.bgd.linkcam.core.model.VideoResolutionPreset
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 摄像端主控台 MVI ViewModel
 *
 * 职责：
 * 1. 聚合 [CameraMonitorRepository] 的实时会话状态与 [CameraConfigRepository] 的持久化配置。
 * 2. 统一处理相机预览、服务启停、镜头/补光灯/静音切换及伪黑屏状态流转。
 * 3. 在服务活跃期间驱动每秒递增的运行时长计时器，服务停止后自动回收协程避免空转耗电。
 */
@HiltViewModel
class CameraViewModel @Inject constructor(
    private val monitorRepository: CameraMonitorRepository,
    private val configRepository: CameraConfigRepository,
) : BaseViewModel<CameraUiState, CameraUiIntent, CameraUiEffect>(
    initialState = CameraUiState(),
) {

    private var timerJob: Job? = null
    private var isScreenResumed: Boolean = false

    init {
        observeDomainStreams()
    }

    override fun onIntent(intent: CameraUiIntent) {
        when (intent) {
            is CameraUiIntent.OnPermissionsUpdated -> handlePermissionsUpdated(intent.granted)
            CameraUiIntent.OnScreenResumed -> handleScreenResumed()
            CameraUiIntent.OnScreenStopped -> handleScreenStopped()
            CameraUiIntent.ToggleService -> handleToggleService()
            CameraUiIntent.SwitchCamera -> handleSwitchCamera()
            CameraUiIntent.ToggleTorch -> handleToggleTorch()
            CameraUiIntent.ToggleMicMute -> monitorRepository.toggleMicMute()
            CameraUiIntent.EnterPowerSaveBlackScreen -> updateState {
                copy(isPowerSaveBlackScreen = true, isSettingsSheetVisible = false)
            }
            CameraUiIntent.ExitPowerSaveBlackScreen -> updateState {
                copy(isPowerSaveBlackScreen = false)
            }
            CameraUiIntent.OpenSettings -> updateState { copy(isSettingsSheetVisible = true) }
            CameraUiIntent.DismissSettings -> updateState { copy(isSettingsSheetVisible = false) }
            CameraUiIntent.RefreshNetworkAddress -> handleRefreshNetworkAddress()
            is CameraUiIntent.UpdateBatteryStatus -> updateState {
                copy(batteryPercent = intent.percent, isCharging = intent.isCharging)
            }
            is CameraUiIntent.UpdateNetworkSettings -> handleUpdateNetworkSettings(
                deviceName = intent.deviceName,
                portText = intent.portText,
            )
            is CameraUiIntent.SelectResolution -> handleSelectResolution(intent.resolution)
            is CameraUiIntent.SelectFps -> handleSelectFps(intent.fps)
        }
    }

    /** 创建供 Compose 承载的本地预览视图 */
    fun createPreviewView(context: Context): View = monitorRepository.createPreviewView(context)

    /** 挂载本地预览渲染视图 */
    fun attachPreviewView(view: View) {
        monitorRepository.attachPreviewView(view)
    }

    /** 解绑本地预览渲染视图 */
    fun detachPreviewView(view: View, releaseRenderer: Boolean = false) {
        monitorRepository.detachPreviewView(view, releaseRenderer = releaseRenderer)
    }

    private fun observeDomainStreams() {
        combine(
            monitorRepository.sessionState,
            configRepository.cameraConfig,
        ) { session, config ->
            session to config
        }
            .onEach { (session, config) ->
                updateState {
                    copy(
                        session = session,
                        config = config,
                    )
                }
                monitorRepository.updateStreamConfig(config)
                syncElapsedTimer(
                    isActiveService = session.isServiceActive,
                    startedAtEpochMs = session.startedAtEpochMs,
                )
            }
            .launchIn(viewModelScope)
    }

    private fun handlePermissionsUpdated(granted: Boolean) {
        updateState { copy(hasRequiredPermissions = granted) }
        if (granted && isScreenResumed) {
            monitorRepository.startPreview(currentState.config)
        }
    }

    private fun handleScreenResumed() {
        isScreenResumed = true
        monitorRepository.refreshNetworkAddress()
        if (currentState.hasRequiredPermissions) {
            monitorRepository.startPreview(currentState.config)
        }
    }

    private fun handleScreenStopped() {
        isScreenResumed = false
        if (!currentState.session.isServiceActive) {
            monitorRepository.stopPreview()
        }
    }

    private fun handleToggleService() {
        if (!currentState.hasRequiredPermissions) return
        monitorRepository.toggleMonitoringService(currentState.config)
    }

    private fun handleSwitchCamera() {
        if (!currentState.hasRequiredPermissions) return
        monitorRepository.switchCamera()
    }

    private fun handleToggleTorch() {
        if (!currentState.hasRequiredPermissions) return
        val toggled = monitorRepository.toggleTorch()
        if (!toggled) {
            sendEffect(
                CameraUiEffect.ShowMessage(
                    UiText.StringResource(R.string.camera_torch_unavailable),
                ),
            )
        }
    }

    private fun handleRefreshNetworkAddress() {
        monitorRepository.refreshNetworkAddress()
        val url = monitorRepository.sessionState.value.signalingUrl
        val message = if (url != null) {
            UiText.StringResource(R.string.camera_ip_refreshed_format, listOf(url))
        } else {
            UiText.StringResource(R.string.camera_ip_not_found)
        }
        sendEffect(CameraUiEffect.ShowMessage(message))
    }

    private fun handleUpdateNetworkSettings(deviceName: String, portText: String) {
        val parsedPort = portText.trim().toIntOrNull()
        if (parsedPort == null || parsedPort !in CameraStreamConfig.MIN_PORT..CameraStreamConfig.MAX_PORT) {
            sendEffect(
                CameraUiEffect.ShowMessage(
                    UiText.StringResource(R.string.camera_port_invalid),
                ),
            )
            return
        }

        launchSafely {
            configRepository.setDeviceName(deviceName)
            configRepository.setSignalingPort(parsedPort)
            sendEffect(
                CameraUiEffect.ShowMessage(
                    UiText.StringResource(R.string.camera_settings_saved),
                ),
            )
        }
    }

    private fun handleSelectResolution(resolution: VideoResolutionPreset) {
        launchSafely {
            configRepository.setResolution(resolution)
        }
    }

    private fun handleSelectFps(fps: VideoFpsPreset) {
        launchSafely {
            configRepository.setFps(fps)
        }
    }

    private fun syncElapsedTimer(
        isActiveService: Boolean,
        startedAtEpochMs: Long?,
    ) {
        if (!isActiveService || startedAtEpochMs == null) {
            timerJob?.cancel()
            timerJob = null
            if (currentState.elapsedSeconds != 0L) {
                updateState { copy(elapsedSeconds = 0L) }
            }
            return
        }

        if (timerJob?.isActive == true) return

        timerJob = viewModelScope.launch {
            while (isActive) {
                val startMs = currentState.session.startedAtEpochMs ?: break
                val elapsed = ((System.currentTimeMillis() - startMs) / 1_000L).coerceAtLeast(0L)
                updateState { copy(elapsedSeconds = elapsed) }
                delay(1_000L)
            }
        }
    }

    override fun onCleared() {
        timerJob?.cancel()
        if (!currentState.session.isServiceActive) {
            monitorRepository.stopPreview()
        }
        super.onCleared()
    }
}
