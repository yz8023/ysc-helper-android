package com.ysc.helper

import com.ysc.helper.security.UrlSecurityValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class UrlSecurityValidatorTest {

    @Test
    fun `normalizeUrl preserves case-sensitive path while lowercasing scheme and host`() {
        val raw = "HTTPS://Pastebin.COM:443/raw/5NHaxyGR/"
        val norm = UrlSecurityValidator.normalizeUrl(raw)
        assertEquals("https://pastebin.com/raw/5NHaxyGR", norm)
    }

    @Test
    fun `validateAndPrepareUrl converts IDN Chinese domains to Punycode`() {
        val res = UrlSecurityValidator.validateAndPrepareUrl("http://www.饭太硬.com/tv")
        assertTrue(res is UrlSecurityValidator.ValidationResult.Valid)
        val valid = res as UrlSecurityValidator.ValidationResult.Valid
        assertTrue(valid.asciiUrl.startsWith("http://www.xn--"))
        assertTrue(valid.asciiUrl.endsWith("/tv"))
    }

    @Test
    fun `cleanSourceUrl keeps https scheme when unwrapping ghproxy without nested scheme`() {
        val u1 = UrlSecurityValidator.cleanSourceUrl("https://ghproxy.com/raw.githubusercontent.com/FongMi/CatVodSpider/main/json/config.json")
        assertEquals("https://raw.githubusercontent.com/FongMi/CatVodSpider/main/json/config.json", u1)

        val u2 = UrlSecurityValidator.cleanSourceUrl("https://gh-proxy.com/https://raw.githubusercontent.com/a/b/main/tv.json")
        assertEquals("https://raw.githubusercontent.com/a/b/main/tv.json", u2)
    }

    @Test
    fun `SSRF blocker rejects loopback private link-local and IPv4-mapped IPv6 addresses`() {
        assertTrue(UrlSecurityValidator.isBlockedAddress(InetAddress.getByName("127.0.0.1")))
        assertTrue(UrlSecurityValidator.isBlockedAddress(InetAddress.getByName("10.0.0.8")))
        assertTrue(UrlSecurityValidator.isBlockedAddress(InetAddress.getByName("172.16.5.4")))
        assertTrue(UrlSecurityValidator.isBlockedAddress(InetAddress.getByName("192.168.1.1")))
        assertTrue(UrlSecurityValidator.isBlockedAddress(InetAddress.getByName("169.254.169.254")))
        assertTrue(UrlSecurityValidator.isBlockedAddress(InetAddress.getByName("100.64.1.1")))
        assertTrue(UrlSecurityValidator.isBlockedAddress(InetAddress.getByName("::1")))
        assertTrue(UrlSecurityValidator.isBlockedAddress(InetAddress.getByName("::ffff:192.168.1.1")))

        val invalidLocal = UrlSecurityValidator.validateAndPrepareUrl("http://192.168.1.1/dc.json")
        assertTrue(invalidLocal is UrlSecurityValidator.ValidationResult.Invalid)
    }
}
