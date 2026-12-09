package com.bgd.linkcam.core.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

/**
 * 局域网监控与双向对讲 WebSocket 信令协议消息定义（v1）
 *
 * 与 `docs/LAN_PROTOCOL.md` 严格一一对应，纯 Kotlin 实现，可直接与查看端项目共享同一契约。
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("type")
sealed interface SignalingMessage {

    /** 查看端 -> 摄像端：握手请求 */
    @Serializable
    @SerialName("hello")
    data class Hello(
        val clientName: String,
        val pin: String = "",
    ) : SignalingMessage

    /** 摄像端 -> 查看端：握手确认 */
    @Serializable
    @SerialName("welcome")
    data class Welcome(
        val deviceName: String,
        val protocolVersion: Int = PROTOCOL_VERSION,
    ) : SignalingMessage

    /** 摄像端 -> 查看端：WebRTC SDP Offer */
    @Serializable
    @SerialName("offer")
    data class Offer(
        val sdp: String,
    ) : SignalingMessage

    /** 查看端 -> 摄像端：WebRTC SDP Answer */
    @Serializable
    @SerialName("answer")
    data class Answer(
        val sdp: String,
    ) : SignalingMessage

    /** 双向：WebRTC ICE Candidate 交换 */
    @Serializable
    @SerialName("ice")
    data class IceCandidate(
        val sdpMid: String,
        val sdpMLineIndex: Int,
        val candidate: String,
    ) : SignalingMessage

    /** 查看端 -> 摄像端：远程硬件控制指令 */
    @Serializable
    @SerialName("cmd")
    data class RemoteCommand(
        val action: String,
        val payload: String? = null,
    ) : SignalingMessage

    /** 摄像端 -> 查看端：设备状态实时同步 */
    @Serializable
    @SerialName("status")
    data class DeviceStatus(
        val batteryPercent: Int,
        val isCharging: Boolean,
        val lensFacing: CameraLensFacing,
        val torchEnabled: Boolean,
        val micMuted: Boolean,
    ) : SignalingMessage

    /** 双向：应用层心跳请求 */
    @Serializable
    @SerialName("ping")
    data class Ping(
        val timestampMs: Long,
    ) : SignalingMessage

    /** 双向：应用层心跳响应 */
    @Serializable
    @SerialName("pong")
    data class Pong(
        val timestampMs: Long,
    ) : SignalingMessage

    /** 摄像端 -> 查看端：协议或业务错误通知 */
    @Serializable
    @SerialName("error")
    data class Error(
        val code: String,
        val message: String,
    ) : SignalingMessage

    companion object {
        /** 当前信令协议主版本号 */
        const val PROTOCOL_VERSION = 1

        /** 远程控制指令常量 */
        const val ACTION_SWITCH_CAMERA = "switch_camera"
        const val ACTION_TOGGLE_TORCH = "toggle_torch"
        const val ACTION_TOGGLE_MIC = "toggle_mic"

        /** 标准错误码常量 */
        const val ERROR_INVALID_PIN = "INVALID_PIN"
        const val ERROR_BUSY = "BUSY"
        const val ERROR_UNSUPPORTED_VERSION = "UNSUPPORTED_VERSION"
        const val ERROR_CAMERA_UNAVAILABLE = "CAMERA_UNAVAILABLE"
        const val ERROR_INTERNAL = "INTERNAL_ERROR"
    }
}
