package com.ysc.helper

import com.ysc.helper.live.LivePlaylistParser
import com.ysc.helper.live.LiveStreamProbeEngine
import com.ysc.helper.model.LiveChannelGroup
import com.ysc.helper.model.LiveChannelItem
import com.ysc.helper.model.RepoKind
import com.ysc.helper.model.RepoNode
import com.ysc.helper.model.RepoTreeSorter
import com.ysc.helper.model.SpeedGrade
import com.ysc.helper.parser.TvBoxPayloadParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class LiveEngineAndV3FeaturesTest {

    @Test
    fun `parses standard M3U playlist with EXTINF metadata and VLC options`() {
        val m3u = """
            #EXTM3U x-tvg-url="https://epg.example.com/e.xml"
            #EXTINF:-1 tvg-id="1" tvg-name="CCTV1" group-title="央视",CCTV-1 综合高清
            #EXTVLCOPT:http-user-agent=okhttp/4.12
            https://live.example.com/cctv1/index.m3u8${'$'}IPV6主线
            #EXTINF:-1 group-title="卫视频道",湖南卫视 4K
            http://live.example.com/hunan.flv
        """.trimIndent()

        val list = LivePlaylistParser.parsePlaylist(m3u)
        assertEquals(2, list.size)

        assertEquals("CCTV-1", list[0].canonicalKey)
        assertEquals(LivePlaylistParser.GROUP_CCTV, list[0].groupName)
        assertEquals("https://live.example.com/cctv1/index.m3u8", list[0].url)

        assertEquals("湖南卫视", list[1].canonicalKey)
        assertEquals(LivePlaylistParser.GROUP_SATELLITE, list[1].groupName)
        assertEquals("http://live.example.com/hunan.flv", list[1].url)
    }

    @Test
    fun `parses TvBox genre TXT playlist and splits hash-concatenated backup streams`() {
        val txt = """
            央视频道,#genre#
            CCTV5+体育赛事,http://s1.example.com/cctv5p.m3u8#https://s2.example.com/cctv5p.ts${'$'}移动专线

            港澳台,#genre#
            凤凰中文高清,https://hk.example.com/fhzw.m3u8
            CHC动作电影,https://movie.example.com/chc.m3u8
        """.trimIndent()

        val list = LivePlaylistParser.parsePlaylist(txt)
        assertEquals(4, list.size)

        assertEquals("CCTV-5+", list[0].canonicalKey)
        assertEquals("CCTV-5+", list[1].canonicalKey)
        assertEquals(LivePlaylistParser.GROUP_CCTV, list[0].groupName)
        assertEquals("https://s2.example.com/cctv5p.ts", list[1].url)

        assertEquals(LivePlaylistParser.GROUP_HKMOTW, list[2].groupName)
        assertEquals(LivePlaylistParser.GROUP_MOVIE, list[3].groupName)
    }

    @Test
    fun `selectOptimalUrlsForGroup picks highest bitrate first and lowest TTFB tie-breaker per canonical channel`() {
        val group = LiveChannelGroup(
            name = LivePlaylistParser.GROUP_CCTV,
            okCount = 4,
            items = listOf(
                // 不可用源即使标称高码率也必须排除
                LiveChannelItem(
                    id = "1", name = "CCTV-1 失效源", canonicalKey = "CCTV-1",
                    url = "https://bad.example.com/1.m3u8", groupName = "央视频道",
                    ok = false, bitrateKbps = 15000, ttfbMs = 50
                ),
                // CCTV-1 标清低码率
                LiveChannelItem(
                    id = "2", name = "CCTV-1 标清", canonicalKey = "CCTV-1",
                    url = "https://sd.example.com/1.m3u8", groupName = "央视频道",
                    ok = true, bitrateKbps = 1800, ttfbMs = 90
                ),
                // CCTV-1 蓝光高码率 -> 应胜出
                LiveChannelItem(
                    id = "3", name = "CCTV-1 1080P", canonicalKey = "CCTV-1",
                    url = "https://hd.example.com/1.m3u8", groupName = "央视频道",
                    ok = true, bitrateKbps = 8200, ttfbMs = 180
                ),
                // CCTV-6 同码率慢源
                LiveChannelItem(
                    id = "4", name = "CCTV-6 备线", canonicalKey = "CCTV-6",
                    url = "https://slow.example.com/6.m3u8", groupName = "央视频道",
                    ok = true, bitrateKbps = 4500, ttfbMs = 420
                ),
                // CCTV-6 同码率快源 -> TTFB 更低应胜出
                LiveChannelItem(
                    id = "5", name = "CCTV-6 主线", canonicalKey = "CCTV-6",
                    url = "https://fast.example.com/6.m3u8", groupName = "央视频道",
                    ok = true, bitrateKbps = 4500, ttfbMs = 110
                )
            )
        )

        val optimal = LivePlaylistParser.selectOptimalUrlsForGroup(group)
        assertEquals(2, optimal.size)
        assertTrue(optimal.contains("https://hd.example.com/1.m3u8"))
        assertTrue(optimal.contains("https://fast.example.com/6.m3u8"))
        assertFalse(optimal.contains("https://bad.example.com/1.m3u8"))
    }

    @Test
    fun `builds valid M3U and TvBox TXT exports from selected URLs`() {
        val group = LiveChannelGroup(
            name = "央视频道",
            okCount = 1,
            items = listOf(
                LiveChannelItem(
                    id = "1", name = "CCTV-1 综合", canonicalKey = "CCTV-1",
                    url = "https://hd.example.com/1.m3u8", groupName = "央视频道",
                    ok = true, quality = "1080P", bitrateKbps = 6000, ttfbMs = 120,
                    logoUrl = "https://logo.example.com/cctv1.png"
                ),
                LiveChannelItem(
                    id = "2", name = "CCTV-2 财经", canonicalKey = "CCTV-2",
                    url = "https://hd.example.com/2.m3u8", groupName = "央视频道",
                    ok = true, quality = "1080P", bitrateKbps = 5000, ttfbMs = 150
                )
            )
        )
        val selected = setOf("https://hd.example.com/1.m3u8")

        val m3u = LivePlaylistParser.buildM3uPlaylist(listOf(group), selected)
        assertTrue(m3u.startsWith("#EXTM3U x-tvg-url="))
        assertTrue(m3u.contains("tvg-logo=\"https://logo.example.com/cctv1.png\""))
        assertTrue(m3u.contains("group-title=\"央视频道\",CCTV-1 综合"))
        assertTrue(m3u.contains("https://hd.example.com/1.m3u8"))
        assertFalse(m3u.contains("https://hd.example.com/2.m3u8"))

        val txt = LivePlaylistParser.buildTvBoxTxtPlaylist(listOf(group), selected)
        assertTrue(txt.contains("央视频道,#genre#"))
        assertTrue(txt.contains("CCTV-1 综合,https://hd.example.com/1.m3u8"))
    }

    @Test
    fun `detects MPEG-TS HTTP-FLV and fMP4 binary stream headers accurately`() {
        val tsBytes = ByteArray(380)
        tsBytes[0] = 0x47
        tsBytes[188] = 0x47
        tsBytes[376] = 0x47
        assertTrue(LiveStreamProbeEngine.isMpegTsPacket(tsBytes))

        val flvBytes = byteArrayOf(0x46, 0x4C, 0x56, 0x01, 0x05, 0x00)
        assertTrue(LiveStreamProbeEngine.isFlvHeader(flvBytes))

        val mp4Bytes = byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())
        assertTrue(LiveStreamProbeEngine.isMp4BoxHeader(mp4Bytes))

        assertEquals("4K", LiveStreamProbeEngine.inferQualityFromHint("CCTV-4K", "", 2160, 12000))
        assertEquals("1080P", LiveStreamProbeEngine.inferQualityFromHint("卫视", "", 1080, 4000))
    }

    @Test
    fun `RepoTreeSorter orders available nodes first and sorts by latency recursively`() {
        val multi = RepoNode(
            id = "m1",
            name = "多仓A",
            url = "https://example.com/m1.json",
            normalizedUrl = "https://example.com/m1.json",
            kind = RepoKind.MULTI_URLS,
            available = true,
            totalMs = 300,
            children = listOf(
                RepoNode("c1", "慢子仓", "https://example.com/c1", "https://example.com/c1", RepoKind.SINGLE, true, totalMs = 950),
                RepoNode("c2", "坏子仓", "https://example.com/c2", "https://example.com/c2", RepoKind.SINGLE, false, totalMs = 50),
                RepoNode("c3", "快子仓", "https://example.com/c3", "https://example.com/c3", RepoKind.SINGLE, true, totalMs = 120)
            )
        )
        val deadRoot = RepoNode("r_dead", "失效根", "https://example.com/d", "https://example.com/d", RepoKind.SINGLE, false, totalMs = 20)
        val fastRoot = RepoNode("r_fast", "极速根", "https://example.com/f", "https://example.com/f", RepoKind.SINGLE, true, totalMs = 88)

        val ordered = RepoTreeSorter.orderTree(listOf(deadRoot, multi, fastRoot))
        assertEquals(listOf("r_fast", "m1", "r_dead"), ordered.map { it.id })
        assertEquals(listOf("c3", "c1", "c2"), ordered[1].children.map { it.id })
    }

    @Test
    fun `parses batch input lines ignoring hash comments and extracts embedded lives URLs`() {
        val rawInput = """
            # 这是注释行，应被忽略
            https://a.example.com/box.json

            肥猫主线, https://fatcat.example.com/api.json
            # 尾部注释
        """.trimIndent()

        val seeds = TvBoxPayloadParser.parseBatchInputLines(rawInput)
        assertEquals(2, seeds.size)
        assertEquals("", seeds[0].name)
        assertEquals("https://a.example.com/box.json", seeds[0].url)
        assertEquals("肥猫主线", seeds[1].name)
        assertEquals("https://fatcat.example.com/api.json", seeds[1].url)

        val singleWithLives = """
            {
              "sites": [{"key": "k1", "api": "csp_AppYs"}],
              "lives": [
                {"name": "内置直播", "type": 0, "url": "https://live.example.com/iptv.txt"}
              ]
            }
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)

        val parsed = TvBoxPayloadParser.parsePayload(singleWithLives)
        assertNotNull(parsed)
        assertEquals(listOf("https://live.example.com/iptv.txt"), parsed!!.liveUrls)
    }

    @Test
    fun `decrypts CatVod 2423 AES-128-CBC hex payload and sets AES badgeNote`() {
        val plainJson = """{"spider":"https://cdn.example.com/jar.jar","sites":[{"key":"ok","api":"csp_Ok"}]}"""
        val keyRaw = "mysecretkey" // 11 chars -> padded to 16 with '0'
        val ivRaw = "1700000000123" // 13-digit timestamp -> 26 hex chars, padded to 16 with '0'

        val keyPadded = keyRaw.padEnd(16, '0').toByteArray(StandardCharsets.UTF_8)
        val ivPadded = ivRaw.padEnd(16, '0').toByteArray(StandardCharsets.UTF_8)
        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(keyPadded, "AES"),
            javax.crypto.spec.IvParameterSpec(ivPadded)
        )
        val encBytes = cipher.doFinal(plainJson.toByteArray(StandardCharsets.UTF_8))

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
        val fullHex = "2423" +
            keyRaw.toByteArray(StandardCharsets.UTF_8).toHex() +
            "2324" +
            encBytes.toHex() +
            ivRaw.toByteArray(StandardCharsets.UTF_8).toHex()

        val parsed = TvBoxPayloadParser.parsePayload(fullHex.toByteArray(StandardCharsets.US_ASCII))
        assertNotNull(parsed)
        assertEquals(RepoKind.SINGLE, parsed!!.kind)
        assertEquals("AES解密", parsed.format.badgeNote)
        assertEquals(1, parsed.siteCount)
    }

    @Test
    fun `rejects HTML hijack page disguised as HTTP 200 live stream`() = kotlinx.coroutines.test.runTest {
        val tpm = com.ysc.helper.engine.ThreadPoolManager(initialConcurrency = 4)
        try {
            val client = com.ysc.helper.network.ProbeHttpClient(tpm) { false }
            val engine = LiveStreamProbeEngine(tpm, client)

            val htmlHijack = "<!DOCTYPE html><html><body>403 Anti-leech</body></html>".toByteArray(StandardCharsets.UTF_8)
            val res = engine.inspectStreamBytesAndFollowUp(
                channelName = "CCTV-1",
                baseUrl = "https://live.example.com/1.m3u8",
                contentType = "text/html",
                bytes = htmlHijack,
                ttfbMs = 45L,
                transferMs = 5L,
                isHttps = true,
                httpsOnly = false
            )
            assertFalse(res.ok)
            assertTrue(res.note.contains("网页"))
        } finally {
            tpm.close()
        }
    }

    @Test
    fun `buildExportedConfig deduplicates URLs across multi-repos cleans proxy prefix and sorts by latency`() {
        val tpm = com.ysc.helper.engine.ThreadPoolManager(initialConcurrency = 4)
        try {
            val client = com.ysc.helper.network.ProbeHttpClient(tpm) { false }
            val probeEngine = com.ysc.helper.engine.MultiThreadProbeEngine(tpm, client)

            val roots = listOf(
                RepoNode(
                    id = "m1", name = "多仓1", url = "https://m.example.com/1.json",
                    normalizedUrl = "https://m.example.com/1.json", kind = RepoKind.MULTI_STOREHOUSE, available = true,
                    children = listOf(
                        RepoNode(
                            id = "s_slow", name = "慢单仓",
                            url = "https://ghproxy.com/https://raw.githubusercontent.com/u/r/main/slow.json",
                            normalizedUrl = "https://raw.githubusercontent.com/u/r/main/slow.json",
                            kind = RepoKind.SINGLE, available = true, totalMs = 680L
                        ),
                        RepoNode(
                            id = "s_fast", name = "快单仓",
                            url = "https://fast.example.com/tv.json",
                            normalizedUrl = "https://fast.example.com/tv.json",
                            kind = RepoKind.SINGLE, available = true, totalMs = 95L
                        )
                    )
                ),
                // 另一分支重复出现同一条快单仓 -> 导出时应自动去重
                RepoNode(
                    id = "s_dup", name = "快单仓副本",
                    url = "https://FAST.example.com:443/tv.json",
                    normalizedUrl = "https://fast.example.com/tv.json",
                    kind = RepoKind.SINGLE, available = true, totalMs = 110L
                )
            )

            val cfg = probeEngine.buildExportedConfig(roots)
            assertEquals(2, cfg.urls.size)
            assertEquals("https://fast.example.com/tv.json", cfg.urls[0].url)
            assertEquals("https://raw.githubusercontent.com/u/r/main/slow.json", cfg.urls[1].url)
        } finally {
            tpm.close()
        }
    }

    @Test
    fun `LiveScanSnapshot serializes and deserializes round-trip losslessly`() {
        val snap = com.ysc.helper.model.LiveScanSnapshot(
            timestamp = 1762000000000L,
            durationMs = 12400L,
            rawCandidateCount = 1200,
            probedCount = 480,
            availableCount = 312,
            cctvAvailableCount = 24,
            listsOk = 10,
            listsTotal = 12,
            incompleteCount = 0,
            groups = listOf(
                LiveChannelGroup(
                    name = "央视频道",
                    okCount = 1,
                    items = listOf(
                        LiveChannelItem(
                            id = "live-1", name = "CCTV-1", canonicalKey = "CCTV-1",
                            url = "https://live.example.com/cctv1.m3u8", groupName = "央视频道",
                            ok = true, quality = "1080P", bitrateKbps = 7800, ttfbMs = 98L, isHttps = true
                        )
                    )
                )
            )
        )
        val json = kotlinx.serialization.json.Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val encoded = json.encodeToString(com.ysc.helper.model.LiveScanSnapshot.serializer(), snap)
        val decoded = json.decodeFromString(com.ysc.helper.model.LiveScanSnapshot.serializer(), encoded)
        assertEquals(snap, decoded)
    }

    @Test
    fun `HostCircuitBreaker trips after consecutive failures on dead host but spares hosts with prior success`() {
        val cb = LiveStreamProbeEngine.HostCircuitBreaker(failureThreshold = 4)
        val deadHost = "dead.iptv.example.com:8080"
        val healthyHost = "good.iptv.example.com:80"

        repeat(3) { cb.record(deadHost, ok = false) }
        assertFalse(cb.isTripped(deadHost))
        cb.record(deadHost, ok = false)
        assertTrue(cb.isTripped(deadHost))

        cb.record(healthyHost, ok = true)
        repeat(10) { cb.record(healthyHost, ok = false) }
        assertFalse(cb.isTripped(healthyHost))
    }

    @Test
    fun `NetworkCapabilityDetector identifies literal IPv6 stream URLs accurately`() {
        assertTrue(com.ysc.helper.network.NetworkCapabilityDetector.isLiteralIpv6Url("http://[2409:8087:7000:20::1]:6610/cctv1.m3u8"))
        assertFalse(com.ysc.helper.network.NetworkCapabilityDetector.isLiteralIpv6Url("https://live.fanmingming.com/tv/m3u/ipv6.m3u"))
    }

    @Test
    fun `LocalLanShareServer serves VOD JSON and Live M3U endpoints over HTTP`() {
        var count = 0
        val server = com.ysc.helper.network.LocalLanShareServer(
            vodJsonProvider = { """{"urls":[{"name":"测试源","url":"https://a.com/1.json"}]}""" },
            liveM3uProvider = { "#EXTM3U\n#EXTINF:-1,CCTV-1\nhttps://a.com/1.m3u8\n" },
            liveTxtProvider = { "央视频道,#genre#\nCCTV-1,https://a.com/1.m3u8\n" },
            onRequestServed = { count = it }
        )

        val port = server.start(preferredPort = 0).getOrThrow()
        try {
            val vodResp = java.net.URL("http://127.0.0.1:$port/vod.json").readText(StandardCharsets.UTF_8)
            assertTrue(vodResp.contains("测试源"))

            val m3uResp = java.net.URL("http://127.0.0.1:$port/live.m3u").readText(StandardCharsets.UTF_8)
            assertTrue(m3uResp.contains("#EXTM3U"))
            assertEquals(2, count)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `VodTreeFilter allows full expand and collapse under default availableOnly filter`() {
        val childOk = RepoNode(
            id = "c-1",
            name = "肥猫极速子仓",
            url = "https://example.com/c1.json",
            normalizedUrl = "https://example.com/c1.json",
            kind = RepoKind.SINGLE,
            available = true,
            speedGrade = SpeedGrade.FAST,
            totalMs = 180L,
            depth = 1
        )
        val childBad = RepoNode(
            id = "c-2",
            name = "失效子仓",
            url = "https://example.com/c2.json",
            normalizedUrl = "https://example.com/c2.json",
            kind = RepoKind.SINGLE,
            available = false,
            speedGrade = SpeedGrade.UNAVAILABLE,
            depth = 1
        )
        val multiRoot = RepoNode(
            id = "m-1",
            name = "欧歌多仓",
            url = "https://example.com/multi.json",
            normalizedUrl = "https://example.com/multi.json",
            kind = RepoKind.MULTI_STOREHOUSE,
            available = true,
            children = listOf(childOk, childBad)
        )
        val singleRoot = RepoNode(
            id = "s-1",
            name = "饭太硬单仓",
            url = "https://example.com/single.json",
            normalizedUrl = "https://example.com/single.json",
            kind = RepoKind.SINGLE,
            available = true,
            speedGrade = SpeedGrade.FAST,
            totalMs = 120L
        )

        val filtered = com.ysc.helper.viewmodel.VodTreeFilter.computeFilteredTree(
            roots = listOf(multiRoot, singleRoot),
            filter = com.ysc.helper.model.FilterState(availableOnly = true)
        )

        assertEquals(setOf("m-1"), filtered.expandableMultiIds)
        // 默认折叠时：扁平化仅包含 2 个顶层节点
        val collapsedList = com.ysc.helper.viewmodel.VodTreeFilter.flattenVisibleNodes(filtered.visibleRoots, emptySet())
        assertEquals(listOf("m-1", "s-1"), collapsedList.map { it.id })

        // 点击展开 m-1：立即展示可用子仓 c-1（过滤掉不可用 c-2）
        val expandedList = com.ysc.helper.viewmodel.VodTreeFilter.flattenVisibleNodes(filtered.visibleRoots, setOf("m-1"))
        assertEquals(listOf("m-1", "c-1", "s-1"), expandedList.map { it.id })

        // 再次点击收起或全部收起：100% 恢复折叠，不被筛选态锁死
        val reCollapsed = com.ysc.helper.viewmodel.VodTreeFilter.flattenVisibleNodes(filtered.visibleRoots, emptySet())
        assertEquals(listOf("m-1", "s-1"), reCollapsed.map { it.id })
    }

    @Test
    fun `VodTreeFilter preserves multi-repo children when filtering by Multi kind or multi-repo name`() {
        val child1 = RepoNode(
            id = "c-10",
            name = "南风线路",
            url = "https://example.com/nanfeng.json",
            normalizedUrl = "https://example.com/nanfeng.json",
            kind = RepoKind.SINGLE,
            available = true,
            speedGrade = SpeedGrade.FAST,
            depth = 1
        )
        val multiStore = RepoNode(
            id = "m-store",
            name = "多多聚合多仓",
            url = "https://example.com/store.json",
            normalizedUrl = "https://example.com/store.json",
            kind = RepoKind.MULTI_STOREHOUSE,
            available = true,
            children = listOf(child1)
        )
        val multiUrls = RepoNode(
            id = "m-urls",
            name = "拾光多仓urls",
            url = "https://example.com/urls.json",
            normalizedUrl = "https://example.com/urls.json",
            kind = RepoKind.MULTI_URLS,
            available = true,
            children = listOf(child1.copy(id = "c-11"))
        )

        // 切换「多仓」标签时，同时匹配 storeHouse 与 urls 两种多仓，且保留各自子仓供展开/收起
        val multiFiltered = com.ysc.helper.viewmodel.VodTreeFilter.computeFilteredTree(
            roots = listOf(multiStore, multiUrls),
            filter = com.ysc.helper.model.FilterState(kind = RepoKind.MULTI_STOREHOUSE, availableOnly = true)
        )
        assertEquals(2, multiFiltered.visibleRoots.size)
        assertEquals(setOf("m-store", "m-urls"), multiFiltered.expandableMultiIds)

        val expandedAll = com.ysc.helper.viewmodel.VodTreeFilter.flattenVisibleNodes(
            multiFiltered.visibleRoots,
            multiFiltered.expandableMultiIds
        )
        assertEquals(listOf("m-store", "c-10", "m-urls", "c-11"), expandedAll.map { it.id })
    }

    @Test
    fun `VodTreeFilter computes keywordMatchedMultiIds for search and allows manual collapse afterwards`() {
        val targetChild = RepoNode(
            id = "c-99",
            name = "毒盒专属极速源",
            url = "https://example.com/duhe.json",
            normalizedUrl = "https://example.com/duhe.json",
            kind = RepoKind.SINGLE,
            available = true,
            speedGrade = SpeedGrade.FAST,
            depth = 1
        )
        val multi = RepoNode(
            id = "m-99",
            name = "综合多仓",
            url = "https://example.com/all.json",
            normalizedUrl = "https://example.com/all.json",
            kind = RepoKind.MULTI_STOREHOUSE,
            available = true,
            children = listOf(targetChild)
        )

        val searchTree = com.ysc.helper.viewmodel.VodTreeFilter.computeFilteredTree(
            roots = listOf(multi),
            filter = com.ysc.helper.model.FilterState(keyword = "毒盒", availableOnly = true)
        )
        assertEquals(setOf("m-99"), searchTree.keywordMatchedMultiIds)

        // 初始搜索词自动展开
        val autoOpen = com.ysc.helper.viewmodel.VodTreeFilter.flattenVisibleNodes(
            searchTree.visibleRoots,
            searchTree.keywordMatchedMultiIds
        )
        assertEquals(listOf("m-99", "c-99"), autoOpen.map { it.id })

        // 用户手动点击收起后立即折叠
        val manualClose = com.ysc.helper.viewmodel.VodTreeFilter.flattenVisibleNodes(
            searchTree.visibleRoots,
            emptySet()
        )
        assertEquals(listOf("m-99"), manualClose.map { it.id })
    }

    @Test
    fun `BiecuileExporter emits exact langhuan v1 bcl JSON schema with all 14 source fields and host fallback`() {
        val unnamedSingle = RepoNode(
            id = "s-raw",
            name = "",
            url = "https://raw.liucn.cc/box/m.json",
            normalizedUrl = "https://raw.liucn.cc/box/m.json",
            kind = RepoKind.SINGLE,
            available = true,
            speedGrade = SpeedGrade.MEDIUM,
            totalMs = 742L,
            siteCount = 180
        )
        val namedFastSingle = RepoNode(
            id = "s-fast",
            name = "肥猫极速仓",
            url = "https://feimao.example.com/api.json",
            normalizedUrl = "https://feimao.example.com/api.json",
            kind = RepoKind.SINGLE,
            available = true,
            speedGrade = SpeedGrade.FAST,
            totalMs = 195L,
            siteCount = 68
        )
        val duplicateInMulti = RepoNode(
            id = "m-dup",
            name = "聚合多仓",
            url = "https://multi.example.com/store.json",
            normalizedUrl = "https://multi.example.com/store.json",
            kind = RepoKind.MULTI_STOREHOUSE,
            available = true,
            children = listOf(unnamedSingle.copy(id = "s-raw-dup"))
        )

        val fixedEpochMs = 1793551104450L
        val rawBcl = com.ysc.helper.model.BiecuileExporter.formatBclJson(
            roots = listOf(duplicateInMulti, namedFastSingle),
            nowEpochMs = fixedEpochMs
        )
        assertNotNull(rawBcl)
        val text = rawBcl!!

        // 验证顶层与全部默认空字符串字段均完整序列化（未被省略）
        assertTrue(text.contains("\"app\": \"langhuan\""))
        assertTrue(text.contains("\"version\": 1"))
        assertTrue(text.contains("\"type\": \"tvbox\""))
        assertTrue(text.contains("\"username\": \"\""))
        assertTrue(text.contains("\"password\": \"\""))
        assertTrue(text.contains("\"token\": \"\""))
        assertTrue(text.contains("\"userId\": \"\""))
        assertTrue(text.contains("\"homeSite\": \"\""))
        assertTrue(text.contains("\"icon\": \"\""))

        val parsed = kotlinx.serialization.json.Json.decodeFromString(
            com.ysc.helper.model.BiecuileExportConfig.serializer(),
            text
        )
        assertEquals("langhuan", parsed.app)
        assertEquals(1, parsed.version)
        assertTrue(Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{6}""").matches(parsed.exportedAt))

        // 去重后仅 2 条，且按延迟升序排列（195ms 在前，742ms 在后）
        assertEquals(2, parsed.sources.size)
        assertEquals("肥猫极速仓", parsed.sources[0].name)
        assertEquals(195, parsed.sources[0].latencyMs)
        assertEquals(68, parsed.sources[0].movieCount)

        // 无备注名的线路自动提取域名 raw.liucn.cc 作为名称
        assertEquals("raw.liucn.cc", parsed.sources[1].name)
        assertEquals("https://raw.liucn.cc/box/m.json", parsed.sources[1].url)
        assertEquals(742, parsed.sources[1].latencyMs)
        assertEquals(180, parsed.sources[1].movieCount)
        assertEquals(fixedEpochMs, parsed.sources[1].checkedAt)

        // 16 位数字微秒级唯一 ID
        assertEquals(16, parsed.sources[0].id.length)
        assertEquals(16, parsed.sources[1].id.length)
        assertTrue(parsed.sources[0].id != parsed.sources[1].id)
    }

    @Test
    fun `LocalLanShareServer serves Biecuile vod bcl attachment endpoint`() {
        var count = 0
        val sampleBcl = """{"app":"langhuan","version":1,"sources":[],"exportedAt":"2026-11-02T02:26:53.190746"}"""
        val server = com.ysc.helper.network.LocalLanShareServer(
            vodJsonProvider = { """{"urls":[]}""" },
            vodBclProvider = { sampleBcl },
            liveM3uProvider = { "#EXTM3U\n" },
            liveTxtProvider = { "" },
            onRequestServed = { count = it }
        )

        val port = server.start(preferredPort = 0).getOrThrow()
        try {
            val conn = java.net.URL("http://127.0.0.1:$port/vod.bcl").openConnection() as java.net.HttpURLConnection
            val disp = conn.getHeaderField("Content-Disposition").orEmpty()
            val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            assertTrue(disp.contains(".bcl"))
            assertTrue(body.contains("\"app\":\"langhuan\""))
            assertEquals(1, count)
        } finally {
            server.stop()
        }
    }
}
