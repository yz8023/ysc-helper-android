package com.ysc.helper

import com.ysc.helper.comic.ComicSourceEngine
import com.ysc.helper.duanju.ShortDramaEngine
import com.ysc.helper.engine.SourceSeedProvider
import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.live.LivePlaylistParser
import com.ysc.helper.live.LiveStreamProbeEngine
import com.ysc.helper.model.ComicSourceItem
import com.ysc.helper.model.ComicSourceOrigin
import com.ysc.helper.model.DramaExportRepoItem
import com.ysc.helper.model.LiveChannelGroup
import com.ysc.helper.model.LiveChannelItem
import com.ysc.helper.network.LocalLanShareServer
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.parser.TvBoxPayloadParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream

class V4FeaturesAndEnginesTest {

    @Test
    fun `SourceSeedProvider includes 80+ mainstream 2026 VOD single and multi repositories`() {
        val seeds = SourceSeedProvider.DEFAULT_BASE_LINES
        assertTrue("Expected >= 80 built-in VOD seeds, got ${seeds.size}", seeds.size >= 80)

        val allUrls = seeds.joinToString("\n") { "${it.name} ${it.url}" }
        assertTrue(allUrls.contains("饭太硬.net"))
        assertTrue(allUrls.contains("肥猫.net"))
        assertTrue(allUrls.contains("摸鱼儿.cc"))
        assertTrue(allUrls.contains("newwex.json"))
        assertTrue(allUrls.contains("aowu.json"))
        assertTrue(allUrls.contains("xhztv.top/4k.json"))
        assertTrue(allUrls.contains("恒星.net"))
        assertTrue(allUrls.contains("tvkj.top/DC.txt"))
    }

    @Test
    fun `TvBoxPayloadParser decodeToJsonObject unwraps image steganography payload cleanly`() {
        val plainJson = """{"spider":"./jars/fty.jar;md5;123456","sites":[{"key":"k1","name":"测试站","type":3,"api":"csp_Test"}]}"""
        val b64 = Base64.getEncoder().encodeToString(plainJson.toByteArray(StandardCharsets.UTF_8))
        val fakePngPrefix = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)
        val stegoBytes = fakePngPrefix + "**$b64".toByteArray(StandardCharsets.UTF_8)

        val obj = TvBoxPayloadParser.decodeToJsonObject(stegoBytes)
        assertNotNull(obj)
        assertEquals("./jars/fty.jar;md5;123456", obj!!["spider"]?.jsonPrimitive?.content)
        assertEquals(1, obj["sites"]?.jsonArray?.size)
    }

    @Test
    fun `LivePlaylistParser purges stereo test streams and extracts custom http-user-agent`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="公告",2026-11-03 列表更新时间
            http://example.com/notice.mp4
            #EXTINF:-1 group-title="测试",左右声道测试
            https://cdn.jsdelivr.net/gh/feiyang666999/testvideo/sdr1080pvideo/playlist.m3u8
            #EXTINF:-1 tvg-name="CCTV1" http-user-agent="aptvPlayer/1.4.1" group-title="央视频道",CCTV-1 综合
            https://live.example.com/cctv1/index.m3u8
            #EXTINF:-1 group-title="卫视频道",湖南卫视高清
            #EXTVLCOPT:http-user-agent=OkHttp/Mod-TV
            https://live.example.com/hunan/index.m3u8
        """.trimIndent()

        val parsed = LivePlaylistParser.parsePlaylist(m3u)
        assertEquals(2, parsed.size)
        assertEquals("CCTV-1", parsed[0].canonicalKey)
        assertEquals("aptvPlayer/1.4.1", parsed[0].userAgent)
        assertEquals("OkHttp/Mod-TV", parsed[1].userAgent)

        // 验证导出 M3U 时完整保留 http-user-agent
        val group = LiveChannelGroup(
            name = "央视频道",
            okCount = 1,
            items = listOf(
                LiveChannelItem(
                    id = "1",
                    name = "CCTV-1 综合",
                    canonicalKey = "CCTV-1",
                    url = parsed[0].url,
                    groupName = "央视频道",
                    ok = true,
                    userAgent = parsed[0].userAgent
                )
            )
        )
        val exported = LivePlaylistParser.buildM3uPlaylist(listOf(group), setOf(parsed[0].url))
        assertTrue(exported.contains("""http-user-agent="aptvPlayer/1.4.1""""))
    }

    @Test
    fun `RedirectHoneypotTracker detects cross-channel 302 anti-leech honeypots`() {
        val tracker = LiveStreamProbeEngine.RedirectHoneypotTracker(threshold = 3)
        val honeypotDest = "https://cdn.example.net/shared/anti_leech_clip.m3u8?token=abc"

        assertFalse(tracker.recordRedirect("http://ott.cc/cctv1.m3u8", honeypotDest, "CCTV-1"))
        assertFalse(tracker.recordRedirect("http://ott.cc/cctv5.m3u8", honeypotDest, "CCTV-5"))
        // 第 3 个不同频道被 302 重定向到同一流地址时立即触发蜜罐判定
        assertTrue(tracker.recordRedirect("http://ott.cc/hunan.m3u8", honeypotDest, "湖南卫视"))

        assertTrue(tracker.isHoneypotItemUrl("http://ott.cc/cctv1.m3u8"))
        assertTrue(tracker.isHoneypotItemUrl("http://ott.cc/cctv5.m3u8"))
        assertTrue(tracker.isHoneypotItemUrl("http://ott.cc/hunan.m3u8"))
        assertFalse(tracker.isHoneypotItemUrl("http://healthy.cc/cctv6.m3u8"))
    }

    @Test
    fun `ComicSourceEngine decodes eNr zlib and H4sI gzip payloads and filters NSFW rules`() {
        val yiciRaw = """
            [
              {"bookSourceName":"包子漫画","bookSourceGroup":"异次元精品","bookSourceUrl":"https://www.baozimh.com","ruleSearchUrl":"https://www.baozimh.com/s?q=searchKey"},
              {"bookSourceName":"禁漫天堂18禁","bookSourceGroup":"R18绅士","bookSourceUrl":"https://18comic.vip","ruleSearchUrl":"https://18comic.vip/s"}
            ]
        """.trimIndent()

        // 构造异次元标准 Base64 + Zlib (eNr...) 压缩数据
        val zlibBos = ByteArrayOutputStream()
        DeflaterOutputStream(zlibBos).use { it.write(yiciRaw.toByteArray(StandardCharsets.UTF_8)) }
        val eNrPayload = Base64.getEncoder().encodeToString(zlibBos.toByteArray()).toByteArray(StandardCharsets.UTF_8)

        val decodedYici = ComicSourceEngine.decodeComicPayloadToObjects(eNrPayload)
        assertEquals(2, decodedYici.size)
        assertFalse(ComicSourceEngine.isAdultOrNsfwComicRule(decodedYici[0]))
        assertTrue(ComicSourceEngine.isAdultOrNsfwComicRule(decodedYici[1]))
        assertEquals(ComicSourceOrigin.YICIYUAN, ComicSourceEngine.detectComicOrigin(decodedYici[0]))

        // 构造开源阅读 Legado bookSourceType=2 Gzip 压缩数据
        val legadoRaw = """
            [{"bookSourceName":"咚漫漫画","bookSourceGroup":"正版漫画","bookSourceType":2,"bookSourceUrl":"https://www.dongmanmanhua.cn#漫画","searchUrl":"/search?keyword={{key}}"}]
        """.trimIndent()
        val gzipBos = ByteArrayOutputStream()
        GZIPOutputStream(gzipBos).use { it.write(legadoRaw.toByteArray(StandardCharsets.UTF_8)) }
        val h4sIPayload = Base64.getEncoder().encodeToString(gzipBos.toByteArray()).toByteArray(StandardCharsets.UTF_8)

        val decodedLegado = ComicSourceEngine.decodeComicPayloadToObjects(h4sIPayload)
        assertEquals(1, decodedLegado.size)
        assertEquals(ComicSourceOrigin.LEGADO, ComicSourceEngine.detectComicOrigin(decodedLegado[0]))
        assertEquals(
            "https://www.dongmanmanhua.cn",
            ComicSourceEngine.extractProbeableHttpUrl("https://www.dongmanmanhua.cn#漫画")
        )
    }

    @Test
    fun `ShortDramaEngine generates valid Maoguo signature headers and exports TVBox and BCL formats`() {
        val headers = ShortDramaEngine.buildMaoguoHeaders(sessionMillis = 1762000000000L)
        assertTrue(headers["qm-params"]!!.isNotBlank())
        assertEquals(32, headers["sign"]!!.length)
        assertEquals("com.duoduo.read", headers["application-id"])

        val pool = ThreadPoolManager(initialConcurrency = 4)
        try {
            val client = ProbeHttpClient(pool) { false }
            val engine = ShortDramaEngine(pool, client)
            val repos = listOf(
                DramaExportRepoItem(
                    name = "恒星短剧动漫仓",
                    url = "http://恒星.net/ZC.json",
                    available = true,
                    latencyMs = 142L,
                    siteCount = 38
                )
            )

            val tvboxJson = engine.buildTvBoxExportJson(repos)
            val parsedTvBox = Json.parseToJsonElement(tvboxJson).jsonObject
            assertEquals(1, parsedTvBox["urls"]!!.jsonArray.size)

            val bclJson = engine.buildBiecuileExportJson(repos)
            val parsedBcl = Json.parseToJsonElement(bclJson).jsonObject
            assertEquals("langhuan", parsedBcl["app"]!!.jsonPrimitive.content)
            assertEquals("1", parsedBcl["version"]!!.jsonPrimitive.content)
            assertEquals(1, parsedBcl["sources"]!!.jsonArray.size)
        } finally {
            pool.close()
        }
    }

    @Test
    fun `LocalLanShareServer V4 serves zip localpack, duanju, and dual comic endpoints`() {
        val fakeZip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)
        var served = 0
        val pool = ThreadPoolManager(initialConcurrency = 4)
        val client = ProbeHttpClient(pool) { false }
        val comicEngine = ComicSourceEngine(pool, client)
        val sampleComic = listOf(
            ComicSourceItem(
                id = "c1",
                name = "包子漫画",
                url = "https://www.baozimh.com",
                normalizedUrl = "https://www.baozimh.com",
                origin = ComicSourceOrigin.YICIYUAN,
                available = true,
                latencyMs = 95L,
                rawJsonText = """{"bookSourceName":"包子漫画","bookSourceUrl":"https://www.baozimh.com"}"""
            )
        )

        val server = LocalLanShareServer(
            vodJsonProvider = { """{"urls":[]}""" },
            localPackZipProvider = { fakeZip },
            liveM3uProvider = { "#EXTM3U\n" },
            liveTxtProvider = { "" },
            duanjuJsonProvider = { """{"urls":[{"name":"🎬 短剧专线","url":"https://a.com/dj.json"}]}""" },
            duanjuBclProvider = { """{"app":"langhuan","version":1,"sources":[],"exportedAt":"2026-11-03T12:00:00.000000"}""" },
            comicYiciyuanProvider = { comicEngine.buildExportJson(sampleComic, ComicSourceOrigin.YICIYUAN) },
            comicLegadoProvider = { "[]" },
            onRequestServed = { served = it }
        )

        val port = server.start(preferredPort = 0).getOrThrow()
        try {
            val zipConn = URL("http://127.0.0.1:$port/localpack.zip").openConnection() as HttpURLConnection
            assertEquals(200, zipConn.responseCode)
            assertEquals("application/zip", zipConn.contentType)
            assertArrayEquals(fakeZip, zipConn.inputStream.readBytes())

            val djText = URL("http://127.0.0.1:$port/duanju.json").readText(StandardCharsets.UTF_8)
            assertTrue(djText.contains("短剧专线"))

            val yiciText = URL("http://127.0.0.1:$port/comic_yiciyuan.json").readText(StandardCharsets.UTF_8)
            assertTrue(yiciText.contains("包子漫画"))

            assertEquals(3, served)
        } finally {
            server.stop()
            pool.close()
        }
    }
}
