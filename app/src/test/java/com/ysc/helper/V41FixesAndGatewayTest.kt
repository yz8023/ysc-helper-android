package com.ysc.helper

import com.ysc.helper.comic.ComicSeedProvider
import com.ysc.helper.comic.ComicSourceEngine
import com.ysc.helper.duanju.ShortDramaEngine
import com.ysc.helper.duanju.ShortDramaLibraryStore
import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.model.ComicSourceOrigin
import com.ysc.helper.model.DramaEpisode
import com.ysc.helper.model.DramaItem
import com.ysc.helper.network.LocalLanShareServer
import com.ysc.helper.network.ProbeHttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

class V41FixesAndGatewayTest {

    @Test
    fun `Issue 4 regression - multiline Legado at-js User-Agent never crashes OkHttp headers`() {
        // 复现用户真机截图报错原文：@js:\nJSON.stringify({\n 'User-Agent': 'Mozilla/5.0 ...'\n})
        val screenshotRawHeader = """
            @js:
            JSON.stringify({
              'User-Agent': 'Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36',
              'Referer': 'https://www.dongmanmanhua.cn/'
            })
        """.trimIndent()

        val extractedUa = ComicSourceEngine.extractCleanUserAgent(screenshotRawHeader)
        assertEquals(
            "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36",
            extractedUa
        )
        assertFalse(extractedUa.contains("\n"))
        assertFalse(extractedUa.contains("\r"))

        // 即使某规则直接把带换行/中文的脏字符串传入底层 ProbeHttpClient，也必须安全净化而不抛 IllegalArgumentException
        val dirtyValue = "@js:\nreturn {'User-Agent': '漫画浏览器/1.0'}\r\n"
        val sanitized = ProbeHttpClient.sanitizeHeaderValue(dirtyValue)
        assertFalse(sanitized.contains('\n'))
        assertFalse(sanitized.contains('\r'))
        assertTrue(sanitized.all { it.code in 0x20..0x7E })

        // 纯 @js 脚本无 UA 字面量时自动回退标准纯 ASCII 移动端 Chrome UA
        val fallbackUa = ComicSourceEngine.extractCleanUserAgent("@js:\njava.ajax(url)")
        assertTrue(fallbackUa.startsWith("Mozilla/5.0"))
        assertFalse(fallbackUa.contains('\n'))
    }

    @Test
    fun `Issue 4 comic seed feeds and YiCiYuan final schema detection`() {
        assertTrue("Expected >= 10 verified comic feeds", ComicSeedProvider.DEFAULT_COMIC_FEED_URLS.size >= 10)
        val allFeedUrls = ComicSeedProvider.DEFAULT_COMIC_FEED_URLS.joinToString("\n")
        assertTrue(allFeedUrls.contains("ornman/yiciyuan-tuyuan/main/yiciyuan_final.json"))
        assertTrue(allFeedUrls.contains("lin686/legado-comic-sources/main/legado-comic-sources-merged.json"))

        val yiciFinalObj = Json.parseToJsonElement(
            """{"bookSourceName":"拷贝漫画","sourceGroup":"异次元主源","bookSourceUrl":"https://www.mangacopy.com","ruleSearchResultList":"${'$'}.results.list[*]"}"""
        ).jsonObject
        assertEquals(ComicSourceOrigin.YICIYUAN, ComicSourceEngine.detectComicOrigin(yiciFinalObj))
    }

    @Test
    fun `Issue 1 MacCMS multi-group m3u8 episode parser selects direct m3u8 stream group`() {
        val vodPlayFrom = "lzplayer\$\$\$lzm3u8"
        val vodPlayUrl = "第01集\$https://web.example.com/share/1#第02集\$https://web.example.com/share/2" +
            "\$\$\$" +
            "第01集\$https://v.cdnlz22.com/20261102/ep01/index.m3u8#第02集\$https://v.cdnlz22.com/20261102/ep02/index.m3u8"

        val episodes = ShortDramaEngine.parseMacCmsEpisodes(vodPlayFrom, vodPlayUrl)
        assertEquals(2, episodes.size)
        assertEquals("第01集", episodes[0].title)
        assertEquals("https://v.cdnlz22.com/20261102/ep01/index.m3u8", episodes[0].playTokenOrUrl)
        assertEquals("https://v.cdnlz22.com/20261102/ep02/index.m3u8", episodes[1].playTokenOrUrl)
    }

    @Test
    fun `Issue 2 ShortDramaLibraryStore persists favorites and millisecond episode progress`() {
        val tempFile = File.createTempFile("drama_lib_test_", ".json")
        try {
            val store = ShortDramaLibraryStore(tempFile)
            val drama = DramaItem(
                id = "yaguo:9988",
                providerId = "yaguo",
                providerName = "芽果短剧",
                sourceId = "9988",
                title = "AI修仙漫剧第1季",
                category = "AI漫剧",
                remark = "全60集"
            )
            val ep3 = DramaEpisode(
                index = 3,
                title = "第3集",
                playTokenOrUrl = "vid_03"
            )

            assertFalse(store.isFavorite(drama.id))
            assertTrue(store.toggleFavorite(drama))
            assertTrue(store.isFavorite(drama.id))

            store.recordWatchProgress(drama, ep3.index, ep3.title, positionMs = 42_500L)

            // 模拟杀进程重启后从磁盘重新加载
            val reloaded = ShortDramaLibraryStore(tempFile)
            assertTrue(reloaded.isFavorite(drama.id))
            val rec = reloaded.getWatchRecord(drama.id)
            assertNotNull(rec)
            assertEquals(3, rec!!.lastEpisodeIndex)
            assertEquals("第3集", rec.lastEpisodeTitle)
            assertEquals(42_500L, rec.lastPositionMs)

            // 撤回收藏并清空历史
            assertFalse(reloaded.toggleFavorite(drama))
            reloaded.clearWatchHistory()
            assertNull(reloaded.getWatchRecord(drama.id))
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `Issue 3 TVBox standalone and local MacCMS gateway serve dynamic origin and 302 redirects`() {
        val pool = ThreadPoolManager(initialConcurrency = 4)
        try {
            val client = ProbeHttpClient(pool) { false }
            val engine = ShortDramaEngine(pool, client)

            // 1. 免后台永久独立单仓 JSON 校验
            val standaloneJson = engine.buildStandaloneTvBoxSingleRepoJson()
            val standaloneObj = Json.parseToJsonElement(standaloneJson).jsonObject
            val standaloneSites = standaloneObj["sites"]!!.jsonArray
            assertEquals(4, standaloneSites.size)
            assertEquals(1, standaloneSites[0].jsonObject["type"]!!.jsonPrimitive.content.toInt())

            // 2. 本机 127.0.0.1 / 局域网动态网关与 302 播放重定向校验
            var reqCount = 0
            val server = LocalLanShareServer(
                vodJsonProvider = { """{"urls":[]}""" },
                localPackZipProvider = { null },
                liveM3uProvider = { "#EXTM3U\n" },
                liveTxtProvider = { "央视频道,#genre#\nCCTV-1,https://live.example.com/1.m3u8" },
                duanjuJsonProvider = { """{"urls":[]}""" },
                duanjuBclProvider = { """{"app":"langhuan","version":1,"sources":[]}""" },
                yscAllInOneMultiProvider = { origin ->
                    """{"urls":[{"name":"🚀 漫短剧直连总仓","url":"$origin/ysc_direct.json"}]}"""
                },
                yscDirectSingleProvider = { origin ->
                    engine.buildGatewayTvBoxSingleRepoJson(origin)
                },
                cmsGatewayHandler = { provider, params, origin ->
                    """{"code":1,"msg":"ok-$provider-${params["pg"] ?: "1"}","origin":"$origin","list":[]}"""
                },
                playRedirectResolver = { provider, sourceId, epIndex ->
                    "https://cdn.example.com/$provider/$sourceId/$epIndex.mp4"
                },
                comicYiciyuanProvider = { "[]" },
                comicLegadoProvider = { "[]" },
                onRequestServed = { reqCount = it }
            )

            val port = server.start(preferredPort = 0).getOrThrow()
            try {
                // 同手机走 127.0.0.1 时，网关自动以 127.0.0.1:<port> 生成内部回调地址
                val duoJson = URL("http://127.0.0.1:$port/ysc_duo.json").readText(StandardCharsets.UTF_8)
                assertTrue(duoJson.contains("http://127.0.0.1:$port/ysc_direct.json"))

                val directJson = URL("http://127.0.0.1:$port/ysc_direct.json").readText(StandardCharsets.UTF_8)
                val directSites = Json.parseToJsonElement(directJson).jsonObject["sites"]!!.jsonArray
                assertEquals(9, directSites.size)
                assertTrue(directJson.contains("http://127.0.0.1:$port/api/cms/yaguo"))
                assertTrue(directJson.contains("http://127.0.0.1:$port/api/cms/heguo"))
                assertTrue(directJson.contains("http://127.0.0.1:$port/api/cms/ikanbot"))

                // MacCMS 网关查询路由校验
                val cmsResp = URL("http://127.0.0.1:$port/api/cms/heguo?ac=videolist&pg=2").readText(StandardCharsets.UTF_8)
                assertTrue(cmsResp.contains("ok-heguo-2"))

                // /api/play/{provider}/{id}/{ep} 302 实时播放流重定向校验
                val playConn = (URL("http://127.0.0.1:$port/api/play/heguo/b100/5").openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                }
                assertEquals(302, playConn.responseCode)
                assertEquals("https://cdn.example.com/heguo/b100/5.mp4", playConn.getHeaderField("Location"))
                assertEquals(4, reqCount)
            } finally {
                server.stop()
            }
        } finally {
            pool.close()
        }
    }
}
