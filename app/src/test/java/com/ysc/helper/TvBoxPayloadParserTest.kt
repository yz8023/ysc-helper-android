package com.ysc.helper

import com.ysc.helper.model.PayloadFormat
import com.ysc.helper.model.RepoKind
import com.ysc.helper.parser.TvBoxPayloadParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class TvBoxPayloadParserTest {

    @Test
    fun `parses JSON with inline comments block comments and trailing commas without corrupting URLs`() {
        val raw = """
            /* 头部块注释 {fake: 1} */
            // 行注释 {urls: []}
            {
              "spider": "http://example.com/spider.jar;md5;abc", // 行尾注释
              "sites": [
                {"key": "s1", "name": "站点1", "api": "https://api.example.com/vod"},
              ],
            }
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)

        val parsed = TvBoxPayloadParser.parsePayload(raw)
        assertNotNull(parsed)
        assertEquals(RepoKind.SINGLE, parsed!!.kind)
        assertEquals(PayloadFormat.JSON_RELAXED, parsed.format)
        assertEquals(1, parsed.siteCount)
        assertTrue(parsed.hasCleartextSpiderJar)
    }

    @Test
    fun `parses image steganography payload after double-star marker`() {
        val json = """{"urls":[{"name":"子仓A","url":"https://example.com/a.json"}]}"""
        val b64 = Base64.getEncoder().encodeToString(json.toByteArray(StandardCharsets.UTF_8))
        val fakePngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val combined = fakePngHeader + "**$b64".toByteArray(StandardCharsets.US_ASCII)

        val parsed = TvBoxPayloadParser.parsePayload(combined)
        assertNotNull(parsed)
        assertEquals(RepoKind.MULTI_URLS, parsed!!.kind)
        assertEquals(PayloadFormat.IMAGE_STEGO, parsed.format)
        assertEquals(1, parsed.subEntries.size)
    }
}
