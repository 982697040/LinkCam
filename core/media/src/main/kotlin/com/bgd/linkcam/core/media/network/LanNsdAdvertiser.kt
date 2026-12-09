package com.bgd.linkcam.core.media.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.bgd.linkcam.core.common.logger.AppLogger
import com.bgd.linkcam.core.model.SignalingMessage
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 基于 Android 原生 [NsdManager]（mDNS / Bonjour）的局域网设备自动发现广播器
 *
 * 严格遵循 `docs/LAN_PROTOCOL.md`：
 * - 服务类型：`_linkcam._tcp.`
 * - TXT 属性：`ver=1`、`name=<设备名>`、`pin=0|1`
 *
 * 查看端 App 使用 `NsdManager.discoverServices("_linkcam._tcp.", ...)` 即可自动发现本机并直连。
 */
@Singleton
class LanNsdAdvertiser @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
) {

    private val lock = Any()
    private var activeListener: NsdManager.RegistrationListener? = null
    private var registeredPort: Int = -1
    private var registeredName: String? = null
    private var registeredHasPin: Boolean = false

    /**
     * 注册并开始局域网 NSD 服务广播
     *
     * @param deviceName 展示给查看端的设备名称
     * @param port WebSocket 信令服务实际监听端口
     * @param hasPin 是否开启了配对 PIN 码
     * @param onAdvertisingChanged 广播状态变更回调（`true` 表示已成功广播，`false` 表示已停止或失败）
     */
    fun start(
        deviceName: String,
        port: Int,
        hasPin: Boolean = false,
        onAdvertisingChanged: (Boolean) -> Unit,
    ) {
        val manager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (manager == null) {
            AppLogger.w(TAG, "当前设备不支持 NsdManager，跳过局域网自动发现广播")
            onAdvertisingChanged(false)
            return
        }

        val safeName = deviceName.trim().ifEmpty { DEFAULT_SERVICE_NAME }

        synchronized(lock) {
            if (activeListener != null &&
                registeredPort == port &&
                registeredName == safeName &&
                registeredHasPin == hasPin
            ) {
                return
            }
            unregisterLocked(manager)

            val serviceInfo = NsdServiceInfo().apply {
                serviceName = safeName
                serviceType = SERVICE_TYPE
                setPort(port)
                setAttribute(ATTR_VERSION, SignalingMessage.PROTOCOL_VERSION.toString())
                setAttribute(ATTR_NAME, safeName)
                setAttribute(ATTR_PIN, if (hasPin) "1" else "0")
            }

            val registrationListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {
                    AppLogger.i(TAG, "NSD 局域网广播已注册: name=${info.serviceName}, type=$SERVICE_TYPE, port=$port")
                    onAdvertisingChanged(true)
                }

                override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                    AppLogger.w(TAG, "NSD 局域网广播注册失败: errorCode=$errorCode")
                    synchronized(lock) {
                        if (activeListener === this) {
                            activeListener = null
                            registeredPort = -1
                            registeredName = null
                        }
                    }
                    onAdvertisingChanged(false)
                }

                override fun onServiceUnregistered(info: NsdServiceInfo) {
                    AppLogger.i(TAG, "NSD 局域网广播已注销: name=${info.serviceName}")
                    onAdvertisingChanged(false)
                }

                override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                    AppLogger.w(TAG, "NSD 局域网广播注销失败: errorCode=$errorCode")
                    onAdvertisingChanged(false)
                }
            }

            runCatching {
                manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, registrationListener)
                activeListener = registrationListener
                registeredPort = port
                registeredName = safeName
                registeredHasPin = hasPin
            }.onFailure { throwable ->
                AppLogger.e(TAG, "调用 NsdManager.registerService 异常", throwable)
                onAdvertisingChanged(false)
            }
        }
    }

    /** 停止并注销局域网 NSD 广播 */
    fun stop(onAdvertisingChanged: ((Boolean) -> Unit)? = null) {
        val manager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
        synchronized(lock) {
            if (manager != null) {
                unregisterLocked(manager)
            } else {
                activeListener = null
                registeredPort = -1
                registeredName = null
            }
        }
        onAdvertisingChanged?.invoke(false)
    }

    private fun unregisterLocked(manager: NsdManager) {
        val listener = activeListener ?: return
        activeListener = null
        registeredPort = -1
        registeredName = null
        runCatching {
            manager.unregisterService(listener)
        }.onFailure { throwable ->
            AppLogger.w(TAG, "注销 NSD 广播服务时忽略异常: ${throwable.message}")
        }
    }

    companion object {
        private const val TAG = "LanNsdAdvertiser"
        private const val DEFAULT_SERVICE_NAME = "LinkCam"

        /** 与 docs/LAN_PROTOCOL.md 约定的局域网 mDNS 服务类型 */
        const val SERVICE_TYPE = "_linkcam._tcp."
        const val ATTR_VERSION = "ver"
        const val ATTR_NAME = "name"
        const val ATTR_PIN = "pin"
    }
}
