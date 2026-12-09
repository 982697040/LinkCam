package com.bgd.linkcam.core.data.repository

import android.content.Context
import android.view.View
import com.bgd.linkcam.core.model.CameraStreamConfig
import com.bgd.linkcam.core.model.MonitorSessionState
import kotlinx.coroutines.flow.StateFlow

/**
 * 摄像端监控会话与本地预览仓库接口
 *
 * 严格遵守模块依赖边界：`:feature:camera` 仅通过本接口消费监控状态、控制采集及挂载预览视图，
 * 不直接依赖 `:core:media` 或底层 WebRTC SDK。
 */
interface CameraMonitorRepository {

    /** 实时监控会话状态流 */
    val sessionState: StateFlow<MonitorSessionState>

    /** 启动本地相机采集与预览 */
    fun startPreview(config: CameraStreamConfig)

    /** 停止本地相机预览（服务未运行时释放硬件） */
    fun stopPreview()

    /** 启动或停止局域网监控服务 */
    fun toggleMonitoringService(config: CameraStreamConfig)

    /** 应用新的视频分辨率、帧率或端口配置 */
    fun updateStreamConfig(config: CameraStreamConfig)

    /** 切换前置 / 后置镜头 */
    fun switchCamera()

    /**
     * 切换补光灯开关
     *
     * @return `true` 表示切换成功，`false` 表示当前设备或镜头不支持独立补光灯控制
     */
    fun toggleTorch(): Boolean

    /** 切换本地麦克风静音 */
    fun toggleMicMute()

    /** 刷新本机局域网 IPv4 地址 */
    fun refreshNetworkAddress()

    /** 创建本地相机预览渲染视图 */
    fun createPreviewView(context: Context): View

    /** 将预览视图挂载到当前视频流 */
    fun attachPreviewView(view: View)

    /** 将预览视图从视频流解绑（可选释放渲染器） */
    fun detachPreviewView(view: View, releaseRenderer: Boolean = false)
}
