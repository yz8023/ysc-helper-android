package com.ysc.helper.network

import com.ysc.helper.security.UrlSecurityValidator
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * 防御 DNS Rebinding 的安全 DNS 解析器：
 * 即使攻击者将公网域名 A/AAAA 记录指向 127.0.0.1 / 192.168.1.1 / 169.254.169.254，
 * 也会在 Socket 建立连接前被直接阻断。
 */
class SafeSsrfDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = Dns.SYSTEM.lookup(hostname)
        val safeAddresses = addresses.filterNot { UrlSecurityValidator.isBlockedAddress(it) }
        if (safeAddresses.isEmpty()) {
            throw UnknownHostException("安全拦截：域名 $hostname 解析结果指向内网或保留地址")
        }
        return safeAddresses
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
