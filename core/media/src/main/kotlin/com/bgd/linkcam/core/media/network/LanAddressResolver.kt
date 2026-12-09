package com.bgd.linkcam.core.media.network

import com.bgd.linkcam.core.common.logger.AppLogger
import java.net.Inet4Address
import java.net.NetworkInterface
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 本机局域网 IPv4 地址解析器
 *
 * 采用标准 [NetworkInterface] 遍历方案（兼容 Android 7–17 全版本，不依赖已废弃的
 * `WifiManager.connectionInfo.ipAddress`），优先返回 Wi-Fi (`wlan*`) 网卡的私有局域网 IPv4 地址。
 */
@Singleton
class LanAddressResolver @Inject constructor() {

    /**
     * 解析当前活跃局域网 IPv4 地址
     *
     * @return 如 `"192.168.1.105"`；若设备未连接局域网或无有效私有 IPv4 则返回 `null`
     */
    fun resolveLocalIpv4Address(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val candidates = mutableListOf<Pair<Int, String>>()

            for (networkInterface in interfaces) {
                if (!networkInterface.isUp || networkInterface.isLoopback || networkInterface.isVirtual) {
                    continue
                }
                val name = networkInterface.name.orEmpty().lowercase()
                val priority = when {
                    name.startsWith("wlan") -> 0
                    name.startsWith("eth") -> 1
                    name.startsWith("ap") || name.startsWith("softap") -> 2
                    else -> 3
                }

                for (address in networkInterface.inetAddresses.toList()) {
                    if (address is Inet4Address && !address.isLoopbackAddress && !address.isLinkLocalAddress) {
                        val hostAddress = address.hostAddress ?: continue
                        if (address.isSiteLocalAddress) {
                            candidates += priority to hostAddress
                        }
                    }
                }
            }

            candidates.minByOrNull { it.first }?.second
        }.onFailure { throwable ->
            AppLogger.w(TAG, "解析局域网 IPv4 地址失败: ${throwable.message}")
        }.getOrNull()
    }

    private companion object {
        const val TAG = "LanAddressResolver"
    }
}
