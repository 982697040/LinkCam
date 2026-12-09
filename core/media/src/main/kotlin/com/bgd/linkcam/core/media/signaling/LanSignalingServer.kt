package com.bgd.linkcam.core.media.signaling

import com.bgd.linkcam.core.common.logger.AppLogger
import com.bgd.linkcam.core.model.SignalingMessage
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.net.InetSocketAddress

/**
 * 局域网 WebSocket 信令服务端事件回调
 */
interface LanSignalingListener {
    /** 服务端已成功绑定并开始监听端口 */
    fun onServerStarted(boundPort: Int)

    /** 服务端启动失败或发生致命监听异常（例如端口被占用） */
    fun onServerError(message: String)

    /** 查看端已完成 `hello` / `welcome` 握手并占用当前会话槽位 */
    fun onViewerConnected(clientName: String)

    /** 当前查看端已断开连接，会话槽位已释放 */
    fun onViewerDisconnected(reason: String)

    /** 收到查看端发来的 WebRTC SDP Answer（供阶段 3 WebRTC 建连使用） */
    fun onAnswerReceived(sdp: String)

    /** 收到查看端发来的 WebRTC ICE Candidate（供阶段 3 WebRTC 建连使用） */
    fun onIceCandidateReceived(sdpMid: String, sdpMLineIndex: Int, candidate: String)

    /** 收到查看端发来的远程控制指令 */
    fun onRemoteCommandReceived(action: String, payload: String?)
}

/**
 * 摄像端内嵌局域网 WebSocket 信令服务端
 *
 * 严格实现 `docs/LAN_PROTOCOL.md` v1 协议：
 * 1. 绑定 `0.0.0.0:<port>` 并开启 `SO_REUSEADDR`，支持服务快速启停与端口复用。
 * 2. 维护单路活跃查看端槽位：当已有查看端在线时，拒绝新连入客户端并返回 `BUSY` 错误码。
 * 3. 原生支持 `ping/pong` 心跳、可选配对 PIN 校验、`hello/welcome` 握手以及 SDP/ICE/控制指令转发。
 */
internal class LanSignalingServer(
    listenPort: Int,
    @Volatile var deviceName: String,
    @Volatile var requiredPin: String,
    private val codec: SignalingJsonCodec,
    private val listener: LanSignalingListener,
) : WebSocketServer(InetSocketAddress(listenPort)) {

    private val clientLock = Any()
    private var activeClient: WebSocket? = null
    private var activeClientName: String? = null

    init {
        isReuseAddr = true
        connectionLostTimeout = CONNECTION_LOST_TIMEOUT_SEC
    }

    override fun onStart() {
        AppLogger.i(TAG, "局域网 WebSocket 信令服务已启动，监听端口: $port")
        listener.onServerStarted(port)
    }

    override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
        val remoteAddr = conn.remoteSocketAddress?.toString().orEmpty()
        AppLogger.i(TAG, "收到查看端 WebSocket 连接请求: $remoteAddr")

        val isBusy = synchronized(clientLock) {
            val current = activeClient
            current != null && current !== conn && current.isOpen
        }
        if (isBusy) {
            AppLogger.w(TAG, "已有活跃查看端连接，拒绝新连接: $remoteAddr")
            sendSafe(
                conn,
                SignalingMessage.Error(
                    code = SignalingMessage.ERROR_BUSY,
                    message = "Another viewer is already connected",
                ),
            )
            conn.close(CLOSE_CODE_BUSY, SignalingMessage.ERROR_BUSY)
        }
    }

    override fun onMessage(conn: WebSocket, message: String) {
        val decoded = codec.decode(message) ?: return
        when (decoded) {
            is SignalingMessage.Ping -> {
                sendSafe(conn, SignalingMessage.Pong(timestampMs = decoded.timestampMs))
            }

            is SignalingMessage.Pong -> Unit

            is SignalingMessage.Hello -> handleHello(conn, decoded)

            is SignalingMessage.Answer -> {
                if (ensureActiveClient(conn)) {
                    listener.onAnswerReceived(decoded.sdp)
                }
            }

            is SignalingMessage.IceCandidate -> {
                if (ensureActiveClient(conn)) {
                    listener.onIceCandidateReceived(
                        sdpMid = decoded.sdpMid,
                        sdpMLineIndex = decoded.sdpMLineIndex,
                        candidate = decoded.candidate,
                    )
                }
            }

            is SignalingMessage.RemoteCommand -> {
                if (ensureActiveClient(conn)) {
                    AppLogger.i(TAG, "收到查看端远程控制指令: action=${decoded.action}")
                    listener.onRemoteCommandReceived(decoded.action, decoded.payload)
                }
            }

            is SignalingMessage.Welcome,
            is SignalingMessage.Offer,
            is SignalingMessage.DeviceStatus,
            is SignalingMessage.Error,
            -> {
                AppLogger.d(TAG, "忽略服务端下行类型消息: ${decoded::class.simpleName}")
            }
        }
    }

    override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
        val disconnectedName = synchronized(clientLock) {
            if (activeClient === conn) {
                val name = activeClientName
                activeClient = null
                activeClientName = null
                name
            } else {
                null
            }
        }
        if (disconnectedName != null) {
            val detail = reason.ifBlank { "code=$code, remote=$remote" }
            AppLogger.i(TAG, "查看端已断开连接: client=$disconnectedName, $detail")
            listener.onViewerDisconnected(detail)
        }
    }

    override fun onError(conn: WebSocket?, ex: Exception) {
        if (conn == null) {
            // conn == null 表示服务端监听套接字本身异常（如端口占用、绑定失败）
            val msg = ex.localizedMessage ?: ex.javaClass.simpleName
            AppLogger.e(TAG, "信令服务端监听异常: $msg", ex)
            listener.onServerError(msg)
        } else {
            AppLogger.w(TAG, "查看端连接异常(${conn.remoteSocketAddress}): ${ex.message}")
        }
    }

    /** 向当前已握手的活跃查看端发送信令消息 */
    fun sendToActiveClient(message: SignalingMessage): Boolean {
        val client = synchronized(clientLock) { activeClient }
        if (client == null || !client.isOpen) {
            return false
        }
        return sendSafe(client, message)
    }

    /** 优雅关闭所有连接并停止监听线程 */
    fun shutdownGracefully() {
        val client = synchronized(clientLock) {
            val current = activeClient
            activeClient = null
            activeClientName = null
            current
        }
        runCatching {
            if (client != null && client.isOpen) {
                client.close(CLOSE_CODE_GOING_AWAY, "Server stopped")
            }
        }
        runCatching {
            stop(SHUTDOWN_TIMEOUT_MS)
        }.onFailure { throwable ->
            AppLogger.w(TAG, "关闭信令服务端时出现异常: ${throwable.message}")
        }
    }

    private fun handleHello(conn: WebSocket, hello: SignalingMessage.Hello) {
        val expectedPin = requiredPin.trim()
        if (expectedPin.isNotEmpty() && hello.pin != expectedPin) {
            AppLogger.w(TAG, "查看端配对 PIN 校验失败: client=${hello.clientName}")
            sendSafe(
                conn,
                SignalingMessage.Error(
                    code = SignalingMessage.ERROR_INVALID_PIN,
                    message = "Invalid pairing PIN",
                ),
            )
            conn.close(CLOSE_CODE_INVALID_PIN, SignalingMessage.ERROR_INVALID_PIN)
            return
        }

        val acceptedClientName = synchronized(clientLock) {
            val current = activeClient
            if (current != null && current !== conn && current.isOpen) {
                null
            } else {
                val safeName = hello.clientName.trim().ifEmpty { DEFAULT_CLIENT_NAME }
                activeClient = conn
                activeClientName = safeName
                safeName
            }
        }

        if (acceptedClientName == null) {
            sendSafe(
                conn,
                SignalingMessage.Error(
                    code = SignalingMessage.ERROR_BUSY,
                    message = "Another viewer is already connected",
                ),
            )
            conn.close(CLOSE_CODE_BUSY, SignalingMessage.ERROR_BUSY)
            return
        }

        sendSafe(
            conn,
            SignalingMessage.Welcome(
                deviceName = deviceName,
                protocolVersion = SignalingMessage.PROTOCOL_VERSION,
            ),
        )
        AppLogger.i(TAG, "查看端握手成功: client=$acceptedClientName")
        listener.onViewerConnected(acceptedClientName)
    }

    private fun ensureActiveClient(conn: WebSocket): Boolean {
        val isActive = synchronized(clientLock) { activeClient === conn }
        if (!isActive) {
            sendSafe(
                conn,
                SignalingMessage.Error(
                    code = SignalingMessage.ERROR_INTERNAL,
                    message = "Handshake required: send hello first",
                ),
            )
        }
        return isActive
    }

    private fun sendSafe(conn: WebSocket, message: SignalingMessage): Boolean {
        return runCatching {
            if (!conn.isOpen) return false
            conn.send(codec.encode(message))
            true
        }.onFailure { throwable ->
            AppLogger.w(TAG, "发送信令消息失败: ${throwable.message}")
        }.getOrDefault(false)
    }

    private companion object {
        const val TAG = "LanSignalingServer"
        const val DEFAULT_CLIENT_NAME = "Viewer"
        const val CONNECTION_LOST_TIMEOUT_SEC = 20
        const val SHUTDOWN_TIMEOUT_MS = 1_500
        const val CLOSE_CODE_GOING_AWAY = 1001
        const val CLOSE_CODE_BUSY = 4001
        const val CLOSE_CODE_INVALID_PIN = 4003
    }
}
