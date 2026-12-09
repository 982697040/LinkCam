package com.bgd.linkcam.core.data.repository

import com.bgd.linkcam.core.model.CameraLensFacing
import com.bgd.linkcam.core.model.CameraStreamConfig
import com.bgd.linkcam.core.model.VideoFpsPreset
import com.bgd.linkcam.core.model.VideoResolutionPreset
import kotlinx.coroutines.flow.Flow

/**
 * 摄像端采集与局域网服务配置仓库接口
 */
interface CameraConfigRepository {

    /** 持续订阅摄像端本地配置变更 */
    val cameraConfig: Flow<CameraStreamConfig>

    /** 更新局域网广播设备名称 */
    suspend fun setDeviceName(name: String)

    /** 更新局域网信令服务监听端口 */
    suspend fun setSignalingPort(port: Int)

    /** 更新视频分辨率预设 */
    suspend fun setResolution(resolution: VideoResolutionPreset)

    /** 更新视频帧率预设 */
    suspend fun setFps(fps: VideoFpsPreset)

    /** 更新默认镜头朝向 */
    suspend fun setLensFacing(lensFacing: CameraLensFacing)
}
