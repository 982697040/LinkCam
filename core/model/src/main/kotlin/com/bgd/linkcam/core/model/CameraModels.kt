package com.bgd.linkcam.core.model

/**
 * 摄像端镜头朝向
 */
enum class CameraLensFacing {
    /** 后置主摄（默认监控视角，支持补光灯） */
    BACK,

    /** 前置镜头 */
    FRONT,
}

/**
 * 监控视频分辨率预设
 *
 * @property width 视频采集宽度（像素）
 * @property height 视频采集高度（像素）
 * @property bitrateKbps 推荐目标编码码率（kbps）
 * @property label 简明画质标签
 */
enum class VideoResolutionPreset(
    val width: Int,
    val height: Int,
    val bitrateKbps: Int,
    val label: String,
) {
    SD_480P(width = 640, height = 480, bitrateKbps = 800, label = "480P"),
    HD_720P(width = 1280, height = 720, bitrateKbps = 1500, label = "720P"),
    FHD_1080P(width = 1920, height = 1080, bitrateKbps = 3000, label = "1080P"),
}

/**
 * 监控视频帧率预设
 *
 * @property fps 目标采集与编码帧率
 */
enum class VideoFpsPreset(val fps: Int) {
    FPS_15(15),
    FPS_25(25),
    FPS_30(30),
}

/**
 * 摄像端持久化参数配置模型
 *
 * @property deviceName 局域网广播展示的设备名称（如“客厅监控”）
 * @property signalingPort 内嵌 WebSocket 信令服务监听端口
 * @property resolution 视频采集分辨率预设
 * @property fps 视频采集帧率预设
 * @property lensFacing 默认镜头朝向
 */
data class CameraStreamConfig(
    val deviceName: String = DEFAULT_DEVICE_NAME,
    val signalingPort: Int = DEFAULT_SIGNALING_PORT,
    val resolution: VideoResolutionPreset = VideoResolutionPreset.HD_720P,
    val fps: VideoFpsPreset = VideoFpsPreset.FPS_25,
    val lensFacing: CameraLensFacing = CameraLensFacing.BACK,
) {
    companion object {
        const val DEFAULT_DEVICE_NAME = "LinkCam"
        const val DEFAULT_SIGNALING_PORT = 8080
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535
    }
}

/**
 * 监控服务运行阶段
 */
enum class MonitorServicePhase {
    /** 待机，尚未启动相机或服务 */
    IDLE,

    /** 仅开启本地相机预览（未对外监听/推流） */
    PREVIEW_ONLY,

    /** 局域网服务已就绪，等待查看端接入 */
    LISTENING,

    /** 已与查看端建立实时音视频与双向对讲通道 */
    STREAMING,

    /** 采集或服务启动异常 */
    ERROR,
}

/**
 * 摄像端实时运行状态快照（由媒体核心层统一维护并向外暴露）
 *
 * @property phase 当前监控服务运行阶段
 * @property localIpAddress 本机局域网 IPv4 地址；未连入局域网时为 null
 * @property signalingPort 当前信令监听端口
 * @property isNsdAdvertising 是否已成功向局域网广播 mDNS/NSD 发现服务
 * @property connectedViewers 当前已连接的查看端数量
 * @property connectedViewerName 当前已连接查看端的展示名称；无连接时为 null
 * @property lensFacing 当前生效的镜头朝向
 * @property isTorchEnabled 后置补光灯是否已开启
 * @property isTorchAvailable 当前镜头是否支持补光灯
 * @property isMicMuted 本地麦克风是否处于静音状态
 * @property isIntercomActive 是否已建立双向语音对讲通路
 * @property startedAtEpochMs 本次监控服务启动的时间戳（毫秒），未启动时为 null
 * @property errorMessage 最近一次硬件或服务异常说明（用于排查与提示）
 */
data class MonitorSessionState(
    val phase: MonitorServicePhase = MonitorServicePhase.IDLE,
    val localIpAddress: String? = null,
    val signalingPort: Int = CameraStreamConfig.DEFAULT_SIGNALING_PORT,
    val isNsdAdvertising: Boolean = false,
    val connectedViewers: Int = 0,
    val connectedViewerName: String? = null,
    val lensFacing: CameraLensFacing = CameraLensFacing.BACK,
    val isTorchEnabled: Boolean = false,
    val isTorchAvailable: Boolean = true,
    val isMicMuted: Boolean = false,
    val isIntercomActive: Boolean = false,
    val startedAtEpochMs: Long? = null,
    val errorMessage: String? = null,
) {
    /** 当前是否处于活跃服务状态（等待接入或正在推流） */
    val isServiceActive: Boolean
        get() = phase == MonitorServicePhase.LISTENING || phase == MonitorServicePhase.STREAMING

    /** 拼装供查看端直连的局域网 WebSocket 地址 */
    val signalingUrl: String?
        get() = localIpAddress?.let { ip -> "ws://$ip:$signalingPort" }
}
