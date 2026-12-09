package com.bgd.linkcam.core.media.signaling

import com.bgd.linkcam.core.common.dispatcher.AppDispatchers
import com.bgd.linkcam.core.common.dispatcher.Dispatcher
import com.bgd.linkcam.core.common.logger.AppLogger
import com.bgd.linkcam.core.model.SignalingMessage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 局域网 WebSocket 信令服务端生命周期管理器
 *
 * 职责：
 * 1. 保证同一时刻最多只存在一个活跃的 [LanSignalingServer] 实例，防止端口冲突与线程泄漏。
 * 2. 将 `stop()` 阻塞收尾操作放到注入的 IO 调度器执行，确保主线程安全（Main-Safety）。
 * 3. 支持运行期间热更新设备名称，以及在端口变更时自动平滑重启监听。
 */
@Singleton
class LanSignalingServerManager @Inject constructor(
    private val codec: SignalingJsonCodec,
    @param:Dispatcher(AppDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) {

    private val lock = Any()
    private val managerScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private var server: LanSignalingServer? = null
    private var currentPort: Int = -1
    private var currentPin: String = ""

    /** 当前信令服务端是否处于启动状态 */
    val isRunning: Boolean
        get() = synchronized(lock) { server != null }

    /**
     * 启动局域网信令服务；若端口或 PIN 变更则会先优雅关闭旧实例再重新监听
     */
    fun start(
        port: Int,
        deviceName: String,
        listener: LanSignalingListener,
        requiredPin: String = "",
    ) {
        val oldServer: LanSignalingServer?
        val newServer: LanSignalingServer
        synchronized(lock) {
            val existing = server
            if (existing != null && currentPort == port && currentPin == requiredPin) {
                existing.deviceName = deviceName
                AppLogger.d(TAG, "信令服务已在端口 $port 运行，仅同步设备名: $deviceName")
                return
            }
            oldServer = existing
            newServer = LanSignalingServer(
                listenPort = port,
                deviceName = deviceName,
                requiredPin = requiredPin,
                codec = codec,
                listener = listener,
            )
            server = newServer
            currentPort = port
            currentPin = requiredPin
        }

        managerScope.launch {
            oldServer?.shutdownGracefully()
            runCatching {
                newServer.start()
            }.onFailure { throwable ->
                AppLogger.e(TAG, "启动 WebSocket 信令服务端失败", throwable)
                synchronized(lock) {
                    if (server === newServer) {
                        server = null
                        currentPort = -1
                    }
                }
                listener.onServerError(throwable.localizedMessage ?: "Failed to start signaling server")
            }
        }
    }

    /** 热更新对外展示的设备名称（无需重启监听端口） */
    fun updateDeviceName(deviceName: String) {
        synchronized(lock) {
            server?.deviceName = deviceName
        }
    }

    /** 向当前已连接的查看端下发信令或状态消息 */
    fun sendToActiveClient(message: SignalingMessage): Boolean {
        val activeServer = synchronized(lock) { server } ?: return false
        return activeServer.sendToActiveClient(message)
    }

    /** 异步优雅停止当前信令服务端 */
    fun stop() {
        val toStop = synchronized(lock) {
            val existing = server
            server = null
            currentPort = -1
            currentPin = ""
            existing
        } ?: return

        managerScope.launch {
            toStop.shutdownGracefully()
            AppLogger.i(TAG, "局域网信令服务端已停止")
        }
    }

    private companion object {
        const val TAG = "LanSignalingManager"
    }
}
