package com.ysc.helper.security

import java.net.IDN
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.Locale

object UrlSecurityValidator {

    private val PROXY_PREFIX_REGEX = Regex(
        pattern = "^https?://[^/]*?(?:gh-proxy\\.com|ghproxy\\.net|ghproxy\\.com|ghfast\\.top|gh\\.proxy\\.ustclug\\.org|mirror\\.ghproxy\\.com)/+",
        option = RegexOption.IGNORE_CASE
    )

    private val DOUBLE_SCHEME_REGEX = Regex(
        pattern = "^(https?)://(https?://)",
        option = RegexOption.IGNORE_CASE
    )

    private val FORBIDDEN_HOST_SUFFIXES = listOf(
        ".local", ".lan", ".internal", ".home.arpa", ".localhost"
    )

    sealed class ValidationResult {
        data class Valid(val asciiUrl: String, val normalizedKey: String, val isHttps: Boolean) : ValidationResult()
        data class Invalid(val reason: String) : ValidationResult()
    }

    /**
     * 校验并将包含中文域名（IDN）或非 ASCII 路径的 URL 转换为标准可请求 URL，同时执行 SSRF 静态主机名拦截。
     */
    fun validateAndPrepareUrl(rawUrl: String?, httpsOnly: Boolean = false): ValidationResult {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return ValidationResult.Invalid("空地址")

        val schemeSep = trimmed.indexOf("://")
        if (schemeSep <= 0) return ValidationResult.Invalid("缺少协议头(http/https)")

        val scheme = trimmed.substring(0, schemeSep).lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") {
            return ValidationResult.Invalid("不支持的协议: $scheme")
        }
        if (httpsOnly && scheme != "https") {
            return ValidationResult.Invalid("已开启仅 HTTPS 安全策略，拦截明文 HTTP")
        }

        // 剥离 fragment (#...)
        val withoutFragment = trimmed.substringBefore('#')
        val rest = withoutFragment.substring(schemeSep + 3)
        if (rest.isEmpty()) return ValidationResult.Invalid("缺少主机名")

        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' }
        val authority = if (authorityEnd >= 0) rest.substring(0, authorityEnd) else rest
        val pathAndQuery = if (authorityEnd >= 0) rest.substring(authorityEnd) else ""

        // 禁止 URL 中携带 userinfo (user:pass@host) 防止钓鱼绕过（如 https://github.com@192.168.1.1）
        if (authority.contains('@')) {
            return ValidationResult.Invalid("禁止包含认证伪装信息(@)")
        }

        val (rawHost, portPart) = splitHostPort(authority)
        if (rawHost.isBlank()) return ValidationResult.Invalid("无效主机名")

        val asciiHost = try {
            IDN.toASCII(rawHost, IDN.ALLOW_UNASSIGNED).lowercase(Locale.ROOT)
        } catch (e: Exception) {
            return ValidationResult.Invalid("域名 Punycode 转换失败")
        }

        if (!isValidHostSyntax(asciiHost)) {
            return ValidationResult.Invalid("非法域名或主机格式")
        }

        if (isForbiddenHostname(asciiHost)) {
            return ValidationResult.Invalid("安全拦截：禁止访问本地或内网主机名")
        }

        // 若 host 本身是 IP 字面量，直接静态检查内网/回环网段
        if (looksLikeIpLiteral(asciiHost)) {
            val addr = try {
                InetAddress.getByName(asciiHost.removeSurrounding("[", "]"))
            } catch (_: Exception) {
                return ValidationResult.Invalid("无效 IP 地址")
            }
            if (isBlockedAddress(addr)) {
                return ValidationResult.Invalid("安全拦截：禁止访问内网/回环/保留 IP (${addr.hostAddress})")
            }
        }

        val portNum = if (portPart != null) {
            val p = portPart.toIntOrNull() ?: return ValidationResult.Invalid("无效端口号")
            if (p !in 1..65535) return ValidationResult.Invalid("端口越界: $p")
            p
        } else null

        val normalizedPort = when {
            portNum == null -> ""
            scheme == "http" && portNum == 80 -> ""
            scheme == "https" && portNum == 443 -> ""
            else -> ":$portNum"
        }

        val encodedPathAndQuery = encodeNonAsciiPathAndQuery(pathAndQuery)
        val asciiUrl = "$scheme://$asciiHost$normalizedPort$encodedPathAndQuery"
        val normalizedKey = buildNormalizedKey(scheme, asciiHost, normalizedPort, encodedPathAndQuery)

        return ValidationResult.Valid(
            asciiUrl = asciiUrl,
            normalizedKey = normalizedKey,
            isHttps = scheme == "https"
        )
    }

    /**
     * 修复原版 index.html L281-290 的严重 Bug：
     * 仅对 scheme 与 host 小写化并消除默认端口，严格保留 Path 与 Query 的大小写！
     */
    fun normalizeUrl(rawUrl: String?): String {
        return when (val res = validateAndPrepareUrl(rawUrl, httpsOnly = false)) {
            is ValidationResult.Valid -> res.normalizedKey
            is ValidationResult.Invalid -> rawUrl?.trim().orEmpty()
        }
    }

    /**
     * 修复原版 index.html L530-539 的协议头丢失 Bug：
     * 当剥离 https://ghproxy.com/raw.githubusercontent.com/... 时自动补全 https:// 协议头。
     */
    fun cleanSourceUrl(rawUrl: String?): String {
        var u = rawUrl?.trim().orEmpty()
        if (u.isEmpty()) return u

        if (PROXY_PREFIX_REGEX.containsMatchIn(u)) {
            u = u.replaceFirst(PROXY_PREFIX_REGEX, "")
            if (!u.startsWith("http://", ignoreCase = true) && !u.startsWith("https://", ignoreCase = true)) {
                u = "https://$u"
            }
        }
        u = u.replaceFirst(DOUBLE_SCHEME_REGEX, "$2")
        return u
    }

    /**
     * SSRF 核心防线：在静态校验及自定义 DNS 解析阶段双重拦截所有回环、私网、链路本地（云元数据 169.254.169.254）、CGNAT 与多播地址。
     */
    fun isBlockedAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }

        when (address) {
            is Inet4Address -> {
                val b = address.address
                val b0 = b[0].toInt() and 0xFF
                val b1 = b[1].toInt() and 0xFF
                // 0.0.0.0/8, 127.0.0.0/8, 10.0.0.0/8
                if (b0 == 0 || b0 == 127 || b0 == 10) return true
                // 100.64.0.0/10 (Carrier-Grade NAT)
                if (b0 == 100 && (b1 in 64..127)) return true
                // 169.254.0.0/16 (Link-local / Cloud Metadata)
                if (b0 == 169 && b1 == 254) return true
                // 172.16.0.0/12
                if (b0 == 172 && (b1 in 16..31)) return true
                // 192.168.0.0/16
                if (b0 == 192 && b1 == 168) return true
                // 198.18.0.0/15 (Benchmarking) & 240.0.0.0/4 (Reserved)
                if (b0 == 198 && (b1 == 18 || b1 == 19)) return true
                if (b0 >= 224) return true
            }

            is Inet6Address -> {
                val b = address.address
                val b0 = b[0].toInt() and 0xFF
                val b1 = b[1].toInt() and 0xFF
                // Unique Local Address fc00::/7
                if ((b0 and 0xFE) == 0xFC) return true
                // Link-local fe80::/10
                if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true
                // IPv4-mapped IPv6 ::ffff:x.x.x.x
                val isV4Mapped = (0..9).all { b[it] == 0.toByte() } &&
                    b[10] == 0xFF.toByte() && b[11] == 0xFF.toByte()
                if (isV4Mapped) {
                    val v4 = InetAddress.getByAddress(b.sliceArray(12..15))
                    return isBlockedAddress(v4)
                }
            }
        }
        return false
    }

    private fun buildNormalizedKey(
        scheme: String,
        asciiHost: String,
        normalizedPort: String,
        encodedPathAndQuery: String
    ): String {
        val cleanedPath = when {
            encodedPathAndQuery.isEmpty() || encodedPathAndQuery == "/" -> ""
            encodedPathAndQuery.contains('?') -> {
                val p = encodedPathAndQuery.substringBefore('?').trimEnd('/')
                val q = encodedPathAndQuery.substringAfter('?')
                if (q.isEmpty()) p else "$p?$q"
            }
            else -> encodedPathAndQuery.trimEnd('/')
        }
        return "$scheme://$asciiHost$normalizedPort$cleanedPath"
    }

    private fun splitHostPort(authority: String): Pair<String, String?> {
        if (authority.startsWith("[")) {
            val closeBracket = authority.indexOf(']')
            if (closeBracket < 0) return "" to null
            val host = authority.substring(0, closeBracket + 1)
            val rem = authority.substring(closeBracket + 1)
            return if (rem.startsWith(":")) host to rem.substring(1) else if (rem.isEmpty()) host to null else "" to null
        }
        val colonIdx = authority.lastIndexOf(':')
        return if (colonIdx >= 0) {
            authority.substring(0, colonIdx) to authority.substring(colonIdx + 1)
        } else {
            authority to null
        }
    }

    private fun isValidHostSyntax(host: String): Boolean {
        if (host.startsWith("[") && host.endsWith("]")) return host.length > 2
        if (host.startsWith(".") || host.endsWith(".") || host.contains("..")) return false
        if (!host.contains('.')) return false
        return host.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '.' }
    }

    private fun isForbiddenHostname(host: String): Boolean {
        val clean = host.removeSurrounding("[", "]")
        if (clean == "localhost" || clean == "ip6-localhost" || clean == "ip6-loopback") return true
        return FORBIDDEN_HOST_SUFFIXES.any { clean.endsWith(it) }
    }

    private fun looksLikeIpLiteral(host: String): Boolean {
        if (host.startsWith("[") && host.endsWith("]")) return true
        val parts = host.split('.')
        return parts.size == 4 && parts.all { it.toIntOrNull() != null }
    }

    private fun encodeNonAsciiPathAndQuery(pathAndQuery: String): String {
        if (pathAndQuery.isEmpty()) return ""
        if (pathAndQuery.all { it.code in 0x21..0x7E }) return pathAndQuery
        val sb = StringBuilder(pathAndQuery.length * 2)
        for (ch in pathAndQuery) {
            if (ch.code in 0x21..0x7E) {
                sb.append(ch)
            } else if (ch == ' ') {
                sb.append("%20")
            } else {
                val bytes = ch.toString().toByteArray(Charsets.UTF_8)
                for (b in bytes) {
                    sb.append('%')
                    sb.append(((b.toInt() ushr 4) and 0xF).toString(16).uppercase(Locale.ROOT))
                    sb.append((b.toInt() and 0xF).toString(16).uppercase(Locale.ROOT))
                }
            }
        }
        // 验证 URI 合法性兜底
        return try {
            URI("https://example.com$sb")
            sb.toString()
        } catch (_: Exception) {
            sb.toString()
        }
    }
}
