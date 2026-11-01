package com.ysc.helper.network

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface
import java.util.Collections

/**
 * 网络栈能力实时探测器：
 * 1. 检测当前设备网卡是否具备公网单播 IPv6（2000::/3）：若用户在纯 IPv4 Wi-Fi 下，直播引擎可在 0ms 内跳过无法连通的纯 [IPv6] 源，避免数百次 3 秒超时阻塞；
 * 2. 提取手机/盒子在局域网内的真实 Wi-Fi / 以太网 IPv4 地址，供「局域网一键推送电视订阅」服务展示短链接。
 */
object NetworkCapabilityDetector {

    fun hasGlobalUnicastIpv6(): Boolean {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return false
            for (nif in Collections.list(interfaces)) {
                if (!nif.isUp || nif.isLoopback) continue
                for (addr in Collections.list(nif.inetAddresses)) {
                    if (addr is Inet6Address &&
                        !addr.isLoopbackAddress &&
                        !addr.isLinkLocalAddress &&
                        !addr.isSiteLocalAddress
                    ) {
                        val b0 = addr.address[0].toInt() and 0xFF
                        // 公网全球单播 IPv6 地址空间：2000::/3 (首字节高三位为 001 -> 0x20..0x3F)
                        if (b0 in 0x20..0x3F) {
                            return true
                        }
                    }
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    fun isLiteralIpv6Url(url: String): Boolean {
        val afterScheme = url.substringAfter("://", "")
        return afterScheme.startsWith("[") && afterScheme.contains("]")
    }

    fun findLocalLanIpv4(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            var fallbackSiteLocal: String? = null
            for (nif in Collections.list(interfaces)) {
                if (!nif.isUp || nif.isLoopback) continue
                val nameLow = nif.name.lowercase()
                if (nameLow.startsWith("tun") || nameLow.startsWith("ppp") || nameLow.startsWith("dummy")) continue

                for (addr in Collections.list(nif.inetAddresses)) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (nameLow.startsWith("wlan") || nameLow.startsWith("eth") || nameLow.startsWith("ap")) {
                            return ip
                        }
                        if (fallbackSiteLocal == null) {
                            fallbackSiteLocal = ip
                        }
                    }
                }
            }
            fallbackSiteLocal
        } catch (_: Exception) {
            null
        }
    }
}
