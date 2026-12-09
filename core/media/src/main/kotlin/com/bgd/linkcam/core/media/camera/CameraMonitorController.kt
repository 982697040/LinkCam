package com.bgd.linkcam.core.media.camera

import android.content.Context
import android.view.View
import com.bgd.linkcam.core.model.CameraStreamConfig
import com.bgd.linkcam.core.model.MonitorSessionState
import kotlinx.coroutines.flow.StateFlow

/**
 * 摄像端媒体与监控会话控制器接口
 *
 * 向下封装 WebRTC 相机采集、预览渲染与局域网服务状态，向上提供统一的状态流与控制方法，
 * 使 `:core:data` 与 `:feature:camera` 彻底隔离底层 `org.webrtc.*` SDK。
 */
interface CameraMonitorController {

    /** 实时监控会话状态流 */
    val sessionState: StateFlow<MonitorSessionState>

    /** 启动本地相机采集与预览（需在已授予 CAMERA 权限后调用） */
    fun startPreview(config: CameraStreamConfig)

    /** 停止本地相机采集与预览（若监控服务未开启） */
    fun stopPreview()

    /** 启动或停止局域网监控监听服务 */
    fun toggleMonitoringService(config: CameraStreamConfig)

    /** 动态应用新的分辨率、帧率或端口配置 */
    fun updateStreamConfig(config: CameraStreamConfig)

    /** 切换前置 / 后置摄像头 */
    fun switchCamera()

    /**
     * 切换后置补光灯开关
     *
     * @return `true` 表示切换指令已生效；`false` 表示当前镜头不支持或相机独占状态下无法控制
     */
    fun toggleTorch(): Boolean

    /** 切换本地麦克风静音状态 */
    fun toggleMicMute()

    /** 刷新本机局域网 IPv4 地址 */
    fun refreshNetworkAddress()

    /** 创建并初始化供 Compose `AndroidView` 承载的实时预览视图 */
    fun createPreviewView(context: Context): View

    /** 挂载预览视图接收视频帧（页面恢复可见或退出伪黑屏时调用） */
    fun attachPreviewView(view: View)

    /** 解绑预览视图停止本地渲染（进入伪黑屏或退后台时调用，不中断后台采集） */
    fun detachPreviewView(view: View, releaseRenderer: Boolean = false)
}
