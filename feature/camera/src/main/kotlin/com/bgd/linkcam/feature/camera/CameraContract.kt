package com.bgd.linkcam.feature.camera

import androidx.compose.runtime.Immutable
import com.bgd.linkcam.core.common.base.UiEffect
import com.bgd.linkcam.core.common.base.UiIntent
import com.bgd.linkcam.core.common.base.UiState
import com.bgd.linkcam.core.common.i18n.UiText
import com.bgd.linkcam.core.model.CameraStreamConfig
import com.bgd.linkcam.core.model.MonitorSessionState
import com.bgd.linkcam.core.model.VideoFpsPreset
import com.bgd.linkcam.core.model.VideoResolutionPreset

/**
 * 摄像端主控台不可变 UI 状态快照
 *
 * @property hasRequiredPermissions 是否已授予相机与麦克风必需权限
 * @property session 媒体层上报的实时会话状态（IP、镜头、补光灯、在线数、运行阶段等）
 * @property config 持久化存储的摄像端配置（设备名、端口、分辨率、帧率）
 * @property isPowerSaveBlackScreen 是否处于伪黑屏防烧屏省电模式
 * @property isSettingsSheetVisible 参数设置底部抽屉是否展开
 * @property batteryPercent 当前设备电量百分比（0–100）
 * @property isCharging 当前设备是否处于充电状态
 * @property elapsedSeconds 本次监控服务已持续运行时长（秒）
 */
@Immutable
data class CameraUiState(
    val hasRequiredPermissions: Boolean = false,
    val session: MonitorSessionState = MonitorSessionState(),
    val config: CameraStreamConfig = CameraStreamConfig(),
    val isPowerSaveBlackScreen: Boolean = false,
    val isSettingsSheetVisible: Boolean = false,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val elapsedSeconds: Long = 0L,
) : UiState

/**
 * 摄像端主控台用户交互与生命周期意图集合
 */
sealed interface CameraUiIntent : UiIntent {
    /** 权限检查或授权结果回调 */
    data class OnPermissionsUpdated(val granted: Boolean) : CameraUiIntent

    /** 页面回到前台可见 */
    data object OnScreenResumed : CameraUiIntent

    /** 页面退到后台不可见 */
    data object OnScreenStopped : CameraUiIntent

    /** 启动或停止局域网监控服务 */
    data object ToggleService : CameraUiIntent

    /** 切换前后摄像头 */
    data object SwitchCamera : CameraUiIntent

    /** 开关后置补光灯 */
    data object ToggleTorch : CameraUiIntent

    /** 切换本地麦克风静音 */
    data object ToggleMicMute : CameraUiIntent

    /** 进入伪黑屏防烧屏省电模式 */
    data object EnterPowerSaveBlackScreen : CameraUiIntent

    /** 退出伪黑屏省电模式 */
    data object ExitPowerSaveBlackScreen : CameraUiIntent

    /** 打开参数设置底部抽屉 */
    data object OpenSettings : CameraUiIntent

    /** 关闭参数设置底部抽屉 */
    data object DismissSettings : CameraUiIntent

    /** 手动刷新本机局域网 IPv4 地址 */
    data object RefreshNetworkAddress : CameraUiIntent

    /** 系统电量广播状态更新 */
    data class UpdateBatteryStatus(
        val percent: Int,
        val isCharging: Boolean,
    ) : CameraUiIntent

    /** 更新设备名称与监听端口 */
    data class UpdateNetworkSettings(
        val deviceName: String,
        val portText: String,
    ) : CameraUiIntent

    /** 切换视频分辨率预设 */
    data class SelectResolution(val resolution: VideoResolutionPreset) : CameraUiIntent

    /** 切换视频帧率预设 */
    data class SelectFps(val fps: VideoFpsPreset) : CameraUiIntent
}

/**
 * 摄像端主控台一次性副作用事件
 */
sealed interface CameraUiEffect : UiEffect {
    /** 弹出本地化 Snackbar 提示 */
    data class ShowMessage(val message: UiText) : CameraUiEffect
}
