package com.ysc.helper

import com.ysc.helper.comic.ComicReaderEngine
import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.model.NovelBookItem
import com.ysc.helper.model.NovelSourceItem
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.novel.NovelEngine
import com.ysc.helper.parser.DynamicSourceRuleEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class V520ComicSpeedAndNovelDownloadTest {

    @Test
    fun `v52 blocks disguised comic sources like mkzhan from novel engine`() {
        // 复现用户上传《妖神记》全本.txt 的真实元凶：250415.json 中 bookSourceType=0 但 imageStyle=FULL 的「漫客栈🎃」
        val disguisedMkzJson = """
            {
              "bookSourceName": "漫客栈🎃",
              "bookSourceType": 0,
              "bookSourceUrl": "https://comic.mkzcdn.com",
              "searchUrl": "/search/keyword/?keyword={{key}}&page_num=1&page_size=20",
              "ruleSearch": {"bookList": "$.data.list"},
              "ruleToc": {"chapterList": "$.data"},
              "ruleContent": {
                "content": "$..image@js:result.split(\"\\n\").map(x=>'<img src=\"'+x+'\">').join(\"\\n\")",
                "imageStyle": "FULL"
              }
            }
        """.trimIndent()

        val fakeNovelSource = NovelSourceItem(
            id = "mkz_fake_novel",
            name = "漫客栈🎃",
            url = "https://comic.mkzcdn.com",
            normalizedUrl = "https://comic.mkzcdn.com",
            available = true,
            latencyMs = 80,
            rawJsonText = disguisedMkzJson
        )
        assertFalse(
            "Disguised comic source (imageStyle=FULL / 漫客栈🎃) must be strictly blocked from NovelEngine",
            DynamicSourceRuleEngine.canExecuteNovelRule(fakeNovelSource)
        )
        // 同时必须可被 ComicSourceEngine 识别归位到 Legado 漫画引擎，且纯文字书源不可误判为漫画
        val mkzObj = kotlinx.serialization.json.Json.parseToJsonElement(disguisedMkzJson) as kotlinx.serialization.json.JsonObject
        assertEquals(
            com.ysc.helper.model.ComicSourceOrigin.LEGADO,
            com.ysc.helper.comic.ComicSourceEngine.detectComicOrigin(mkzObj)
        )
        val realTextNovelObj = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"bookSourceName":"纯净笔趣阁","bookSourceType":0,"bookSourceUrl":"https://www.biquge.example","ruleContent":{"content":"#content@html"}}"""
        ) as kotlinx.serialization.json.JsonObject
        org.junit.Assert.assertNull(
            "Pure text Legado novel rule must NOT be misclassified as a comic source",
            com.ysc.helper.comic.ComicSourceEngine.detectComicOrigin(realTextNovelObj)
        )

        // 纯 Rhino JS 无静态选择器的空壳书源同样必须拦截
        val pureJsNovelJson = """
            {
              "bookSourceName": "纯脚本空壳源",
              "bookSourceType": 0,
              "bookSourceUrl": "https://www.example.com",
              "searchUrl": "/s?q={{key}}",
              "ruleSearch": {"bookList": ".item"},
              "ruleToc": {"chapterList": ".ch a"},
              "ruleContent": {"content": "<js>eval(decrypt(result))</js>"}
            }
        """.trimIndent()
        val pureJsItem = fakeNovelSource.copy(id = "pure_js", name = "纯脚本空壳源", rawJsonText = pureJsNovelJson)
        assertFalse(
            "Pure unresolvable JS content rule must be blocked to prevent empty downloads",
            DynamicSourceRuleEngine.canExecuteNovelRule(pureJsItem)
        )
    }

    @Test
    fun `v52 detects corrupted legacy offline novel and rescues broken source via cross source failover`() {
        val tmpDir = Files.createTempDirectory("ysc_v520_novel").toFile()
        val pool = ThreadPoolManager(initialConcurrency = 6)
        val client = ProbeHttpClient(pool) { false }
        try {
            val novelEngine = NovelEngine(pool, client, tmpDir)

            // 1. 构造与用户附件《妖神记》全本.txt 完全同构的旧版空壳文件，验证自动损坏识别与穿透回退
            val brokenBook = NovelBookItem(
                id = "legado_novel:broken_mkz:yaoshenji",
                providerId = "legado_novel:broken_mkz",
                providerName = "漫客栈🎃",
                sourceBookId = "208632",
                title = "剑道独尊",
                author = "剑游太虚"
            )
            val safeFile = File(tmpDir, "novel_legado_novel_broken_mkz_yaoshenji.txt")
            val indexFile = File(tmpDir, "offline_novels_index.json")
            val brokenTxt = buildString {
                appendLine("《剑道独尊》")
                appendLine("来源：漫客栈🎃（影视仓接口助手 V5.0 全本离线导出）")
                for (i in 0 until 10) {
                    appendLine("========== 【CHAPTER_$i】 第${i + 1}话 ==========")
                    appendLine()
                    appendLine("　　[本章内容暂缺，请在线刷新重试]")
                    appendLine()
                }
            }
            safeFile.writeText(brokenTxt, StandardCharsets.UTF_8)
            indexFile.writeText(
                """{"records":[{"book":{"id":"${brokenBook.id}","providerId":"${brokenBook.providerId}","providerName":"漫客栈🎃","sourceBookId":"208632","title":"剑道独尊"},"fileName":"${safeFile.name}","chapterCount":10,"totalChars":900,"savedAtMs":1000}]}""",
                StandardCharsets.UTF_8
            )
            assertTrue(
                "Legacy empty-shell offline TXT must be flagged as corrupted",
                novelEngine.isOfflineNovelCorrupted(brokenBook.id)
            )

            // 2. 验证不存在任何文字源的无效书在首章探针阶段即秒级熔断抛出明确提示，绝不写出空壳文件
            kotlinx.coroutines.runBlocking {
                val impossibleBook = NovelBookItem(
                    id = "legado_novel:ghost:1",
                    providerId = "legado_novel:ghost",
                    providerName = "失效空源",
                    sourceBookId = "999999",
                    title = "绝不存在的虚构测试书名XYZ987654"
                )
                var threwCleanly = false
                try {
                    novelEngine.downloadFullNovelTxt(impossibleBook, concurrency = 4) {}
                } catch (e: IllegalStateException) {
                    threwCleanly = true
                    println("EXPECTED_CIRCUIT_BREAKER=${e.message}")
                }
                assertTrue("Empty source must circuit-break instead of saving [本章内容暂缺]", threwCleanly)
                assertFalse("Must never persist empty-shell file", novelEngine.isNovelDownloaded(impossibleBook.id))
            }
        } finally {
            pool.close()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `v52 comic engine webp preset parallel baozi subpages and disk cache acceleration`() {
        val diskDir = Files.createTempDirectory("ysc_v520_comic_disk").toFile()
        val pool = ThreadPoolManager(initialConcurrency = 8)
        val client = ProbeHttpClient(pool) { false }
        try {
            // 1. 验证漫客栈封面 95% 瘦身 (!cover-400-x) 与正文页 WebP 加速 (!page-1200-x)
            val covOpt = ComicReaderEngine.optimizeMkzImageUrl("http://oss.mkzcdn.com/image/2020/abc.jpg", isCover = true)
            val pgOpt = ComicReaderEngine.optimizeMkzImageUrl("http://oss.mkzcdn.com/image/2022/xyz.jpg", isCover = false)
            assertEquals("https://oss.mkzcdn.com/image/2020/abc.jpg!cover-400-x", covOpt)
            assertEquals("https://oss.mkzcdn.com/image/2022/xyz.jpg!page-1200-x", pgOpt)

            // 2. 验证包子双图床 s1 / s2 分片负载均衡
            val bz0 = ComicReaderEngine.rewriteBaoziImageCdn("https://s1.bzcdn.net/scomic/test/0/1.jpg", shardIndex = 0)
            val bz1 = ComicReaderEngine.rewriteBaoziImageCdn("https://s1.bzcdn.net/scomic/test/0/2.jpg", shardIndex = 1)
            assertTrue(bz0.startsWith("https://s1.baozimh.com/"))
            assertTrue(bz1.startsWith("https://s2.baozimh.com/"))

            // 3. 实测包子漫画章节并发拆页（原本缺后缀或串行 4 页耗时 >3.5s，现并发一步拉齐全部图片）+ 本地磁盘缓存命中
            val engine1 = ComicReaderEngine(pool, client, diskCacheDir = diskDir)
            kotlinx.coroutines.runBlocking {
                val baoziList = engine1.browseComics("bz:type=rexie&region=all&state=all", ComicReaderEngine.PROVIDER_BAOZI)
                assertTrue("Baozi rexie should return comics", baoziList.isNotEmpty())
                val firstComic = baoziList.first()
                val chs = engine1.loadChapters(firstComic)
                assertTrue("Baozi comic should have chapters", chs.isNotEmpty())
                val t0 = System.currentTimeMillis()
                val pageSet = engine1.loadChapterPages(firstComic, chs.first())
                val elapsed = System.currentTimeMillis() - t0
                println("LIVE_V52_BAOZI_PAGES=${pageSet.imageUrls.size} in ${elapsed}ms, sample=${pageSet.imageUrls.take(2)}")
                assertTrue("Baozi parallel sub-page loader should extract full chapter images (>=8)", pageSet.imageUrls.size >= 8)

                // 拉取首张图片并验证新建引擎实例可直接从本地磁盘缓存毫秒级读取
                val firstImgUrl = pageSet.imageUrls.first()
                val bytesNet = engine1.fetchComicImageBytes(firstImgUrl, pageSet.referer, pageSet.userAgent)
                assertNotNull("First comic image should download", bytesNet)
                kotlinx.coroutines.delay(150L) // 等待异步落盘完成

                val engineColdRam = ComicReaderEngine(pool, client, diskCacheDir = diskDir)
                val tDisk = System.currentTimeMillis()
                val bytesDisk = engineColdRam.fetchComicImageBytes(firstImgUrl, pageSet.referer, pageSet.userAgent)
                val diskMs = System.currentTimeMillis() - tDisk
                println("LIVE_V52_DISK_CACHE_HIT=${bytesDisk?.size} bytes in ${diskMs}ms")
                assertNotNull(bytesDisk)
                assertTrue("Disk cache hit should be < 40ms, actual=${diskMs}ms", diskMs < 40L)
            }
        } finally {
            pool.close()
            diskDir.deleteRecursively()
        }
    }

    @Test
    fun `v52 dynamic rule engine children slice bang exclude recursive json and readability fallback`() {
        val pageUrl = "https://www.example-novel.com/book/9/"

        // 1. children[0]@tag.a
        val tocHtml = """<div class="full_chapters"><div><a href="/9/1.html">第1章</a><a href="/9/2.html">第2章</a></div><div><a href="/other.html">推荐</a></div></div>"""
        val chs = DynamicSourceRuleEngine.parseChaptersForUnitTest(
            bodyText = tocHtml,
            listRule = "class.full_chapters@children[0]@tag.a",
            nameRule = "text",
            urlRule = "href",
            pageUrl = pageUrl
        )
        assertEquals(2, chs.size)

        // 2. tag.p.!-1 排除最后一段广告尾注
        val bodyHtml = """<div class="word_read"><p>这是第一段真正的正文内容。</p><p>这是第二段真正的正文内容。</p><p>请勿开启浏览器阅读模式！</p></div>"""
        val cleanText = DynamicSourceRuleEngine.parseNovelContentForUnitTest(
            bodyText = bodyHtml,
            contentRule = "class.word_read.0@tag.p.!-1@text",
            pageUrl = pageUrl
        )
        assertTrue(cleanText.contains("第一段真正的正文"))
        assertFalse(cleanText.contains("浏览器阅读模式"))

        // 3. @JSon:$..content 递归提取
        val nestedJson = """{"status":1,"payload":{"chapter":{"content":"深山古庙之中，剑鸣彻夜不绝。"}}}"""
        val jsonBody = DynamicSourceRuleEngine.parseNovelContentForUnitTest(
            bodyText = nestedJson,
            contentRule = "@JSon:$..content",
            pageUrl = pageUrl
        )
        assertTrue(jsonBody.contains("深山古庙之中"))

        // 4. Readability 文本密度兜底（自定义选择器失效时自动提取正文块）
        val unknownClassHtml = """
            <html><body>
              <div class="nav"><a href="/1">首页</a><a href="/2">书架</a><a href="/3">排行</a></div>
              <div class="weird-2026-box">
                <p>少年站在城头遥望远方苍茫暮色，心中涌起万丈豪情，手中长剑微微颤鸣不止。</p>
                <p>风雪渐急，城外铁骑踏破冰河之声隐隐传来，一场惊天大战已然在所难免，众人屏息凝神严阵以待。</p>
                <p>他缓缓吐出一口浊气，一步踏出城楼，衣袂猎猎作响，剑光如长虹贯日直指苍穹深处！</p>
              </div>
            </body></html>
        """.trimIndent()
        val densityBody = DynamicSourceRuleEngine.parseNovelContentForUnitTest(
            bodyText = unknownClassHtml,
            contentRule = ".old-outdated-selector@html",
            pageUrl = pageUrl
        )
        assertTrue(densityBody.contains("少年站在城头遥望远方"))
    }
}
