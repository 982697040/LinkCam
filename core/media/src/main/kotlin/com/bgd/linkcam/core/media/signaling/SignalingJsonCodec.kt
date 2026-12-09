package com.bgd.linkcam.core.media.signaling

import com.bgd.linkcam.core.common.logger.AppLogger
import com.bgd.linkcam.core.model.SignalingMessage
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 局域网 WebSocket 信令 JSON 编解码器
 *
 * 严格遵循 `docs/LAN_PROTOCOL.md` v1 契约：
 * - 序列化时始终输出默认值（如 `protocolVersion`），确保异构/不同版本客户端解析一致；
 * - 反序列化时忽略未知字段，并对非法 JSON 做安全兜底返回 `null`，防止畸形报文影响服务端稳定性。
 */
@Singleton
class SignalingJsonCodec @Inject constructor() {

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /** 将 [SignalingMessage] 编码为 UTF-8 JSON 字符串 */
    fun encode(message: SignalingMessage): String {
        return json.encodeToString(SignalingMessage.serializer(), message)
    }

    /**
     * 将收到的 WebSocket 文本帧解码为 [SignalingMessage]
     *
     * @return 解析成功返回对应消息对象；格式非法或类型未知时记录日志并返回 `null`
     */
    fun decode(rawText: String): SignalingMessage? {
        return runCatching {
            json.decodeFromString(SignalingMessage.serializer(), rawText)
        }.onFailure { throwable ->
            AppLogger.w(TAG, "忽略无法解析的信令报文: ${throwable.message}")
        }.getOrNull()
    }

    private companion object {
        const val TAG = "SignalingJsonCodec"
    }
}
