package com.ysc.helper.network

import com.ysc.helper.security.UrlSecurityValidator
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 带高并发 TTL 缓存与 IPv4/IPv6 智能排序的防 DNS Rebinding 安全解析器：
 * 1. 对成功解析结果缓存 120s、失败域名负缓存 20s，彻底消除探测数百条同域直播流时的重复系统 DNS 阻塞；
 * 2. 当设备无公网 IPv6 路由时，自动将 IPv4 (A记录) 排在首位，防止双栈域名在死 IPv6 路由上卡顿；
 * 3. 全量阻断指向 127.0.0.1 / 192.168.x.x / 169.254.169.254 等私网地址的 DNS Rebinding 攻击。
 */
class SafeSsrfDns : Dns {

    private data class CacheEntry(
        val addresses: List<InetAddress>,
        val errorMsg: String?,
        val expireAtMs: Long
    )

    private val dnsCache = ConcurrentHashMap<String, CacheEntry>()

    companion object {
        private const val POSITIVE_TTL_MS = 120_000L
        private const val NEGATIVE_TTL_MS = 20_000L
    }

    fun clearCache() {
        dnsCache.clear()
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val key = hostname.trim().lowercase(Locale.ROOT)
        val now = System.currentTimeMillis()

        val cached = dnsCache[key]
        if (cached != null && now < cached.expireAtMs) {
            if (cached.errorMsg != null) {
                throw UnknownHostException(cached.errorMsg)
            }
            return cached.addresses
        }

        val rawAddresses = try {
            Dns.SYSTEM.lookup(hostname)
        } catch (e: UnknownHostException) {
            val msg = e.message ?: "无法解析域名: $hostname"
            dnsCache[key] = CacheEntry(emptyList(), msg, now + NEGATIVE_TTL_MS)
            throw e
        }

        val safeAddresses = rawAddresses.filterNot { UrlSecurityValidator.isBlockedAddress(it) }
        if (safeAddresses.isEmpty()) {
            val secMsg = "安全拦截：域名 $hostname 解析结果指向内网或保留地址"
            dnsCache[key] = CacheEntry(emptyList(), secMsg, now + NEGATIVE_TTL_MS)
            throw UnknownHostException(secMsg)
        }

        val hasIpv6 = NetworkCapabilityDetector.hasGlobalUnicastIpv6()
        val ordered = if (!hasIpv6) {
            val v4 = safeAddresses.filterIsInstance<Inet4Address>()
            if (v4.isNotEmpty()) v4 + safeAddresses.filterNot { it is Inet4Address } else safeAddresses
        } else {
            safeAddresses
        }

        if (dnsCache.size > 1024) {
            dnsCache.entries.removeIf { now >= it.value.expireAtMs }
        }
        dnsCache[key] = CacheEntry(ordered, null, now + POSITIVE_TTL_MS)
        return ordered
    }
}

/**
 * 安全的跨站重定向校验拦截器：
 * 拦截 HTTP 30x 跳转到非 http(s) 协议（如 file://, intent://）或内网主机，并在开启 httpsOnly 时拦截 HTTPS -> HTTP 降级跳转。
 */
class SafeRedirectInterceptor(
    private val httpsOnlyProvider: () -> Boolean
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)

        if (response.isRedirect) {
            val location = response.header("Location") ?: return response
            val targetUrl = request.url.resolve(location)
                ?: throw IOException("重定向目标 URL 非法: $location")

            val validation = UrlSecurityValidator.validateAndPrepareUrl(
                rawUrl = targetUrl.toString(),
                httpsOnly = httpsOnlyProvider()
            )
            if (validation is UrlSecurityValidator.ValidationResult.Invalid) {
                response.close()
                throw IOException("安全拦截重定向: ${validation.reason}")
            }
        }
        return response
    }
}
